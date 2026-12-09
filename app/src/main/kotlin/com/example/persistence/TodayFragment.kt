package com.example.persistence

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogAddTaskBinding
import com.example.persistence.databinding.FragmentTodayBinding
import com.example.persistence.databinding.ViewHabitItemBinding
import com.example.persistence.databinding.ViewTaskItemBinding
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class TodayFragment : Fragment() {
    private var _binding: FragmentTodayBinding? = null
    private val binding get() = _binding!!
    private lateinit var taskStore: TaskStore
    private var tasks = mutableListOf<TaskItem>()
    private var completedCollapsed = false
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
    private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            if (_binding == null) return
            binding.todayClock.text = clockFormat.format(Date())
            clockHandler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentTodayBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        taskStore = TaskStore(requireContext())
        tasks = taskStore.load()

        AppSettings.applyHeaderGradient(binding.todayHeader)
        CardTouchEffect.attach(binding.todayHeader, binding.todayFireworks)
        bindHeader()
        // 欢迎卡：环形进度使用白色系以适配渐变背景，并随机展示一句鼓励文案
        binding.todayRing.setColors(Color.parseColor("#66FFFFFF"), Color.WHITE)
        val quotes = resources.getStringArray(R.array.encouragement_quotes)
        if (quotes.isNotEmpty()) {
            binding.encouragementQuote.text = quotes[quotes.indices.random()]
        }
        setupQuickAdd()
        binding.completedHeader.setOnClickListener {
            completedCollapsed = !completedCollapsed
            renderTasks()
        }
        renderTasks()
    }

    override fun onResume() {
        super.onResume()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.post(clockRunnable)
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
    }

    private fun bindHeader() {
        binding.todayDate.text = SimpleDateFormat(
            "M月d日 EEEE",
            Locale.getDefault(),
        ).format(Date())

        val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..17 -> "下午好"
            else -> "晚上好"
        }
        val nickname = requireContext().getSharedPreferences(
            "user_profile",
            Context.MODE_PRIVATE,
        ).getString("nickname", "").orEmpty().trim()
        binding.greetingText.text = if (nickname.isEmpty()) {
            greeting
        } else {
            "$greeting，$nickname"
        }
    }

    private fun setupQuickAdd() {
        binding.addTaskButton.setOnClickListener {
            showAddTaskDialog()
        }
        binding.taskInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                showAddTaskDialog()
                true
            } else {
                false
            }
        }
        binding.taskInput.doAfterTextChanged {
            binding.taskInputLayout.error = null
        }
    }

    private fun showAddTaskDialog() {
        hideKeyboard()
        val dialogBinding = DialogAddTaskBinding.inflate(layoutInflater)
        val initialTitle = binding.taskInput.text.toString().trim()
        dialogBinding.dialogTaskTitle.setText(initialTitle)
        dialogBinding.dialogTaskTitle.setSelection(initialTitle.length)
        dialogBinding.taskTypeGroup.check(R.id.typeTaskButton)
        dialogBinding.repeatGroup.check(R.id.repeatNoneButton)
        dialogBinding.priorityGroup.check(R.id.priorityMediumButton)

        var reminderAt: Long? = null
        var dueAt: Long? = null
        dialogBinding.dueInput.doAfterTextChanged {
            if (it.isNullOrEmpty()) dueAt = null
        }
        dialogBinding.dueInput.setOnClickListener {
            showDueDateTimePicker { picked ->
                dueAt = picked
                dialogBinding.dueInput.setText(dateTimeFormat.format(Date(picked)))
            }
        }
        dialogBinding.taskTypeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val isHabit = checkedId == R.id.typeHabitButton
            dialogBinding.repeatNoneButton.isEnabled = !isHabit
            dialogBinding.repeatWeeklyButton.isEnabled = !isHabit
            if (isHabit) {
                dialogBinding.repeatGroup.check(R.id.repeatDailyButton)
            }
        }
        dialogBinding.dialogTaskTitle.doAfterTextChanged {
            dialogBinding.dialogTaskTitleLayout.error = null
        }
        dialogBinding.reminderInput.doAfterTextChanged {
            if (it.isNullOrEmpty()) reminderAt = null
        }
        dialogBinding.reminderInput.setOnClickListener {
            val initialTime = Calendar.getInstance().apply {
                timeInMillis = reminderAt ?: (System.currentTimeMillis() + 60 * 60 * 1000L)
            }
            val picker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setHour(initialTime.get(Calendar.HOUR_OF_DAY))
                .setMinute(initialTime.get(Calendar.MINUTE))
                .setTitleText(R.string.reminder_time_title)
                .build()
            picker.addOnPositiveButtonClickListener {
                val selectedAt = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, picker.hour)
                    set(Calendar.MINUTE, picker.minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= System.currentTimeMillis()) {
                        add(Calendar.DAY_OF_YEAR, 1)
                    }
                }.timeInMillis
                reminderAt = selectedAt
                dialogBinding.reminderInput.setText(dateTimeFormat.format(Date(selectedAt)))
            }
            picker.show(childFragmentManager, "task_reminder_time")
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .create()
        dialogBinding.cancelButton.setOnClickListener {
            dialog.dismiss()
        }
        dialogBinding.addButton.setOnClickListener {
            val title = dialogBinding.dialogTaskTitle.text.toString().trim()
            if (title.isEmpty()) {
                dialogBinding.dialogTaskTitleLayout.error =
                    getString(R.string.task_title_required)
                return@setOnClickListener
            }

            val isHabit = dialogBinding.taskTypeGroup.checkedButtonId == R.id.typeHabitButton
            val repeatMode = when {
                isHabit || dialogBinding.repeatGroup.checkedButtonId == R.id.repeatDailyButton ->
                    RepeatMode.DAILY
                dialogBinding.repeatGroup.checkedButtonId == R.id.repeatWeeklyButton ->
                    RepeatMode.WEEKLY
                else -> RepeatMode.NONE
            }
            val priority = when (dialogBinding.priorityGroup.checkedButtonId) {
                R.id.priorityHighButton -> TaskPriority.HIGH
                R.id.priorityLowButton -> TaskPriority.LOW
                else -> TaskPriority.MEDIUM
            }
            val category = when (dialogBinding.categoryGroup.checkedButtonId) {
                R.id.categoryStudyButton -> TaskCategory.STUDY
                R.id.categoryWorkButton -> TaskCategory.WORK
                R.id.categoryLifeButton -> TaskCategory.LIFE
                else -> null
            }
            val task = TaskItem(
                id = UUID.randomUUID().toString(),
                title = title,
                createdAt = System.currentTimeMillis(),
                reminderAt = reminderAt,
                repeatMode = repeatMode,
                isHabit = isHabit,
                priority = priority,
                category = category,
                dueAt = dueAt,
            )
            tasks.add(task)
            taskStore.save(tasks)
            ReminderScheduler.schedule(requireContext(), task)
            binding.taskInput.setText("")
            binding.taskInputLayout.error = null
            renderTasks()
            dialog.dismiss()
            AppAlert.show(binding.root, if (isHabit) R.string.habit_added else R.string.task_added)
        }
        dialog.show()
    }

    /** 先选日期再选时间，组成截止时间。 */
    private fun showDueDateTimePicker(onPicked: (Long) -> Unit) {
        val datePicker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.task_due)
            .build()
        datePicker.addOnPositiveButtonClickListener { selection ->
            val date = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = selection
            }
            val timePicker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setHour(18)
                .setMinute(0)
                .setTitleText(R.string.task_due)
                .build()
            timePicker.addOnPositiveButtonClickListener {
                val result = Calendar.getInstance().apply {
                    clear()
                    set(
                        date.get(Calendar.YEAR),
                        date.get(Calendar.MONTH),
                        date.get(Calendar.DAY_OF_MONTH),
                        timePicker.hour,
                        timePicker.minute,
                    )
                }
                onPicked(result.timeInMillis)
            }
            timePicker.show(childFragmentManager, "task_due_time")
        }
        datePicker.show(childFragmentManager, "task_due_date")
    }

    private fun renderTasks() {
        val now = System.currentTimeMillis()
        val tomorrow = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        // 逾期任务自动归集到顶部，其后按截止时间、创建时间排序
        val pending = tasks.filter {
            !it.isHabit && !it.isCompleted && it.createdAt < tomorrow
        }.sortedWith(
            compareByDescending<TaskItem> { it.dueAt != null && it.dueAt!! < now }
                .thenBy { it.dueAt ?: Long.MAX_VALUE }
                .thenBy { it.createdAt },
        )
        val completed = tasks.filter {
            !it.isHabit && it.isCompleted && it.completedAt?.let { completedAt ->
                ReminderScheduler.isSameDay(completedAt, now)
            } == true
        }.sortedByDescending { it.completedAt ?: it.createdAt }
        val habits = tasks.filter { it.isHabit }.sortedBy { it.createdAt }

        renderHabits(habits)

        binding.pendingCount.text = getString(R.string.task_count, pending.size)
        binding.taskListContainer.removeAllViews()
        pending.forEach { task ->
            addTaskRow(binding.taskListContainer, task)
        }
        binding.emptyState.visibility = if (pending.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyState.setText(
            if (pending.isEmpty() && completed.isEmpty()) {
                R.string.task_empty
            } else {
                R.string.pending_empty
            },
        )

        binding.completedHeader.visibility = if (completed.isEmpty()) View.GONE else View.VISIBLE
        binding.completedCard.visibility =
            if (completed.isEmpty() || completedCollapsed) View.GONE else View.VISIBLE
        binding.completedChevron.rotation = if (completedCollapsed) 0f else 180f
        binding.completedCount.text = getString(R.string.task_count, completed.size)
        binding.completedListContainer.removeAllViews()
        completed.forEach { task ->
            addTaskRow(binding.completedListContainer, task)
        }

        val checkedHabits = habits.count { habit ->
            habit.lastCheckIn?.let { ReminderScheduler.isSameDay(it, now) } == true
        }
        val total = pending.size + completed.size + habits.size
        val completedTotal = completed.size + checkedHabits
        val percent = if (total == 0) 0 else completedTotal * 100 / total
        binding.todayProgressBar.setProgressCompat(percent, true)
        binding.progressPercent.text = "$percent%"
        binding.todayRing.setProgress(percent / 100f)
        binding.ringPercent.text = "$percent%"
        binding.todayProgressCount.text = when {
            total == 0 -> getString(R.string.today_empty_progress)
            completedTotal == total -> getString(R.string.today_all_done)
            else -> getString(R.string.today_progress_count, completedTotal, total)
        }
    }

    private fun renderHabits(habits: List<TaskItem>) {
        binding.habitHeader.visibility = if (habits.isEmpty()) View.GONE else View.VISIBLE
        binding.habitCard.visibility = if (habits.isEmpty()) View.GONE else View.VISIBLE
        binding.habitCount.text = getString(R.string.task_count, habits.size)
        binding.habitListContainer.removeAllViews()

        val now = System.currentTimeMillis()
        habits.forEach { habit ->
            val row = ViewHabitItemBinding.inflate(
                layoutInflater,
                binding.habitListContainer,
                false,
            )
            val checkedToday = habit.lastCheckIn?.let {
                ReminderScheduler.isSameDay(it, now)
            } == true
            val currentStreak = if (
                checkedToday || habit.lastCheckIn?.let { isYesterday(it, now) } == true
            ) {
                habit.streak
            } else {
                0
            }
            val reminder = habit.reminderAt?.let {
                getString(R.string.habit_reminder_at, dateTimeFormat.format(Date(it)))
            }
            row.habitTitle.text = habit.title
            row.habitMeta.text = listOfNotNull(
                getString(R.string.repeat_daily),
                reminder,
            ).joinToString(" · ")
            row.habitStreak.text = getString(R.string.habit_streak, currentStreak)
            row.checkInButton.setText(
                if (checkedToday) R.string.habit_checked_today else R.string.habit_check_in,
            )
            row.checkInButton.isEnabled = !checkedToday
            row.checkInButton.setOnClickListener {
                checkInHabit(habit.id)
            }
            row.deleteHabitButton.setOnClickListener {
                deleteHabit(habit.id)
            }
            binding.habitListContainer.addView(row.root)
        }
    }

    private fun checkInHabit(habitId: String) {
        val habit = tasks.find { it.id == habitId && it.isHabit } ?: return
        val now = System.currentTimeMillis()
        if (habit.lastCheckIn?.let { ReminderScheduler.isSameDay(it, now) } == true) return

        habit.streak = if (habit.lastCheckIn?.let { isYesterday(it, now) } == true) {
            habit.streak + 1
        } else {
            1
        }
        habit.lastCheckIn = now
        if (habit.streak > habit.bestStreak) {
            habit.bestStreak = habit.streak
        }
        val currentReminder = habit.reminderAt
        if (
            currentReminder != null && habit.repeatMode != RepeatMode.NONE &&
            (currentReminder <= now || ReminderScheduler.isSameDay(currentReminder, now))
        ) {
            habit.reminderAt = ReminderScheduler.nextOccurrence(
                currentReminder,
                habit.repeatMode,
                now,
            )
            ReminderScheduler.schedule(requireContext(), habit)
        }
        taskStore.save(tasks)
        renderTasks()
        AppAlert.show(binding.root, getString(R.string.habit_check_in_success, habit.streak))
    }

    private fun deleteHabit(habitId: String) {
        val index = tasks.indexOfFirst { it.id == habitId && it.isHabit }
        if (index < 0) return
        val removed = tasks.removeAt(index)
        ReminderScheduler.cancel(requireContext(), removed.id)
        taskStore.save(tasks)
        renderTasks()

        AppAlert.show(binding.root, R.string.habit_deleted, R.string.undo) {
            tasks.add(index.coerceAtMost(tasks.size), removed)
            taskStore.save(tasks)
            ReminderScheduler.schedule(requireContext(), removed)
            renderTasks()
        }
    }

    private fun addTaskRow(container: ViewGroup, task: TaskItem) {
        val row = ViewTaskItemBinding.inflate(layoutInflater, container, false)
        row.taskCheckBox.isChecked = task.isCompleted
        row.taskTitle.text = task.title
        row.taskTitle.paintFlags = if (task.isCompleted) {
            row.taskTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            row.taskTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        row.taskTitle.alpha = if (task.isCompleted) 0.5f else 1f
        row.taskMeta.alpha = if (task.isCompleted) 0.6f else 1f
        val status = if (task.isCompleted) {
            getString(
                R.string.task_completed_at,
                timeFormat.format(Date(task.completedAt ?: task.createdAt)),
            )
        } else {
            getString(R.string.task_created_at, timeFormat.format(Date(task.createdAt)))
        }
        val repeat = when (task.repeatMode) {
            RepeatMode.NONE -> null
            RepeatMode.DAILY -> getString(R.string.repeat_daily)
            RepeatMode.WEEKLY -> getString(R.string.repeat_weekly)
        }
        val reminder = if (task.isCompleted) {
            null
        } else {
            task.reminderAt?.let {
                getString(R.string.task_reminder_at, dateTimeFormat.format(Date(it)))
            }
        }
        row.taskMeta.text = listOfNotNull(status, repeat, reminder).joinToString(" · ")

        val tags = buildList {
            add(
                getString(
                    when (task.priority) {
                        TaskPriority.HIGH -> R.string.priority_high
                        TaskPriority.MEDIUM -> R.string.priority_medium
                        TaskPriority.LOW -> R.string.priority_low
                    },
                ),
            )
            task.category?.let {
                add(
                    getString(
                        when (it) {
                            TaskCategory.STUDY -> R.string.category_study
                            TaskCategory.WORK -> R.string.category_work
                            TaskCategory.LIFE -> R.string.category_life
                        },
                    ),
                )
            }
            task.dueAt?.let {
                add(getString(R.string.task_due_at, dateTimeFormat.format(Date(it))))
            }
        }
        row.taskTags.text = tags.joinToString("  ·  ")
        // 逾期任务：在标签前追加「已逾期」，并以警告色高亮，弱提醒而非刺眼
        val now = System.currentTimeMillis()
        val overdue = !task.isCompleted && task.dueAt != null && task.dueAt!! < now
        if (overdue) {
            row.taskTags.text = getString(R.string.task_overdue_tag) + " · " + row.taskTags.text
            row.taskTags.setTextColor(
                ContextCompat.getColor(requireContext(), R.color.status_warning),
            )
        }

        row.taskCheckBox.setOnCheckedChangeListener { _, isChecked ->
            updateTaskStatus(task.id, isChecked)
        }
        row.deleteTaskButton.setOnClickListener {
            deleteTask(task.id)
        }
        container.addView(row.root)
    }

    private fun updateTaskStatus(taskId: String, completed: Boolean) {
        val task = tasks.find { it.id == taskId } ?: return
        val now = System.currentTimeMillis()
        task.isCompleted = completed
        task.completedAt = if (completed) now else null

        if (completed) {
            ReminderScheduler.cancel(requireContext(), task.id)
            createNextTask(task, now)?.let { nextTask ->
                tasks.add(nextTask)
                ReminderScheduler.schedule(requireContext(), nextTask)
            }
        } else {
            val generated = tasks.filter { it.generatedFromId == task.id }
            generated.forEach { ReminderScheduler.cancel(requireContext(), it.id) }
            tasks.removeAll { it.generatedFromId == task.id }
            task.reminderAt?.let {
                if (it <= now && task.repeatMode != RepeatMode.NONE) {
                    task.reminderAt = ReminderScheduler.nextOccurrence(
                        it,
                        task.repeatMode,
                        now,
                    )
                }
            }
            ReminderScheduler.schedule(requireContext(), task)
        }

        taskStore.save(tasks)
        renderTasks()

        if (completed) {
            AppAlert.show(binding.root, R.string.task_completed, R.string.undo) {
                updateTaskStatus(taskId, false)
            }
        }
    }

    private fun createNextTask(task: TaskItem, now: Long): TaskItem? {
        if (task.isHabit || task.repeatMode == RepeatMode.NONE) return null
        return TaskItem(
            id = UUID.randomUUID().toString(),
            title = task.title,
            createdAt = ReminderScheduler.nextOccurrence(task.createdAt, task.repeatMode, now),
            reminderAt = task.reminderAt?.let {
                ReminderScheduler.nextOccurrence(it, task.repeatMode, now)
            },
            repeatMode = task.repeatMode,
            generatedFromId = task.id,
            priority = task.priority,
            category = task.category,
            dueAt = task.dueAt?.let {
                ReminderScheduler.nextOccurrence(it, task.repeatMode, now)
            },
        )
    }

    private fun deleteTask(taskId: String) {
        val index = tasks.indexOfFirst { it.id == taskId }
        if (index < 0) return
        val removed = tasks.removeAt(index)
        ReminderScheduler.cancel(requireContext(), removed.id)
        taskStore.save(tasks)
        renderTasks()

        AppAlert.show(binding.root, R.string.task_deleted, R.string.undo) {
            tasks.add(index.coerceAtMost(tasks.size), removed)
            taskStore.save(tasks)
            ReminderScheduler.schedule(requireContext(), removed)
            renderTasks()
        }
    }

    private fun isYesterday(timestamp: Long, now: Long): Boolean {
        val yesterday = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        return ReminderScheduler.isSameDay(timestamp, yesterday)
    }

    private fun hideKeyboard() {
        binding.taskInput.clearFocus()
        val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
            as InputMethodManager
        manager.hideSoftInputFromWindow(binding.taskInput.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        clockHandler.removeCallbacks(clockRunnable)
        _binding = null
    }
}
