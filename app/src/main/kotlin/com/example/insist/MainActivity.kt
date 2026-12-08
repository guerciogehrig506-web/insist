package com.example.insist

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import com.example.insist.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) ReminderScheduler.rescheduleAll(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBars()
        setupNavigation(savedInstanceState)
        ReminderScheduler.ensureNotificationChannel(this)
        requestNotificationPermission()
    }

    private fun applySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.fragmentContainer.updatePadding(top = bars.top)
            binding.bottomNav.updatePadding(bottom = bars.bottom)
            insets
        }
    }

    private fun setupNavigation(savedInstanceState: Bundle?) {
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_today -> showScreen(TodayFragment(), TAG_TODAY)
                R.id.nav_records -> showScreen(RecordFragment(), TAG_RECORDS)
                R.id.nav_device -> showScreen(DeviceFragment(), TAG_DEVICE)
                R.id.nav_profile -> showScreen(ProfileFragment(), TAG_PROFILE)
                else -> return@setOnItemSelectedListener false
            }
            true
        }
        binding.bottomNav.setOnItemReselectedListener { }

        if (savedInstanceState == null) {
            showScreen(TodayFragment(), TAG_TODAY)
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
        binding.bottomNav.selectedItemId = itemId
    }

    private fun showScreen(fragment: Fragment, tag: String) {
        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
        if (current?.tag == tag) return

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.fragmentContainer, fragment, tag)
            .commit()
    }

    private companion object {
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val TAG_TODAY = "today"
        const val TAG_RECORDS = "records"
        const val TAG_DEVICE = "device"
        const val TAG_PROFILE = "profile"

        @Volatile
        private var permissionFocusRequested = false
    }

    fun requestPermissionFocus() {
        permissionFocusRequested = true
    }

    fun consumePermissionFocusRequest(): Boolean {
        val requested = permissionFocusRequested
        permissionFocusRequested = false
        return requested
    }
}
