package com.example.persistence

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.CancellationException
import kotlin.math.min

internal class AudioReversePlayer(
    context: Context,
    private val audio: ReversedAudio,
    private val listener: Listener,
) {
    interface Listener {
        fun onProgress(positionMs: Long, durationMs: Long)
        fun onFinished()
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val lock = Object()

    @Volatile
    private var pauseRequested = false

    @Volatile
    private var stopRequested = false
    private var started = false
    private var lastProgressAt = 0L

    fun start() {
        synchronized(lock) {
            if (started || stopRequested) return
            started = true
        }
        Thread(::runPlayback, "AudioReversePlayback").start()
    }

    fun pause() {
        pauseRequested = true
    }

    fun resume() {
        synchronized(lock) {
            if (stopRequested) return
            pauseRequested = false
            lock.notifyAll()
        }
    }

    fun release() {
        synchronized(lock) {
            stopRequested = true
            pauseRequested = false
            lock.notifyAll()
        }
    }

    private fun runPlayback() {
        var track: AudioTrack? = null
        var completed = false
        var failure: String? = null
        try {
            val audioTrack = createAudioTrack()
            track = audioTrack
            if (!stopRequested) {
                audioTrack.play()
                writePcm(audioTrack)
                if (!stopRequested) {
                    waitForPlaybackTail(audioTrack)
                    completed = !stopRequested
                }
            }
        } catch (error: AudioReverseException) {
            failure = error.message
        } catch (_: CancellationException) {
            stopRequested = true
        } catch (_: OutOfMemoryError) {
            failure = appContext.getString(R.string.audio_reverse_error_out_of_memory)
        } catch (_: Exception) {
            failure = appContext.getString(R.string.audio_reverse_error_playback_failed)
        } finally {
            track?.let {
                try {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.stop()
                } catch (_: RuntimeException) {
                }
                try {
                    it.release()
                } catch (_: RuntimeException) {
                }
            }
            if (!stopRequested) {
                when {
                    failure != null -> listener.onError(
                        failure ?: appContext.getString(R.string.audio_reverse_error_playback_failed),
                    )
                    completed -> {
                        listener.onProgress(audio.durationMs, audio.durationMs)
                        listener.onFinished()
                    }
                }
            }
        }
    }

    private fun writePcm(track: AudioTrack) {
        val framesPerChunk = (audio.sampleRate / 50).coerceAtLeast(1)
        val chunkBytes = framesPerChunk * audio.bytesPerFrame
        var offset = 0
        while (offset < audio.pcmSize && !stopRequested) {
            if (!resumeAfterPause(track)) return
            val chunkEnd = min(offset + chunkBytes, audio.pcmSize)
            while (offset < chunkEnd && !stopRequested) {
                val written = track.write(
                    audio.pcm,
                    offset,
                    chunkEnd - offset,
                    AudioTrack.WRITE_BLOCKING,
                )
                if (written <= 0) {
                    throw AudioReverseException(
                        appContext.getString(R.string.audio_reverse_error_playback_failed),
                    )
                }
                offset += written
                dispatchProgress(track)
            }
        }
    }

    private fun waitForPlaybackTail(track: AudioTrack) {
        while (!stopRequested && playbackHeadFrames(track) < audio.totalFrames) {
            if (!resumeAfterPause(track)) return
            dispatchProgress(track)
            Thread.sleep(20L)
        }
        dispatchProgress(track, force = true)
    }

    private fun resumeAfterPause(track: AudioTrack): Boolean {
        if (!pauseRequested) return !stopRequested
        track.pause()
        dispatchProgress(track, force = true)
        synchronized(lock) {
            while (pauseRequested && !stopRequested) {
                lock.wait()
            }
        }
        if (stopRequested) return false
        track.play()
        lastProgressAt = 0L
        return true
    }

    private fun dispatchProgress(track: AudioTrack, force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastProgressAt < PROGRESS_INTERVAL_NS) return
        lastProgressAt = now
        val positionMs = playbackHeadFrames(track)
            .coerceAtMost(audio.totalFrames) * 1000L / audio.sampleRate
        listener.onProgress(positionMs, audio.durationMs)
    }

    private fun playbackHeadFrames(track: AudioTrack): Long =
        track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    private fun createAudioTrack(): AudioTrack {
        if (audio.channelCount > 32) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_playback_format),
            )
        }
        val formatBuilder = AudioFormat.Builder()
            .setSampleRate(audio.sampleRate)
            .setEncoding(audio.pcmEncoding)

        val requestedBuffer = if (audio.channelCount <= 2) {
            val channelMask = if (audio.channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            formatBuilder.setChannelMask(channelMask)
            val minimum = AudioTrack.getMinBufferSize(
                audio.sampleRate,
                channelMask,
                audio.pcmEncoding,
            )
            if (minimum <= 0) {
                throw AudioReverseException(
                    appContext.getString(R.string.audio_reverse_error_playback_format),
                )
            }
            maxOf(minimum, audio.sampleRate * audio.bytesPerFrame / 20)
        } else {
            val channelIndexMask = if (audio.channelCount == 32) {
                -1
            } else {
                (1 shl audio.channelCount) - 1
            }
            formatBuilder.setChannelIndexMask(channelIndexMask)
            (
                audio.sampleRate.toLong() * audio.bytesPerFrame.toLong() / 5L
                ).coerceIn(64 * 1024L, 4 * 1024 * 1024L).toInt()
        }
        val bufferSize = (
            (requestedBuffer.toLong() + audio.bytesPerFrame - 1L) / audio.bytesPerFrame
            ).toInt() * audio.bytesPerFrame
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        return try {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(formatBuilder.build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferSize)
                .build()
        } catch (error: Exception) {
            throw AudioReverseException(
                appContext.getString(R.string.audio_reverse_error_playback_format),
                error,
            )
        }
    }

    companion object {
        private const val PROGRESS_INTERVAL_NS = 100_000_000L
    }
}
