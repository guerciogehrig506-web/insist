package com.example.persistence

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.example.persistence.databinding.ActivityMarqueeBinding
import com.google.android.material.color.MaterialColors

class MarqueeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMarqueeBinding
    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }
    private var isPlaying = true
    private var isFullscreen = false
    private var isLandscapeLocked = false
    private var selectedColorKey = COLOR_WHITE
    private var surfaceColor = Color.WHITE

    private val fullscreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = exitFullscreen()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMarqueeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        surfaceColor = MaterialColors.getColor(binding.root, android.R.attr.colorBackground)

        applySystemBars()
        loadSavedSettings()
        setupListeners()
        onBackPressedDispatcher.addCallback(this, fullscreenBackCallback)
    }

    override fun onResume() {
        super.onResume()
        if (isFullscreen) {
            binding.fullscreenMarquee.setPlaying(true)
        } else {
            binding.marqueePreview.setPlaying(isPlaying)
        }
    }

    override fun onPause() {
        binding.marqueePreview.setPlaying(false)
        binding.fullscreenMarquee.setPlaying(false)
        super.onPause()
    }

    private fun applySystemBars() {
        applySystemBarAppearance()
        ViewCompat.setOnApplyWindowInsetsListener(binding.marqueeRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            binding.marqueeTopBar.updatePadding(top = bars.top + dp(8))
            binding.marqueeContent.updatePadding(bottom = bars.bottom + dp(28))
            binding.controlPanel.updatePadding(left = bars.left, right = bars.right)
            insets
        }
    }

    private fun applySystemBarAppearance() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
    }

    private fun loadSavedSettings() {
        val initialText = preferences.getString(KEY_TEXT, null)
            ?: getString(R.string.marquee_default_text)
        val textSize = preferences.getInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE)
            .coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
        val speed = preferences.getInt(KEY_SPEED, DEFAULT_SPEED)
            .coerceIn(MIN_SPEED, MAX_SPEED)
        selectedColorKey = validColorKey(preferences.getString(KEY_COLOR, COLOR_WHITE))

        binding.marqueeInput.setText(initialText)
        binding.textSizeSlider.value = textSize.toFloat()
        binding.speedSlider.value = speed.toFloat()
        binding.colorGroup.check(colorButtonId(selectedColorKey))
        updateSliderLabels()
        applySettingsTo(binding.marqueePreview)
        updatePlayButton()
    }

    private fun setupListeners() {
        binding.marqueeBack.setOnClickListener { finish() }
        binding.marqueePreviewCard.setOnClickListener { enterFullscreen() }
        binding.fullscreenMarquee.setOnClickListener { exitFullscreen() }
        binding.marqueeLandscape.setOnClickListener {
            if (isLandscapeLocked) {
                isLandscapeLocked = false
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                exitFullscreen()
            } else {
                if (!hasText()) {
                    showEmptyTextPrompt()
                    return@setOnClickListener
                }
                isLandscapeLocked = true
                requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                enterFullscreen()
            }
        }

        binding.marqueeInput.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            preferences.edit { putString(KEY_TEXT, text) }
            binding.marqueeInputLayout.error = null
            binding.marqueePreview.setText(text)
            updatePlayButton()
        }

        binding.textSizeSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val size = value.toInt()
            preferences.edit { putInt(KEY_TEXT_SIZE, size) }
            binding.textSizeValue.text = getString(R.string.marquee_text_size_value, size)
            binding.marqueePreview.setTextSizeSp(value)
        }

        binding.speedSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val speed = value.toInt()
            preferences.edit { putInt(KEY_SPEED, speed) }
            binding.speedValue.text = getString(R.string.marquee_speed_value, speed)
            binding.marqueePreview.setSpeedPercent(speed)
        }

        binding.colorGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            selectedColorKey = when (checkedId) {
                R.id.colorYellow -> COLOR_YELLOW
                R.id.colorTheme -> COLOR_THEME
                else -> COLOR_WHITE
            }
            preferences.edit { putString(KEY_COLOR, selectedColorKey) }
            applySelectedColor()
        }

        binding.playPauseButton.setOnClickListener {
            if (!hasText()) {
                showEmptyTextPrompt()
                return@setOnClickListener
            }
            isPlaying = !isPlaying
            binding.marqueePreview.setPlaying(isPlaying)
            updatePlayButton()
        }
    }

    private fun applySettingsTo(view: MarqueeView) {
        view.setText(binding.marqueeInput.text)
        view.setTextSizeSp(binding.textSizeSlider.value)
        view.setSpeedPercent(binding.speedSlider.value.toInt())
        view.setTextColor(selectedColor())
    }

    private fun applySelectedColor() {
        val color = selectedColor()
        binding.marqueePreview.setTextColor(color)
        binding.fullscreenMarquee.setTextColor(color)
    }

    private fun selectedColor(): Int = when (selectedColorKey) {
        COLOR_YELLOW -> COLOR_YELLOW_VALUE
        COLOR_THEME -> MaterialColors.getColor(
            binding.root,
            androidx.appcompat.R.attr.colorPrimary,
        )
        else -> Color.WHITE
    }

    private fun updateSliderLabels() {
        binding.textSizeValue.text = getString(
            R.string.marquee_text_size_value,
            binding.textSizeSlider.value.toInt(),
        )
        binding.speedValue.text = getString(
            R.string.marquee_speed_value,
            binding.speedSlider.value.toInt(),
        )
    }

    private fun updatePlayButton() {
        binding.playPauseButton.setText(
            if (isPlaying && hasText()) R.string.marquee_pause else R.string.marquee_play,
        )
    }

    private fun hasText(): Boolean = !binding.marqueeInput.text.isNullOrBlank()

    private fun showEmptyTextPrompt() {
        binding.marqueeInputLayout.error = getString(R.string.marquee_empty_prompt)
        Toast.makeText(this, R.string.marquee_empty_prompt, Toast.LENGTH_SHORT).show()
    }

    private fun enterFullscreen() {
        if (isFullscreen) return
        if (!hasText()) {
            showEmptyTextPrompt()
            return
        }

        getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(binding.marqueeInput.windowToken, 0)
        binding.marqueeInput.clearFocus()
        applySettingsTo(binding.fullscreenMarquee)
        isFullscreen = true
        fullscreenBackCallback.isEnabled = true
        binding.marqueePreview.setPlaying(false)
        binding.controlPanel.visibility = View.GONE
        binding.marqueeRoot.setBackgroundColor(Color.BLACK)
        binding.fullscreenMarquee.visibility = View.VISIBLE
        binding.fullscreenMarquee.setPlaying(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun exitFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        if (isLandscapeLocked) {
            isLandscapeLocked = false
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        fullscreenBackCallback.isEnabled = false
        binding.fullscreenMarquee.setPlaying(false)
        binding.fullscreenMarquee.visibility = View.GONE
        binding.controlPanel.visibility = View.VISIBLE
        binding.marqueeRoot.setBackgroundColor(surfaceColor)
        binding.marqueePreview.setPlaying(isPlaying)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        applySystemBarAppearance()
        updatePlayButton()
    }

    private fun colorButtonId(key: String): Int = when (key) {
        COLOR_YELLOW -> R.id.colorYellow
        COLOR_THEME -> R.id.colorTheme
        else -> R.id.colorWhite
    }

    private fun validColorKey(key: String?): String = when (key) {
        COLOR_YELLOW, COLOR_THEME -> key
        else -> COLOR_WHITE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREFERENCES_NAME = "handheld_marquee"
        const val KEY_TEXT = "text"
        const val KEY_TEXT_SIZE = "text_size"
        const val KEY_SPEED = "speed"
        const val KEY_COLOR = "color"
        const val DEFAULT_TEXT_SIZE = 64
        const val MIN_TEXT_SIZE = 32
        const val MAX_TEXT_SIZE = 160
        const val DEFAULT_SPEED = 50
        const val MIN_SPEED = 10
        const val MAX_SPEED = 100
        const val COLOR_WHITE = "white"
        const val COLOR_YELLOW = "yellow"
        const val COLOR_THEME = "theme"
        val COLOR_YELLOW_VALUE = 0xFFFFD54F.toInt()
    }
}
