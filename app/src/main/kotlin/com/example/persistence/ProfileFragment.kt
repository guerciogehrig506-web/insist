package com.example.persistence

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.FragmentProfileBinding
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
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
    private var periodOffset = 0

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
    }

    private fun openSettings(expand: String? = null) {
        val intent = Intent(requireContext(), SettingsActivity::class.java)
        if (expand != null) intent.putExtra(SettingsActivity.EXTRA_EXPAND, expand)
        settingsLauncher.launch(intent)
    }

    private fun setupOverview() {
        binding.settingsButton.setOnClickListener { openSettings() }
        // 核心资料直接展示在“我的”页，点击头部即可进入资料编辑入口
        binding.profileHeaderCard.setOnClickListener { openSettings(SettingsActivity.EXPAND_PROFILE) }
        binding.profileHeaderCard.contentDescription = getString(R.string.profile_edit_hint)
        binding.rangeWeek.setOnClickListener { selectRange(Range.WEEK) }
        binding.rangeMonth.setOnClickListener { selectRange(Range.MONTH) }
        binding.rangeYear.setOnClickListener { selectRange(Range.YEAR) }
        binding.rangeAll.setOnClickListener { selectRange(Range.ALL) }
        selectRange(Range.MONTH)
        updateOverviewStats()
    }

    private fun selectRange(range: Range) {
        statsRange = range
        periodOffset = 0
        binding.rangeWeek.isSelected = range == Range.WEEK
        binding.rangeMonth.isSelected = range == Range.MONTH
        binding.rangeYear.isSelected = range == Range.YEAR
        binding.rangeAll.isSelected = range == Range.ALL
        buildPeriodChips()
        updateCheckinStats()
    }

    /** 生成环形图下方的周期切换按钮，例如 11月 / 12月 / 1月。 */
    private fun buildPeriodChips() {
        val container = binding.periodContainer
        container.removeAllViews()
        if (statsRange == Range.ALL) {
            binding.periodScroll.visibility = View.GONE
            return
        }
        binding.periodScroll.visibility = View.VISIBLE
        val offsets = when (statsRange) {
            Range.WEEK -> (-3..0).toList()
            Range.MONTH -> (-11..0).toList()
            Range.YEAR -> (-4..0).toList()
            Range.ALL -> emptyList()
        }
        offsets.forEach { offset ->
            val chip = createPeriodChip(periodLabel(offset))
            chip.isSelected = offset == periodOffset
            chip.setOnClickListener {
                periodOffset = offset
                for (index in 0 until container.childCount) {
                    container.getChildAt(index).isSelected = container.getChildAt(index) === chip
                }
                updateCheckinStats()
            }
            container.addView(chip)
        }
        binding.periodScroll.post { binding.periodScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun createPeriodChip(label: String): TextView {
        val density = resources.displayMetrics.density
        return TextView(requireContext()).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ContextCompat.getColorStateList(requireContext(), R.color.chip_text))
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_chip)
            val paddingHorizontal = (16 * density).toInt()
            setPadding(paddingHorizontal, 0, paddingHorizontal, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (36 * density).toInt(),
            ).apply { marginEnd = (8 * density).toInt() }
            isClickable = true
            isFocusable = true
        }
    }

    private fun periodLabel(offset: Int): String {
        val now = Calendar.getInstance()
        return when (statsRange) {
            Range.WEEK -> when (offset) {
                0 -> getString(R.string.period_this_week)
                -1 -> getString(R.string.period_last_week)
                else -> getString(R.string.period_weeks_ago, -offset)
            }
            Range.MONTH -> {
                val calendar = Calendar.getInstance().apply { add(Calendar.MONTH, offset) }
                val year = calendar.get(Calendar.YEAR)
                val month = calendar.get(Calendar.MONTH) + 1
                if (year == now.get(Calendar.YEAR)) {
                    getString(R.string.period_month, month)
                } else {
                    getString(R.string.period_month_year, year, month)
                }
            }
            Range.YEAR -> {
                val calendar = Calendar.getInstance().apply { add(Calendar.YEAR, offset) }
                getString(R.string.period_year, calendar.get(Calendar.YEAR))
            }
            Range.ALL -> ""
        }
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
        // 「待办」只统计尚未完成的待办，完成后应实时减少
        val openTasks = visibleTasks.count { !it.isCompleted }

        binding.statTasksValue.text = openTasks.toString()
        binding.statHabitsValue.text = tasks.count { it.isHabit }.toString()
        binding.statMemosValue.text = RecordStore(requireContext()).loadMemos()
            .count { it.deletedAt == null }.toString()
        binding.profileBadges.text = getString(R.string.profile_tasks_status, openTasks)
        updateCheckinStats()
        renderAchievements(tasks)
    }

    /** 成就徽章：依据所有习惯的历史最佳连续打卡天数解锁，永久保留。 */
    private fun renderAchievements(tasks: List<TaskItem>) {
        val best = tasks.filter { it.isHabit }
            .maxOfOrNull { maxOf(it.bestStreak, it.streak) } ?: 0
        binding.achievementStreak.text = getString(R.string.badge_current_streak, best)
        val milestones = listOf(
            Triple(3, R.string.badge_streak_3, "🌱"),
            Triple(7, R.string.badge_streak_7, "🔥"),
            Triple(21, R.string.badge_streak_21, "💪"),
            Triple(30, R.string.badge_streak_30, "🏅"),
            Triple(60, R.string.badge_streak_60, "🏆"),
            Triple(100, R.string.badge_streak_100, "👑"),
        )
        binding.badgeContainer.removeAllViews()
        milestones.forEach { (days, nameRes, emoji) ->
            binding.badgeContainer.addView(badgeView(days, nameRes, emoji, best >= days))
        }
    }

    private fun badgeView(days: Int, nameRes: Int, emoji: String, unlocked: Boolean): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val onSurface = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurface,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        val surfaceContainer = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
        )
        val primaryContainer = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorPrimaryContainer,
        )
        val outline = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOutlineVariant,
        )

        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(12), dp(10), dp(12))
        }
        if (unlocked) {
            column.addView(TextView(requireContext()).apply {
                text = emoji
                textSize = 30f
                gravity = Gravity.CENTER
            })
        } else {
            column.addView(ImageView(requireContext()).apply {
                setImageResource(R.drawable.ic_achievement_lock)
                imageTintList = ColorStateList.valueOf(onSurfaceVariant)
                contentDescription = getString(R.string.badge_locked)
                alpha = 0.8f
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            })
        }
        column.addView(TextView(requireContext()).apply {
            text = getString(nameRes)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (unlocked) primary else onSurface)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        })
        column.addView(TextView(requireContext()).apply {
            text = getString(R.string.badge_streak_requirement, days)
            textSize = 10f
            setTextColor(onSurfaceVariant)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) }
        })

        return MaterialCardView(requireContext()).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = outline
            setCardBackgroundColor(if (unlocked) primaryContainer else surfaceContainer)
            layoutParams = LinearLayout.LayoutParams(
                dp(104),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(10) }
            addView(column)
        }
    }

    private fun updateCheckinStats() {
        val tasks = TaskStore(requireContext()).load()
        val completedTimes = tasks.mapNotNull { task ->
            if (task.isCompleted) task.completedAt else null
        }

        val dayMillis = 24 * 60 * 60 * 1000L
        val rangeStart: Long
        val rangeEnd: Long
        val totalDays: Int

        when (statsRange) {
            Range.WEEK -> {
                val start = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
                    add(Calendar.DAY_OF_YEAR, periodOffset * 7)
                }
                rangeStart = start.timeInMillis
                val end = Calendar.getInstance().apply {
                    timeInMillis = rangeStart
                    add(Calendar.DAY_OF_YEAR, 7)
                }
                rangeEnd = end.timeInMillis
                totalDays = 7
            }
            Range.MONTH -> {
                val start = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    set(Calendar.DAY_OF_MONTH, 1)
                    add(Calendar.MONTH, periodOffset)
                }
                rangeStart = start.timeInMillis
                val end = Calendar.getInstance().apply {
                    timeInMillis = rangeStart
                    add(Calendar.MONTH, 1)
                }
                rangeEnd = end.timeInMillis
                totalDays = start.getActualMaximum(Calendar.DAY_OF_MONTH)
            }
            Range.YEAR -> {
                val start = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    set(Calendar.DAY_OF_YEAR, 1)
                    add(Calendar.YEAR, periodOffset)
                }
                rangeStart = start.timeInMillis
                val end = Calendar.getInstance().apply {
                    timeInMillis = rangeStart
                    add(Calendar.YEAR, 1)
                }
                rangeEnd = end.timeInMillis
                totalDays = start.getActualMaximum(Calendar.DAY_OF_YEAR)
            }
            Range.ALL -> {
                val earliest = completedTimes.minOrNull() ?: System.currentTimeMillis()
                rangeStart = earliest
                rangeEnd = Long.MAX_VALUE
                totalDays = (((System.currentTimeMillis() - earliest) / dayMillis).toInt() + 1)
                    .coerceAtLeast(1)
            }
        }

        val count = completedTimes
            .filter { it >= rangeStart && it < rangeEnd }
            .map { formatDay(it) }
            .toSet()
            .size

        // 进度按完整周期天数计算：本周 1/7、本月 1/当月天数、本年 1/365(366)
        val progress = count.toFloat() / totalDays.coerceAtLeast(1).toFloat()

        binding.checkinDonut.setProgress(progress)
        binding.checkinCount.text = getString(R.string.donut_days, count)
        binding.checkinCaption.text = if (statsRange == Range.ALL) {
            getString(R.string.checkin_caption_all)
        } else {
            getString(R.string.checkin_caption_period, periodLabel(periodOffset))
        }
    }

    private fun formatDay(time: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(time))

    private enum class Range { WEEK, MONTH, YEAR, ALL }

    private fun loadProfile() {
        val nickname = profilePreferences.getString(KEY_NICKNAME, "").orEmpty().trim()
        binding.profileName.text = nickname.ifEmpty { getString(R.string.profile_name_placeholder) }
        binding.avatarInitial.text = nickname.firstOrNull()?.uppercaseChar()?.toString()
            ?: getString(R.string.avatar_placeholder)

        val gender = profilePreferences.getString(KEY_GENDER, "").orEmpty().trim()
        val birthday = profilePreferences.getString(KEY_BIRTHDAY, "").orEmpty().trim()
        val bio = profilePreferences.getString(KEY_BIO, "").orEmpty().trim()
        binding.profileContact.text = bio.ifEmpty {
            resources.getStringArray(R.array.encouragement_quotes).random()
        }

        val meta = buildList {
            if (gender.isNotEmpty()) add(gender)
            if (birthday.isNotEmpty()) {
                add(birthday)
                ageFromBirthday(birthday)?.let { add(getString(R.string.profile_age, it)) }
            }
        }
        binding.profileMeta.text = meta.joinToString(" · ")
        binding.profileMeta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE
    }

    /** 由 yyyy-MM-dd 生日计算周岁，格式不合法时返回 null。 */
    private fun ageFromBirthday(birthday: String): Int? {
        val date = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply { isLenient = false }
                .parse(birthday)
        }.getOrNull() ?: return null
        val birth = Calendar.getInstance().apply { time = date }
        val now = Calendar.getInstance()
        var age = now.get(Calendar.YEAR) - birth.get(Calendar.YEAR)
        if (now.get(Calendar.DAY_OF_YEAR) < birth.get(Calendar.DAY_OF_YEAR)) age--
        return age.takeIf { it in 0..150 }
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
        const val KEY_BIO = "bio"
    }
}
