package com.example.persistence

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.persistence.databinding.ActivityTimeScreenBinding
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class TimeScreenActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTimeScreenBinding
    private lateinit var paletteCards: Map<ClockPalette, MaterialCardView>
    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }
    private val tickHandler = Handler(Looper.getMainLooper())
    private val dateFormat = SimpleDateFormat("yyyy年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

    private var currentEffect = ClockEffect.FLIP
    private var currentPalette = ClockPalette.MIDNIGHT
    private var currentFont = ClockFont.DEFAULT
    private var isFullscreen = false

    private val fullscreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            exitFullscreen()
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateClocks()
            scheduleNextTick()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityTimeScreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        paletteCards = mapOf(
            ClockPalette.MIDNIGHT to binding.paletteMidnight,
            ClockPalette.CREAM to binding.paletteCream,
            ClockPalette.FOREST to binding.paletteForest,
            ClockPalette.BURGUNDY to binding.paletteBurgundy,
            ClockPalette.NEON to binding.paletteNeon,
            ClockPalette.AMBER to binding.paletteAmber,
        )
        currentEffect = ClockEffect.entries.firstOrNull {
            it.key == preferences.getString(KEY_EFFECT, null)
        } ?: ClockEffect.FLIP
        currentPalette = ClockPalette.entries.firstOrNull {
            it.key == preferences.getString(KEY_PALETTE, null)
        } ?: ClockPalette.MIDNIGHT
        currentFont = ClockFont.entries.firstOrNull {
            it.key == preferences.getString(KEY_FONT, null)
        } ?: ClockFont.DEFAULT

        binding.fullscreenClock.setFullscreenMode(true)
        applySystemBars()
        setupOptions()
        applyEffect(currentEffect, animate = false)
        applyPalette(currentPalette)
        applyFont(currentFont)

        binding.timeScreenBack.setOnClickListener { finish() }
        binding.enterFullscreen.setOnClickListener { enterFullscreen() }
        binding.fullscreenContainer.setOnClickListener { exitFullscreen() }
        binding.fullscreenClock.setOnClickListener { exitFullscreen() }
        onBackPressedDispatcher.addCallback(this, fullscreenBackCallback)

        updateClocks()
        if (savedInstanceState?.getBoolean(STATE_FULLSCREEN) == true) {
            enterFullscreen()
        }
    }

    override fun onResume() {
        super.onResume()
        tickHandler.removeCallbacks(tickRunnable)
        updateClocks()
        scheduleNextTick()
        if (isFullscreen) hideSystemBars()
    }

    override fun onPause() {
        tickHandler.removeCallbacks(tickRunnable)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_FULLSCREEN, isFullscreen)
        super.onSaveInstanceState(outState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isFullscreen) hideSystemBars()
    }

    override fun onDestroy() {
        tickHandler.removeCallbacksAndMessages(null)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.previewClock.release()
        binding.fullscreenClock.release()
        super.onDestroy()
    }

    private fun setupOptions() {
        binding.effectGroup.check(buttonForEffect(currentEffect))
        binding.effectGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val effect = effectForButton(checkedId) ?: return@addOnButtonCheckedListener
            currentEffect = effect
            preferences.edit { putString(KEY_EFFECT, effect.key) }
            applyEffect(effect, animate = true)
        }

        paletteCards.forEach { (palette, card) ->
            card.setOnClickListener {
                currentPalette = palette
                preferences.edit { putString(KEY_PALETTE, palette.key) }
                applyPalette(palette)
            }
        }

        binding.fontGroup.check(buttonForFont(currentFont))
        binding.fontGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val font = fontForButton(checkedId) ?: return@addOnButtonCheckedListener
            currentFont = font
            preferences.edit { putString(KEY_FONT, font.key) }
            applyFont(font)
        }
    }

    private fun applyEffect(effect: ClockEffect, animate: Boolean) {
        binding.previewClock.setEffect(effect)
        binding.fullscreenClock.setEffect(effect)
        if (animate) binding.previewClock.replayTransition()
    }

    private fun applyPalette(palette: ClockPalette) {
        binding.previewClock.setPalette(palette)
        binding.fullscreenClock.setPalette(palette)
        binding.previewCard.setCardBackgroundColor(palette.backgroundColor)
        binding.fullscreenContainer.setBackgroundColor(palette.backgroundColor)

        val outlineColor = MaterialColors.getColor(
            binding.timeScreenRoot,
            com.google.android.material.R.attr.colorOutlineVariant,
        )
        paletteCards.forEach { (option, card) ->
            val selected = option == palette
            card.isSelected = selected
            card.strokeColor = if (selected) palette.accentColor else outlineColor
            card.strokeWidth = dp(if (selected) 2f else 1f)
        }
    }

    private fun applyFont(font: ClockFont) {
        binding.previewClock.setFont(font)
        binding.fullscreenClock.setFont(font)
    }

    private fun applySystemBars() {
        applySystemBarAppearance()
        ViewCompat.setOnApplyWindowInsetsListener(binding.timeScreenRoot) { _, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            binding.controlPanel.updatePadding(left = safeArea.left, right = safeArea.right)
            binding.timeTopBar.updatePadding(top = safeArea.top + dp(8f))
            binding.optionsScroll.updatePadding(bottom = safeArea.bottom)

            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            binding.fullscreenContainer.updatePadding(
                left = cutout.left,
                top = cutout.top,
                right = cutout.right,
                bottom = cutout.bottom,
            )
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

    private fun enterFullscreen() {
        if (isFullscreen) return
        isFullscreen = true
        binding.controlPanel.visibility = View.GONE
        binding.fullscreenContainer.visibility = View.VISIBLE
        binding.fullscreenContainer.setBackgroundColor(currentPalette.backgroundColor)
        fullscreenBackCallback.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        updateClocks()
        ViewCompat.requestApplyInsets(binding.timeScreenRoot)
    }

    private fun exitFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        fullscreenBackCallback.isEnabled = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).show(
            WindowInsetsCompat.Type.systemBars(),
        )
        binding.fullscreenContainer.visibility = View.GONE
        binding.controlPanel.visibility = View.VISIBLE
        applySystemBarAppearance()
        updateClocks()
        ViewCompat.requestApplyInsets(binding.timeScreenRoot)
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun updateClocks() {
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val second = now.get(Calendar.SECOND)
        val date = dateFormat.format(now.time)
        binding.previewClock.setTime(hour, minute, second, date)
        binding.fullscreenClock.setTime(hour, minute, second, date)
    }

    private fun scheduleNextTick() {
        if (isFinishing || isDestroyed) return
        val delay = 1000L - System.currentTimeMillis() % 1000L + 24L
        tickHandler.postDelayed(tickRunnable, delay)
    }

    private fun effectForButton(id: Int): ClockEffect? = when (id) {
        R.id.effectFlipButton -> ClockEffect.FLIP
        R.id.effectWheelButton -> ClockEffect.WHEEL
        R.id.effectSlideUpButton -> ClockEffect.SLIDE_UP
        R.id.effectTurnOverButton -> ClockEffect.TURN_OVER
        else -> null
    }

    private fun buttonForEffect(effect: ClockEffect): Int = when (effect) {
        ClockEffect.FLIP -> R.id.effectFlipButton
        ClockEffect.WHEEL -> R.id.effectWheelButton
        ClockEffect.SLIDE_UP -> R.id.effectSlideUpButton
        ClockEffect.TURN_OVER -> R.id.effectTurnOverButton
    }

    private fun fontForButton(id: Int): ClockFont? = when (id) {
        R.id.fontDefaultButton -> ClockFont.DEFAULT
        R.id.fontMonospaceButton -> ClockFont.MONOSPACE
        R.id.fontSerifButton -> ClockFont.SERIF
        else -> null
    }

    private fun buttonForFont(font: ClockFont): Int = when (font) {
        ClockFont.DEFAULT -> R.id.fontDefaultButton
        ClockFont.MONOSPACE -> R.id.fontMonospaceButton
        ClockFont.SERIF -> R.id.fontSerifButton
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFERENCES_NAME = "time_screen_preferences"
        private const val KEY_EFFECT = "effect"
        private const val KEY_PALETTE = "palette"
        private const val KEY_FONT = "font"
        private const val STATE_FULLSCREEN = "fullscreen"
    }
}
