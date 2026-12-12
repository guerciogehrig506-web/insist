package com.example.persistence

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.core.view.doOnNextLayout
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.example.persistence.databinding.ActivityMainBinding
import com.google.android.material.color.MaterialColors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val splashHandler = Handler(Looper.getMainLooper())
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
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBars()
        setupNavigation(savedInstanceState)
        ReminderScheduler.ensureNotificationChannel(this)
        if (savedInstanceState == null) {
            startSplash()
        } else {
            binding.splashOverlay.visibility = View.GONE
            requestNotificationPermission()
        }
    }

    /**
     * 开屏动画：动画层盖在主界面上方，ViewPager2 已在 [setupNavigation] 中一次性创建
     * 全部页面，因此动画播放期间各界面（含数据读取与首屏布局）会并行完成初始化。
     */
    private fun startSplash() {
        setSystemBarIconAppearance(light = false)
        // 等首帧（含全部页面初始化）绘制完成后再开始计时，保证动画至少完整播放一轮
        binding.splashOverlay.post {
            if (isFinishing || isDestroyed) return@post
            splashHandler.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                binding.splashOverlay.animate()
                    .alpha(0f)
                    .setDuration(SPLASH_FADE_DURATION_MS)
                    .withEndAction {
                        if (isFinishing || isDestroyed) return@withEndAction
                        binding.splashOverlay.visibility = View.GONE
                        setSystemBarIconAppearance(light = !isNightMode())
                        requestNotificationPermission()
                        handleShortcutIntent(intent)
                    }
                    .start()
            }, SPLASH_DURATION_MS)
        }
    }

    override fun onDestroy() {
        splashHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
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
        selectTab(R.id.nav_ai)
        supportFragmentManager.setFragmentResult(
            AiFragment.REQUEST_OPEN_AI,
            AiFragment.openRequest(
                scene,
                sourceText,
                contextText,
                memoTargetEnabled,
                memoId,
                selectionStart,
                selectionEnd,
                memoFullText,
            ),
        )
    }

    private fun handleShortcutIntent(intent: Intent?) {
        val itemId = when (intent?.action) {
            ACTION_NEW_TASK -> R.id.nav_today
            ACTION_NEW_MEMO -> R.id.nav_records
            else -> return
        }
        intent.action = null
        selectTab(itemId, smoothScroll = false)
        val position = navItems.indexOfFirst { it.first == itemId }
        val fragmentTag = "f$position"
        fun openShortcut(fragment: Fragment?) {
            when (itemId) {
                R.id.nav_today -> (fragment as? TodayFragment)?.openQuickAddFromShortcut()
                R.id.nav_records -> (fragment as? RecordFragment)?.openMemoFromShortcut()
            }
        }
        val existing = supportFragmentManager.findFragmentByTag(fragmentTag)
        if (existing != null) {
            openShortcut(existing)
        } else {
            binding.fragmentContainer.doOnNextLayout {
                openShortcut(supportFragmentManager.findFragmentByTag(fragmentTag))
            }
        }
    }

    private fun applySystemBars() {
        setSystemBarIconAppearance(light = !isNightMode())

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

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 浅色背景用深色图标，深色背景（如开屏）用浅色图标。 */
    private fun setSystemBarIconAppearance(light: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }

    private lateinit var navItems: List<Pair<Int, String>>
    private var lastSelectedNav: Int = -1

    private fun setupNavigation(savedInstanceState: Bundle?) {
        navItems = listOf(
            R.id.nav_today to TAG_TODAY,
            R.id.nav_records to TAG_RECORDS,
            R.id.nav_ai to TAG_AI,
            R.id.nav_aggregate to TAG_AGGREGATE,
            R.id.nav_device to TAG_DEVICE,
            R.id.nav_profile to TAG_PROFILE,
        )
        binding.fragmentContainer.apply {
            adapter = object : FragmentStateAdapter(this@MainActivity) {
                override fun getItemCount(): Int = navItems.size

                override fun createFragment(position: Int): Fragment = when (navItems[position].second) {
                    TAG_TODAY -> TodayFragment()
                    TAG_RECORDS -> RecordFragment()
                    TAG_AI -> AiFragment()
                    TAG_AGGREGATE -> AggregationFragment()
                    TAG_DEVICE -> DeviceFragment()
                    TAG_PROFILE -> ProfileFragment()
                    else -> throw IllegalArgumentException("Unknown tab position: $position")
                }
            }
            offscreenPageLimit = if (savedInstanceState == null) navItems.size - 1 else 1
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    renderSelection(navItems[position].first)
                }
            })
        }
        navItems.forEach { (viewId, _) ->
            binding.root.findViewById<TextView>(viewId).setOnClickListener {
                selectTab(viewId)
            }
        }

        val selectedId = savedInstanceState?.getInt(STATE_SELECTED_NAV, R.id.nav_today)
            ?: R.id.nav_today
        selectTab(selectedId, smoothScroll = false)
        renderSelection(selectedId)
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(
            STATE_SELECTED_NAV,
            navItems.getOrNull(binding.fragmentContainer.currentItem)?.first ?: R.id.nav_today,
        )
        super.onSaveInstanceState(outState)
    }

    fun selectTab(itemId: Int) {
        selectTab(itemId, smoothScroll = true)
    }

    private fun selectTab(itemId: Int, smoothScroll: Boolean) {
        val position = navItems.indexOfFirst { it.first == itemId }
        if (position < 0) return
        if (binding.fragmentContainer.currentItem == position) {
            renderSelection(itemId)
        } else {
            binding.fragmentContainer.setCurrentItem(position, smoothScroll)
        }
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

    private companion object {
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val STATE_SELECTED_NAV = "selected_nav"
        const val TAG_TODAY = "today"
        const val TAG_RECORDS = "records"
        const val TAG_AI = "ai"
        const val TAG_AGGREGATE = "aggregate"
        const val TAG_DEVICE = "device"
        const val TAG_PROFILE = "profile"
        const val ACTION_NEW_TASK = "com.example.persistence.action.NEW_TASK"
        const val ACTION_NEW_MEMO = "com.example.persistence.action.NEW_MEMO"
        const val SPLASH_DURATION_MS = 2000L
        const val SPLASH_FADE_DURATION_MS = 380L
    }
}
