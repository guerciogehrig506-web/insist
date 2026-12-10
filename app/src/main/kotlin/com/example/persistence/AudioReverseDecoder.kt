package com.example.persistence

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException

internal class AudioReverseException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal data class AudioSourceInfo(
    val fileName: String,
    val fileSizeBytes: Long?,
    val durationUs: Long?,
    val sampleRate: Int?,
    val channelCount: Int?,
    val bitRate: Int?,
    val mimeType: String?,
)

internal class ReversedAudio(
    val pcm: ByteArray,
    val pcmSize: Int,
    val sampleRate: Int,
    val channelCount: Int,
    val pcmEncoding: Int,
    val bytesPerFrame: Int,
) {
    val totalFrames: Long = pcmSize.toLong() / bytesPerFrame
    val durationMs: Long = totalFrames * 1000L / sampleRate
}

internal class AudioReverseDecoder(context: Context) {
    private val appContext = context.applicationContext

    fun readMetadata(
        uri: Uri,
        isCancelled: () -> Boolean = { false },
    ): AudioSourceInfo {
        var displayName: String? = null
        var fileSize: Long? = null
        try {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        fileSize = cursor.getLong(sizeIndex).takeIf { it >= 0L }
                    }
                }
            }
        } catch (_: Exception) {
            // MediaExtractor below still provides metadata when these optional columns are absent.
        }
        ensureNotCancelled(isCancelled)

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(appContext, uri, null)
            val (_, format) = findAudioTrack(extractor)
                ?: throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_no_audio_track),
                )
            ensureNotCancelled(isCancelled)
            AudioSourceInfo(
                fileName = displayName?.takeIf { it.isNotBlank() } ?: fallbackName(uri),
                fileSizeBytes = fileSize,
                durationUs = format.longOrNull(MediaFormat.KEY_DURATION),
                sampleRate = format.intOrNull(MediaFormat.KEY_SAMPLE_RATE),
                channelCount = format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT),
                bitRate = format.intOrNull(MediaFormat.KEY_BIT_RATE),
                mimeType = format.stringOrNull(MediaFormat.KEY_MIME),
            )
        } finally {
            extractor.release()
        }
    }

    fun decodeAndReverse(
        uri: Uri,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ): ReversedAudio {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            ensureNotCancelled(isCancelled)
            val sourceExtractor = MediaExtractor().also { extractor = it }
            sourceExtractor.setDataSource(appContext, uri, null)
            val (trackIndex, sourceFormat) = findAudioTrack(sourceExtractor)
                ?: throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_no_audio_track),
                )
            sourceExtractor.selectTrack(trackIndex)
            val mimeType = sourceFormat.stringOrNull(MediaFormat.KEY_MIME)
                ?: throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_no_audio_track),
                )
            val durationUs = sourceFormat.longOrNull(MediaFormat.KEY_DURATION)

            val decoder = try {
                MediaCodec.createDecoderByType(mimeType)
            } catch (error: Exception) {
                throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_codec_unsupported),
                    error,
                )
            }
            codec = decoder
            decoder.configure(sourceFormat, null, null, 0)
            decoder.start()
            codecStarted = true

            var sampleRate = sourceFormat.intOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: 0
            var channelCount = sourceFormat.intOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: 0
            var pcmEncoding = sourceFormat.intOrNull(MediaFormat.KEY_PCM_ENCODING)
                ?: AudioFormat.ENCODING_PCM_16BIT
            val pcm = ReversiblePcmBuffer(
                appContext.getString(R.string.audio_reverse_error_pcm_too_large),
            )
            val bufferInfo = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var lastProgress = 0

            while (!outputEnded) {
                ensureNotCancelled(isCancelled)
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: throw AudioReverseException(
                                appContext.getString(R.string.audio_reverse_error_decode_failed),
                            )
                        inputBuffer.clear()
                        val sampleSize = sourceExtractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                sampleSize,
                                sourceExtractor.sampleTime.coerceAtLeast(0L),
                                0,
                            )
                            sourceExtractor.advance()
                        }
                    }
                }

                val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = decoder.outputFormat
                        val newSampleRate = newFormat.intOrNull(MediaFormat.KEY_SAMPLE_RATE)
                            ?: sampleRate
                        val newChannelCount = newFormat.intOrNull(MediaFormat.KEY_CHANNEL_COUNT)
                            ?: channelCount
                        val newEncoding = newFormat.intOrNull(MediaFormat.KEY_PCM_ENCODING)
                            ?: pcmEncoding
                        if (
                            pcm.size > 0 &&
                            (newSampleRate != sampleRate ||
                                newChannelCount != channelCount ||
                                newEncoding != pcmEncoding)
                        ) {
                            throw AudioReverseException(
                                appContext.getString(R.string.audio_reverse_error_format_changed),
                            )
                        }
                        sampleRate = newSampleRate
                        channelCount = newChannelCount
                        pcmEncoding = newEncoding
                    }

                    outputIndex >= 0 -> {
                        if (bufferInfo.size > 0) {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                                ?: throw AudioReverseException(
                                    appContext.getString(R.string.audio_reverse_error_decode_failed),
                                )
                            val end = bufferInfo.offset.toLong() + bufferInfo.size.toLong()
                            if (
                                bufferInfo.offset < 0 ||
                                bufferInfo.size < 0 ||
                                end > outputBuffer.capacity().toLong()
                            ) {
                                throw AudioReverseException(
                                    appContext.getString(R.string.audio_reverse_error_decode_failed),
                                )
                            }
                            val pcmChunk = outputBuffer.duplicate()
                            pcmChunk.position(bufferInfo.offset)
                            pcmChunk.limit(end.toInt())
                            pcm.append(pcmChunk)
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputEnded = true
                        }
                        if (
                            durationUs != null && durationUs > 0L &&
                            bufferInfo.presentationTimeUs >= 0L
                        ) {
                            val progress = (
                                bufferInfo.presentationTimeUs * DECODE_PROGRESS_RANGE / durationUs
                                ).toInt().coerceIn(0, DECODE_PROGRESS_RANGE)
                            if (progress > lastProgress) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
            }

            ensureNotCancelled(isCancelled)
            if (pcm.size == 0) {
                throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_empty_audio),
                )
            }
            if (sampleRate <= 0 || channelCount <= 0) {
                throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_invalid_format),
                )
            }
            val bytesPerSample = bytesPerPcmSample(pcmEncoding)
            if (bytesPerSample == 0) {
                throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_pcm_unsupported),
                )
            }
            val bytesPerFrame = bytesPerSample * channelCount
            onProgress(REVERSING_PROGRESS)
            pcm.reverseCompleteFrames(bytesPerFrame, isCancelled)
            ensureNotCancelled(isCancelled)
            onProgress(100)
            return ReversedAudio(
                pcm = pcm.bytes,
                pcmSize = pcm.size,
                sampleRate = sampleRate,
                channelCount = channelCount,
                pcmEncoding = pcmEncoding,
                bytesPerFrame = bytesPerFrame,
            )
        } catch (error: AudioReverseException) {
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: OutOfMemoryError) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_out_of_memory),
                error,
            )
        } catch (error: FileNotFoundException) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_file_missing),
                error,
            )
        } catch (error: SecurityException) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_file_permission),
                error,
            )
        } catch (error: IOException) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_read_failed),
                error,
            )
        } catch (error: RuntimeException) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_decode_failed),
                error,
            )
        } finally {
            if (codecStarted) {
                try {
                    codec?.stop()
                } catch (_: RuntimeException) {
                }
            }
            try {
                codec?.release()
            } catch (_: RuntimeException) {
            }
            extractor?.release()
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            if (format.stringOrNull(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                return index to format
            }
        }
        return null
    }

    private fun fallbackName(uri: Uri): String =
        uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.audio_reverse_unknown_file)

    private fun ensureNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException()
    }

    private fun MediaFormat.intOrNull(key: String): Int? = try {
        if (containsKey(key)) getInteger(key) else null
    } catch (_: RuntimeException) {
        null
    }

    private fun MediaFormat.longOrNull(key: String): Long? = try {
        if (containsKey(key)) getLong(key) else null
    } catch (_: RuntimeException) {
        null
    }

    private fun MediaFormat.stringOrNull(key: String): String? = try {
        if (containsKey(key)) getString(key) else null
    } catch (_: RuntimeException) {
        null
    }

    private class ReversiblePcmBuffer(private val limitMessage: String) {
        var bytes = ByteArray(INITIAL_CAPACITY)
            private set
        var size = 0
            private set

        fun append(source: ByteBuffer) {
            val length = source.remaining()
            val required = size.toLong() + length.toLong()
            if (required > MAX_PCM_BYTES) {
                throw AudioReverseException(limitMessage)
            }
            ensureCapacity(required.toInt())
            source.get(bytes, size, length)
            size += length
        }

        fun reverseCompleteFrames(bytesPerFrame: Int, isCancelled: () -> Boolean) {
            if (bytesPerFrame <= 0 || size % bytesPerFrame != 0) {
                throw IllegalStateException("Incomplete PCM frame")
            }
            var left = 0
            var right = size - bytesPerFrame
            var iteration = 0
            while (left < right) {
                if (iteration++ and CANCELLATION_CHECK_MASK == 0 && isCancelled()) {
                    throw CancellationException()
                }
                for (offset in 0 until bytesPerFrame) {
                    val leftIndex = left + offset
                    val rightIndex = right + offset
                    val value = bytes[leftIndex]
                    bytes[leftIndex] = bytes[rightIndex]
                    bytes[rightIndex] = value
                }
                left += bytesPerFrame
                right -= bytesPerFrame
            }
        }

        private fun ensureCapacity(required: Int) {
            if (required <= bytes.size) return
            var newCapacity = bytes.size
            while (newCapacity < required) {
                val doubled = (newCapacity.toLong() * 2L).coerceAtMost(MAX_PCM_BYTES.toLong())
                newCapacity = maxOf(required, doubled.toInt())
            }
            bytes = bytes.copyOf(newCapacity)
        }
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
        private const val INITIAL_CAPACITY = 64 * 1024
        private const val MAX_PCM_BYTES = 192 * 1024 * 1024
        private const val DECODE_PROGRESS_RANGE = 90
        private const val REVERSING_PROGRESS = 95
        private const val CANCELLATION_CHECK_MASK = 0xFFF

        private fun bytesPerPcmSample(encoding: Int): Int = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
    }
}
