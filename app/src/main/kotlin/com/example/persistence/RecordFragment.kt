package com.example.persistence

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogMemoBinding
import com.example.persistence.databinding.FragmentRecordsBinding
import com.example.persistence.databinding.ViewHistoryItemBinding
import com.example.persistence.databinding.ViewMemoItemBinding
import com.example.persistence.databinding.ViewSummaryItemBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * 记录页：密码本 + 每日总结 + 历史记录。
 * 密码本只保留最核心的「名称 / 账号 / 密码 / 备注」，去掉富文本、图片、标签、
 * 文件夹、关联等复杂格式，降低使用与维护成本。
 */
class RecordFragment : Fragment() {
    private var _binding: FragmentRecordsBinding? = null
    private val binding get() = _binding!!

    private lateinit var recordStore: RecordStore
    private lateinit var taskStore: TaskStore
    private var memos = mutableListOf<MemoItem>()
    private var tasks = mutableListOf<TaskItem>()

    private var memoQuery = ""
    private var historyQuery = ""
    private var historyFilterDate: String? = null

    private var memoEditorDialog: Dialog? = null
    private var memoEditorExistingId: String? = null
    private var memoEditorBaseline = ""
    private var memoEditorClosing = false
    private var openMemoWhenReady = false
    private val revealedPasswords = mutableSetOf<String>()

