package com.example.persistence

import android.content.Context
import android.content.res.Configuration
import android.media.AudioFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.persistence.databinding.ActivityAudioReverseBinding
import java.util.Locale
import java.util.concurrent.CancellationException

class AudioReverseActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAudioReverseBinding
    private val decoder by lazy { AudioReverseDecoder(applicationContext) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private class Operation {
        @Volatile
        var cancelled = false
    }

    @Volatile
    private var destroyed = false
    private var currentOperation: Operation? = null
    private var selectedUri: Uri? = null
    private var sourceInfo: AudioSourceInfo? = null
    private var reversedAudio: ReversedAudio? = null
    private var player: AudioReversePlayer? = null
    private var playbackSession = 0L
    private var isInspecting = false
    private var isDecoding = false
    private var isPaused = false

    private val openAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) selectAudio(uri)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityAudioReverseBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBars()

        binding.audioReverseBack.setOnClickListener { finish() }
        binding.selectAudioCard.setOnClickListener {
            if (!isDecoding) openAudioLauncher.launch(AUDIO_MIME_TYPES)
        }
        binding.generateReverseButton.setOnClickListener {
            if (isDecoding) cancelDecode() else startDecode()
        }
        binding.playPauseButton.setOnClickListener { togglePlayback() }
        binding.stopPlaybackButton.setOnClickListener { stopPlayback() }
        updateControls()
    }

    override fun onDestroy() {
        destroyed = true
        currentOperation?.cancelled = true
        currentOperation = null
        playbackSession++
        player?.release()
        player = null
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun applySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
        ViewCompat.setOnApplyWindowInsetsListener(binding.audioReverseRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            binding.audioReverseRoot.updatePadding(left = bars.left, right = bars.right)
            binding.audioReverseTopBar.updatePadding(
                top = bars.top + (8f * resources.displayMetrics.density).toInt(),
            )
            binding.audioReverseScroll.updatePadding(bottom = bars.bottom)
            insets
        }
    }

    private fun selectAudio(uri: Uri) {
        cancelCurrentOperation()
        playbackSession++
        player?.release()
        player = null
        reversedAudio = null
        isPaused = false
        isDecoding = false
        isInspecting = true
        selectedUri = uri
        sourceInfo = null

        binding.audioFileName.setText(R.string.audio_reverse_reading_file)
        binding.audioMetadata.setText(R.string.audio_reverse_reading_info)
        binding.playbackStatus.setText(R.string.audio_reverse_reading_info)
        binding.audioProgress.isIndeterminate = true
        binding.currentPlaybackTime.setText(R.string.audio_reverse_zero_time)
        binding.totalPlaybackTime.setText(R.string.audio_reverse_zero_time)
        updateControls()

        val operation = beginOperation()
        Thread({
            try {
                val info = decoder.readMetadata(uri) { operation.cancelled }
                postForOperation(operation) {
                    sourceInfo = info
                    isInspecting = false
                    binding.audioFileName.text = info.fileName
                    binding.audioMetadata.text = formatMetadata(info)
                    binding.audioProgress.isIndeterminate = false
                    binding.audioProgress.setProgressCompat(0, false)
                    binding.playbackStatus.setText(R.string.audio_reverse_status_selected)
                    updateControls()
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
                postForOperation(operation) {
                    isInspecting = false
                    binding.audioFileName.text = fallbackFileName(uri)
                    binding.audioMetadata.setText(R.string.audio_reverse_metadata_unavailable)
                    binding.audioProgress.isIndeterminate = false
                    binding.audioProgress.setProgressCompat(0, false)
                    binding.playbackStatus.setText(R.string.audio_reverse_metadata_error)
                    updateControls()
                }
            }
        }, "AudioReverseMetadata").start()
    }

    private fun startDecode() {
        val uri = selectedUri ?: return
        if (isInspecting || player != null) return
        reversedAudio = null
        isPaused = false
        isDecoding = true
        binding.audioProgress.isIndeterminate = sourceInfo?.durationUs == null
        binding.audioProgress.setProgressCompat(0, false)
        binding.currentPlaybackTime.setText(R.string.audio_reverse_zero_time)
        binding.totalPlaybackTime.setText(R.string.audio_reverse_zero_time)
        binding.playbackStatus.setText(R.string.audio_reverse_preparing)
        val operation = beginOperation()
        updateControls()

        Thread({
            try {
                val audio = decoder.decodeAndReverse(
                    uri = uri,
                    isCancelled = { operation.cancelled },
                    onProgress = { progress ->
                        postForOperation(operation) { showDecodeProgress(progress) }
                    },
                )
                postForOperation(operation) {
                    currentOperation = null
                    isDecoding = false
                    reversedAudio = audio
                    binding.audioProgress.isIndeterminate = false
                    updatePlaybackProgress(0L, audio.durationMs)
                    binding.playbackStatus.text = getString(
                        R.string.audio_reverse_ready,
                        pcmEncodingName(audio.pcmEncoding),
                        Formatter.formatShortFileSize(this, audio.pcmSize.toLong()),
                    )
                    updateControls()
                }
            } catch (_: CancellationException) {
                postForOperation(operation) { showDecodeCancelled() }
            } catch (error: AudioReverseException) {
                postForOperation(operation) { showDecodeError(error.message) }
            } catch (_: Exception) {
                postForOperation(operation) {
                    showDecodeError(getString(R.string.audio_reverse_error_unknown))
                }
            }
        }, "AudioReverseDecoder").start()
    }

    private fun showDecodeProgress(progress: Int) {
        binding.audioProgress.isIndeterminate = false
        binding.audioProgress.setProgressCompat((progress * 10).coerceIn(0, 1000), true)
        if (progress >= 95) {
            binding.playbackStatus.setText(R.string.audio_reverse_reversing)
        } else {
            binding.playbackStatus.text = getString(
                R.string.audio_reverse_decode_progress,
                progress,
            )
        }
    }

    private fun cancelDecode() {
        currentOperation?.cancelled = true
        currentOperation = null
        showDecodeCancelled()
    }

    private fun showDecodeCancelled() {
        currentOperation = null
        isDecoding = false
        reversedAudio = null
        binding.audioProgress.isIndeterminate = false
        binding.audioProgress.setProgressCompat(0, false)
        binding.playbackStatus.setText(R.string.audio_reverse_cancelled)
        updateControls()
    }

    private fun showDecodeError(message: String?) {
        currentOperation = null
        isDecoding = false
        reversedAudio = null
        binding.audioProgress.isIndeterminate = false
        binding.audioProgress.setProgressCompat(0, false)
        binding.playbackStatus.text = message
            ?: getString(R.string.audio_reverse_error_unknown)
        updateControls()
    }

    private fun togglePlayback() {
        val audio = reversedAudio ?: return
        val currentPlayer = player
        when {
            currentPlayer == null -> startPlayback(audio)
            isPaused -> {
                currentPlayer.resume()
                isPaused = false
                binding.playbackStatus.setText(R.string.audio_reverse_playing)
                updateControls()
            }
            else -> {
                currentPlayer.pause()
                isPaused = true
                binding.playbackStatus.setText(R.string.audio_reverse_paused)
                updateControls()
            }
        }
    }

    private fun startPlayback(audio: ReversedAudio) {
        val session = ++playbackSession
        isPaused = false
        val newPlayer = AudioReversePlayer(
            context = this,
            audio = audio,
            listener = object : AudioReversePlayer.Listener {
                override fun onProgress(positionMs: Long, durationMs: Long) {
                    mainHandler.post {
                        if (!destroyed && session == playbackSession) {
                            updatePlaybackProgress(positionMs, durationMs)
                        }
                    }
                }

                override fun onFinished() {
                    mainHandler.post {
                        if (destroyed || session != playbackSession) return@post
                        player = null
                        isPaused = false
                        binding.playbackStatus.setText(R.string.audio_reverse_completed)
                        updateControls()
                    }
                }

                override fun onError(message: String) {
                    mainHandler.post {
                        if (destroyed || session != playbackSession) return@post
                        player = null
                        isPaused = false
                        binding.playbackStatus.text = message
                        updateControls()
                    }
                }
            },
        )
        player = newPlayer
        binding.playbackStatus.setText(R.string.audio_reverse_playing)
        updateControls()
        newPlayer.start()
    }

    private fun stopPlayback() {
        playbackSession++
        player?.release()
        player = null
        isPaused = false
        binding.playbackStatus.setText(R.string.audio_reverse_stopped)
        updatePlaybackProgress(0L, reversedAudio?.durationMs ?: 0L)
        updateControls()
    }

    private fun updatePlaybackProgress(positionMs: Long, durationMs: Long) {
        val position = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        binding.currentPlaybackTime.text = formatTime(position)
        binding.totalPlaybackTime.text = formatTime(durationMs)
        val progress = if (durationMs > 0L) {
            (position * 1000L / durationMs).toInt().coerceIn(0, 1000)
        } else {
            0
        }
        binding.audioProgress.isIndeterminate = false
        binding.audioProgress.setProgressCompat(progress, true)
    }

    private fun updateControls() {
        if (!::binding.isInitialized) return
        val hasSelection = selectedUri != null
        binding.selectedAudioCard.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.playbackControlsCard.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.selectAudioCard.isEnabled = !isDecoding
        binding.generateReverseButton.setText(
            if (isDecoding) R.string.audio_reverse_cancel_generate else R.string.audio_reverse_generate,
        )
        binding.generateReverseButton.isEnabled = if (isDecoding) {
            true
        } else {
            hasSelection && !isInspecting && player == null
        }
        binding.playPauseButton.isEnabled = reversedAudio != null && !isDecoding
        binding.playPauseButton.setText(
            when {
                isPaused -> R.string.audio_reverse_resume
                player != null -> R.string.audio_reverse_pause
                else -> R.string.audio_reverse_play
            },
        )
        binding.stopPlaybackButton.isEnabled = player != null
    }

    private fun beginOperation(): Operation {
        currentOperation?.cancelled = true
        return Operation().also { currentOperation = it }
    }

    private fun cancelCurrentOperation() {
        currentOperation?.cancelled = true
        currentOperation = null
    }

    private fun postForOperation(operation: Operation, action: () -> Unit) {
        mainHandler.post {
            if (!destroyed && currentOperation === operation && !operation.cancelled) {
                action()
            }
        }
    }

    private fun formatMetadata(info: AudioSourceInfo): String {
        val values = mutableListOf<String>()
        info.durationUs?.takeIf { it >= 0L }?.let {
            values += getString(R.string.audio_reverse_duration, formatTime(it / 1000L))
        }
        info.sampleRate?.takeIf { it > 0 }?.let {
            values += getString(
                R.string.audio_reverse_sample_rate,
                String.format(Locale.getDefault(), "%d Hz", it),
            )
        }
        info.channelCount?.takeIf { it > 0 }?.let {
            values += when (it) {
                1 -> getString(R.string.audio_reverse_mono)
                2 -> getString(R.string.audio_reverse_stereo)
                else -> getString(R.string.audio_reverse_channels, it)
            }
        }
        info.bitRate?.takeIf { it > 0 }?.let {
            values += getString(
                R.string.audio_reverse_bit_rate,
                String.format(Locale.getDefault(), "%d kb/s", it / 1000),
            )
        }
        info.mimeType?.takeIf { it.isNotBlank() }?.let {
            values += getString(R.string.audio_reverse_mime_type, it)
        }
        info.fileSizeBytes?.let {
            values += getString(
                R.string.audio_reverse_file_size,
                Formatter.formatShortFileSize(this, it),
            )
        }
        return if (values.isEmpty()) {
            getString(R.string.audio_reverse_metadata_unavailable)
        } else {
            values.joinToString(separator = "\n")
        }
    }

    private fun pcmEncodingName(encoding: Int): String = getString(
        when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> R.string.audio_reverse_pcm_8
            AudioFormat.ENCODING_PCM_16BIT -> R.string.audio_reverse_pcm_16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> R.string.audio_reverse_pcm_24
            AudioFormat.ENCODING_PCM_32BIT -> R.string.audio_reverse_pcm_32
            AudioFormat.ENCODING_PCM_FLOAT -> R.string.audio_reverse_pcm_float
            else -> R.string.audio_reverse_pcm_16
        },
    )

    private fun fallbackFileName(uri: Uri): String =
        uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: getString(R.string.audio_reverse_unknown_file)

    private fun formatTime(milliseconds: Long): String {
        val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = totalSeconds % 3600L / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", totalSeconds / 60L, seconds)
        }
    }

    companion object {
        private val AUDIO_MIME_TYPES = arrayOf(
            "audio/*",
            "audio/mpeg",
            "audio/mp3",
            "audio/wav",
            "audio/x-wav",
            "audio/wave",
            "audio/flac",
            "audio/x-flac",
            "audio/aac",
            "audio/ogg",
            "application/ogg",
            "audio/opus",
            "audio/wavpack",
            "audio/x-wavpack",
            "audio/alac",
            "audio/x-alac",
            "audio/mp4",
            "audio/x-m4a",
        )
    }
}
