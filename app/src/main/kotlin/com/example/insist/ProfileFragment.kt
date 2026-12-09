package com.example.insist

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.example.insist.databinding.FragmentProfileBinding
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ProfileFragment : Fragment() {
    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private val profilePreferences by lazy {
        requireContext().getSharedPreferences(PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
    }
    private var statsRange = Range.MONTH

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
    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (_binding == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val navId = data?.getIntExtra(SettingsActivity.EXTRA_NAV, -1) ?: -1
            if (navId == R.id.nav_device) {
                (activity as? MainActivity)?.selectTab(R.id.nav_device)
            }
            if (data?.getBooleanExtra(SettingsActivity.EXTRA_THEME_CHANGED, false) == true) {
                requireActivity().recreate()
                return@registerForActivityResult
            }
        }
        loadProfile()
        updateOverviewStats()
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
        setupOverview()
        setupAvatar()
        loadProfile()
        renderAvatar()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            loadProfile()
            updateOverviewStats()
        }
    }

    private fun setupAvatar() {
        binding.avatarCard.setOnClickListener { avatarPicker.launch("image/*") }
        binding.cameraBadge.setOnClickListener { avatarPicker.launch("image/*") }
        // 点击资料卡直接打开设置中的「资料」二级菜单
        binding.profileHeaderCard.setOnClickListener {
            openSettings(SettingsActivity.EXPAND_PROFILE)
        }
    }

    private fun openSettings(expand: String? = null) {
        val intent = Intent(requireContext(), SettingsActivity::class.java)
        if (expand != null) intent.putExtra(SettingsActivity.EXTRA_EXPAND, expand)
        settingsLauncher.launch(intent)
    }

    private fun setupOverview() {
        binding.settingsButton.setOnClickListener { openSettings() }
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
        // 与「今日」页保持一致：只统计创建时间在明天零点之前的待办，
        // 排除重复任务完成后生成的未来实例，避免显示用户看不到的虚高数字。
        val tomorrow = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val visibleTasks = tasks.filter { !it.isHabit && it.createdAt < tomorrow }
        val openTasks = visibleTasks.count { !it.isCompleted }

        binding.statTasksValue.text = visibleTasks.size.toString()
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

    private fun loadProfile() {
        val nickname = profilePreferences.getString(KEY_NICKNAME, "").orEmpty().trim()
        val qq = profilePreferences.getString(KEY_QQ, "").orEmpty().trim()
        val email = profilePreferences.getString(KEY_EMAIL, "").orEmpty().trim()
        val gender = profilePreferences.getString(KEY_GENDER, "").orEmpty().trim()
        val birthday = profilePreferences.getString(KEY_BIRTHDAY, "").orEmpty().trim()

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
        const val AVATAR_FILE_NAME = "avatar.jpg"
        const val KEY_NICKNAME = "nickname"
        const val KEY_GENDER = "gender"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_QQ = "qq"
        const val KEY_EMAIL = "email"
    }
}
