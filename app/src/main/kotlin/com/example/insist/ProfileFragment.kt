package com.example.insist

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Patterns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.insist.databinding.FragmentProfileBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class ProfileFragment : Fragment() {
    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private val profilePreferences by lazy {
        requireContext().getSharedPreferences(PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
    }
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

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
        loadProfile()
        binding.saveButton.setOnClickListener {
            saveProfile()
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) updateNotificationStatus()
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
        }
        binding.emailInput.doAfterTextChanged {
            binding.emailLayout.error = null
        }
    }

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
            (activity as? MainActivity)?.selectTab(R.id.nav_device)
        }
        binding.notificationEntry.setOnClickListener {
            openNotificationSettings()
        }
        binding.profileHeaderCard.setOnClickListener {
            binding.profileScrollView.smoothScrollTo(0, binding.personalDetailsCard.top)
            binding.nicknameInput.requestFocus()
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
            realNameInput.setText(profilePreferences.getString(KEY_REAL_NAME, ""))
            genderInput.setText(profilePreferences.getString(KEY_GENDER, ""), false)
            birthdayInput.setText(profilePreferences.getString(KEY_BIRTHDAY, ""))
            phoneInput.setText(profilePreferences.getString(KEY_PHONE, ""))
            emailInput.setText(profilePreferences.getString(KEY_EMAIL, ""))
            bioInput.setText(profilePreferences.getString(KEY_BIO, ""))
        }
        updateProfileSummary()
    }

    private fun saveProfile() {
        if (!validateInputs()) return

        with(binding) {
            profilePreferences.edit {
                putString(KEY_NICKNAME, nicknameInput.text.toString().trim())
                putString(KEY_REAL_NAME, realNameInput.text.toString().trim())
                putString(KEY_GENDER, genderInput.text.toString())
                putString(KEY_BIRTHDAY, birthdayInput.text.toString())
                putString(KEY_PHONE, phoneInput.text.toString().trim())
                putString(KEY_EMAIL, emailInput.text.toString().trim())
                putString(KEY_BIO, bioInput.text.toString().trim())
            }
        }

        updateProfileSummary()
        Snackbar.make(binding.root, R.string.profile_saved, Snackbar.LENGTH_SHORT).show()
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
        val phone = binding.phoneInput.text.toString().trim()
        val email = binding.emailInput.text.toString().trim()
        val contact = listOf(phone, email).filter { it.isNotEmpty() }.joinToString(" · ")

        binding.profileName.text = nickname.ifEmpty { getString(R.string.profile_name_placeholder) }
        binding.profileContact.text = contact.ifEmpty {
            getString(R.string.profile_contact_placeholder)
        }
        binding.avatarInitial.text = nickname.firstOrNull()?.uppercaseChar()?.toString()
            ?: getString(R.string.avatar_placeholder)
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
        picker.show(childFragmentManager, "birthday_picker")
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val PREFERENCES_NAME = "user_profile"
        const val KEY_NICKNAME = "nickname"
        const val KEY_REAL_NAME = "real_name"
        const val KEY_GENDER = "gender"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_PHONE = "phone"
        const val KEY_EMAIL = "email"
        const val KEY_BIO = "bio"
    }
}
