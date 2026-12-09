package com.example.insist

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Patterns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.insist.databinding.FragmentProfileBinding
import com.example.insist.databinding.ViewPermissionRowBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ProfileFragment : Fragment() {
    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private val profilePreferences by lazy {
        requireContext().getSharedPreferences(PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
    }
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private var permissionExpanded = false
    private var detailsExpanded = false
    private var statsRange = Range.MONTH
    private val permissionPreferences by lazy {
        requireContext().getSharedPreferences(RUNTIME_PERMISSIONS, android.content.Context.MODE_PRIVATE)
    }
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (_binding != null) buildPermissionRows()
    }
    private val avatarPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            avatarCropLauncher.launch(
                Intent(requireContext(), AvatarCropActivity::class.java).setData(uri),
            )
        }
    }
    private val avatarCropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val bytes = result.data?.getByteArrayExtra(AvatarCropActivity.EXTRA_AVATAR)
            if (bytes != null && _binding != null) saveAvatar(bytes)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupInputs()
        setupThemes()
        setupShortcuts()
        setupPersonalDetails()
        setupHealth()
        setupOverview()
        loadProfile()
        renderAvatar()
        binding.saveButton.setOnClickListener {
            saveProfile()
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            updateNotificationStatus()
            if (permissionExpanded) buildPermissionRows()
            updateOverviewStats()
        }
    }

    private fun setupInputs() {
        binding.genderInput.setAdapter(
            ArrayAdapter(
                requireContext(),
                android.R.layout.simple_list_item_1,
                resources.getStringArray(R.array.gender_options),
            ),
        )
        binding.birthdayInput.setOnClickListener {
            showBirthdayPicker()
        }
        binding.nicknameInput.doAfterTextChanged {
            binding.nicknameLayout.error = null
            updateProfileSummary()
        }
        binding.qqInput.doAfterTextChanged { updateProfileSummary() }
        binding.emailInput.doAfterTextChanged {
            binding.emailLayout.error = null
            updateProfileSummary()
        }
        binding.bioInput.doAfterTextChanged { updateProfileSummary() }
        binding.genderInput.setOnItemClickListener { _, _, _, _ ->
            updateProfileSummary()
        }
    }

    private fun setupHealth() {
        binding.heightInput.doAfterTextChanged { updateBmi() }
        binding.weightInput.doAfterTextChanged { updateBmi() }
        binding.bmiHintButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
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

    private fun setupPersonalDetails() {
        binding.profileHeaderCard.setOnClickListener {
            setDetailsExpanded(!detailsExpanded)
        }
    }

    private fun setDetailsExpanded(expanded: Boolean) {
        detailsExpanded = expanded
        binding.personalDetailsSection.visibility =
            if (expanded) View.VISIBLE else View.GONE
        if (expanded) {
            binding.profileScrollView.postDelayed({
                if (_binding != null) {
                    binding.profileScrollView.smoothScrollTo(
                        0,
                        binding.personalDetailsSection.top,
                    )
                }
            }, 120L)
        }
    }

    private fun setupOverview() {
        binding.settingsButton.setOnClickListener { anchor ->
            val popup = PopupMenu(requireContext(), anchor)
            popup.menu.add(0, 0, 0, R.string.chip_overview)
            popup.menu.add(0, 1, 1, R.string.chip_theme)
            popup.menu.add(0, 2, 2, R.string.chip_permission)
            popup.menu.add(0, 3, 3, R.string.chip_profile)
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    0 -> binding.profileScrollView.smoothScrollTo(0, 0)
                    1 -> binding.profileScrollView.smoothScrollTo(
                        0,
                        binding.themeSectionTitle.top,
                    )
                    2 -> {
                        permissionExpanded = true
                        binding.permissionPanel.visibility = View.VISIBLE
                        binding.permissionChevron.animate().rotation(90f).setDuration(160L).start()
                        buildPermissionRows()
                        binding.profileScrollView.smoothScrollTo(
                            0,
                            binding.permissionPanel.top,
                        )
                    }
                    3 -> {
                        setDetailsExpanded(true)
                    }
                }
                true
            }
            popup.show()
        }
        binding.rangeWeek.setOnClickListener { selectRange(Range.WEEK) }
        binding.rangeMonth.setOnClickListener { selectRange(Range.MONTH) }
        binding.rangeYear.setOnClickListener { selectRange(Range.YEAR) }
        binding.rangeAll.setOnClickListener { selectRange(Range.ALL) }

        selectRange(Range.MONTH)
        updateOverviewStats()
    }

    private fun selectRange(range: Range) {
        statsRange = range
        binding.rangeWeek.isSelected = range == Range.WEEK
        binding.rangeMonth.isSelected = range == Range.MONTH
        binding.rangeYear.isSelected = range == Range.YEAR
        binding.rangeAll.isSelected = range == Range.ALL
        updateCheckinStats()
    }

    private fun updateOverviewStats() {
        val tasks = TaskStore(requireContext()).load()
        val openTasks = tasks.count { !it.isHabit && !it.isCompleted }
        binding.statTasksValue.text = tasks.count { !it.isHabit }.toString()
        binding.statHabitsValue.text = tasks.count { it.isHabit }.toString()
        binding.statMemosValue.text = RecordStore(requireContext()).loadMemos().size.toString()
        binding.profileBadges.text = getString(R.string.profile_tasks_status, openTasks)
        updateCheckinStats()
    }

    private fun updateCheckinStats() {
        val tasks = TaskStore(requireContext()).load()
        val completedTimes = tasks.mapNotNull { task ->
            if (task.isCompleted) task.completedAt else null
        }

        val now = Calendar.getInstance()
        val rangeStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            when (statsRange) {
                Range.WEEK -> set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
                Range.MONTH -> set(Calendar.DAY_OF_MONTH, 1)
                Range.YEAR -> set(Calendar.DAY_OF_YEAR, 1)
                Range.ALL -> Unit
            }
        }.timeInMillis

        val formatted = completedTimes
            .filter { it >= rangeStart }
            .map { formatDay(it) }
            .toSet()
        val count = formatted.size

        val dayMillis = 24 * 60 * 60 * 1000L
        val elapsedDays = when (statsRange) {
            Range.WEEK -> ((now.timeInMillis - rangeStart) / dayMillis).toInt() + 1
            Range.MONTH -> now.get(Calendar.DAY_OF_MONTH)
            Range.YEAR -> now.get(Calendar.DAY_OF_YEAR)
            Range.ALL -> {
                val earliest = completedTimes.minOrNull() ?: now.timeInMillis
                ((now.timeInMillis - earliest) / dayMillis).toInt() + 1
            }
        }
        val progress = count.toFloat() / elapsedDays.coerceAtLeast(1).toFloat()

        binding.checkinDonut.setProgress(progress)
        binding.checkinCount.text = getString(R.string.donut_days, count)
        binding.checkinCaption.setText(
            when (statsRange) {
                Range.WEEK -> R.string.checkin_caption_week
                Range.MONTH -> R.string.checkin_caption_month
                Range.YEAR -> R.string.checkin_caption_year
                Range.ALL -> R.string.checkin_caption_all
            },
        )
    }

    private fun formatDay(time: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(time))

    private enum class Range { WEEK, MONTH, YEAR, ALL }

    private fun setupThemes() {
        renderThemeSelection(AppSettings.currentTheme(requireContext()))
        binding.themeTeal.setOnClickListener { selectTheme(AppTheme.TEAL) }
        binding.themeOrange.setOnClickListener { selectTheme(AppTheme.ORANGE) }
        binding.themeIndigo.setOnClickListener { selectTheme(AppTheme.INDIGO) }
    }

    private fun selectTheme(theme: AppTheme) {
        if (theme == AppSettings.currentTheme(requireContext())) return
        AppSettings.setTheme(requireContext(), theme)
        requireActivity().recreate()
    }

    private fun renderThemeSelection(theme: AppTheme) {
        val selectedColor = MaterialColors.getColor(
            binding.root,
            androidx.appcompat.R.attr.colorPrimary,
        )
        val normalColor = androidx.core.content.ContextCompat.getColor(
            requireContext(),
            R.color.divider,
        )
        val density = resources.displayMetrics.density
        val options = listOf(
            binding.themeTeal to AppTheme.TEAL,
            binding.themeOrange to AppTheme.ORANGE,
            binding.themeIndigo to AppTheme.INDIGO,
        )
        options.forEach { (card, value) ->
            val selected = value == theme
            card.setStrokeColor(if (selected) selectedColor else normalColor)
            card.strokeWidth = ((if (selected) 2 else 1) * density).toInt()
        }
    }

    private fun setupShortcuts() {
        binding.deviceEntry.setOnClickListener {
            (activity as? MainActivity)?.selectTab(R.id.nav_device)
        }
        binding.permissionEntry.setOnClickListener {
            permissionExpanded = !permissionExpanded
            binding.permissionPanel.visibility =
                if (permissionExpanded) View.VISIBLE else View.GONE
            binding.permissionChevron.animate()
                .rotation(if (permissionExpanded) 90f else 0f)
                .setDuration(160L)
                .start()
            if (permissionExpanded) buildPermissionRows()
        }
        binding.avatarCard.setOnClickListener {
            avatarPicker.launch("image/*")
        }
        binding.cameraBadge.setOnClickListener {
            avatarPicker.launch("image/*")
        }
        binding.notificationEntry.setOnClickListener {
            openNotificationSettings()
        }
        updateNotificationStatus()
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
        runCatching { startActivity(intent) }
    }

    private fun updateNotificationStatus() {
        val enabled = NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()
        binding.notificationStatus.setText(
            if (enabled) R.string.notification_on else R.string.notification_off,
        )
    }

    private fun loadProfile() {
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
        updateProfileSummary()
        updateBmi()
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

        updateProfileSummary()
        updateBmi()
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

    private fun updateProfileSummary() {
        val nickname = binding.nicknameInput.text.toString().trim()
        val qq = binding.qqInput.text.toString().trim()
        val email = binding.emailInput.text.toString().trim()
        val gender = binding.genderInput.text.toString().trim()
        val birthday = binding.birthdayInput.text.toString().trim()

        val profileCompleted = nickname.isNotEmpty() && gender.isNotEmpty() &&
            birthday.isNotEmpty() && (qq.isNotEmpty() || email.isNotEmpty())

        binding.profileName.text = nickname.ifEmpty { getString(R.string.profile_name_placeholder) }
        binding.profileContact.text = if (profileCompleted) {
            getString(R.string.profile_contact_completed)
        } else {
            getString(R.string.profile_contact_placeholder)
        }
        binding.avatarInitial.text = nickname.firstOrNull()?.uppercaseChar()?.toString()
            ?: getString(R.string.avatar_placeholder)

        // 资料变化时同步刷新待办数徽标
        if (_binding != null) updateOverviewStats()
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
            updateProfileSummary()
        }
        picker.show(childFragmentManager, "birthday_picker")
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
            val row = ViewPermissionRowBinding.inflate(layoutInflater, binding.permissionContainer, false)
            val granted = ContextCompat.checkSelfPermission(
                requireContext(),
                permission,
            ) == PackageManager.PERMISSION_GRANTED

            row.permissionLabel.text = label
            row.permissionStatus.setText(
                if (granted) R.string.permission_granted else R.string.permission_denied,
            )
            row.permissionStatus.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    requireContext(),
                    if (granted) R.color.status_granted_bg else R.color.status_denied_bg,
                ),
            )
            row.permissionStatus.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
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
            permissionPreferences.edit {
                putBoolean(permission, true)
            }
            permissionLauncher.launch(permission)
        } else {
            showPermissionSettingsDialog()
        }
    }

    private fun showPermissionSettingsDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.permission_settings_title)
            .setMessage(R.string.permission_settings_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.permission_settings_action) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().packageName, null),
                )
                startActivity(intent)
            }
            .show()
    }

    private fun saveAvatar(bytes: ByteArray) {
        val file = File(requireContext().filesDir, AVATAR_FILE_NAME)
        runCatching {
            FileOutputStream(file).use { output -> output.write(bytes) }
        }.onSuccess {
            renderAvatar()
            AppAlert.show(binding.root, R.string.avatar_updated)
        }.onFailure {
            AppAlert.show(binding.root, R.string.avatar_update_failed)
        }
    }

    private fun renderAvatar() {
        val file = File(requireContext().filesDir, AVATAR_FILE_NAME)
        val bitmap = if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        if (bitmap != null) {
            binding.avatarImage.setImageBitmap(bitmap)
            binding.avatarImage.visibility = View.VISIBLE
            binding.avatarInitial.visibility = View.GONE
        } else {
            binding.avatarImage.setImageDrawable(null)
            binding.avatarImage.visibility = View.GONE
            binding.avatarInitial.visibility = View.VISIBLE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val PREFERENCES_NAME = "user_profile"
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val AVATAR_FILE_NAME = "avatar.jpg"
        const val KEY_NICKNAME = "nickname"
        const val KEY_GENDER = "gender"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_QQ = "qq"
        const val KEY_EMAIL = "email"
        const val KEY_BIO = "bio"
        const val KEY_HEIGHT = "height"
        const val KEY_WEIGHT = "weight"
    }
}
