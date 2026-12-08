package com.example.insist

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.insist.databinding.DialogMemoBinding
import com.example.insist.databinding.FragmentRecordsBinding
import com.example.insist.databinding.ViewHistoryItemBinding
import com.example.insist.databinding.ViewMemoItemBinding
import com.example.insist.databinding.ViewSummaryItemBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class RecordFragment : Fragment() {
    private var _binding: FragmentRecordsBinding? = null
    private val binding get() = _binding!!

    private lateinit var recordStore: RecordStore
    private lateinit var taskStore: TaskStore
    private var memos = mutableListOf<MemoItem>()
    private var tasks = mutableListOf<TaskItem>()

    private val dateKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("M月d日 EEEE", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())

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
        taskStore = TaskStore(requireContext())
        memos = recordStore.loadMemos()
        tasks = taskStore.load()

        binding.summaryDate.text = dayFormat.format(Date())
        setupSegments()
        setupMemos()
        setupSummary()
        renderMemos()
        renderSummaries()
        renderHistory()
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null) return
        tasks = taskStore.load()
        updateSummaryHint()
        renderHistory()
    }

    private fun setupSegments() {
        binding.recordSegmentGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            binding.memoSection.visibility =
                if (checkedId == R.id.segmentMemos) View.VISIBLE else View.GONE
            binding.summarySection.visibility =
                if (checkedId == R.id.segmentSummary) View.VISIBLE else View.GONE
            binding.historySection.visibility =
                if (checkedId == R.id.segmentHistory) View.VISIBLE else View.GONE
        }
    }

    private fun setupMemos() {
        binding.addMemoButton.setOnClickListener {
            showMemoDialog(null)
        }
    }

    private fun setupSummary() {
        val todayKey = dateKeyFormat.format(Date())
        binding.summaryInput.setText(recordStore.findSummary(todayKey)?.content.orEmpty())
        binding.summaryInput.doAfterTextChanged {
            binding.summaryLayout.error = null
        }
        binding.saveSummaryButton.setOnClickListener {
            saveSummary()
        }
        updateSummaryHint()
    }

    private fun updateSummaryHint() {
        val todayKey = dateKeyFormat.format(Date())
        val completedToday = tasks.count { task ->
            task.isCompleted && task.completedAt?.let {
                dateKeyFormat.format(Date(it)) == todayKey
            } == true
        }
        binding.summaryHint.text = getString(R.string.summary_completed_hint, completedToday)
    }

    private fun saveSummary() {
        val content = binding.summaryInput.text.toString().trim()
        if (content.isEmpty()) {
            binding.summaryLayout.error = getString(R.string.summary_required)
            return
        }
        recordStore.saveSummary(dateKeyFormat.format(Date()), content)
        binding.summaryLayout.error = null
        hideKeyboard()
        Snackbar.make(binding.root, R.string.summary_saved, Snackbar.LENGTH_SHORT).show()
        renderSummaries()
        renderHistory()
    }

    private fun showMemoDialog(existing: MemoItem?) {
        val dialogBinding = DialogMemoBinding.inflate(layoutInflater)
        dialogBinding.memoDialogTitle.setText(
            if (existing == null) R.string.memo_new_title else R.string.memo_edit_title,
        )
        val initial = existing?.content.orEmpty()
        dialogBinding.memoInput.setText(initial)
        dialogBinding.memoInput.setSelection(initial.length)
        dialogBinding.memoInput.doAfterTextChanged {
            dialogBinding.memoInputLayout.error = null
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .create()
        dialogBinding.memoCancelButton.setOnClickListener {
            dialog.dismiss()
        }
        dialogBinding.memoSaveButton.setOnClickListener {
            val content = dialogBinding.memoInput.text.toString().trim()
            if (content.isEmpty()) {
                dialogBinding.memoInputLayout.error = getString(R.string.memo_content_required)
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            if (existing == null) {
                memos.add(
                    0,
                    MemoItem(
                        id = UUID.randomUUID().toString(),
                        content = content,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                existing.content = content
                existing.updatedAt = now
            }
            recordStore.saveMemos(memos)
            memos = recordStore.loadMemos()
            renderMemos()
            dialog.dismiss()
            hideKeyboard()
            Snackbar.make(binding.root, R.string.memo_saved, Snackbar.LENGTH_SHORT).show()
        }
        dialog.show()
    }

    private fun renderMemos() {
        binding.memoEmpty.visibility = if (memos.isEmpty()) View.VISIBLE else View.GONE
        binding.memoListCard.visibility = if (memos.isEmpty()) View.GONE else View.VISIBLE
        binding.memoListContainer.removeAllViews()

        memos.forEach { memo ->
            val row = ViewMemoItemBinding.inflate(
                layoutInflater,
                binding.memoListContainer,
                false,
            )
            row.memoContent.text = memo.content
            row.memoTime.text = if (memo.updatedAt > memo.createdAt) {
                getString(R.string.memo_updated_at, timeFormat.format(Date(memo.updatedAt)))
            } else {
                getString(R.string.memo_created_at, timeFormat.format(Date(memo.createdAt)))
            }
            row.root.setOnClickListener {
                showMemoDialog(memo)
            }
            row.deleteMemoButton.setOnClickListener {
                deleteMemo(memo.id)
            }
            binding.memoListContainer.addView(row.root)
        }
    }

    private fun deleteMemo(memoId: String) {
        val index = memos.indexOfFirst { it.id == memoId }
        if (index < 0) return
        val removed = memos.removeAt(index)
        recordStore.saveMemos(memos)
        renderMemos()

        Snackbar.make(binding.root, R.string.memo_deleted, Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                memos.add(index.coerceAtMost(memos.size), removed)
                recordStore.saveMemos(memos)
                renderMemos()
            }
            .show()
    }

    private fun renderSummaries() {
        val summaries = recordStore.loadSummaries().filter { it.content.isNotBlank() }
        binding.summaryEmpty.visibility = if (summaries.isEmpty()) View.VISIBLE else View.GONE
        binding.summaryListCard.visibility = if (summaries.isEmpty()) View.GONE else View.VISIBLE
        binding.summaryListContainer.removeAllViews()

        summaries.take(10).forEach { summary ->
            val row = ViewSummaryItemBinding.inflate(
                layoutInflater,
                binding.summaryListContainer,
                false,
            )
            row.summaryItemDate.text = formatDateKey(summary.dateKey)
            row.summaryItemContent.text = summary.content
            binding.summaryListContainer.addView(row.root)
        }
    }

    private fun renderHistory() {
        val counts = mutableMapOf<String, Int>()
        tasks.filter { it.isCompleted && it.completedAt != null }.forEach { task ->
            val key = dateKeyFormat.format(Date(task.completedAt!!))
            counts[key] = (counts[key] ?: 0) + 1
        }
        val summaries = recordStore.loadSummaries()
            .filter { it.content.isNotBlank() }
            .associateBy { it.dateKey }
        val keys = (counts.keys + summaries.keys).sortedDescending().take(30)

        binding.historyEmpty.visibility = if (keys.isEmpty()) View.VISIBLE else View.GONE
        binding.historyCard.visibility = if (keys.isEmpty()) View.GONE else View.VISIBLE
        binding.historyContainer.removeAllViews()

        keys.forEach { key ->
            val row = ViewHistoryItemBinding.inflate(
                layoutInflater,
                binding.historyContainer,
                false,
            )
            row.historyDate.text = formatDateKey(key)
            row.historyCount.text = getString(R.string.history_completed, counts[key] ?: 0)
            val summary = summaries[key]?.content?.trim()
            row.historySummary.text = if (summary.isNullOrEmpty()) {
                getString(R.string.history_no_summary)
            } else {
                getString(R.string.history_summary_prefix, summary)
            }
            binding.historyContainer.addView(row.root)
        }
    }

    private fun formatDateKey(key: String): String {
        val date = runCatching { dateKeyFormat.parse(key) }.getOrNull() ?: return key
        return dayFormat.format(date)
    }

    private fun hideKeyboard() {
        val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
            as InputMethodManager
        manager.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
