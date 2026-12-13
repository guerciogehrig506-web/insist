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
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogMemoBinding
import com.example.persistence.databinding.FragmentRecordsBinding
import com.example.persistence.databinding.ViewMemoItemBinding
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
    private var memos = mutableListOf<MemoItem>()
    private var schedules = mutableListOf<ScheduleItem>()
    private var countdowns = mutableListOf<CountdownItem>()

    private var memoQuery = ""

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
        memos = recordStore.loadMemos()
        schedules = calendarStore.loadSchedules()
        countdowns = calendarStore.loadCountdowns()

        setupSegments()
        setupMemos()
        setupCalendar()
        renderMemos()
        renderCalendar()
        renderSchedules()
        renderCountdowns()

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
        memos = recordStore.loadMemos()
        schedules = calendarStore.loadSchedules()
        countdowns = calendarStore.loadCountdowns()
        renderMemos()
        renderCalendar()
        renderSchedules()
        renderCountdowns()
    }

    private fun setupSegments() {
        binding.recordSegmentGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val target = when (checkedId) {
                R.id.segmentMemos -> binding.memoSection
                else -> binding.calendarSection
            }
            showSection(target)
        }
    }

    /** 分段切换时淡入淡出，避免生硬跳转。 */
    private fun showSection(target: View) {
        val sections = listOf(binding.memoSection, binding.calendarSection)
        sections.forEach { section ->
            section.animate().cancel()
            if (section === target) {
                if (section.visibility != View.VISIBLE) {
                    section.alpha = 0f
                    section.visibility = View.VISIBLE
                }
                section.animate().alpha(1f).setDuration(200L).start()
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
        }
        binding.calendarNextMonth.setOnClickListener {
            calendarMonth.add(Calendar.MONTH, 1)
            moveSelectionIntoMonth()
            renderCalendar()
            renderSchedules()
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

        row.contentDescription = "${item.title}，$daysText"
        row.setOnClickListener { showCountdownDialog(item) }
        row.setOnLongClickListener {
            confirmDeleteCountdown(item)
            true
        }
        return row
    }

    private fun showScheduleDialog(existing: ScheduleItem?) {
        if (_binding == null) return
        val b = DialogCalendarEditorBinding.inflate(layoutInflater)
        b.calendarDialogTitle.setText(
            if (existing == null) R.string.schedule_new_title else R.string.schedule_edit_title,
        )
        b.calendarSaveStatus.setText(R.string.memo_status_editing)
        b.calendarTitleLayout.hint = getString(R.string.schedule_title_hint)
        b.calendarNoteLayout.hint = getString(R.string.schedule_note_hint)
        b.calendarTitleInput.setText(existing?.title.orEmpty())
        b.calendarDateInput.setText(existing?.dateKey ?: selectedDateKey)
        b.calendarNoteInput.setText(existing?.note.orEmpty())
        b.calendarAllDayRow.visibility = View.VISIBLE
        b.calendarTimeLayout.visibility = View.VISIBLE
        var timeMinutes = existing?.timeMinutes
        b.calendarAllDay.isChecked = timeMinutes == null
        b.calendarTimeInput.setText(timeMinutes?.let(::formatMinutes).orEmpty())
        b.calendarTimeInput.isEnabled = timeMinutes != null
        b.calendarAllDay.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                timeMinutes = null
                b.calendarTimeInput.setText("")
                b.calendarTimeInput.isEnabled = false
            } else {
                val next = timeMinutes ?: (9 * 60)
                timeMinutes = next
                b.calendarTimeInput.setText(formatMinutes(next))
                b.calendarTimeInput.isEnabled = true
            }
        }
        b.calendarDateInput.setOnClickListener {
            pickDate(b.calendarDateInput.text.toString()) { picked ->
                b.calendarDateInput.setText(picked)
            }
        }
        b.calendarTimeInput.setOnClickListener {
            pickTime(timeMinutes) { picked ->
                timeMinutes = picked
                b.calendarTimeInput.setText(formatMinutes(picked))
            }
        }
        b.calendarTitleInput.doAfterTextChanged { b.calendarTitleLayout.error = null }
        lateinit var dialog: Dialog
        dialog = buildCalendarEditorDialog(b) {
            val title = b.calendarTitleInput.text.toString().trim()
            if (title.isEmpty()) {
                b.calendarTitleLayout.error = getString(R.string.schedule_required)
                return@buildCalendarEditorDialog
            }
            val dateKey = b.calendarDateInput.text.toString().trim()
            if (parseDate(dateKey) == null) {
                b.calendarDateLayout.error = getString(R.string.countdown_target_date)
                return@buildCalendarEditorDialog
            }
            val note = b.calendarNoteInput.text.toString().trim()
            val resolvedTime = if (b.calendarAllDay.isChecked) null else timeMinutes
            if (existing == null) {
                schedules.add(
                    ScheduleItem(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        dateKey = dateKey,
                        timeMinutes = resolvedTime,
                        note = note,
                    ),
                )
            } else {
                existing.title = title
                existing.dateKey = dateKey
                existing.timeMinutes = resolvedTime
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
        dialog.show()
        b.calendarTitleInput.post {
            b.calendarTitleInput.requestFocus()
            val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                as InputMethodManager
            manager.showSoftInput(b.calendarTitleInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun showCountdownDialog(existing: CountdownItem?) {
        if (_binding == null) return
        val b = DialogCalendarEditorBinding.inflate(layoutInflater)
        b.calendarDialogTitle.setText(
            if (existing == null) R.string.countdown_new_title else R.string.countdown_edit_title,
        )
        b.calendarSaveStatus.setText(R.string.memo_status_editing)
        b.calendarTitleLayout.hint = getString(R.string.countdown_title_hint)
        b.calendarNoteLayout.hint = getString(R.string.countdown_note_hint)
        b.calendarTitleInput.setText(existing?.title.orEmpty())
        b.calendarDateInput.setText(existing?.dateKey ?: selectedDateKey)
        b.calendarNoteInput.setText(existing?.note.orEmpty())
        b.calendarAllDayRow.visibility = View.GONE
        b.calendarTimeLayout.visibility = View.GONE
        b.calendarDateInput.setOnClickListener {
            pickDate(b.calendarDateInput.text.toString()) { picked ->
                b.calendarDateInput.setText(picked)
            }
        }
        b.calendarTitleInput.doAfterTextChanged { b.calendarTitleLayout.error = null }
        lateinit var dialog: Dialog
        dialog = buildCalendarEditorDialog(b) {
            val title = b.calendarTitleInput.text.toString().trim()
            if (title.isEmpty()) {
                b.calendarTitleLayout.error = getString(R.string.countdown_required)
                return@buildCalendarEditorDialog
            }
            val dateKey = b.calendarDateInput.text.toString().trim()
            if (parseDate(dateKey) == null) {
                b.calendarDateLayout.error = getString(R.string.countdown_target_date)
                return@buildCalendarEditorDialog
            }
            val note = b.calendarNoteInput.text.toString().trim()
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
        dialog.show()
        b.calendarTitleInput.post {
            b.calendarTitleInput.requestFocus()
            val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                as InputMethodManager
            manager.showSoftInput(b.calendarTitleInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun buildCalendarEditorDialog(
        binding: DialogCalendarEditorBinding,
        onSave: () -> Unit,
    ): Dialog {
        val dialog = Dialog(requireContext())
        dialog.setContentView(binding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        setupCalendarEditorInsets(binding)
        binding.calendarCloseButton.setOnClickListener { dialog.dismiss() }
        binding.calendarCancelButton.setOnClickListener { dialog.dismiss() }
        binding.calendarSaveButton.setOnClickListener { onSave() }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            dialog.applyPlanWindowStyle(whiteBackground = false)
            ViewCompat.requestApplyInsets(binding.root)
        }
        return dialog
    }

    private fun setupCalendarEditorInsets(binding: DialogCalendarEditorBinding) {
        val rootPaddingLeft = binding.root.paddingLeft
        val rootPaddingRight = binding.root.paddingRight
        val topPadding = binding.calendarTopBar.paddingTop
        val bottomPadding = binding.calendarBottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            binding.root.updatePadding(
                left = rootPaddingLeft + bars.left,
                right = rootPaddingRight + bars.right,
            )
            binding.calendarTopBar.updatePadding(top = topPadding + bars.top)
            binding.calendarBottomBar.updatePadding(
                bottom = bottomPadding + maxOf(bars.bottom, ime.bottom),
            )
            val metrics = binding.root.resources.displayMetrics
            val minScroll = (140 * metrics.density).toInt()
            binding.calendarScrollView.layoutParams =
                binding.calendarScrollView.layoutParams.apply {
                    height = ((metrics.heightPixels * 0.62f) - maxOf(bars.bottom, ime.bottom))
                        .toInt()
                        .coerceAtLeast(minScroll)
                }
            insets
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
            binding.memoListContainer.addView(row.root)
        }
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

    /** 回收站：列出已删除条目，支持恢复、彻底删除与清空。 */
    private fun showTrashDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val danger = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorError)
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(requireContext()).apply { addView(container) }

        fun actionButton(text: String, color: Int, onClick: () -> Unit): TextView =
            TextView(requireContext()).apply {
                this.text = text
                setTextColor(color)
                textSize = 14f
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener { onClick() }
            }

        fun populate() {
            container.removeAllViews()
            val trashed = memos.filter { it.deletedAt != null }
                .sortedByDescending { it.deletedAt ?: 0L }
            if (trashed.isEmpty()) {
                container.addView(TextView(requireContext()).apply {
                    text = getString(R.string.memo_trash_empty)
                    setTextColor(onSurfaceVariant)
                    setPadding(dp(4), dp(20), dp(4), dp(20))
                })
                return
            }
            trashed.forEach { memo ->
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(requireContext()).apply {
                    text = memo.title.ifBlank { memo.content }
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(
                        MaterialColors.getColor(
                            binding.root,
                            com.google.android.material.R.attr.colorOnSurface,
                        ),
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                })
                row.addView(actionButton(getString(R.string.memo_restore), primary) {
                    memo.deletedAt = null
                    recordStore.saveMemos(memos)
                    renderMemos()
                    populate()
                    AppAlert.show(binding.root, R.string.memo_restored)
                })
                row.addView(actionButton(getString(R.string.memo_delete_forever), danger) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setMessage(R.string.memo_empty_trash_confirm)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.memo_delete_forever) { _, _ ->
                            memos.removeAll { it.id == memo.id }
                            recordStore.saveMemos(memos)
                            renderMemos()
                            populate()
                            AppAlert.show(binding.root, R.string.memo_deleted_forever)
                        }
                        .show()
                })
                container.addView(row)
            }
            container.addView(actionButton(getString(R.string.memo_empty_trash), danger) {
                MaterialAlertDialogBuilder(requireContext())
                    .setMessage(R.string.memo_empty_trash_confirm)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.memo_empty_trash) { _, _ ->
                        memos.removeAll { it.deletedAt != null }
                        recordStore.saveMemos(memos)
                        renderMemos()
                        populate()
                    }
                    .show()
            }.apply { setPadding(dp(4), dp(16), dp(4), dp(8)) })
        }

        populate()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_trash_title)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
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
    }
}