    private val moodEmojis = listOf("😄", "🙂", "😐", "😔", "🔥")
    private var selectedMood: String? = null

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
        setupHistory()
        renderMemos()
        renderSummaries()
        renderHistory()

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
        tasks = taskStore.load()
        memos = recordStore.loadMemos()
        updateSummaryHint()
        renderMemos()
        renderHistory()
    }

    private fun setupSegments() {
        binding.recordSegmentGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val target = when (checkedId) {
                R.id.segmentMemos -> binding.memoSection
                R.id.segmentSummary -> binding.summarySection
                else -> binding.historySection
            }
            showSection(target)
        }
    }

    /** 分段切换时淡入淡出，避免生硬跳转。 */
    private fun showSection(target: View) {
        val sections = listOf(binding.memoSection, binding.summarySection, binding.historySection)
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

    // ---------- 每日总结 ----------

    private fun setupSummary() {
        val todayKey = dateKeyFormat.format(Date())
        val existing = recordStore.findSummary(todayKey)
        binding.summaryInput.setText(existing?.content.orEmpty())
        selectedMood = existing?.mood
        renderMoodChips()
        val moodChips = listOf(binding.mood1, binding.mood2, binding.mood3, binding.mood4, binding.mood5)
        moodChips.forEachIndexed { index, chip ->
            chip.setOnClickListener {
                selectedMood = if (selectedMood == moodEmojis[index]) null else moodEmojis[index]
                renderMoodChips()
            }
        }
        binding.summaryInput.doAfterTextChanged {
            binding.summaryLayout.error = null
        }
        binding.saveSummaryButton.setOnClickListener { saveSummary() }
        binding.draftSummaryWithAiButton.setOnClickListener { draftSummaryWithAi() }
        updateSummaryHint()
    }

    private fun renderMoodChips() {
        val chips = listOf(binding.mood1, binding.mood2, binding.mood3, binding.mood4, binding.mood5)
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val muted = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        chips.forEachIndexed { index, chip ->
            val selected = selectedMood == moodEmojis[index]
            chip.alpha = if (selected) 1f else 0.45f
            chip.setTextColor(if (selected) primary else muted)
            chip.setBackgroundResource(if (selected) R.drawable.bg_mood_selected else 0)
        }
    }

    private fun setupHistory() {
        binding.historySearchInput.doAfterTextChanged {
            historyQuery = it?.toString().orEmpty()
            renderHistory()
        }
        binding.historyDateFilter.setOnClickListener { showHistoryDateFilter() }
        binding.exportHistoryButton.setOnClickListener { exportHistory() }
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
        recordStore.saveSummary(dateKeyFormat.format(Date()), content, selectedMood)
        binding.summaryLayout.error = null
        hideKeyboard()
        AppAlert.show(binding.root, R.string.summary_saved)
        renderSummaries()
        renderHistory()
        // 保存后清空输入与心情，避免内容一直残留缓存
        binding.summaryInput.text?.clear()
        selectedMood = null
        renderMoodChips()
    }

    private fun draftSummaryWithAi() {
        val mainActivity = activity as? MainActivity ?: return
        val todayKey = dateKeyFormat.format(Date())
        val completedToday = tasks.filter { task ->
            task.isCompleted && task.completedAt?.let {
                dateKeyFormat.format(Date(it)) == todayKey
            } == true
        }
        val contextText = buildString {
            append(getString(R.string.summary_ai_instruction))
            append('\n').append(formatDateKey(todayKey))
            append('\n').append(
                getString(R.string.summary_completed_hint, completedToday.size),
            )
            append('\n')
            if (completedToday.isEmpty()) {
                append(getString(R.string.summary_ai_no_tasks))
            } else {
                append(
                    getString(
                        R.string.summary_ai_tasks,
                        completedToday.joinToString("、") { it.title },
                    ),
                )
            }
            selectedMood?.let {
                append('\n').append(getString(R.string.summary_ai_mood, it))
            }
        }
        mainActivity.openAi(
            AiScene.REVIEW,
            binding.summaryInput.text.toString(),
            contextText,
        )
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

    // ---------- 每日总结 / 历史 ----------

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
            if (!summary.mood.isNullOrBlank()) {
                row.summaryItemMood.text = summary.mood
                row.summaryItemMood.visibility = View.VISIBLE
            } else {
                row.summaryItemMood.visibility = View.GONE
            }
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
        val keys = filteredHistoryKeys(counts.keys + summaries.keys, summaries)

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

    private fun filteredHistoryKeys(
        allKeys: Set<String>,
        summaries: Map<String, SummaryItem>,
    ): List<String> {
        val query = historyQuery.trim()
        return allKeys
            .asSequence()
            .filter { historyFilterDate == null || it == historyFilterDate }
            .filter { key ->
                if (query.isEmpty()) {
                    true
                } else {
                    val summary = summaries[key]?.content.orEmpty()
                    formatDateKey(key).contains(query, true) ||
                        summary.contains(query, true)
                }
            }
            .sortedDescending()
            .take(30)
            .toList()
    }

    private fun showHistoryDateFilter() {
        val options = arrayOf(
            getString(R.string.history_filter_all),
            getString(R.string.history_filter_pick),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.history_filter_title)
            .setItems(options) { _, which ->
                if (which == 0) {
                    historyFilterDate = null
                    binding.historyDateFilter.setText(R.string.history_filter_all)
                    renderHistory()
                } else {
                    val picker = MaterialDatePicker.Builder.datePicker()
                        .setTitleText(R.string.history_filter_title)
                        .build()
                    picker.addOnPositiveButtonClickListener { selection ->
                        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                            timeInMillis = selection
                        }
                        historyFilterDate = String.format(
                            Locale.getDefault(),
                            "%04d-%02d-%02d",
                            calendar.get(Calendar.YEAR),
                            calendar.get(Calendar.MONTH) + 1,
                            calendar.get(Calendar.DAY_OF_MONTH),
                        )
                        binding.historyDateFilter.text = formatDateKey(historyFilterDate!!)
                        renderHistory()
                    }
                    picker.show(childFragmentManager, "history_filter_date")
                }
            }
            .show()
    }

    private fun exportHistory() {
        val counts = mutableMapOf<String, Int>()
        tasks.filter { it.isCompleted && it.completedAt != null }.forEach { task ->
            val key = dateKeyFormat.format(Date(task.completedAt!!))
            counts[key] = (counts[key] ?: 0) + 1
        }
        val summaries = recordStore.loadSummaries()
            .filter { it.content.isNotBlank() }
            .associateBy { it.dateKey }
        val keys = filteredHistoryKeys(counts.keys + summaries.keys, summaries)
        if (keys.isEmpty()) {
            AppAlert.show(binding.root, R.string.history_export_empty)
            return
        }
        val text = buildString {
            keys.forEach { key ->
                append(formatDateKey(key)).append('\n')
                append(getString(R.string.history_completed, counts[key] ?: 0)).append('\n')
                val summary = summaries[key]?.content?.trim()
                if (!summary.isNullOrEmpty()) {
                    append(summary).append('\n')
                }
                append('\n')
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.history_export_subject))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, getString(R.string.history_export)))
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
