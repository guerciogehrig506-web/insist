package com.example.persistence

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.ActivityMainBinding
import com.google.android.material.color.MaterialColors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) ReminderScheduler.rescheduleAll(this)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        AppSettings.applyAmoled(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBars()
        setupNavigation(savedInstanceState)
        ReminderScheduler.ensureNotificationChannel(this)
        requestNotificationPermission()
        if (savedInstanceState == null) handleShortcutIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    fun openAi(
        scene: AiScene,
        sourceText: String = "",
        contextText: String = "",
        memoTargetEnabled: Boolean = false,
        memoId: String? = null,
        selectionStart: Int = -1,
        selectionEnd: Int = -1,
        memoFullText: String = "",
    ) {
        renderSelection(R.id.nav_ai)
        showScreen(
            AiFragment.newInstance(
                scene,
                sourceText,
                contextText,
                memoTargetEnabled,
                memoId,
                selectionStart,
                selectionEnd,
                memoFullText,
            ),
            TAG_AI,
        )
    }

    private fun handleShortcutIntent(intent: Intent?) {
        val itemId = when (intent?.action) {
            ACTION_NEW_TASK -> R.id.nav_today
            ACTION_NEW_MEMO -> R.id.nav_records
            else -> return
        }
        intent.action = null
        selectTab(itemId)
        supportFragmentManager.executePendingTransactions()
        when (itemId) {
            R.id.nav_today -> (supportFragmentManager.findFragmentByTag(TAG_TODAY) as? TodayFragment)
                ?.openQuickAddFromShortcut()
            R.id.nav_records -> (supportFragmentManager.findFragmentByTag(TAG_RECORDS) as? RecordFragment)
                ?.openMemoFromShortcut()
        }
    }

    private fun applySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val keyboardVisible = imeBottom > 0

            binding.fragmentContainer.updatePadding(
                top = bars.top,
                bottom = if (keyboardVisible) imeBottom else 0,
            )
            // 键盘弹出时隐藏底部胶囊栏，避免遮挡输入框
            val navVisibility = if (keyboardVisible) View.GONE else View.VISIBLE
            if (binding.navCard.visibility != navVisibility) {
                binding.navCard.visibility = navVisibility
            }

            val baseMargin = (10 * resources.displayMetrics.density).toInt()
            binding.navCard.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                bottomMargin = baseMargin + bars.bottom
            }
            insets
        }
    }

    private lateinit var navItems: List<Pair<Int, String>>
    private var lastSelectedNav: Int = -1

    private fun setupNavigation(savedInstanceState: Bundle?) {
        navItems = listOf(
            R.id.nav_today to TAG_TODAY,
            R.id.nav_records to TAG_RECORDS,
            R.id.nav_ai to TAG_AI,
            R.id.nav_device to TAG_DEVICE,
            R.id.nav_profile to TAG_PROFILE,
        )
        navItems.forEach { (viewId, _) ->
            binding.root.findViewById<TextView>(viewId).setOnClickListener {
                selectTab(viewId)
            }
        }

        if (savedInstanceState == null) {
            selectTab(R.id.nav_today)
        } else {
            val currentTag = supportFragmentManager
                .findFragmentById(R.id.fragmentContainer)?.tag
            val currentId = navItems.firstOrNull { it.second == currentTag }?.first
                ?: R.id.nav_today
            renderSelection(currentId)
        }
    }

    private fun requestNotificationPermission() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            ReminderScheduler.rescheduleAll(this)
            return
        }

        val preferences = getSharedPreferences(RUNTIME_PERMISSIONS, MODE_PRIVATE)
        if (preferences.getBoolean(Manifest.permission.POST_NOTIFICATIONS, false)) return
        preferences.edit {
            putBoolean(Manifest.permission.POST_NOTIFICATIONS, true)
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun selectTab(itemId: Int) {
        val entry = navItems.firstOrNull { it.first == itemId } ?: return
        renderSelection(itemId)
        val fragment = when (entry.second) {
            TAG_TODAY -> TodayFragment()
            TAG_RECORDS -> RecordFragment()
            TAG_AI -> AiFragment()
            TAG_DEVICE -> DeviceFragment()
            TAG_PROFILE -> ProfileFragment()
            else -> return
        }
        showScreen(fragment, entry.second)
    }

    private fun renderSelection(selectedId: Int) {
        val primary = MaterialColors.getColor(
            binding.navBar,
            androidx.appcompat.R.attr.colorPrimary,
        )
        val normal = MaterialColors.getColor(
            binding.navBar,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        val selectionChanged = selectedId != lastSelectedNav
        navItems.forEach { (viewId, _) ->
            val view = binding.root.findViewById<TextView>(viewId)
            val color = if (viewId == selectedId) primary else normal
            view.setTextColor(color)
            view.compoundDrawableTintList = ColorStateList.valueOf(color)
            view.isSelected = viewId == selectedId
            // 选中项做一次轻微的缩放弹跳，作为切换反馈
            if (viewId == selectedId && selectionChanged) {
                view.animate().cancel()
                view.scaleX = 0.82f
                view.scaleY = 0.82f
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator())
                    .start()
            }
        }
        lastSelectedNav = selectedId
    }

    private fun showScreen(fragment: Fragment, tag: String) {
        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
        if (current?.tag == tag) return

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(R.anim.fragment_fade_in, R.anim.fragment_fade_out)
            .replace(R.id.fragmentContainer, fragment, tag)
            .commit()
    }

    private companion object {
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val TAG_TODAY = "today"
        const val TAG_RECORDS = "records"
        const val TAG_AI = "ai"
        const val TAG_DEVICE = "device"
        const val TAG_PROFILE = "profile"
        const val ACTION_NEW_TASK = "com.example.persistence.action.NEW_TASK"
        const val ACTION_NEW_MEMO = "com.example.persistence.action.NEW_MEMO"
    }
}
