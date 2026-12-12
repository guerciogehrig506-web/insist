package com.example.persistence

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Patterns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.example.persistence.databinding.ActivitySettingsBinding
import com.example.persistence.databinding.ViewPermissionRowBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val profilePreferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }
    private val permissionPreferences by lazy {
        getSharedPreferences(RUNTIME_PERMISSIONS, MODE_PRIVATE)
    }
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private var permissionPanelExpanded = false
    private var themeExpanded = false
    private var dataExpanded = false
    private var permissionExpanded = false
    private var profileExpanded = false
    private var dataOperationRunning = false
    private val backupManager by lazy { DataBackupManager(applicationContext) }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri?.let(::exportBackup)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(::readBackup)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        buildPermissionRows()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBars()

        setupGroups()
        setupThemes()
        setupDarkMode()
        setupFontSize()
        setupNotificationToggles()
        setupShortcuts()
        setupDataManagement()
        setupInputs()
        setupHealth()
        loadProfile()
        updateNotificationStatus()

        binding.settingsBack.setOnClickListener { finish() }

        when (intent.getStringExtra(EXTRA_EXPAND)) {
            EXPAND_THEME -> expandGroup(GROUP_THEME)
            EXPAND_PERMISSION -> expandGroup(GROUP_PERMISSION)
            EXPAND_PROFILE -> expandGroup(GROUP_PROFILE)
        }
    }

    override fun onResume() {
        super.onResume()
        updateNotificationStatus()
        if (permissionPanelExpanded) buildPermissionRows()
    }

    private fun applySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val light = AppSettings.hasLightSurface(this)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
        ViewCompat.setOnApplyWindowInsetsListener(binding.settingsRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.settingsTopBar.updatePadding(top = bars.top + 8)
            insets
        }
    }

    private fun setupGroups() {
        binding.groupTheme.setOnClickListener { toggleGroup(GROUP_THEME) }
        binding.groupPermission.setOnClickListener { toggleGroup(GROUP_PERMISSION) }
        binding.groupData.setOnClickListener { toggleGroup(GROUP_DATA) }
        binding.groupProfile.setOnClickListener { toggleGroup(GROUP_PROFILE) }
        renderGroups()
    }

    private fun toggleGroup(group: Int) {
        val expanded = when (group) {
            GROUP_THEME -> !themeExpanded
            GROUP_PERMISSION -> !permissionExpanded
            GROUP_DATA -> !dataExpanded
            GROUP_PROFILE -> !profileExpanded
            else -> false
        }
        themeExpanded = group == GROUP_THEME && expanded
        permissionExpanded = group == GROUP_PERMISSION && expanded
        dataExpanded = group == GROUP_DATA && expanded
        profileExpanded = group == GROUP_PROFILE && expanded
        renderGroups()
    }

    private fun expandGroup(group: Int) {
        when (group) {
            GROUP_THEME -> themeExpanded = true
            GROUP_PERMISSION -> permissionExpanded = true
            GROUP_DATA -> dataExpanded = true
            GROUP_PROFILE -> profileExpanded = true
        }
        renderGroups()
    }

    private fun renderGroups() {
        binding.contentTheme.visibility = if (themeExpanded) View.VISIBLE else View.GONE
        binding.themeChevron.animate().rotation(if (themeExpanded) 90f else 0f)
            .setDuration(160L).start()
        binding.contentPermission.visibility =
            if (permissionExpanded) View.VISIBLE else View.GONE
        binding.permissionChevron.animate().rotation(if (permissionExpanded) 90f else 0f)
            .setDuration(160L).start()
        binding.contentData.visibility = if (dataExpanded) View.VISIBLE else View.GONE
        binding.dataChevron.animate().rotation(if (dataExpanded) 90f else 0f)
            .setDuration(160L).start()
        binding.groupData.stateDescription = if (dataExpanded) "已展开" else "已折叠"
        binding.contentProfile.visibility = if (profileExpanded) View.VISIBLE else View.GONE
        binding.profileChevron.animate().rotation(if (profileExpanded) 90f else 0f)
            .setDuration(160L).start()
        if (permissionExpanded) updateNotificationStatus()
    }

    private fun setupDarkMode() {
        // 深色主题固定深色外观，禁用明暗切换避免出现无效操作
        if (AppSettings.currentTheme(this).darkOnly) {
            binding.darkDark.isChecked = true
            listOf(binding.darkLight, binding.darkDark, binding.darkFollow).forEach {
                it.isEnabled = false
                it.alpha = 0.5f
            }
            return
        }
        when (AppSettings.darkMode(this)) {
            AppCompatDelegate.MODE_NIGHT_NO -> binding.darkLight.isChecked = true
            AppCompatDelegate.MODE_NIGHT_YES -> binding.darkDark.isChecked = true
            else -> binding.darkFollow.isChecked = true
        }
        binding.darkModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.darkLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.darkDark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != AppSettings.darkMode(this)) {
                AppSettings.setDarkMode(this, mode)
            }
        }
    }

    private fun setupFontSize() {
        val scale = AppSettings.fontScale(this)
        val checkedId = when (scale) {
            0.85f -> R.id.fontSmall
            1.15f -> R.id.fontLarge
            1.3f -> R.id.fontXlarge
            else -> R.id.fontStandard
        }
        binding.fontSizeGroup.check(checkedId)
        binding.fontSizeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val newScale = when (checkedId) {
                R.id.fontSmall -> 0.85f
                R.id.fontLarge -> 1.15f
                R.id.fontXlarge -> 1.3f
                else -> 1.0f
            }
            if (newScale != AppSettings.fontScale(this)) {
                AppSettings.setFontScale(this, newScale)
                AppAlert.show(binding.root, R.string.font_size_changed)
                recreate()
            }
        }
    }

    private fun setupNotificationToggles() {
        binding.notifyTasksSwitch.isChecked = AppSettings.notifyTasks(this)
        binding.notifyHabitsSwitch.isChecked = AppSettings.notifyHabits(this)
        binding.notifyStorageSwitch.isChecked = AppSettings.notifyStorage(this)
        binding.notifyTasksSwitch.setOnCheckedChangeListener { _, v ->
            AppSettings.setNotifyTasks(this, v)
        }
        binding.notifyHabitsSwitch.setOnCheckedChangeListener { _, v ->
            AppSettings.setNotifyHabits(this, v)
        }
        binding.notifyStorageSwitch.setOnCheckedChangeListener { _, v ->
            AppSettings.setNotifyStorage(this, v)
        }
    }

    private fun setupThemes() {
        val current = AppSettings.currentTheme(this)
        binding.themePreview.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, current.swatchRes))
        renderThemeSelection(current)
        binding.themeMint.setOnClickListener { selectTheme(AppTheme.MINT) }
        binding.themeSunset.setOnClickListener { selectTheme(AppTheme.SUNSET) }
        binding.themeMacaron.setOnClickListener { selectTheme(AppTheme.MACARON) }
        binding.themeOcean.setOnClickListener { selectTheme(AppTheme.OCEAN) }
        binding.themeNeonBlue.setOnClickListener { selectTheme(AppTheme.NEON_BLUE) }
    }

    private fun selectTheme(theme: AppTheme) {
        if (theme == AppSettings.currentTheme(this)) return
        AppSettings.setTheme(this, theme)
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_THEME_CHANGED, true),
        )
        finish()
    }

    private fun renderThemeSelection(theme: AppTheme) {
        val selectedColor = MaterialColors.getColor(
            binding.root,
            androidx.appcompat.R.attr.colorPrimary,
        )
        val normalColor = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOutlineVariant,
        )
        val density = resources.displayMetrics.density
        val options = listOf(
            binding.themeMint to AppTheme.MINT,
            binding.themeSunset to AppTheme.SUNSET,
            binding.themeMacaron to AppTheme.MACARON,
            binding.themeOcean to AppTheme.OCEAN,
            binding.themeNeonBlue to AppTheme.NEON_BLUE,
        )
        options.forEach { (card, value) ->
            val selected = value == theme
            card.setStrokeColor(if (selected) selectedColor else normalColor)
            card.strokeWidth = ((if (selected) 2 else 1) * density).toInt()
        }
    }

    private fun setupShortcuts() {
        binding.deviceEntry.setOnClickListener {
            setResult(
                Activity.RESULT_OK,
                Intent().putExtra(EXTRA_NAV, R.id.nav_device),
            )
            finish()
        }
        binding.permissionEntry.setOnClickListener {
            permissionPanelExpanded = !permissionPanelExpanded
            binding.permissionPanel.visibility =
                if (permissionPanelExpanded) View.VISIBLE else View.GONE
            binding.permissionExpandChevron.animate()
                .rotation(if (permissionPanelExpanded) 90f else 0f)
                .setDuration(160L)
                .start()
            if (permissionPanelExpanded) buildPermissionRows()
        }
        binding.notificationEntry.setOnClickListener { openNotificationSettings() }
        binding.exactAlarmEntry.setOnClickListener { openExactAlarmSettings() }
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        openSystemSettings(intent)
    }

    private fun openExactAlarmSettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.parse("package:$packageName"),
        )
        openSystemSettings(intent)
    }

    private fun openSystemSettings(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure {
            AppAlert.show(binding.root, R.string.system_settings_unavailable)
        }
    }

    private fun updateNotificationStatus() {
        val enabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        binding.notificationStatus.setText(
            if (enabled) R.string.notification_on else R.string.notification_off,
        )
        val exactAlarmsEnabled = getSystemService(AlarmManager::class.java)
            .canScheduleExactAlarms()
        binding.exactAlarmStatus.setText(
            if (exactAlarmsEnabled) R.string.exact_alarm_available
            else R.string.exact_alarm_unavailable,
        )
    }

    private fun setupDataManagement() {
        binding.exportBackupButton.setOnClickListener {
            if (dataOperationRunning) return@setOnClickListener
            val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            exportBackupLauncher.launch("persistence-backup-$timestamp.json")
        }
        binding.importBackupButton.setOnClickListener {
            if (dataOperationRunning) return@setOnClickListener
            importBackupLauncher.launch(arrayOf("*/*"))
        }
    }

    private fun exportBackup(uri: Uri) {
        runBackupTask(
            statusRes = R.string.data_exporting,
            failureRes = R.string.data_export_failed,
            operation = { backupManager.exportTo(uri) },
        ) {
            binding.dataBackupStatus.setText(R.string.data_export_success)
            AppAlert.show(binding.root, R.string.data_export_success)
        }
    }

    private fun readBackup(uri: Uri) {
        runBackupTask(
            statusRes = R.string.data_reading_backup,
            failureRes = R.string.data_import_read_failed,
            operation = { backupManager.parse(uri) },
        ) { preview ->
            showImportPreview(preview)
        }
    }

    private fun showImportPreview(preview: DataBackupManager.BackupPreview) {
        val exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            .format(Date(preview.exportedAt))
        val message = getString(
            R.string.backup_preview_message,
            preview.appVersion,
            exportedAt,
            preview.taskCount,
            preview.habitRecordCount,
            preview.memoCount,
            preview.summaryCount,
            preview.aiConversationCount,
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.backup_preview_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.import_replace) { _, _ ->
                showReplaceConfirmation(preview)
            }
            .setPositiveButton(R.string.import_merge) { _, _ ->
                importBackup(preview, replace = false)
            }
            .show()
    }

    private fun showReplaceConfirmation(preview: DataBackupManager.BackupPreview) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.replace_backup_title)
            .setMessage(R.string.replace_backup_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.confirm_replace) { _, _ ->
                importBackup(preview, replace = true)
            }
            .show()
    }

    private fun importBackup(preview: DataBackupManager.BackupPreview, replace: Boolean) {
        runBackupTask(
            statusRes = R.string.data_importing,
            failureRes = R.string.data_import_failed,
            operation = { backupManager.importBackup(preview, replace) },
        ) { result ->
            val message = getString(
                R.string.data_import_success,
                getString(if (replace) R.string.import_mode_replace else R.string.import_mode_merge),
                result.taskCount,
                result.habitRecordCount,
                result.memoCount,
                result.summaryCount,
                result.aiConversationCount,
            )
            val status = if (replace) {
                getString(R.string.data_replace_success_status, result.safetyBackupName.orEmpty())
            } else {
                getString(R.string.data_merge_success_status)
            }
            binding.dataBackupStatus.text = buildString {
                append(status)
                if (!result.remindersSynced) {
                    append('\n')
                    append(getString(R.string.data_reminder_warning))
                }
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_THEME_CHANGED, true))
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            recreate()
        }
    }

    private fun <T> runBackupTask(
        statusRes: Int,
        failureRes: Int,
        operation: () -> T,
        onSuccess: (T) -> Unit,
    ) {
        if (dataOperationRunning) return
        dataOperationRunning = true
        binding.exportBackupButton.isEnabled = false
        binding.importBackupButton.isEnabled = false
        binding.dataBackupStatus.setText(statusRes)
        Thread {
            val result = runCatching { operation() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                dataOperationRunning = false
                binding.exportBackupButton.isEnabled = true
                binding.importBackupButton.isEnabled = true
                result.onSuccess(onSuccess).onFailure { error ->
                    val detail = error.message?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.data_operation_error)
                    val message = getString(failureRes, detail)
                    binding.dataBackupStatus.text = message
                    AppAlert.show(binding.root, message)
                }
            }
        }.start()
    }

    private fun setupInputs() {
        binding.genderInput.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_list_item_1,
                resources.getStringArray(R.array.gender_options),
            ),
        )
        binding.birthdayInput.setOnClickListener { showBirthdayPicker() }
        binding.nicknameInput.doAfterTextChanged { binding.nicknameLayout.error = null }
        binding.emailInput.doAfterTextChanged { binding.emailLayout.error = null }
    }

    private fun setupHealth() {
        binding.heightInput.doAfterTextChanged { updateBmi() }
        binding.weightInput.doAfterTextChanged { updateBmi() }
        binding.bmiHintButton.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.bmi_formula_title)
                .setMessage(R.string.bmi_formula)
                .setPositiveButton(R.string.confirm, null)
                .show()
        }
        updateBmi()
    }

    private fun updateBmi() {
        val heightCm = binding.heightInput.text.toString().trim().toFloatOrNull()
        val weightKg = binding.weightInput.text.toString().trim().toFloatOrNull()
        if (heightCm == null || weightKg == null || heightCm < 50f || heightCm > 260f ||
            weightKg < 10f || weightKg > 400f
        ) {
            binding.bmiValue.setText(R.string.bmi_placeholder)
            return
        }
        val heightM = heightCm / 100f
        val bmi = weightKg / (heightM * heightM)
        val category = when {
            bmi < 18.5f -> R.string.bmi_underweight
            bmi < 24f -> R.string.bmi_normal
            bmi < 28f -> R.string.bmi_overweight
            else -> R.string.bmi_obese
        }
        binding.bmiValue.text = getString(
            R.string.bmi_format,
            String.format(Locale.getDefault(), "%.1f", bmi),
            getString(category),
        )
    }

    private fun loadProfile() {
        val nickname = profilePreferences.getString(KEY_NICKNAME, "").orEmpty().trim()
        val gender = profilePreferences.getString(KEY_GENDER, "").orEmpty().trim()
        val birthday = profilePreferences.getString(KEY_BIRTHDAY, "").orEmpty().trim()
        val summary = listOf(nickname, gender, birthday)
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
        binding.profileGroupSubtitle.text = summary.ifEmpty {
            getString(R.string.settings_profile_subtitle)
        }
        with(binding) {
            nicknameInput.setText(profilePreferences.getString(KEY_NICKNAME, ""))
            genderInput.setText(profilePreferences.getString(KEY_GENDER, ""), false)
            birthdayInput.setText(profilePreferences.getString(KEY_BIRTHDAY, ""))
            qqInput.setText(profilePreferences.getString(KEY_QQ, ""))
            emailInput.setText(profilePreferences.getString(KEY_EMAIL, ""))
            bioInput.setText(profilePreferences.getString(KEY_BIO, ""))
            heightInput.setText(profilePreferences.getString(KEY_HEIGHT, ""))
            weightInput.setText(profilePreferences.getString(KEY_WEIGHT, ""))
        }
        updateBmi()
        binding.saveButton.setOnClickListener { saveProfile() }
    }

    private fun saveProfile() {
        if (!validateInputs()) return
        with(binding) {
            profilePreferences.edit {
                putString(KEY_NICKNAME, nicknameInput.text.toString().trim())
                putString(KEY_GENDER, genderInput.text.toString())
                putString(KEY_BIRTHDAY, birthdayInput.text.toString())
                putString(KEY_QQ, qqInput.text.toString().trim())
                putString(KEY_EMAIL, emailInput.text.toString().trim())
                putString(KEY_BIO, bioInput.text.toString().trim())
                putString(KEY_HEIGHT, heightInput.text.toString().trim())
                putString(KEY_WEIGHT, weightInput.text.toString().trim())
            }
        }
        updateBmi()
        binding.profileGroupSubtitle.text = listOf(
            binding.nicknameInput.text.toString().trim(),
            binding.genderInput.text.toString().trim(),
            binding.birthdayInput.text.toString().trim(),
        ).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty {
            getString(R.string.settings_profile_subtitle)
        }
        AppAlert.show(binding.root, R.string.profile_saved)
    }

    private fun validateInputs(): Boolean {
        val nickname = binding.nicknameInput.text.toString().trim()
        val email = binding.emailInput.text.toString().trim()
        binding.nicknameLayout.error = if (nickname.isEmpty()) {
            getString(R.string.nickname_required)
        } else {
            null
        }
        binding.emailLayout.error = if (
            email.isNotEmpty() && !Patterns.EMAIL_ADDRESS.matcher(email).matches()
        ) {
            getString(R.string.email_invalid)
        } else {
            null
        }
        return binding.nicknameLayout.error == null && binding.emailLayout.error == null
    }

    private fun showBirthdayPicker() {
        var selection = MaterialDatePicker.todayInUtcMilliseconds()
        val savedBirthday = binding.birthdayInput.text.toString()
        if (savedBirthday.isNotEmpty()) {
            runCatching { dateFormat.parse(savedBirthday) }
                .getOrNull()
                ?.let { savedDate ->
                    val local = Calendar.getInstance().apply { time = savedDate }
                    selection = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                        clear()
                        set(
                            local.get(Calendar.YEAR),
                            local.get(Calendar.MONTH),
                            local.get(Calendar.DAY_OF_MONTH),
                        )
                    }.timeInMillis
                }
        }
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.birthday)
            .setSelection(selection)
            .build()
        picker.addOnPositiveButtonClickListener { selectedDate ->
            val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = selectedDate
            }
            binding.birthdayInput.setText(
                String.format(
                    Locale.getDefault(),
                    "%04d-%02d-%02d",
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                ),
            )
        }
        picker.show(supportFragmentManager, "birthday_picker")
    }

    private fun buildPermissionRows() {
        val permissions = listOf(
            getString(R.string.perm_notification) to Manifest.permission.POST_NOTIFICATIONS,
            getString(R.string.perm_camera) to Manifest.permission.CAMERA,
            getString(R.string.perm_microphone) to Manifest.permission.RECORD_AUDIO,
            getString(R.string.perm_location) to Manifest.permission.ACCESS_FINE_LOCATION,
            getString(R.string.perm_contacts) to Manifest.permission.READ_CONTACTS,
            getString(R.string.perm_phone_state) to Manifest.permission.READ_PHONE_STATE,
            getString(R.string.perm_activity) to Manifest.permission.ACTIVITY_RECOGNITION,
            getString(R.string.perm_bluetooth) to Manifest.permission.BLUETOOTH_CONNECT,
            getString(R.string.perm_bluetooth_scan) to Manifest.permission.BLUETOOTH_SCAN,
            getString(R.string.perm_calendar) to Manifest.permission.READ_CALENDAR,
            getString(R.string.perm_sms) to Manifest.permission.READ_SMS,
            getString(R.string.perm_call_log) to Manifest.permission.READ_CALL_LOG,
            getString(R.string.perm_body_sensors) to Manifest.permission.BODY_SENSORS,
            getString(R.string.perm_nearby_wifi) to Manifest.permission.NEARBY_WIFI_DEVICES,
            getString(R.string.perm_storage) to Manifest.permission.READ_MEDIA_IMAGES,
            getString(R.string.perm_media_video) to Manifest.permission.READ_MEDIA_VIDEO,
            getString(R.string.perm_media_audio) to Manifest.permission.READ_MEDIA_AUDIO,
        )
        binding.permissionContainer.removeAllViews()
        permissions.forEach { (label, permission) ->
            val row = ViewPermissionRowBinding.inflate(
                layoutInflater,
                binding.permissionContainer,
                false,
            )
            val granted = ContextCompat.checkSelfPermission(
                this,
                permission,
            ) == PackageManager.PERMISSION_GRANTED
            row.permissionLabel.text = label
            row.permissionStatus.setText(
                if (granted) R.string.permission_granted else R.string.permission_denied,
            )
            row.permissionStatus.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    this,
                    if (granted) R.color.status_granted_bg else R.color.status_denied_bg,
                ),
            )
            row.permissionStatus.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (granted) R.color.status_granted_fg else R.color.status_denied_fg,
                ),
            )
            row.root.setOnClickListener {
                if (granted) {
                    AppAlert.show(binding.root, R.string.permission_already_granted)
                } else {
                    requestPermission(permission)
                }
            }
            binding.permissionContainer.addView(row.root)
        }
    }

    private fun requestPermission(permission: String) {
        val requestedBefore = permissionPreferences.getBoolean(permission, false)
        if (!requestedBefore || shouldShowRequestPermissionRationale(permission)) {
            permissionPreferences.edit { putBoolean(permission, true) }
            permissionLauncher.launch(permission)
        } else {
            showPermissionSettingsDialog()
        }
    }

    private fun showPermissionSettingsDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_settings_title)
            .setMessage(R.string.permission_settings_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.permission_settings_action) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                )
                startActivity(intent)
            }
            .show()
    }

    companion object {
        const val PREFERENCES_NAME = "user_profile"
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val KEY_NICKNAME = "nickname"
        const val KEY_GENDER = "gender"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_QQ = "qq"
        const val KEY_EMAIL = "email"
        const val KEY_BIO = "bio"
        const val KEY_HEIGHT = "height"
        const val KEY_WEIGHT = "weight"

        const val EXTRA_EXPAND = "extra_expand"
        const val EXPAND_THEME = "theme"
        const val EXPAND_PERMISSION = "permission"
        const val EXPAND_PROFILE = "profile"
        const val EXTRA_THEME_CHANGED = "theme_changed"
        const val EXTRA_NAV = "nav"

        const val GROUP_THEME = 0
        const val GROUP_PERMISSION = 1
        const val GROUP_PROFILE = 2
        const val GROUP_DATA = 3
    }
}
