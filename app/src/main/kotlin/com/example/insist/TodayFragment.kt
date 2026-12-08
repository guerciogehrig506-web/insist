package com.example.insist

import android.content.Context
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.insist.databinding.FragmentTodayBinding
import com.example.insist.databinding.ViewTaskItemBinding
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class TodayFragment : Fragment() {
    private var _binding: FragmentTodayBinding? = null
    private val binding get() = _binding!!
    private lateinit var taskStore: TaskStore
    private var tasks = mutableListOf<TaskItem>()
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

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
        bindHeader()
        setupQuickAdd()
        renderTasks()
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
            addTask()
        }
        binding.taskInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addTask()
                true
            } else {
                false
            }
        }
        binding.taskInput.doAfterTextChanged {
            binding.taskInputLayout.error = null
        }
    }

    private fun addTask() {
        val title = binding.taskInput.text.toString().trim()
        if (title.isEmpty()) {
            binding.taskInputLayout.error = getString(R.string.task_title_required)
            return
        }

        tasks.add(
            TaskItem(
                id = UUID.randomUUID().toString(),
                title = title,
                createdAt = System.currentTimeMillis(),
            ),
        )
        taskStore.save(tasks)
        binding.taskInput.setText("")
        binding.taskInputLayout.error = null
        hideKeyboard()
        renderTasks()
        Snackbar.make(binding.root, R.string.task_added, Snackbar.LENGTH_SHORT).show()
    }

    private fun renderTasks() {
        val pending = tasks.filter { !it.isCompleted }.sortedBy { it.createdAt }
        val completed = tasks.filter { it.isCompleted }
            .sortedByDescending { it.completedAt ?: it.createdAt }

        binding.pendingCount.text = getString(R.string.task_count, pending.size)
        binding.taskListContainer.removeAllViews()
        pending.forEach { task ->
            addTaskRow(binding.taskListContainer, task)
        }
        binding.emptyState.visibility = if (pending.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyState.setText(
            if (tasks.isEmpty()) R.string.task_empty else R.string.pending_empty,
        )

        binding.completedHeader.visibility = if (completed.isEmpty()) View.GONE else View.VISIBLE
        binding.completedCard.visibility = if (completed.isEmpty()) View.GONE else View.VISIBLE
        binding.completedCount.text = getString(R.string.task_count, completed.size)
        binding.completedListContainer.removeAllViews()
        completed.forEach { task ->
            addTaskRow(binding.completedListContainer, task)
        }

        val total = tasks.size
        val percent = if (total == 0) 0 else completed.size * 100 / total
        binding.todayProgressBar.setProgressCompat(percent, true)
        binding.progressPercent.text = "$percent%"
        binding.todayProgressCount.text = when {
            total == 0 -> getString(R.string.today_empty_progress)
            completed.size == total -> getString(R.string.today_all_done)
            else -> getString(R.string.today_progress_count, completed.size, total)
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
        row.taskMeta.text = if (task.isCompleted) {
            getString(
                R.string.task_completed_at,
                timeFormat.format(Date(task.completedAt ?: task.createdAt)),
            )
        } else {
            getString(R.string.task_created_at, timeFormat.format(Date(task.createdAt)))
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
        task.isCompleted = completed
        task.completedAt = if (completed) System.currentTimeMillis() else null
        taskStore.save(tasks)
        renderTasks()

        if (completed) {
            Snackbar.make(binding.root, R.string.task_completed, Snackbar.LENGTH_LONG)
                .setAction(R.string.undo) {
                    updateTaskStatus(taskId, false)
                }
                .show()
        }
    }

    private fun deleteTask(taskId: String) {
        val index = tasks.indexOfFirst { it.id == taskId }
        if (index < 0) return
        val removed = tasks.removeAt(index)
        taskStore.save(tasks)
        renderTasks()

        Snackbar.make(binding.root, R.string.task_deleted, Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                tasks.add(index.coerceAtMost(tasks.size), removed)
                taskStore.save(tasks)
                renderTasks()
            }
            .show()
    }

    private fun hideKeyboard() {
        binding.taskInput.clearFocus()
        val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
            as InputMethodManager
        manager.hideSoftInputFromWindow(binding.taskInput.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
