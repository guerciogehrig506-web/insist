package com.example.persistence

import android.content.Context
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogAddTaskBinding
import com.example.persistence.databinding.DialogSubtaskBinding
import com.example.persistence.databinding.DialogTemplateEditBinding
import com.example.persistence.databinding.FragmentTodayBinding
import com.example.persistence.databinding.ViewHabitItemBinding
import com.example.persistence.databinding.ViewTaskItemBinding
import com.google.android.material.color.MaterialColors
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
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class TodayFragment : Fragment() {
    private var _binding: FragmentTodayBinding? = null
    private val binding get() = _binding!!
    private lateinit var taskStore: TaskStore
    private lateinit var templateStore: TemplateStore
    private var tasks = mutableListOf<TaskItem>()
    private var completedCollapsed = false
    private var batchMode = false
    private var taskQuery = ""
    private var selectedCategory: TaskCategory? = null
    private var quickAddPending = false
    private var greetingExpanded = false
    private val selectedTaskIds = mutableSetOf<String>()
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
    private val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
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
        templateStore = TemplateStore(requireContext())
        tasks = taskStore.load()

        AppSettings.applyHeaderGradient(binding.todayHeader)
        CardTouchEffect.attach(binding.todayHeader, binding.todayFireworks)
        bindHeader()
        binding.greetingText.setOnClickListener {
            greetingExpanded = !greetingExpanded
            binding.greetingText.maxLines = if (greetingExpanded) Int.MAX_VALUE else 2
        }
        setupQuickAdd()
        setupTaskFilters()
        setupBatch()
        binding.completedHeader.setOnClickListener {
            completedCollapsed = !completedCollapsed
            renderTasks()
        }
        renderTasks()
        // 首屏骨架屏：短暂占位后淡出，避免内容闪烁
        binding.skeletonContainer.visibility = View.VISIBLE
        binding.taskListContainer.visibility = View.GONE
        binding.emptyState.visibility = View.GONE
        binding.root.postDelayed({
            if (_binding == null) return@postDelayed
            binding.skeletonContainer.visibility = View.GONE
            binding.taskListContainer.visibility = View.VISIBLE
            renderTasks()
        }, 420L)
        if (quickAddPending) {
            quickAddPending = false
            binding.root.post { openQuickAddFromShortcut() }
        }
    }

    private fun setupBatch() {
        binding.batchSelectButton.setOnClickListener {
            batchMode = !batchMode
            if (!batchMode) selectedTaskIds.clear()
            updateBatchUi()
            renderTasks()
        }
        binding.batchExitButton.setOnClickListener {
            batchMode = false
            selectedTaskIds.clear()
            updateBatchUi()
            renderTasks()
        }
        binding.batchDoneButton.setOnClickListener {
            batchComplete()
        }
        binding.batchDeleteButton.setOnClickListener {
            batchDelete()
        }
        binding.batchBar.visibility = View.GONE
    }

    private fun updateBatchUi() {
        binding.batchSelectButton.setText(
            if (batchMode) R.string.batch_exit else R.string.batch_select,
        )
        binding.batchBar.visibility = if (batchMode) View.VISIBLE else View.GONE
        binding.batchCount.text = getString(R.string.batch_selected, selectedTaskIds.size)
        binding.batchDoneButton.text =
            getString(R.string.batch_done, selectedTaskIds.size)
        binding.batchDeleteButton.text =
            getString(R.string.batch_delete, selectedTaskIds.size)
    }

    private fun batchComplete() {
        if (selectedTaskIds.isEmpty()) {
            AppAlert.show(binding.root, R.string.batch_none_selected)
            return
        }
        val now = System.currentTimeMillis()
        val targets = tasks.filter { it.id in selectedTaskIds && !it.isCompleted }
        targets.forEach { task ->
            task.isCompleted = true
            task.completedAt = now
            ReminderScheduler.cancel(requireContext(), task.id)
        }
        taskStore.save(tasks)
        val count = targets.size
        selectedTaskIds.clear()
        batchMode = false
        updateBatchUi()
        renderTasks()
        AppAlert.show(binding.root, getString(R.string.batch_done, count))
    }

    private fun batchDelete() {
        if (selectedTaskIds.isEmpty()) {
            AppAlert.show(binding.root, R.string.batch_none_selected)
            return
        }
        val removed = tasks.filter { it.id in selectedTaskIds }
        removed.forEach { ReminderScheduler.cancel(requireContext(), it.id) }
        tasks.removeAll { it.id in selectedTaskIds }
        taskStore.save(tasks)
        val count = removed.size
        selectedTaskIds.clear()
        batchMode = false
        updateBatchUi()
        renderTasks()
        AppAlert.show(binding.root, getString(R.string.task_deleted))
    }

    override fun onResume() {
        super.onResume()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.post(clockRunnable)
        bindWeather()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
    }

    private fun bindHeader() {
        // 每次刷新欢迎语时回到双行收起态，点击可展开看全句
        greetingExpanded = false
        binding.greetingText.maxLines = 2
        binding.todayDate.text = SimpleDateFormat(
            "M月d日 EEEE",
            Locale.getDefault(),
        ).format(Date())

        val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 0..4 -> "夜深了，早点休息"
            in 5..7 -> "清晨好，慢慢来"
            in 8..10 -> "早上好，今天也加油"
            in 11..13 -> "中午好，记得吃饭"
            in 14..17 -> "下午好，伸个懒腰吧"
            in 18..21 -> "晚上好，今天辛苦了"
            else -> "夜深了，别太累"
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

    /** 只有用户已经授予定位权限时才读取位置并请求天气；否则保持隐藏。 */
    private fun bindWeather() {
        val ctx = context ?: return
        val granted = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            binding.todayWeather.visibility = View.GONE
            return
        }
        val root = binding.root
        binding.todayWeather.visibility = View.GONE
        Thread {
            val text = fetchLocalWeather()
            root.post {
                if (_binding == null) return@post
                binding.todayWeather.text = text.orEmpty()
                binding.todayWeather.visibility =
                    if (text.isNullOrBlank()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun fetchLocalWeather(): String? {
        val ctx = context ?: return null
        return runCatching {
            val manager = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val location = manager.getProviders(true)
                .mapNotNull { provider ->
                    runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                }
                .maxByOrNull { it.time }
                ?: return null
            val url = URL(
                "https://api.open-meteo.com/v1/forecast" +
                    "?latitude=${location.latitude}&longitude=${location.longitude}" +
                    "&current=temperature_2m,weather_code&timezone=auto",
            )
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 6000
                connection.readTimeout = 6000
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val current = JSONObject(body).getJSONObject("current")
                val temperature = current.getDouble("temperature_2m").toInt()
                val description = weatherDescription(current.getInt("weather_code"))
                "当地 · $description $temperature°"
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun weatherDescription(code: Int): String = when (code) {
        0 -> "晴"
        1 -> "大部晴朗"
        2 -> "多云"
        3 -> "阴"
        45, 48 -> "雾"
        51, 53, 55 -> "毛毛雨"
        56, 57, 66, 67 -> "冻雨"
        61, 63, 65 -> "雨"
        71, 73, 75 -> "雪"
        77 -> "雪粒"
        80, 81, 82 -> "阵雨"
        85, 86 -> "阵雪"
        95, 96, 99 -> "雷阵雨"
        else -> "天气未知"
    }

    private fun setupQuickAdd() {
        binding.addTaskButton.setOnClickListener {
            showAddTaskDialog()
        }
        binding.templateButton.setOnClickListener {
            showTemplateDialog()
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

    /** 桌面快捷方式入口；视图尚未创建时延迟到今日页就绪后打开。 */
    fun openQuickAddFromShortcut() {
        if (_binding == null) {
            quickAddPending = true
            return
        }
        binding.root.post {
            if (_binding != null) showAddTaskDialog()
        }
    }

    private fun setupTaskFilters() {
        binding.taskSearchInput.doAfterTextChanged {
            taskQuery = it?.toString().orEmpty()
            updateTaskFilterUi()
            renderTasks()
        }
        binding.taskSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.categoryFilterButton.setOnClickListener {
            showCategoryFilterDialog()
        }
        binding.filterResetButton.setOnClickListener {
            taskQuery = ""
            selectedCategory = null
            binding.taskSearchInput.setText("")
            updateTaskFilterUi()
            renderTasks()
        }
        updateTaskFilterUi()
    }

    private fun showCategoryFilterDialog() {
        val categories = listOf(
            null to getString(R.string.task_category_all),
            TaskCategory.STUDY to getString(R.string.category_study),
            TaskCategory.WORK to getString(R.string.category_work),
            TaskCategory.LIFE to getString(R.string.category_life),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.task_filter_title)
            .setSingleChoiceItems(
                categories.map { it.second }.toTypedArray(),
                categories.indexOfFirst { it.first == selectedCategory },
            ) { dialog, which ->
                selectedCategory = categories[which].first
                updateTaskFilterUi()
                renderTasks()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateTaskFilterUi() {
        val categoryLabel = when (selectedCategory) {
            TaskCategory.STUDY -> getString(R.string.category_study)
            TaskCategory.WORK -> getString(R.string.category_work)
            TaskCategory.LIFE -> getString(R.string.category_life)
            null -> getString(R.string.task_category_all)
        }
        binding.categoryFilterButton.text =
            getString(R.string.task_category_filter, categoryLabel)
        val filters = buildList {
            taskQuery.trim().takeIf { it.isNotEmpty() }?.let {
                add(getString(R.string.task_filter_query, it))
            }
            selectedCategory?.let {
                add(getString(R.string.task_filter_category, categoryLabel))
            }
        }
        binding.filterStatus.text = if (filters.isEmpty()) {
            getString(R.string.task_filter_status_all)
        } else {
            getString(R.string.task_filter_status_active, filters.joinToString(" · "))
        }
        binding.filterResetButton.visibility =
            if (filters.isEmpty()) View.GONE else View.VISIBLE
    }

    /** 任务模板：一键按预设快速新建一组待办，并支持编辑模板内容。 */
    private fun showTemplateDialog() {
        val templates = templateStore.load()
        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_App_PlanDialog)
            .setTitle(R.string.template_title)
            .setItems(templates.map { it.name }.toTypedArray()) { _, which ->
                applyTemplate(templates[which])
            }
            .setNeutralButton(R.string.template_edit) { _, _ ->
                showTemplateEditPicker()
            }
            .create()
        dialog.show()
        dialog.applyPlanWindowStyle()
    }

    private fun applyTemplate(template: TaskTemplate) {
        val now = System.currentTimeMillis()
        template.tasks.forEachIndexed { index, item ->
            tasks.add(
                TaskItem(
                    id = UUID.randomUUID().toString(),
                    title = item.title,
                    createdAt = now + index,
                    category = item.category,
                ),
            )
        }
        taskStore.save(tasks)
        renderTasks()
        AppAlert.show(
            binding.root,
            getString(R.string.template_applied, template.tasks.size),
        )
    }

    private fun showTemplateEditPicker() {
        val templates = templateStore.load()
        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_App_PlanDialog)
            .setTitle(R.string.template_edit_pick)
            .setItems(templates.map { it.name }.toTypedArray()) { _, which ->
                showTemplateEditor(templates, which)
            }
            .create()
        dialog.show()
        dialog.applyPlanWindowStyle()
    }

    private fun showTemplateEditor(templates: MutableList<TaskTemplate>, index: Int) {
        val template = templates[index]
        val dialogBinding = DialogTemplateEditBinding.inflate(layoutInflater)
        dialogBinding.templateNameInput.setText(template.name)
        dialogBinding.templateTasksInput.setText(
            template.tasks.joinToString("\n") { it.title },
        )
        dialogBinding.templateNameInput.doAfterTextChanged {
            dialogBinding.templateNameLayout.error = null
        }
        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_App_PlanDialog)
            .setTitle(R.string.template_edit_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = dialogBinding.templateNameInput.text.toString().trim()
                if (name.isEmpty()) {
                    dialogBinding.templateNameLayout.error =
                        getString(R.string.template_name_required)
                    return@setOnClickListener
                }
                val categoryByTitle = template.tasks.associate { it.title to it.category }
                val fallback = template.tasks.firstOrNull()?.category ?: TaskCategory.LIFE
                val newTasks = dialogBinding.templateTasksInput.text.toString()
                    .split("\n")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { title ->
                        TemplateTask(title, categoryByTitle[title] ?: fallback)
                    }
                if (newTasks.isEmpty()) {
                    dialogBinding.templateTasksInput.error =
                        getString(R.string.template_tasks_required)
                    return@setOnClickListener
                }
                templates[index] = TaskTemplate(name, newTasks)
                templateStore.save(templates)
                dialog.dismiss()
                AppAlert.show(binding.root, R.string.template_saved)
            }
        }
        dialog.show()
        dialog.applyPlanWindowStyle()
    }

    private fun showAddTaskDialog(existingTask: TaskItem? = null) {
        hideKeyboard()
        val dialogBinding = DialogAddTaskBinding.inflate(layoutInflater)
        dialogBinding.dialogTitle.setText(
            if (existingTask == null) R.string.add_task_details else R.string.edit_task,
        )
        dialogBinding.addButton.setText(
            if (existingTask == null) R.string.add_task else R.string.save,
        )
        val initialTitle = existingTask?.title ?: binding.taskInput.text.toString().trim()
        dialogBinding.dialogTaskTitle.setText(initialTitle)
        dialogBinding.dialogTaskTitle.setSelection(initialTitle.length)
        dialogBinding.dialogSubtaskInput.setText(
            existingTask?.subtasks?.joinToString("\n") { it.title }.orEmpty(),
        )
        dialogBinding.habitGoalInput.setText(
            existingTask
                ?.takeIf { it.isHabit && it.habitGoal > 0 }
                ?.let { "${it.habitGoal}${it.habitUnit}" }
                .orEmpty(),
        )
        dialogBinding.repeatGroup.check(
            when (existingTask?.repeatMode) {
                RepeatMode.DAILY -> R.id.repeatDailyButton
                RepeatMode.WEEKLY -> R.id.repeatWeeklyButton
                else -> R.id.repeatNoneButton
            },
        )
        dialogBinding.priorityGroup.check(
            when (existingTask?.priority) {
                TaskPriority.HIGH -> R.id.priorityHighButton
                TaskPriority.LOW -> R.id.priorityLowButton
                else -> R.id.priorityMediumButton
            },
        )
        when (existingTask?.category) {
            TaskCategory.STUDY -> dialogBinding.categoryGroup.check(R.id.categoryStudyButton)
            TaskCategory.WORK -> dialogBinding.categoryGroup.check(R.id.categoryWorkButton)
            TaskCategory.LIFE -> dialogBinding.categoryGroup.check(R.id.categoryLifeButton)
            null -> dialogBinding.categoryGroup.clearChecked()
        }

        fun updateTaskType(isHabit: Boolean) {
            dialogBinding.repeatNoneButton.isEnabled = !isHabit
            dialogBinding.repeatWeeklyButton.isEnabled = !isHabit
            dialogBinding.habitGoalLayout.visibility = if (isHabit) View.VISIBLE else View.GONE
            if (isHabit) dialogBinding.repeatGroup.check(R.id.repeatDailyButton)
        }
        dialogBinding.taskTypeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) updateTaskType(checkedId == R.id.typeHabitButton)
        }
        val initialIsHabit = existingTask?.isHabit == true
        dialogBinding.taskTypeGroup.check(
            if (initialIsHabit) R.id.typeHabitButton else R.id.typeTaskButton,
        )
        updateTaskType(initialIsHabit)

        var reminderAt = existingTask?.reminderAt
        var dueAt = existingTask?.dueAt
        dialogBinding.dueInput.setText(dueAt?.let { dateTimeFormat.format(Date(it)) }.orEmpty())
        dialogBinding.reminderInput.setText(
            reminderAt?.let { dateTimeFormat.format(Date(it)) }.orEmpty(),
        )
        dialogBinding.dueInput.doAfterTextChanged {
            if (it.isNullOrEmpty()) dueAt = null
        }
        dialogBinding.dueInput.setOnClickListener {
            showDueDateTimePicker(dueAt) { picked ->
                dueAt = picked
                dialogBinding.dueInput.setText(dateTimeFormat.format(Date(picked)))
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
        dialogBinding.dialogAiBreakdownButton.setOnClickListener {
            val title = dialogBinding.dialogTaskTitle.text.toString().trim()
            if (title.isEmpty()) {
                dialogBinding.dialogTaskTitleLayout.error = getString(R.string.task_title_required)
                return@setOnClickListener
            }
            val contextText = dueAt?.let {
                getString(R.string.task_due_at, dateTimeFormat.format(Date(it)))
            }.orEmpty()
            dialog.dismiss()
            (activity as? MainActivity)?.openAi(AiScene.TASK_BREAKDOWN, title, contextText)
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
            val (habitGoal, habitUnit) = if (isHabit) {
                parseHabitGoal(dialogBinding.habitGoalInput.text.toString())
            } else {
                0 to ""
            }
            val remainingSubtasks = existingTask?.subtasks?.toMutableList() ?: mutableListOf()
            val subtasks = dialogBinding.dialogSubtaskInput.text.toString()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { subtaskTitle ->
                    val matchIndex = remainingSubtasks.indexOfFirst { it.title == subtaskTitle }
                    if (matchIndex >= 0) {
                        remainingSubtasks.removeAt(matchIndex)
                    } else {
                        SubTask(UUID.randomUUID().toString(), subtaskTitle)
                    }
                }
            val task = existingTask?.copy(
                title = title,
                reminderAt = reminderAt,
                repeatMode = repeatMode,
                isHabit = isHabit,
                priority = priority,
                category = category,
                dueAt = dueAt,
                habitGoal = habitGoal,
                habitUnit = habitUnit,
                subtasks = subtasks,
            ) ?: TaskItem(
                id = UUID.randomUUID().toString(),
                title = title,
                createdAt = System.currentTimeMillis(),
                reminderAt = reminderAt,
                repeatMode = repeatMode,
                isHabit = isHabit,
                priority = priority,
                category = category,
                dueAt = dueAt,
                habitGoal = habitGoal,
                habitUnit = habitUnit,
                subtasks = subtasks,
            )
            if (existingTask == null) {
                tasks.add(task)
            } else {
                val index = tasks.indexOfFirst { it.id == existingTask.id }
                if (index >= 0) tasks[index] = task
                ReminderScheduler.cancel(requireContext(), existingTask.id)
            }
            taskStore.save(tasks)
            if (!task.isCompleted) ReminderScheduler.schedule(requireContext(), task)
            if (existingTask == null) {
                binding.taskInput.setText("")
                binding.taskInputLayout.error = null
            }
            renderTasks()
            dialog.dismiss()
            AppAlert.show(
                binding.root,
                when {
                    existingTask != null -> R.string.task_updated
                    isHabit -> R.string.habit_added
                    else -> R.string.task_added
                },
            )
        }
        dialog.show()
        dialog.applyPlanWindowStyle()
    }

    private fun showDueDateTimePicker(initialAt: Long? = null, onPicked: (Long) -> Unit) {
        val localInitial = initialAt?.let {
            Calendar.getInstance().apply { timeInMillis = it }
        }
        val initialDate = localInitial?.let { local ->
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(
                    local.get(Calendar.YEAR),
                    local.get(Calendar.MONTH),
                    local.get(Calendar.DAY_OF_MONTH),
                )
            }.timeInMillis
        }
        val datePicker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.task_due)
            .apply { initialDate?.let { setSelection(it) } }
            .build()
        datePicker.addOnPositiveButtonClickListener { selection ->
            val date = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = selection
            }
            val timePicker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setHour(localInitial?.get(Calendar.HOUR_OF_DAY) ?: 18)
                .setMinute(localInitial?.get(Calendar.MINUTE) ?: 0)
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

    /** 解析「8 杯」「30分钟」这类输入，返回目标数值与单位。无数字则视为普通打卡。 */
    private fun parseHabitGoal(raw: String): Pair<Int, String> {
        val text = raw.trim()
        val digits = text.takeWhile { it.isDigit() }
        if (digits.isEmpty()) return 0 to ""
        val unit = text.removePrefix(digits).trim()
        return (digits.toIntOrNull() ?: 0) to unit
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
        val allPending = tasks.filter {
            !it.isHabit && !it.isCompleted &&
                (it.generatedFromId == null || it.createdAt < tomorrow)
        }
        val allCompleted = tasks.filter {
            !it.isHabit && it.isCompleted && it.completedAt?.let { completedAt ->
                ReminderScheduler.isSameDay(completedAt, now)
            } == true
        }
        val pending = allPending
            .filter { matchesTaskFilters(it) }
            .sortedWith(
                compareBy<TaskItem> { it.dueAt ?: Long.MAX_VALUE }
                    .thenBy { it.createdAt },
            )
        val completed = allCompleted
            .filter { matchesTaskFilters(it) }
            .sortedByDescending { it.completedAt ?: it.createdAt }
        val habits = tasks.filter { it.isHabit }.sortedBy { it.createdAt }

        renderHabits(habits)

        binding.pendingCount.text = getString(R.string.task_count, pending.size)
        // 分组顺序固定，逾期任务始终自动归集到顶部。
        renderTaskGroup(
            binding.overdueGroup,
            binding.overdueGroupTitle,
            binding.overdueTaskList,
            R.string.task_group_overdue,
            pending.filter { it.dueAt?.let { dueAt -> dueAt < now } == true },
        )
        renderTaskGroup(
            binding.todayGroup,
            binding.todayGroupTitle,
            binding.todayTaskList,
            R.string.task_group_today,
            pending.filter { it.dueAt?.let { dueAt -> dueAt >= now && dueAt < tomorrow } == true },
        )
        renderTaskGroup(
            binding.laterGroup,
            binding.laterGroupTitle,
            binding.laterTaskList,
            R.string.task_group_later,
            pending.filter { it.dueAt?.let { dueAt -> dueAt >= tomorrow } == true },
        )
        renderTaskGroup(
            binding.noDateGroup,
            binding.noDateGroupTitle,
            binding.noDateTaskList,
            R.string.task_group_no_date,
            pending.filter { it.dueAt == null },
        )
        binding.emptyState.visibility = if (pending.isEmpty()) View.VISIBLE else View.GONE
        val filtersActive = taskQuery.isNotBlank() || selectedCategory != null
        binding.emptyState.setText(
            when {
                !filtersActive && completed.isEmpty() -> R.string.task_empty
                !filtersActive -> R.string.pending_empty
                completed.isEmpty() -> R.string.task_filter_empty
                else -> R.string.task_filter_pending_empty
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

        // 搜索和筛选只改变展示结果，不改变真实的今日完成度。
        val checkedHabits = habits.count { habitGoalMet(it, now) }
        val total = allPending.size + allCompleted.size + habits.size
        val completedTotal = allCompleted.size + checkedHabits
        val percent = if (total == 0) 0 else completedTotal * 100 / total
        binding.todayProgressBar.setProgressCompat(percent, true)
        binding.progressPercent.text = "$percent%"
    }

    private fun matchesTaskFilters(task: TaskItem): Boolean {
        val query = taskQuery.trim()
        return (query.isEmpty() || task.title.contains(query, ignoreCase = true)) &&
            (selectedCategory == null || task.category == selectedCategory)
    }

    private fun renderTaskGroup(
        section: View,
        titleView: TextView,
        container: ViewGroup,
        titleRes: Int,
        groupTasks: List<TaskItem>,
    ) {
        section.visibility = if (groupTasks.isEmpty()) View.GONE else View.VISIBLE
        titleView.text = getString(
            R.string.task_group_count,
            getString(titleRes),
            groupTasks.size,
        )
        container.removeAllViews()
        groupTasks.forEach { addTaskRow(container, it) }
    }

    private fun renderHabits(habits: List<TaskItem>) {
        binding.habitHeader.visibility = if (habits.isEmpty()) View.GONE else View.VISIBLE
        binding.habitCard.visibility = if (habits.isEmpty()) View.GONE else View.VISIBLE
        binding.habitCount.text = getString(R.string.task_count, habits.size)
        binding.habitListContainer.removeAllViews()

        val now = System.currentTimeMillis()
        val todayKey = dayKeyFormat.format(Date(now))
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val track = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
        )
        habits.forEach { habit ->
            val row = ViewHabitItemBinding.inflate(
                layoutInflater,
                binding.habitListContainer,
                false,
            )
            val goal = habit.habitGoal
            val threshold = if (goal > 0) goal else 1
            val todayValue = habitTodayValue(habit, todayKey, now, threshold)
            val goalMet = todayValue >= threshold
            val currentStreak = if (
                goalMet || habit.lastCheckIn?.let { isYesterday(it, now) } == true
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
                getString(R.string.habit_stats, currentStreak, habit.bestStreak),
            ).joinToString(" · ")
            row.habitStreak.text = if (goal > 0) {
                getString(R.string.habit_progress, todayValue, goal, habit.habitUnit)
            } else {
                getString(R.string.habit_streak, currentStreak)
            }
            row.checkInButton.setText(
                if (goalMet) R.string.habit_checked_today else R.string.habit_check_in,
            )
            row.checkInButton.isEnabled = !goalMet
            row.checkInButton.setOnClickListener {
                checkInHabit(habit.id)
            }
            row.deleteHabitButton.setOnClickListener {
                deleteHabit(habit.id)
            }
            renderHabitHeatmap(row.habitHeatmap, habit, now, threshold, primary, track)
            binding.habitListContainer.addView(row.root)
        }
    }

    /** 近 28 天打卡热力图：达标实心、进行中半透明、未打卡浅底。 */
    private fun renderHabitHeatmap(
        container: LinearLayout,
        habit: TaskItem,
        now: Long,
        threshold: Int,
        primary: Int,
        track: Int,
    ) {
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val cellHeight = (14 * density).toInt()
        for (offset in 27 downTo 0) {
            val day = Calendar.getInstance().apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, -offset)
            }
            val key = dayKeyFormat.format(day.time)
            val value = habit.checkIns[key] ?: 0
            val cell = View(requireContext())
            val bg = GradientDrawable().apply {
                cornerRadius = 4 * density
                setColor(if (value > 0) primary else track)
            }
            cell.background = bg
            cell.alpha = when {
                value <= 0 -> 0.35f
                value < threshold -> 0.6f
                else -> 1f
            }
            val lp = LinearLayout.LayoutParams(0, cellHeight, 1f)
            lp.marginEnd = (2 * density).toInt()
            container.addView(cell, lp)
        }
    }

    /** 兼容旧数据：无 checkIns 但今日已打卡时，按达标处理。 */
    private fun habitTodayValue(
        habit: TaskItem,
        todayKey: String,
        now: Long,
        threshold: Int,
    ): Int {
        habit.checkIns[todayKey]?.let { return it }
        val legacyChecked = habit.lastCheckIn?.let {
            ReminderScheduler.isSameDay(it, now)
        } == true
        return if (legacyChecked) threshold else 0
    }

    private fun habitGoalMet(habit: TaskItem, now: Long): Boolean {
        val todayKey = dayKeyFormat.format(Date(now))
        val threshold = if (habit.habitGoal > 0) habit.habitGoal else 1
        return habitTodayValue(habit, todayKey, now, threshold) >= threshold
    }

    private fun checkInHabit(habitId: String) {
        val habit = tasks.find { it.id == habitId && it.isHabit } ?: return
        val now = System.currentTimeMillis()
        val todayKey = dayKeyFormat.format(Date(now))
        val threshold = if (habit.habitGoal > 0) habit.habitGoal else 1
        val current = habitTodayValue(habit, todayKey, now, threshold)
        if (current >= threshold) return

        val newValue = current + 1
        habit.checkIns[todayKey] = newValue
        val goalMet = newValue >= threshold
        if (goalMet) {
            val prevKey = dayKeyFormat.format(
                Calendar.getInstance().apply {
                    timeInMillis = now
                    add(Calendar.DAY_OF_YEAR, -1)
                }.time,
            )
            val prevMet = (habit.checkIns[prevKey] ?: 0) >= threshold
            habit.streak = if (prevMet) habit.streak + 1 else 1
            if (habit.streak > habit.bestStreak) {
                habit.bestStreak = habit.streak
            }
        }
        habit.lastCheckIn = now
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
        if (goalMet) {
            AppAlert.show(binding.root, getString(R.string.habit_check_in_success, habit.streak))
        } else {
            AppAlert.show(
                binding.root,
                getString(R.string.habit_progress, newValue, habit.habitGoal, habit.habitUnit),
            )
        }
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
        row.taskCheckBox.contentDescription = getString(
            if (task.isCompleted) {
                R.string.task_checkbox_completed
            } else {
                R.string.task_checkbox_pending
            },
            task.title,
        )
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
        renderSubtasks(row, task)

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

        if (batchMode) {
            row.deleteTaskButton.visibility = View.GONE
            row.taskCheckBox.isClickable = false
            val selected = task.id in selectedTaskIds
            val primary = MaterialColors.getColor(row.root, androidx.appcompat.R.attr.colorPrimary)
            row.root.setBackgroundColor(
                if (selected) ColorUtils.setAlphaComponent(primary, 34) else Color.TRANSPARENT,
            )
            row.root.setOnClickListener {
                if (task.id in selectedTaskIds) {
                    selectedTaskIds.remove(task.id)
                } else {
                    selectedTaskIds.add(task.id)
                }
                updateBatchUi()
                renderTasks()
            }
        } else {
            row.taskCheckBox.setOnCheckedChangeListener { _, isChecked ->
                updateTaskStatus(task.id, isChecked)
            }
            row.deleteTaskButton.setOnClickListener {
                deleteTask(task.id)
            }
            attachTaskGestures(row, task)
        }
        container.addView(row.root)
    }

    private fun renderSubtasks(row: ViewTaskItemBinding, task: TaskItem) {
        row.subtaskContainer.removeAllViews()
        if (task.subtasks.isEmpty()) {
            row.subtaskContainer.visibility = View.GONE
            return
        }
        row.subtaskContainer.visibility = View.VISIBLE
        val onSurface = MaterialColors.getColor(
            row.root,
            com.google.android.material.R.attr.colorOnSurface,
        )
        val primary = MaterialColors.getColor(
            row.root,
            androidx.appcompat.R.attr.colorPrimary,
        )
        val density = resources.displayMetrics.density
        task.subtasks.forEach { sub ->
            val view = TextView(requireContext()).apply {
                text = if (sub.done) "●  ${sub.title}" else "○  ${sub.title}"
                textSize = 13f
                setTextColor(if (sub.done) onSurface else primary)
                alpha = if (sub.done) 0.55f else 1f
                paintFlags = if (sub.done) {
                    paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                }
                minHeight = (48 * density).toInt()
                setPadding(0, (4 * density).toInt(), 0, 0)
                contentDescription = getString(R.string.subtask_toggle, sub.title)
                setOnClickListener { toggleSubtask(task.id, sub.id) }
            }
            row.subtaskContainer.addView(view)
        }
    }

    private fun toggleSubtask(taskId: String, subtaskId: String) {
        val task = tasks.find { it.id == taskId } ?: return
        task.subtasks = task.subtasks.map {
            if (it.id == subtaskId) it.copy(done = !it.done) else it
        }
        taskStore.save(tasks)
        renderTasks()
    }

    /** 列表手势：左滑切换完成状态，长按唤起任务操作菜单。 */
    private fun attachTaskGestures(row: ViewTaskItemBinding, task: TaskItem) {
        val threshold = 72f * resources.displayMetrics.density
        var downX = 0f
        var swiping = false
        row.root.isClickable = true
        row.root.setOnLongClickListener {
            showTaskActions(task)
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
                            view.post { updateTaskStatus(task.id, !task.isCompleted) }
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

    private fun showTaskActions(task: TaskItem) {
        val markLabel = if (task.isCompleted) {
            getString(R.string.action_mark_undone)
        } else {
            getString(R.string.action_mark_done)
        }
        val options = arrayOf(
            getString(R.string.action_edit_task),
            getString(R.string.action_add_subtask),
            getString(R.string.action_ai_breakdown),
            markLabel,
            getString(R.string.action_delete_task),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(task.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddTaskDialog(task)
                    1 -> showAddSubtaskDialog(task)
                    2 -> openTaskBreakdown(task)
                    3 -> updateTaskStatus(task.id, !task.isCompleted)
                    else -> deleteTask(task.id)
                }
            }
            .show()
    }

    private fun openTaskBreakdown(task: TaskItem) {
        val priority = getString(
            when (task.priority) {
                TaskPriority.HIGH -> R.string.priority_high
                TaskPriority.MEDIUM -> R.string.priority_medium
                TaskPriority.LOW -> R.string.priority_low
            },
        )
        val repeat = when (task.repeatMode) {
            RepeatMode.NONE -> null
            RepeatMode.DAILY -> getString(R.string.repeat_daily)
            RepeatMode.WEEKLY -> getString(R.string.repeat_weekly)
        }
        val contextText = buildList {
            task.dueAt?.let {
                add(getString(R.string.task_due_at, dateTimeFormat.format(Date(it))))
            }
            add(getString(R.string.task_ai_context_priority, priority))
            task.category?.let {
                val category = getString(
                    when (it) {
                        TaskCategory.STUDY -> R.string.category_study
                        TaskCategory.WORK -> R.string.category_work
                        TaskCategory.LIFE -> R.string.category_life
                    },
                )
                add(getString(R.string.task_ai_context_category, category))
            }
            repeat?.let { add(getString(R.string.task_ai_context_repeat, it)) }
            if (task.subtasks.isNotEmpty()) {
                add(
                    getString(
                        R.string.task_ai_context_subtasks,
                        task.subtasks.joinToString("、") { it.title },
                    ),
                )
            }
        }.joinToString("\n")
        (activity as? MainActivity)?.openAi(AiScene.TASK_BREAKDOWN, task.title, contextText)
    }

    private fun showAddSubtaskDialog(task: TaskItem) {
        val dialogBinding = DialogSubtaskBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.action_add_subtask)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = dialogBinding.subtaskInput.text.toString().trim()
                if (title.isEmpty()) {
                    dialogBinding.subtaskInputLayout.error =
                        getString(R.string.subtask_required)
                    return@setOnClickListener
                }
                task.subtasks = task.subtasks + SubTask(
                    UUID.randomUUID().toString(),
                    title,
                )
                taskStore.save(tasks)
                dialog.dismiss()
                renderTasks()
            }
        }
        dialog.show()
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
        binding.taskSearchInput.clearFocus()
        val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
            as InputMethodManager
        manager.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        clockHandler.removeCallbacks(clockRunnable)
        _binding = null
    }
}
