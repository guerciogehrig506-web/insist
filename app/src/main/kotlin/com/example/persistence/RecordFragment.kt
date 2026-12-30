package com.example.persistence

import android.app.Dialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogCountdownBinding
import com.example.persistence.databinding.DialogMemoBinding
import com.example.persistence.databinding.DialogMemoTrashBinding
import com.example.persistence.databinding.DialogScheduleBinding
import com.example.persistence.databinding.FragmentRecordsBinding
import com.example.persistence.databinding.ViewMemoItemBinding
import com.example.persistence.databinding.ViewTrashItemBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 记录页：密码本 + 日历（日程与倒数日）。
 * 密码本只保留最核心的「名称 / 账号 / 密码 / 备注」；日历支持按天查看日程、
 * 新建 / 编辑 / 删除日程，以及维护带剩余天数的倒数日。
 */
class RecordFragment : Fragment() {
    private var _binding: FragmentRecordsBinding? = null
    private val binding get() = _binding!!

    private lateinit var recordStore: RecordStore
    private lateinit var calendarStore: CalendarStore
    private lateinit var checklistStore: ChecklistStore
    private var memos = mutableListOf<MemoItem>()
    private var schedules = mutableListOf<ScheduleItem>()
    private var countdowns = mutableListOf<CountdownItem>()
    private var checklists = mutableListOf<ChecklistItem>()

    private var memoQuery = ""
    private var segmentIndicatorWidth = 0

    /** 已播放过入场的行 id：切换分段或刷新时只有新增行才做入场动画。 */
    private val seenRowIds = mutableSetOf<String>()

    private var memoEditorDialog: Dialog? = null
    private var memoEditorExistingId: String? = null
    private var memoEditorBaseline = ""
    private var memoEditorClosing = false
    private var openMemoWhenReady = false
    private val revealedPasswords = mutableSetOf<String>()

    private val dateKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("M月d日 EEEE", Locale.getDefault())
    private val fullDateFormat = SimpleDateFormat("yyyy年M月d日", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())

    private val calendarMonth = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    private var selectedDateKey = dateKeyFormat.format(Date())

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentRecordsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recordStore = RecordStore(requireContext())
        calendarStore = CalendarStore(requireContext())
        checklistStore = ChecklistStore(requireContext())
        memos = recordStore.loadMemos()
        schedules = calendarStore.loadSchedules()
        countdowns = calendarStore.loadCountdowns()
        checklists = checklistStore.loadChecklists()

        setupSegments()
        setupMemos()
        setupCalendar()
        setupChecklist()
        renderMemos()
        renderCalendar()
        renderSchedules()
        renderCountdowns()
        renderChecklists()

