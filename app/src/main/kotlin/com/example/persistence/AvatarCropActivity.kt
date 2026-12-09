package com.example.persistence

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.persistence.databinding.ActivityAvatarCropBinding
import java.io.ByteArrayOutputStream
import kotlin.math.min

class AvatarCropActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAvatarCropBinding

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        AppSettings.applyAmoled(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityAvatarCropBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        val sourceUri = intent.data
        if (sourceUri == null) {
            finish()
            return
        }

        binding.cancelButton.setOnClickListener { finish() }
        binding.confirmButton.isEnabled = false
        binding.confirmButton.setOnClickListener {
            val cropped = binding.cropView.croppedBitmap() ?: return@setOnClickListener
            val output = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 92, output)
            setResult(
                RESULT_OK,
                android.content.Intent().putExtra(EXTRA_AVATAR, output.toByteArray()),
            )
            finish()
        }

        Thread {
            val bitmap = runCatching { decodeSampled(sourceUri) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (bitmap == null) {
                    finish()
                } else {
                    binding.cropView.setBitmap(bitmap)
                    binding.confirmButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun decodeSampled(uri: Uri): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null

        var sampleSize = 1
        val maxDimension = min(options.outWidth, options.outHeight)
        while (maxDimension / sampleSize > MAX_SOURCE_SIZE) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }
        return contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        }
    }

    companion object {
        const val EXTRA_AVATAR = "extra_avatar"
        private const val MAX_SOURCE_SIZE = 2048
    }
}