        val restoreEditor = savedInstanceState?.getBoolean(STATE_MEMO_EDITOR_OPEN) == true
        val editorId = savedInstanceState?.getString(STATE_MEMO_EDITOR_ID)
            ?.takeIf { it.isNotBlank() }
        when {
            restoreEditor -> binding.root.post {
                if (_binding == null || memoEditorDialog != null) return@post
                val memo = editorId?.let { id -> memos.firstOrNull { it.id == id } }
                if (editorId == null || memo != null) showMemoDialog(memo)
            }
            openMemoWhenReady -> {
                openMemoWhenReady = false
                binding.root.post { openMemoEditor() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null) return
        // 重新载入后让各分组重做一次轻量入场
        seenRowIds.clear()
        memos = recordStore.loadMemos()
        schedules = calendarStore.loadSchedules()
        countdowns = calendarStore.loadCountdowns()
        checklists = checklistStore.loadChecklists()
        renderMemos()
        renderCalendar()
        renderSchedules()
        renderCountdowns()
        renderChecklists()
    }

    private fun setupSegments() {
        // 尺寸变化（首次布局、旋转、字体缩放）时直接把指示条归位，不播放滑动
        binding.recordSegmentHost.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                syncSegmentIndicator(animate = false)
            }
        }
        binding.recordSegmentGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val target = when (checkedId) {
                R.id.segmentMemos -> binding.memoSection
                R.id.segmentChecklist -> binding.checklistSection
                else -> binding.calendarSection
            }
            showSection(target)
            syncSegmentIndicator(animate = true)
            binding.recordSegmentGroup.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        binding.recordSegmentGroup.post { syncSegmentIndicator(animate = false) }
    }

    /**
     * 把分段指示条滑到当前选中项。
     *
     * 三段等权重分布，因此指示条宽度可直接按「可用宽度 / 分段数」计算，
     * 不需要逐帧读取按钮位置，也就不会有测量抖动。
     */
    private fun syncSegmentIndicator(animate: Boolean) {
        if (_binding == null) return
        val host = binding.recordSegmentHost
        val indicator = binding.recordSegmentIndicator
        val available = host.width - host.paddingStart - host.paddingEnd
        if (available <= 0) return
        val width = available / SEGMENT_COUNT
        if (width != segmentIndicatorWidth) {
            segmentIndicatorWidth = width
            val params = indicator.layoutParams as FrameLayout.LayoutParams
            params.width = width
            indicator.layoutParams = params
        }
        val index = when (binding.recordSegmentGroup.checkedButtonId) {
            R.id.segmentCalendar -> 1
            R.id.segmentChecklist -> 2
            else -> 0
        }
        val target = index * width.toFloat()
        indicator.animate().cancel()
        if (animate && !Motion.reducedMotion(requireContext())) {
            indicator.animate()
                .translationX(target)
                .setDuration(Motion.SLOW)
                .setInterpolator(Motion.Spring)
                .start()
        } else {
            indicator.translationX = target
        }
    }

    /** 分段切换时淡入 + 轻微上移，避免内容生硬跳转。 */
    private fun showSection(target: View) {
        val sections = listOf(binding.memoSection, binding.calendarSection, binding.checklistSection)
        val offset = 10f * resources.displayMetrics.density
        val animate = !Motion.reducedMotion(requireContext())
        sections.forEach { section ->
            section.animate().cancel()
            if (section === target) {
                if (section.visibility != View.VISIBLE) {
                    section.alpha = 0f
                    section.visibility = View.VISIBLE
                    if (animate) section.translationY = offset
                }
                section.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(Motion.BASE)
                    .setInterpolator(Motion.Standard)
                    .start()
            } else {
                section.visibility = View.GONE
            }
        }
    }

    private fun setupMemos() {
        binding.addMemoButton.setOnClickListener { openMemoEditor() }
        binding.memoTrashButton.setOnClickListener { showTrashDialog() }
        binding.memoSearchInput.doAfterTextChanged {
            memoQuery = it?.toString().orEmpty()
            renderMemos()
        }
        binding.memoResetFilters.setOnClickListener {
            memoQuery = ""
            binding.memoSearchInput.setText("")
            renderMemos()
        }
    }

    fun openMemoFromShortcut() {
        openMemoWhenReady = true
        if (_binding != null && ::recordStore.isInitialized && isAdded) {
            openMemoWhenReady = false
            binding.root.post { openMemoEditor() }
        }
    }

    private fun openMemoEditor() {
        if (_binding == null) return
        binding.recordSegmentGroup.check(R.id.segmentMemos)
        showSection(binding.memoSection)
        showMemoDialog(null)
    }

    // ---------- 日历 ----------

    private fun setupCalendar() {
        binding.calendarPrevMonth.setOnClickListener {
            calendarMonth.add(Calendar.MONTH, -1)
            moveSelectionIntoMonth()
            renderCalendar()
            renderSchedules()
            playCalendarShift(-1)
        }
        binding.calendarNextMonth.setOnClickListener {
            calendarMonth.add(Calendar.MONTH, 1)
            moveSelectionIntoMonth()
            renderCalendar()
            renderSchedules()
            playCalendarShift(1)
        }
        binding.calendarTodayButton.setOnClickListener {
            val now = Calendar.getInstance()
            calendarMonth.time = now.time
            calendarMonth.set(Calendar.DAY_OF_MONTH, 1)
            selectedDateKey = dateKeyFormat.format(Date())
            renderCalendar()
            renderSchedules()
        }
        binding.addScheduleButton.setOnClickListener { showScheduleDialog(null) }
        binding.addCountdownButton.setOnClickListener { showCountdownDialog(null) }
    }

    /** 切换月份后，若选中日期不在当前月，则自动定位到当月 1 号。 */
    private fun moveSelectionIntoMonth() {
        val selected = parseDate(selectedDateKey)
        val sameMonth = selected != null &&
            selected.year == calendarMonth.get(Calendar.YEAR) &&
            selected.monthValue == calendarMonth.get(Calendar.MONTH) + 1
        if (!sameMonth) {
            selectedDateKey = String.format(
                Locale.getDefault(),
                "%04d-%02d-01",
                calendarMonth.get(Calendar.YEAR),
                calendarMonth.get(Calendar.MONTH) + 1,
            )
        }
    }

    /** 月份切换：网格从切换方向轻轻滑入并淡入，强化「翻了一页」的感觉。 */
    private fun playCalendarShift(direction: Int) {
        if (Motion.reducedMotion(requireContext())) return
        val grid = binding.calendarGrid
        grid.animate().cancel()
        grid.alpha = 0.35f
        grid.translationX = 16f * resources.displayMetrics.density * direction
        grid.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(Motion.BASE)
            .setInterpolator(Motion.Standard)
            .start()
    }

    private fun renderCalendar() {
        binding.calendarMonthTitle.text = String.format(
            Locale.getDefault(),
            "%d年%d月",
            calendarMonth.get(Calendar.YEAR),
            calendarMonth.get(Calendar.MONTH) + 1,
        )
        val grid = binding.calendarGrid
        grid.removeAllViews()

        val monthStart = calendarMonth.clone() as Calendar
        // 以周一为一周起点：Calendar.SUNDAY = 1，转换后周日为 6。
        val offset = (monthStart.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val daysInMonth = monthStart.getActualMaximum(Calendar.DAY_OF_MONTH)
        val scheduleKeys = schedules.mapTo(HashSet()) { it.dateKey }
        val countdownKeys = countdowns.mapTo(HashSet()) { it.dateKey }
        val todayKey = dateKeyFormat.format(Date())
        val totalCells = offset + daysInMonth
        val rows = (totalCells + 6) / 7

        val primary = themeColor(androidx.appcompat.R.attr.colorPrimary)
        val onPrimary = themeColor(com.google.android.material.R.attr.colorOnPrimary)
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
        val accent = ContextCompat.getColor(requireContext(), R.color.status_warning)

        for (row in 0 until rows) {
            val rowView = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(46),
                )
            }
            for (column in 0 until 7) {
                val cellIndex = row * 7 + column
                val dayNumber = cellIndex - offset + 1
                if (dayNumber !in 1..daysInMonth) {
                    rowView.addView(LinearLayout(requireContext()).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    })
                } else {
                    val key = String.format(
                        Locale.getDefault(),
                        "%04d-%02d-%02d",
                        monthStart.get(Calendar.YEAR),
                        monthStart.get(Calendar.MONTH) + 1,
                        dayNumber,
                    )
                    rowView.addView(
                        calendarDayCell(
                            key = key,
                            day = dayNumber,
                            selected = key == selectedDateKey,
                            today = key == todayKey,
                            hasSchedule = key in scheduleKeys,
                            hasCountdown = key in countdownKeys,
                            primary = primary,
                            onPrimary = onPrimary,
                            onSurface = onSurface,
                            accent = accent,
                        ),
                    )
                }
            }
            grid.addView(rowView)
        }
    }

    private fun calendarDayCell(
        key: String,
        day: Int,
        selected: Boolean,
        today: Boolean,
        hasSchedule: Boolean,
        hasCountdown: Boolean,
        primary: Int,
        onPrimary: Int,
        onSurface: Int,
        accent: Int,
    ): View {
        val context = requireContext()
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_row_ripple)
        }
        val number = TextView(context).apply {
            text = day.toString()
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            when {
                selected -> {
                    background = circleDrawable(primary)
                    setTextColor(onPrimary)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                today -> {
                    background = circleDrawable(primary, strokeWidth = 1)
                    setTextColor(primary)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                else -> setTextColor(onSurface)
            }
        }
        cell.addView(number)

        val dots = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(8),
            )
        }
        if (hasSchedule) dots.addView(calendarDot(primary))
        if (hasCountdown) {
            if (hasSchedule) {
                dots.addView(LinearLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(3), 0)
                })
            }
            dots.addView(calendarDot(accent))
        }
        cell.addView(dots)

        cell.contentDescription = getString(R.string.calendar_day_schedules, formatDateKey(key))
        cell.setOnClickListener {
            selectedDateKey = key
            renderCalendar()
            renderSchedules()
        }
        return cell
    }

    private fun calendarDot(color: Int): View = View(requireContext()).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        layoutParams = LinearLayout.LayoutParams(dp(4), dp(4))
    }

    private fun circleDrawable(color: Int, strokeWidth: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (strokeWidth > 0) {
                setColor(Color.TRANSPARENT)
                setStroke(dp(strokeWidth), color)
            } else {
                setColor(color)
            }
        }

    private fun renderSchedules() {
        val items = schedules.filter { it.dateKey == selectedDateKey }
            .sortedWith(compareBy<ScheduleItem> { it.timeMinutes ?: -1 }.thenBy { it.title })
        binding.scheduleDayLabel.text = getString(
            R.string.calendar_day_schedules,
            formatDateKey(selectedDateKey),
        )
        binding.scheduleEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        binding.scheduleCard.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        binding.scheduleContainer.removeAllViews()
        items.forEach { binding.scheduleContainer.addView(scheduleRow(it)) }
        binding.scheduleContainer.playListEntrance(seenRowIds)
    }

    private fun scheduleRow(item: ScheduleItem): View {
        val context = requireContext()
        val primary = themeColor(androidx.appcompat.R.attr.colorPrimary)
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_row_ripple)
        }
        row.addView(TextView(context).apply {
            text = item.timeMinutes?.let(::formatMinutes)
                ?: getString(R.string.schedule_all_day)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primary)
            minWidth = dp(52)
        })
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), 0, 0, 0)
        }
        texts.addView(TextView(context).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(onSurface)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (item.note.isNotBlank()) {
            texts.addView(TextView(context).apply {
                text = item.note
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(onSurfaceVariant)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
        }
        row.addView(texts)
        row.tag = "schedule:${item.id}"
        row.contentDescription = item.title
        row.setOnClickListener { showScheduleDialog(item) }
        row.setOnLongClickListener {
            confirmDeleteSchedule(item)
            true
        }
        return row
    }

    private fun renderCountdowns() {
        val today = LocalDate.now()
        val items = countdowns.sortedWith(
            compareBy<CountdownItem> { parseDate(it.dateKey) ?: LocalDate.MAX }
                .thenBy { it.title },
        )
        binding.countdownEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        binding.countdownCard.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        binding.countdownContainer.removeAllViews()
        items.forEach { binding.countdownContainer.addView(countdownRow(it, today)) }
        binding.countdownContainer.playListEntrance(seenRowIds)
    }

    private fun countdownRow(item: CountdownItem, today: LocalDate): View {
        val context = requireContext()
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        val primary = themeColor(androidx.appcompat.R.attr.colorPrimary)
        val warning = ContextCompat.getColor(requireContext(), R.color.status_warning)

        val target = parseDate(item.dateKey)
        val days = target?.let { ChronoUnit.DAYS.between(today, it).toInt() }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_row_ripple)
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = buildString {
            append(getString(R.string.countdown_target, formatDateKey(item.dateKey)))
            if (item.note.isNotBlank()) append(" · ").append(item.note)
        }
        texts.addView(TextView(context).apply {
            text = sub
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(onSurfaceVariant)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(texts)

        val daysText = when {
            days == null -> ""
            days > 0 -> getString(R.string.countdown_days_left, days)
            days < 0 -> getString(R.string.countdown_days_passed, -days)
            else -> getString(R.string.countdown_is_today)
        }
        val remaining = days ?: 0
        row.addView(TextView(context).apply {
            text = daysText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(
                when {
                    days == null -> onSurfaceVariant
                    remaining in 0..3 -> warning
                    remaining > 0 -> primary
                    else -> onSurfaceVariant
                },
            )
            setPadding(dp(10), 0, 0, 0)
        })

        row.tag = "countdown:${item.id}"
        row.contentDescription = "${item.title}，$daysText"
        row.setOnClickListener { showCountdownDialog(item) }
        row.setOnLongClickListener {
            confirmDeleteCountdown(item)
            true
        }
        return row
    }

    /** 计划弹窗同款窗口外观：透明窗口 + 白色圆角卡片 + 柔和遮罩与底层模糊。 */
    private fun showPlanDialog(contentView: View): Dialog {
        val dialog = Dialog(requireContext())
        dialog.setContentView(contentView)
        dialog.setCancelable(true)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
        )
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        dialog.applyPlanWindowStyle(whiteBackground = false)
        return dialog
    }

    private fun showScheduleDialog(existing: ScheduleItem?) {
        val dialogBinding = DialogScheduleBinding.inflate(layoutInflater)
        dialogBinding.scheduleDialogTitle.setText(
            if (existing == null) R.string.schedule_new_title else R.string.schedule_edit_title,
        )
        dialogBinding.scheduleTitleInput.setText(existing?.title.orEmpty())
        dialogBinding.scheduleDateInput.setText(existing?.dateKey ?: selectedDateKey)
        var timeMinutes = existing?.timeMinutes
        dialogBinding.scheduleAllDay.isChecked = timeMinutes == null
        dialogBinding.scheduleTimeInput.setText(timeMinutes?.let(::formatMinutes).orEmpty())
        dialogBinding.scheduleNoteInput.setText(existing?.note.orEmpty())

        fun updateAllDay(allDay: Boolean) {
            if (allDay) {
                timeMinutes = null
                dialogBinding.scheduleTimeInput.setText("")
                dialogBinding.scheduleTimeLayout.isEnabled = false
            } else {
                val next = timeMinutes ?: (9 * 60)
                timeMinutes = next
                dialogBinding.scheduleTimeInput.setText(formatMinutes(next))
                dialogBinding.scheduleTimeLayout.isEnabled = true
            }
        }
        updateAllDay(timeMinutes == null)
        dialogBinding.scheduleAllDay.setOnCheckedChangeListener { _, checked -> updateAllDay(checked) }

        dialogBinding.scheduleDateInput.setOnClickListener {
            pickDate(dialogBinding.scheduleDateInput.text.toString()) { picked ->
                dialogBinding.scheduleDateInput.setText(picked)
            }
        }
        dialogBinding.scheduleTimeInput.setOnClickListener {
            if (dialogBinding.scheduleAllDay.isChecked) return@setOnClickListener
            pickTime(timeMinutes) { picked ->
                timeMinutes = picked
                dialogBinding.scheduleTimeInput.setText(formatMinutes(picked))
            }
        }
        dialogBinding.scheduleTitleInput.doAfterTextChanged {
            dialogBinding.scheduleTitleLayout.error = null
        }

        val dialog = showPlanDialog(dialogBinding.root)
        if (existing != null) {
            dialogBinding.scheduleDeleteButton.visibility = View.VISIBLE
            dialogBinding.scheduleDeleteButton.setOnClickListener {
                confirmDeleteSchedule(existing)
                dialog.dismiss()
            }
        }
        dialogBinding.scheduleCloseButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.scheduleCancelButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.scheduleSaveButton.setOnClickListener {
            val title = dialogBinding.scheduleTitleInput.text.toString().trim()
            if (title.isEmpty()) {
                dialogBinding.scheduleTitleLayout.error = getString(R.string.schedule_required)
                return@setOnClickListener
            }
            val dateKey = dialogBinding.scheduleDateInput.text.toString().trim()
            if (parseDate(dateKey) == null) {
                dialogBinding.scheduleDateLayout.error = getString(R.string.countdown_target_date)
                return@setOnClickListener
            }
            val note = dialogBinding.scheduleNoteInput.text.toString().trim()
            if (existing == null) {
                schedules.add(
                    ScheduleItem(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        dateKey = dateKey,
                        timeMinutes = if (dialogBinding.scheduleAllDay.isChecked) null else timeMinutes,
                        note = note,
                    ),
                )
            } else {
                existing.title = title
                existing.dateKey = dateKey
                existing.timeMinutes =
                    if (dialogBinding.scheduleAllDay.isChecked) null else timeMinutes
                existing.note = note
            }
            calendarStore.saveSchedules(schedules)
            selectedDateKey = dateKey
            moveCalendarTo(dateKey)
            renderCalendar()
            renderSchedules()
            renderCountdowns()
            AppAlert.show(binding.root, R.string.schedule_saved)
            dialog.dismiss()
        }
    }

    private fun showCountdownDialog(existing: CountdownItem?) {
        val dialogBinding = DialogCountdownBinding.inflate(layoutInflater)
        dialogBinding.countdownDialogTitle.setText(
            if (existing == null) R.string.countdown_new_title else R.string.countdown_edit_title,
        )
        dialogBinding.countdownTitleInput.setText(existing?.title.orEmpty())
        dialogBinding.countdownDateInput.setText(existing?.dateKey ?: selectedDateKey)
        dialogBinding.countdownNoteInput.setText(existing?.note.orEmpty())

        dialogBinding.countdownDateInput.setOnClickListener {
            pickDate(dialogBinding.countdownDateInput.text.toString()) { picked ->
                dialogBinding.countdownDateInput.setText(picked)
            }
        }
        dialogBinding.countdownTitleInput.doAfterTextChanged {
            dialogBinding.countdownTitleLayout.error = null
        }

        val dialog = showPlanDialog(dialogBinding.root)
        if (existing != null) {
            dialogBinding.countdownDeleteButton.visibility = View.VISIBLE
            dialogBinding.countdownDeleteButton.setOnClickListener {
                confirmDeleteCountdown(existing)
                dialog.dismiss()
            }
        }
        dialogBinding.countdownCloseButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.countdownCancelButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.countdownSaveButton.setOnClickListener {
            val title = dialogBinding.countdownTitleInput.text.toString().trim()
            if (title.isEmpty()) {
                dialogBinding.countdownTitleLayout.error = getString(R.string.countdown_required)
                return@setOnClickListener
            }
            val dateKey = dialogBinding.countdownDateInput.text.toString().trim()
            if (parseDate(dateKey) == null) {
                dialogBinding.countdownDateLayout.error = getString(R.string.countdown_target_date)
                return@setOnClickListener
            }
            val note = dialogBinding.countdownNoteInput.text.toString().trim()
            if (existing == null) {
                countdowns.add(
                    CountdownItem(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        dateKey = dateKey,
                        note = note,
                    ),
                )
            } else {
                existing.title = title
                existing.dateKey = dateKey
                existing.note = note
            }
            calendarStore.saveCountdowns(countdowns)
            renderCalendar()
            renderCountdowns()
            AppAlert.show(binding.root, R.string.countdown_saved)
            dialog.dismiss()
        }
    }

    private fun confirmDeleteSchedule(item: ScheduleItem?) {
        if (item == null) return
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(getString(R.string.schedule_delete) + "？")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.calendar_remove) { _, _ ->
                schedules.removeAll { it.id == item.id }
                calendarStore.saveSchedules(schedules)
                renderCalendar()
                renderSchedules()
                AppAlert.show(binding.root, R.string.schedule_deleted)
            }
            .show()
    }

    private fun confirmDeleteCountdown(item: CountdownItem?) {
        if (item == null) return
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(getString(R.string.countdown_delete) + "？")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.calendar_remove) { _, _ ->
                countdowns.removeAll { it.id == item.id }
                calendarStore.saveCountdowns(countdowns)
                renderCalendar()
                renderCountdowns()
                AppAlert.show(binding.root, R.string.countdown_deleted)
            }
            .show()
    }

    private fun pickDate(current: String, onPicked: (String) -> Unit) {
        val date = parseDate(current) ?: LocalDate.now()
        DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                onPicked(LocalDate.of(year, month + 1, day).toString())
            },
            date.year,
            date.monthValue - 1,
            date.dayOfMonth,
        ).show()
    }

    private fun pickTime(current: Int?, onPicked: (Int) -> Unit) {
        val value = current ?: (9 * 60)
        TimePickerDialog(
            requireContext(),
            { _, hour, minute -> onPicked(hour * 60 + minute) },
            value / 60,
            value % 60,
            true,
        ).show()
    }

    private fun moveCalendarTo(dateKey: String) {
        val date = parseDate(dateKey) ?: return
        calendarMonth.set(date.year, date.monthValue - 1, 1, 0, 0, 0)
        calendarMonth.set(Calendar.MILLISECOND, 0)
    }

    private fun parseDate(dateKey: String): LocalDate? =
        runCatching { LocalDate.parse(dateKey) }.getOrNull()

    private fun formatMinutes(minutes: Int): String =
        String.format(Locale.getDefault(), "%02d:%02d", minutes / 60, minutes % 60)

    private fun formatDateKey(key: String): String {
        val date = parseDate(key) ?: return key
        val calendar = Calendar.getInstance().apply {
            set(date.year, date.monthValue - 1, date.dayOfMonth, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return if (calendar.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)) {
            dayFormat.format(calendar.time)
        } else {
            fullDateFormat.format(calendar.time)
        }
    }

    private fun themeColor(attr: Int): Int = MaterialColors.getColor(binding.root, attr)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------- 清单（购物清单） ----------

    private fun setupChecklist() {
        binding.checklistAddButton.setOnClickListener { addChecklistFromInput() }
        binding.checklistAddInput.setOnEditorActionListener { _, actionId, event ->
            val isDone = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_UP
            if (isDone || isEnter) {
                addChecklistFromInput()
                true
            } else {
                false
            }
        }
        binding.checklistAddInput.doAfterTextChanged {
            binding.checklistAddLayout.error = null
        }
        binding.checklistClearButton.setOnClickListener { clearCheckedItems() }
    }

    private fun addChecklistFromInput() {
        val title = binding.checklistAddInput.text?.toString()?.trim().orEmpty()
        if (title.isEmpty()) {
            binding.checklistAddLayout.error = getString(R.string.checklist_title_required)
            return
        }
        checklists.add(
            ChecklistItem(
                id = UUID.randomUUID().toString(),
                title = title,
                checked = false,
                createdAt = System.currentTimeMillis(),
            ),
        )
        checklistStore.saveChecklists(checklists)
        binding.checklistAddInput.setText("")
        renderChecklists()
        AppAlert.show(binding.root, R.string.checklist_added)
    }

    private fun renderChecklists() {
        binding.checklistEmpty.visibility = if (checklists.isEmpty()) View.VISIBLE else View.GONE
        binding.checklistCard.visibility = if (checklists.isEmpty()) View.GONE else View.VISIBLE
        binding.checklistClearButton.isEnabled = checklists.any { it.checked }
        binding.checklistContainer.removeAllViews()
        checklists.forEach { item ->
            binding.checklistContainer.addView(checklistRow(item))
        }
        binding.checklistContainer.playListEntrance(seenRowIds)
    }

    private fun checklistRow(item: ChecklistItem): View {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(8), dp(6))
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_row_ripple)
        }
        val checkView = ChecklistCheckView(context).apply {
            setText(item.title)
            setChecked(item.checked, animate = false)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            )
            setPadding(dp(12), dp(10), dp(6), dp(10))
        }
        row.addView(checkView)

        val delete = ImageButton(context).apply {
            setImageResource(R.drawable.ic_delete)
            background = null
            imageTintList = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant),
            )
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            contentDescription = getString(R.string.checklist_delete)
        }
        row.addView(delete)

        row.setOnClickListener {
            item.checked = !item.checked
            checkView.setChecked(item.checked, animate = true)
            checklistStore.saveChecklists(checklists)
            binding.checklistClearButton.isEnabled = checklists.any { it.checked }
        }
        row.setOnLongClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.checklist_actions_title)
                .setItems(
                    arrayOf(
                        getString(R.string.checklist_edit),
                        getString(R.string.checklist_delete),
                    ),
                ) { _, which ->
                    if (which == 0) showChecklistEditDialog(item) else deleteChecklistItem(item)
                }
                .show()
            true
        }
        delete.setOnClickListener { deleteChecklistItem(item) }
        row.tag = "checklist:${item.id}"
        return row
    }

    private fun showChecklistEditDialog(item: ChecklistItem) {
        val input = EditText(requireContext()).apply {
            setText(item.title)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            hint = getString(R.string.checklist_add_hint)
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.checklist_edit_title)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val title = input.text?.toString()?.trim().orEmpty()
                if (title.isEmpty()) {
                    AppAlert.show(binding.root, R.string.checklist_title_required)
                    return@setPositiveButton
                }
                item.title = title
                checklistStore.saveChecklists(checklists)
                renderChecklists()
            }
            .create()
        dialog.show()
        dialog.applyPlanWindowStyle()
        input.post {
            input.requestFocus()
            val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                as InputMethodManager
            manager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun deleteChecklistItem(item: ChecklistItem) {
        checklists.removeAll { it.id == item.id }
        checklistStore.saveChecklists(checklists)
        renderChecklists()
        AppAlert.show(binding.root, R.string.checklist_deleted)
    }

    private fun clearCheckedItems() {
        if (!checklists.any { it.checked }) return
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.checklist_clear_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.checklist_clear_done) { _, _ ->
                checklists.removeAll { it.checked }
                checklistStore.saveChecklists(checklists)
                renderChecklists()
                AppAlert.show(binding.root, R.string.checklist_cleared)
            }
            .show()
    }

    // ---------- 密码本编辑器 ----------

    private fun showMemoDialog(existing: MemoItem?) {
        if (_binding == null || memoEditorDialog?.isShowing == true) return
        val dialogBinding = DialogMemoBinding.inflate(layoutInflater)
        memoEditorDialog = null
        memoEditorExistingId = existing?.id
        memoEditorClosing = false

        dialogBinding.memoDialogTitle.setText(
            if (existing == null) R.string.memo_new_title else R.string.memo_edit_title,
        )
        dialogBinding.memoTitleInput.setText(existing?.title.orEmpty())
        dialogBinding.memoAccountInput.setText(existing?.account.orEmpty())
        dialogBinding.memoPasswordInput.setText(existing?.password.orEmpty())
        dialogBinding.memoNoteInput.setText(existing?.content.orEmpty())
        dialogBinding.memoSaveStatus.setText(R.string.memo_status_editing)
        memoEditorBaseline = memoSignature(dialogBinding)

        fun markEditing() {
            dialogBinding.memoTitleLayout.error = null
            dialogBinding.memoPasswordLayout.error = null
            dialogBinding.memoSaveStatus.setText(R.string.memo_status_editing)
        }

        dialogBinding.memoTitleInput.doAfterTextChanged { markEditing() }
        dialogBinding.memoAccountInput.doAfterTextChanged { markEditing() }
        dialogBinding.memoPasswordInput.doAfterTextChanged { markEditing() }
        dialogBinding.memoNoteInput.doAfterTextChanged { markEditing() }
        dialogBinding.memoGenerateButton.setOnClickListener {
            dialogBinding.memoPasswordInput.setText(generatePassword())
            dialogBinding.memoPasswordLayout.error = null
        }

        val dialog = Dialog(requireContext())
        dialog.setContentView(dialogBinding.root)
        dialog.setCancelable(false)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        setupMemoEditorInsets(dialogBinding)
        memoEditorDialog = dialog
        dialog.setOnDismissListener {
            if (memoEditorDialog === dialog) {
                memoEditorDialog = null
                memoEditorExistingId = null
                memoEditorBaseline = ""
                memoEditorClosing = false
            }
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) requestMemoEditorClose(dialogBinding)
                true
            } else {
                false
            }
        }
        dialogBinding.memoCloseButton.setOnClickListener { requestMemoEditorClose(dialogBinding) }
        dialogBinding.memoCancelButton.setOnClickListener { requestMemoEditorClose(dialogBinding) }
        dialogBinding.memoSaveButton.setOnClickListener { saveMemoEditor(dialogBinding) }

        dialogBinding.memoScrollView.layoutParams =
            dialogBinding.memoScrollView.layoutParams.apply {
                height = (resources.displayMetrics.heightPixels * 0.68f).toInt()
            }
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        dialog.applyPlanWindowStyle(whiteBackground = false)
        ViewCompat.requestApplyInsets(dialogBinding.root)
        if (existing == null) {
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
            )
            dialogBinding.memoTitleInput.post {
                if (memoEditorDialog !== dialog || !dialog.isShowing) return@post
                dialogBinding.memoTitleInput.requestFocus()
                val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                    as InputMethodManager
                manager.showSoftInput(
                    dialogBinding.memoTitleInput,
                    InputMethodManager.SHOW_IMPLICIT,
                )
            }
        } else {
            dialogBinding.root.requestFocus()
        }
    }

    private fun setupMemoEditorInsets(dialogBinding: DialogMemoBinding) {
        val rootPaddingLeft = dialogBinding.root.paddingLeft
        val rootPaddingRight = dialogBinding.root.paddingRight
        val topPadding = dialogBinding.memoTopBar.paddingTop
        val bottomPadding = dialogBinding.memoBottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(dialogBinding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            dialogBinding.root.updatePadding(
                left = rootPaddingLeft + bars.left,
                right = rootPaddingRight + bars.right,
            )
            dialogBinding.memoTopBar.updatePadding(top = topPadding + bars.top)
            dialogBinding.memoBottomBar.updatePadding(
                bottom = bottomPadding + maxOf(bars.bottom, ime.bottom),
            )
            // 浮层弹窗：弹出键盘时同步压缩滚动区，保证底部按钮不被遮挡
            val metrics = dialogBinding.root.resources.displayMetrics
            val minScroll = (140 * metrics.density).toInt()
            dialogBinding.memoScrollView.layoutParams =
                dialogBinding.memoScrollView.layoutParams.apply {
                    height = ((metrics.heightPixels * 0.62f) - maxOf(bars.bottom, ime.bottom))
                        .toInt()
                        .coerceAtLeast(minScroll)
                }
            insets
        }
    }

    private fun memoSignature(dialogBinding: DialogMemoBinding): String = listOf(
        dialogBinding.memoTitleInput.text?.toString().orEmpty(),
        dialogBinding.memoAccountInput.text?.toString().orEmpty(),
        dialogBinding.memoPasswordInput.text?.toString().orEmpty(),
        dialogBinding.memoNoteInput.text?.toString().orEmpty(),
    ).joinToString("|") { "${it.length}:$it" }

    private fun requestMemoEditorClose(dialogBinding: DialogMemoBinding) {
        if (memoEditorClosing) return
        if (memoSignature(dialogBinding) == memoEditorBaseline) {
            dismissMemoEditor()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_unsaved_title)
            .setMessage(R.string.memo_unsaved_message)
            .setPositiveButton(R.string.memo_save_exit) { _, _ -> saveMemoEditor(dialogBinding) }
            .setNegativeButton(R.string.memo_discard_changes) { _, _ -> dismissMemoEditor() }
            .setNeutralButton(R.string.memo_continue_editing, null)
            .show()
    }

    private fun dismissMemoEditor() {
        memoEditorClosing = true
        memoEditorDialog?.dismiss()
    }

    private fun saveMemoEditor(dialogBinding: DialogMemoBinding): Boolean {
        if (memoEditorDialog == null) return false
        val title = dialogBinding.memoTitleInput.text?.toString()?.trim().orEmpty()
        val account = dialogBinding.memoAccountInput.text?.toString()?.trim().orEmpty()
        val password = dialogBinding.memoPasswordInput.text?.toString().orEmpty()
        val note = dialogBinding.memoNoteInput.text?.toString()?.trim().orEmpty()

        if (title.isEmpty()) {
            dialogBinding.memoTitleLayout.error = getString(R.string.memo_title_required)
            dialogBinding.memoTitleInput.requestFocus()
            return false
        }
        if (password.isEmpty()) {
            dialogBinding.memoPasswordLayout.error = getString(R.string.memo_password_required)
            dialogBinding.memoPasswordInput.requestFocus()
            return false
        }

        val existing = memoEditorExistingId?.let { id -> memos.firstOrNull { it.id == id } }
        val now = System.currentTimeMillis()
        if (existing == null) {
            memos.add(
                0,
                MemoItem(
                    id = UUID.randomUUID().toString(),
                    content = note,
                    createdAt = now,
                    updatedAt = now,
                    title = title,
                    account = account,
                    password = password,
                ),
            )
        } else {
            existing.title = title
            existing.account = account
            existing.password = password
            existing.content = note
            existing.updatedAt = now
        }
        recordStore.saveMemos(memos)
        memos = recordStore.loadMemos()
        renderMemos()
        dismissMemoEditor()
        hideKeyboard()
        if (_binding != null) AppAlert.show(binding.root, R.string.memo_saved)
        return true
    }

    private fun generatePassword(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#\$%&*"
        val random = SecureRandom()
        return buildString {
            repeat(16) { append(chars[random.nextInt(chars.length)]) }
        }
    }

    // ---------- 密码本列表 ----------

    private fun renderMemos() {
        val query = memoQuery.trim()
        val active = memos.filter { it.deletedAt == null }
        val list = active
            .filter { memo ->
                query.isEmpty() ||
                    memo.title.contains(query, true) ||
                    memo.account.contains(query, true) ||
                    memo.content.contains(query, true)
            }
            .sortedWith(
                compareByDescending<MemoItem> { it.pinned }.thenByDescending { it.updatedAt },
            )

        binding.memoFilterBar.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        if (query.isNotEmpty()) {
            binding.memoFilterSummary.text = getString(
                R.string.memo_filter_summary,
                list.size,
                getString(R.string.memo_filter_keyword, query),
            )
        }
        binding.memoTrashButton.text = getString(
            R.string.memo_trash_count,
            memos.count { it.deletedAt != null },
        )
        binding.memoEmpty.setText(
            if (query.isEmpty()) R.string.memo_empty else R.string.memo_no_filter_results,
        )
        binding.memoEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.memoListCard.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        binding.memoListContainer.removeAllViews()

        list.forEach { memo ->
            val row = ViewMemoItemBinding.inflate(
                layoutInflater,
                binding.memoListContainer,
                false,
            )
            row.memoTitle.text = memo.title
            row.memoAccount.text = memo.account.ifBlank { getString(R.string.memo_no_account) }
            row.memoCopyAccount.visibility = if (memo.account.isBlank()) View.GONE else View.VISIBLE

            val revealed = memo.id in revealedPasswords
            row.memoPassword.text = when {
                memo.password.isBlank() -> getString(R.string.memo_no_password)
                revealed -> memo.password
                else -> "•".repeat(memo.password.length.coerceIn(4, 12))
            }
            row.memoTogglePassword.visibility =
                if (memo.password.isBlank()) View.GONE else View.VISIBLE
            row.memoCopyPassword.visibility =
                if (memo.password.isBlank()) View.GONE else View.VISIBLE
            row.memoTogglePassword.contentDescription = getString(
                if (revealed) R.string.memo_password_hide else R.string.memo_password_show,
            )

            if (memo.content.isNotBlank()) {
                row.memoNote.text = memo.content
                row.memoNote.visibility = View.VISIBLE
            }

            row.memoTime.text = if (memo.updatedAt > memo.createdAt) {
                getString(R.string.memo_updated_at, timeFormat.format(Date(memo.updatedAt)))
            } else {
                getString(R.string.memo_created_at, timeFormat.format(Date(memo.createdAt)))
            }

            val pinTint = if (memo.pinned) {
                MaterialColors.getColor(row.root, androidx.appcompat.R.attr.colorPrimary)
            } else {
                MaterialColors.getColor(
                    row.root,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                )
            }
            row.pinMemoButton.imageTintList = android.content.res.ColorStateList.valueOf(pinTint)
            row.pinMemoButton.contentDescription = getString(
                if (memo.pinned) R.string.memo_unpin else R.string.memo_pin,
            )
            row.pinMemoButton.setOnClickListener { togglePin(memo) }

            row.memoCopyAccount.setOnClickListener { copyToClipboard(memo.account, R.string.memo_account_copied) }
            row.memoTogglePassword.setOnClickListener {
                if (revealed) revealedPasswords.remove(memo.id) else revealedPasswords.add(memo.id)
                renderMemos()
            }
            row.memoCopyPassword.setOnClickListener {
                copyToClipboard(memo.password, R.string.memo_password_copied)
            }
            row.root.setOnClickListener { showMemoDialog(memo) }
            row.deleteMemoButton.setOnClickListener { deleteMemo(memo.id) }
            attachMemoGestures(row, memo)
            row.root.tag = "memo:${memo.id}"
            binding.memoListContainer.addView(row.root)
        }
        binding.memoListContainer.playListEntrance(seenRowIds)
    }

    private fun copyToClipboard(text: String, toastRes: Int) {
        if (text.isBlank()) return
        val manager = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("password", text))
        AppAlert.show(binding.root, toastRes)
    }

    /** 密码列表手势：左滑删除，长按唤起置顶 / 删除菜单。 */
    private fun attachMemoGestures(row: ViewMemoItemBinding, memo: MemoItem) {
        val threshold = 72f * resources.displayMetrics.density
        var downX = 0f
        var swiping = false
        row.root.setOnLongClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.memo_actions_title))
                .setItems(
                    arrayOf(
                        getString(if (memo.pinned) R.string.memo_unpin else R.string.memo_pin),
                        getString(R.string.memo_delete_short),
                    ),
                ) { _, which ->
                    if (which == 0) togglePin(memo) else deleteMemo(memo.id)
                }
                .show()
            true
        }
        row.root.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    swiping = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    if (dx < -threshold / 3f) {
                        swiping = true
                        view.translationX = dx.coerceAtLeast(-threshold * 1.6f)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    if (swiping) {
                        view.cancelLongPress()
                        view.animate().translationX(0f).setDuration(150L).start()
                        if (dx < -threshold) {
                            view.post { deleteMemo(memo.id) }
                        }
                    }
                    swiping = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.animate().translationX(0f).setDuration(150L).start()
                    swiping = false
                }
            }
            false
        }
    }

    private fun togglePin(memo: MemoItem) {
        memo.pinned = !memo.pinned
        recordStore.saveMemos(memos)
        renderMemos()
        AppAlert.show(binding.root, if (memo.pinned) R.string.memo_pin else R.string.memo_unpin)
    }

    /** 软删除：移入回收站，可从回收站恢复或彻底删除。 */
    private fun deleteMemo(memoId: String) {
        val memo = memos.firstOrNull { it.id == memoId } ?: return
        memo.deletedAt = System.currentTimeMillis()
        memo.pinned = false
        recordStore.saveMemos(memos)
        renderMemos()

        AppAlert.show(binding.root, R.string.memo_moved_to_trash, R.string.undo) {
            memo.deletedAt = null
            recordStore.saveMemos(memos)
            renderMemos()
        }
    }

    /** 回收站：与其余弹窗一致的卡片式外观，支持恢复、彻底删除与清空。 */
    private fun showTrashDialog() {
        val dialogBinding = DialogMemoTrashBinding.inflate(layoutInflater)
        val danger = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorError)
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        dialogBinding.trashEmptyButton.setTextColor(danger)

        val dialog = Dialog(requireContext())
        dialog.setContentView(dialogBinding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun trashCount(): Int = memos.count { it.deletedAt != null }

        lateinit var populate: () -> Unit

        fun confirmForeverDelete(memo: MemoItem) {
            val confirm = MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.memo_delete_forever_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.memo_delete_forever) { _, _ ->
                    memos.removeAll { it.id == memo.id }
                    recordStore.saveMemos(memos)
                    renderMemos()
                    populate()
                    AppAlert.show(binding.root, R.string.memo_deleted_forever)
                }
                .create()
            confirm.setOnShowListener {
                confirm.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(danger)
            }
            confirm.show()
            confirm.applyPlanWindowStyle()
        }

        populate = {
            val trashed = memos.filter { it.deletedAt != null }
                .sortedByDescending { it.deletedAt ?: 0L }
            dialogBinding.trashCountLabel.text = getString(R.string.memo_trash_count, trashed.size)
            dialogBinding.trashListContainer.removeAllViews()
            dialogBinding.trashEmptyHint.visibility =
                if (trashed.isEmpty()) View.VISIBLE else View.GONE
            dialogBinding.trashEmptyButton.isEnabled = trashed.isNotEmpty()

            trashed.forEach { memo ->
                val item = ViewTrashItemBinding.inflate(layoutInflater)
                item.trashItemTitle.text = memo.title.ifBlank { memo.content }
                item.trashRestoreBtn.setTextColor(primary)
                item.trashDeleteBtn.setTextColor(danger)
                item.trashRestoreBtn.setOnClickListener {
                    memo.deletedAt = null
                    recordStore.saveMemos(memos)
                    renderMemos()
                    populate()
                    AppAlert.show(binding.root, R.string.memo_restored)
                }
                item.trashDeleteBtn.setOnClickListener { confirmForeverDelete(memo) }
                dialogBinding.trashListContainer.addView(item.root)
            }
        }

        populate()

        dialogBinding.trashCloseButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.trashEmptyButton.setOnClickListener {
            if (trashCount() == 0) return@setOnClickListener
            val confirm = MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.memo_empty_trash_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.memo_empty_trash) { _, _ ->
                    memos.removeAll { it.deletedAt != null }
                    recordStore.saveMemos(memos)
                    renderMemos()
                    populate()
                }
                .create()
            confirm.setOnShowListener {
                confirm.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(danger)
            }
            confirm.show()
            confirm.applyPlanWindowStyle()
        }

        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        dialog.applyPlanWindowStyle(whiteBackground = false)
    }

    private fun hideKeyboard() {
        val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
            as InputMethodManager
        manager.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (memoEditorDialog?.isShowing == true) {
            outState.putBoolean(STATE_MEMO_EDITOR_OPEN, true)
            outState.putString(STATE_MEMO_EDITOR_ID, memoEditorExistingId.orEmpty())
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        memoEditorDialog?.dismiss()
        memoEditorDialog = null
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val STATE_MEMO_EDITOR_OPEN = "memo_editor_open"
        const val STATE_MEMO_EDITOR_ID = "memo_editor_id"
        const val SEGMENT_COUNT = 3
    }
}
