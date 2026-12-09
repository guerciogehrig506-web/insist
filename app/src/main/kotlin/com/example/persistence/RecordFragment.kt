package com.example.persistence

import android.app.Activity
import android.app.Dialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Html
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.DialogMemoBinding
import com.example.persistence.databinding.DialogMemoPasswordBinding
import com.example.persistence.databinding.FragmentRecordsBinding
import com.example.persistence.databinding.ViewHistoryItemBinding
import com.example.persistence.databinding.ViewMemoItemBinding
import com.example.persistence.databinding.ViewSummaryItemBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class RecordFragment : Fragment() {
    private var _binding: FragmentRecordsBinding? = null
    private val binding get() = _binding!!

    private lateinit var recordStore: RecordStore
    private lateinit var taskStore: TaskStore
    private lateinit var memoDraftStore: MemoDraftStore
    private var memos = mutableListOf<MemoItem>()
    private var tasks = mutableListOf<TaskItem>()

    private var memoQuery = ""
    private var selectedTag = ""
    private var historyQuery = ""
    private var historyFilterDate: String? = null

    private var memoImagePickerBinding: DialogMemoBinding? = null
    private var memoEditorDialog: Dialog? = null
    private var memoEditorExistingId: String? = null
    private var memoEditorBaseline = ""
    private var memoEditorClosing = false
    private var openMemoWhenReady = false
    private var pendingMemoImages = mutableListOf<String>()
    private var pendingCropIndex = -1
    private var memoLocked = false
    private var memoPasswordHash = ""
    private var selectedFolder = ""
    private var memoLinkedDate: String? = null
    private var memoLinkedTaskId: String? = null
    private val memoDraftHandler = Handler(Looper.getMainLooper())
    private val memoDraftSaveRunnable = Runnable { persistMemoDraft() }

    private val moodEmojis = listOf("😄", "🙂", "😐", "😔", "🔥")
    private var selectedMood: String? = null

    private val dateKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("M月d日 EEEE", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())

    /** 相册多选：一次最多追加到 6 张图片。 */
    private val memoImagePicker = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val dialogBinding = memoImagePickerBinding ?: return@registerForActivityResult
        val room = (MAX_MEMO_IMAGES - pendingMemoImages.size).coerceAtLeast(0)
        uris.take(room).forEach { uri ->
            copyImageToFiles(uri)?.let { pendingMemoImages.add(it) }
        }
        renderMemoImages(dialogBinding)
    }

    private val memoCropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val bytes = result.data?.getByteArrayExtra(AvatarCropActivity.EXTRA_AVATAR)
            ?: return@registerForActivityResult
        val index = pendingCropIndex
        if (index < 0 || index >= pendingMemoImages.size) return@registerForActivityResult
        val file = File(requireContext().filesDir, "memo_${UUID.randomUUID()}.jpg")
        runCatching { file.writeBytes(bytes) }.onSuccess {
            pendingMemoImages[index] = file.absolutePath
            memoImagePickerBinding?.let { renderMemoImages(it) }
        }
    }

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
        memoDraftStore = MemoDraftStore(requireContext())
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

    override fun onPause() {
        if (memoImagePickerBinding != null) persistMemoDraft(showStatus = false)
        super.onPause()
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
        binding.addMemoButton.setOnClickListener {
            openMemoEditor()
        }
        binding.memoTrashButton.setOnClickListener {
            showTrashDialog()
        }
        binding.memoSearchInput.doAfterTextChanged {
            memoQuery = it?.toString().orEmpty()
            renderMemos()
        }
        binding.memoResetFilters.setOnClickListener {
            selectedFolder = ""
            selectedTag = ""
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
        binding.saveSummaryButton.setOnClickListener {
            saveSummary()
        }
        binding.draftSummaryWithAiButton.setOnClickListener {
            draftSummaryWithAi()
        }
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

    private fun showMemoDialog(existing: MemoItem?) {
        if (_binding == null || memoEditorDialog?.isShowing == true) return
        val dialogBinding = DialogMemoBinding.inflate(layoutInflater)
        memoImagePickerBinding = dialogBinding
        memoEditorDialog = null
        memoEditorExistingId = existing?.id
        memoEditorClosing = false
        pendingMemoImages = existing?.imagePaths?.toMutableList() ?: mutableListOf()
        pendingCropIndex = -1
        memoLocked = existing?.locked ?: false
        memoPasswordHash = existing?.passwordHash.orEmpty()
        memoLinkedDate = existing?.linkedDate
        memoLinkedTaskId = existing?.linkedTaskId

        dialogBinding.memoDialogTitle.setText(
            if (existing == null) R.string.memo_new_title else R.string.memo_edit_title,
        )
        val html = existing?.richHtml.orEmpty()
        if (html.isNotBlank()) {
            dialogBinding.memoInput.setText(Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY))
        } else {
            dialogBinding.memoInput.setText(existing?.content.orEmpty())
        }
        dialogBinding.memoTagsInput.setText(existing?.tags?.joinToString("，").orEmpty())
        dialogBinding.memoFolderInput.setText(existing?.folder.orEmpty())
        updateMemoLinkLabel(dialogBinding)
        renderMemoImages(dialogBinding)
        updateLockButton(dialogBinding)
        memoEditorBaseline = memoContentSignature(snapshotMemoDraft(dialogBinding))

        val draft = memoDraftStore.load(existing?.id)
        if (draft != null) {
            pendingMemoImages = draft.imagePaths.toMutableList()
            memoLocked = draft.locked
            memoPasswordHash = draft.passwordHash
            memoLinkedDate = draft.linkedDate
            memoLinkedTaskId = draft.linkedTaskId
            if (draft.richHtml.isNotBlank()) {
                dialogBinding.memoInput.setText(
                    Html.fromHtml(draft.richHtml, Html.FROM_HTML_MODE_LEGACY),
                )
            } else {
                dialogBinding.memoInput.setText(draft.content)
            }
            dialogBinding.memoTagsInput.setText(draft.tagsText)
            dialogBinding.memoFolderInput.setText(draft.folder)
            updateMemoLinkLabel(dialogBinding)
            renderMemoImages(dialogBinding)
            updateLockButton(dialogBinding)
            dialogBinding.memoSaveStatus.setText(R.string.memo_status_draft_restored)
        } else {
            dialogBinding.memoSaveStatus.setText(R.string.memo_status_editing)
        }
        val textLength = dialogBinding.memoInput.text?.length ?: 0
        val selectionStart = draft?.selectionStart?.takeIf { it >= 0 } ?: textLength
        val selectionEnd = draft?.selectionEnd?.takeIf { it >= 0 } ?: selectionStart
        dialogBinding.memoInput.setSelection(
            selectionStart.coerceIn(0, textLength),
            selectionEnd.coerceIn(0, textLength),
        )
        updateMemoPropertiesSummary(dialogBinding)

        dialogBinding.memoInput.doAfterTextChanged {
            dialogBinding.memoInputLayout.error = null
            scheduleMemoDraftSave(dialogBinding)
        }
        dialogBinding.memoTagsInput.doAfterTextChanged {
            updateMemoPropertiesSummary(dialogBinding)
            scheduleMemoDraftSave(dialogBinding)
        }
        dialogBinding.memoFolderInput.doAfterTextChanged {
            updateMemoPropertiesSummary(dialogBinding)
            scheduleMemoDraftSave(dialogBinding)
        }
        dialogBinding.memoScrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            scheduleMemoDraftSave(dialogBinding, markEditing = false)
        }

        dialogBinding.memoBold.setOnClickListener {
            applySpan(dialogBinding, StyleSpan(Typeface.BOLD))
        }
        dialogBinding.memoItalic.setOnClickListener {
            applySpan(dialogBinding, StyleSpan(Typeface.ITALIC))
        }
        dialogBinding.memoUnderline.setOnClickListener {
            applySpan(dialogBinding, UnderlineSpan())
        }
        dialogBinding.memoList.setOnClickListener {
            prefixSelectedLines(dialogBinding.memoInput, "• ")
        }
        dialogBinding.memoQuote.setOnClickListener {
            prefixSelectedLines(dialogBinding.memoInput, "▎ ")
        }
        dialogBinding.memoCode.setOnClickListener {
            prefixSelectedLines(dialogBinding.memoInput, "    ")
        }
        dialogBinding.memoAiPolish.setOnClickListener {
            polishMemoWithAi(dialogBinding)
        }
        dialogBinding.memoImageButton.setOnClickListener {
            memoImagePicker.launch("image/*")
        }
        dialogBinding.memoLinkButton.setOnClickListener {
            showMemoLinkDialog(dialogBinding)
        }
        dialogBinding.memoLockButton.setOnClickListener {
            toggleMemoLock(dialogBinding)
        }
        dialogBinding.memoExportImage.setOnClickListener {
            exportMemoImage(dialogBinding)
        }
        dialogBinding.memoExportPdf.setOnClickListener {
            exportMemoPdf(dialogBinding)
        }

        var propertiesExpanded = false
        dialogBinding.memoPropertiesToggle.setOnClickListener {
            propertiesExpanded = !propertiesExpanded
            dialogBinding.memoPropertiesContent.visibility =
                if (propertiesExpanded) View.VISIBLE else View.GONE
            dialogBinding.memoPropertiesSummary.visibility =
                if (propertiesExpanded) View.GONE else View.VISIBLE
            dialogBinding.memoPropertiesToggle.setText(
                if (propertiesExpanded) {
                    R.string.memo_properties_hide
                } else {
                    R.string.memo_properties_show
                },
            )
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
            memoDraftHandler.removeCallbacks(memoDraftSaveRunnable)
            if (memoImagePickerBinding === dialogBinding) {
                memoImagePickerBinding = null
                memoEditorDialog = null
                memoEditorExistingId = null
                memoEditorBaseline = ""
                memoEditorClosing = false
                pendingMemoImages = mutableListOf()
                pendingCropIndex = -1
                memoLinkedDate = null
                memoLinkedTaskId = null
            }
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) requestMemoEditorClose()
                true
            } else {
                false
            }
        }
        dialogBinding.memoCloseButton.setOnClickListener { requestMemoEditorClose() }
        dialogBinding.memoCancelButton.setOnClickListener { requestMemoEditorClose() }
        dialogBinding.memoSaveButton.setOnClickListener { saveMemoEditor(dialogBinding) }

        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        ViewCompat.requestApplyInsets(dialogBinding.root)
        if (existing == null) {
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
            )
            dialogBinding.memoInput.post {
                if (memoImagePickerBinding !== dialogBinding || !dialog.isShowing) {
                    return@post
                }
                dialogBinding.memoInput.requestFocus()
                val manager = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                    as InputMethodManager
                manager.showSoftInput(dialogBinding.memoInput, InputMethodManager.SHOW_IMPLICIT)
            }
        } else {
            dialogBinding.root.requestFocus()
        }
        if (draft != null && draft.scrollY > 0) {
            dialogBinding.memoScrollView.post {
                if (memoImagePickerBinding === dialogBinding) {
                    dialogBinding.memoScrollView.scrollTo(0, draft.scrollY)
                }
            }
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
            insets
        }
    }

    private fun snapshotMemoDraft(dialogBinding: DialogMemoBinding): MemoDraft {
        val editable = dialogBinding.memoInput.text
        val content = editable?.toString().orEmpty()
        val textLength = content.length
        return MemoDraft(
            content = content,
            richHtml = editable?.let {
                Html.toHtml(
                    SpannableString(it),
                    Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE,
                )
            }.orEmpty(),
            tagsText = dialogBinding.memoTagsInput.text.toString(),
            folder = dialogBinding.memoFolderInput.text.toString(),
            imagePaths = pendingMemoImages.toList(),
            linkedDate = memoLinkedDate,
            linkedTaskId = memoLinkedTaskId,
            locked = memoLocked,
            passwordHash = memoPasswordHash,
            selectionStart = dialogBinding.memoInput.selectionStart.coerceIn(0, textLength),
            selectionEnd = dialogBinding.memoInput.selectionEnd.coerceIn(0, textLength),
            scrollY = dialogBinding.memoScrollView.scrollY.coerceAtLeast(0),
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun memoContentSignature(draft: MemoDraft): String = listOf(
        draft.content,
        draft.richHtml,
        draft.tagsText,
        draft.folder,
        draft.imagePaths.joinToString("\u001F"),
        draft.linkedDate.orEmpty(),
        draft.linkedTaskId.orEmpty(),
        draft.locked.toString(),
        draft.passwordHash,
    ).joinToString("|") { "${it.length}:$it" }

    private fun memoEditorIsDirty(dialogBinding: DialogMemoBinding): Boolean =
        memoContentSignature(snapshotMemoDraft(dialogBinding)) != memoEditorBaseline

    private fun scheduleMemoDraftSave(
        dialogBinding: DialogMemoBinding,
        markEditing: Boolean = true,
    ) {
        if (memoImagePickerBinding !== dialogBinding ||
            memoEditorDialog == null ||
            memoEditorClosing
        ) {
            return
        }
        if (markEditing) dialogBinding.memoSaveStatus.setText(R.string.memo_status_editing)
        memoDraftHandler.removeCallbacks(memoDraftSaveRunnable)
        memoDraftHandler.postDelayed(memoDraftSaveRunnable, DRAFT_SAVE_DELAY_MS)
    }

    private fun persistMemoDraft(showStatus: Boolean = true): Boolean {
        val dialogBinding = memoImagePickerBinding ?: return false
        memoDraftHandler.removeCallbacks(memoDraftSaveRunnable)
        if (memoEditorClosing) return false
        val draft = snapshotMemoDraft(dialogBinding)
        if (memoContentSignature(draft) == memoEditorBaseline) {
            memoDraftStore.clear(memoEditorExistingId)
            if (showStatus) dialogBinding.memoSaveStatus.setText(R.string.memo_status_editing)
            return true
        }
        val saved = memoDraftStore.save(memoEditorExistingId, draft)
        if (showStatus) {
            dialogBinding.memoSaveStatus.setText(
                if (saved) {
                    R.string.memo_status_draft_saved
                } else {
                    R.string.memo_status_draft_failed
                },
            )
        }
        return saved
    }

    private fun dismissMemoEditor(clearDraft: Boolean) {
        val memoId = memoEditorExistingId
        memoDraftHandler.removeCallbacks(memoDraftSaveRunnable)
        if (clearDraft && ::memoDraftStore.isInitialized) memoDraftStore.clear(memoId)
        memoEditorClosing = true
        memoEditorDialog?.dismiss()
    }

    private fun requestMemoEditorClose() {
        val dialogBinding = memoImagePickerBinding ?: return
        if (!memoEditorIsDirty(dialogBinding)) {
            dismissMemoEditor(clearDraft = true)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_unsaved_title)
            .setMessage(R.string.memo_unsaved_message)
            .setPositiveButton(R.string.memo_save_exit) { _, _ ->
                saveMemoEditor(dialogBinding)
            }
            .setNegativeButton(R.string.memo_discard_changes) { _, _ ->
                dismissMemoEditor(clearDraft = true)
            }
            .setNeutralButton(R.string.memo_continue_editing, null)
            .show()
    }

    private fun saveMemoEditor(dialogBinding: DialogMemoBinding): Boolean {
        if (memoImagePickerBinding !== dialogBinding) return false
        val draft = snapshotMemoDraft(dialogBinding)
        val plain = draft.content.trim()
        if (plain.isEmpty()) {
            dialogBinding.memoInputLayout.error = getString(R.string.memo_content_required)
            dialogBinding.memoInput.requestFocus()
            dialogBinding.memoScrollView.smoothScrollTo(0, 0)
            return false
        }
        val tags = draft.tagsText
            .split(",", "，", ";", "；")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val existing = memoEditorExistingId?.let { id -> memos.firstOrNull { it.id == id } }
        val now = System.currentTimeMillis()
        if (existing == null) {
            memos.add(
                0,
                MemoItem(
                    id = UUID.randomUUID().toString(),
                    content = plain,
                    createdAt = now,
                    updatedAt = now,
                    richHtml = draft.richHtml,
                    tags = tags,
                    imagePaths = draft.imagePaths,
                    linkedDate = draft.linkedDate,
                    linkedTaskId = draft.linkedTaskId,
                    folder = draft.folder.trim(),
                    locked = draft.locked,
                    passwordHash = draft.passwordHash,
                ),
            )
        } else {
            existing.content = plain
            existing.updatedAt = now
            existing.richHtml = draft.richHtml
            existing.tags = tags
            existing.imagePaths = draft.imagePaths
            existing.linkedDate = draft.linkedDate
            existing.linkedTaskId = draft.linkedTaskId
            existing.folder = draft.folder.trim()
            existing.locked = draft.locked
            existing.passwordHash = draft.passwordHash
        }
        recordStore.saveMemos(memos)
        memos = recordStore.loadMemos()
        renderMemos()
        dismissMemoEditor(clearDraft = true)
        hideKeyboard()
        if (_binding != null) AppAlert.show(binding.root, R.string.memo_saved)
        return true
    }

    private fun polishMemoWithAi(dialogBinding: DialogMemoBinding) {
        val mainActivity = activity as? MainActivity ?: return
        val fullText = dialogBinding.memoInput.text?.toString().orEmpty()
        val rawStart = dialogBinding.memoInput.selectionStart
        val rawEnd = dialogBinding.memoInput.selectionEnd
        val hasSelection = rawStart >= 0 && rawEnd > rawStart
        val sourceText = if (hasSelection) {
            fullText.substring(
                rawStart.coerceAtMost(fullText.length),
                rawEnd.coerceAtMost(fullText.length),
            )
        } else {
            fullText
        }
        if (sourceText.isBlank()) {
            dialogBinding.memoInputLayout.error = getString(R.string.memo_content_required)
            return
        }
        val contextText = getString(
            if (hasSelection) {
                R.string.memo_ai_context_selection
            } else {
                R.string.memo_ai_context_full
            },
        )
        val memoId = memoEditorExistingId
        persistMemoDraft()
        dismissMemoEditor(clearDraft = false)
        mainActivity.openAi(
            scene = AiScene.MEMO_POLISH,
            sourceText = sourceText,
            contextText = contextText,
            memoTargetEnabled = true,
            memoId = memoId,
            selectionStart = if (hasSelection) rawStart else -1,
            selectionEnd = if (hasSelection) rawEnd else -1,
            memoFullText = fullText,
        )
    }

    private fun updateMemoPropertiesSummary(dialogBinding: DialogMemoBinding) {
        val parts = mutableListOf<String>()
        if (pendingMemoImages.isNotEmpty()) {
            parts.add(getString(R.string.memo_properties_images, pendingMemoImages.size))
        }
        val tags = dialogBinding.memoTagsInput.text.toString().trim()
        if (tags.isNotEmpty()) parts.add(getString(R.string.memo_properties_tags, tags))
        val folder = dialogBinding.memoFolderInput.text.toString().trim()
        if (folder.isNotEmpty()) parts.add(getString(R.string.memo_folder_tag, folder))
        when {
            memoLinkedDate != null -> parts.add(
                getString(R.string.memo_linked_date, formatDateKey(memoLinkedDate!!)),
            )
            memoLinkedTaskId != null -> parts.add(
                getString(R.string.memo_linked_task, taskTitle(memoLinkedTaskId!!)),
            )
        }
        if (memoLocked) parts.add(getString(R.string.memo_lock_on))
        dialogBinding.memoPropertiesSummary.text = if (parts.isEmpty()) {
            getString(R.string.memo_properties_empty)
        } else {
            parts.joinToString(" · ")
        }
    }

    private fun renderMemoImages(dialogBinding: DialogMemoBinding) {
        val container = dialogBinding.memoImageContainer
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val size = (84 * density).toInt()
        pendingMemoImages.forEachIndexed { index, path ->
            val frame = FrameLayout(requireContext())
            val image = ImageView(requireContext()).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_rounded_image)
                setImageBitmap(decodeMemoImage(path))
                contentDescription = getString(R.string.memo_image_crop_hint)
                setOnClickListener {
                    pendingCropIndex = index
                    val intent = Intent(requireContext(), AvatarCropActivity::class.java)
                        .setData(Uri.fromFile(File(path)))
                    memoCropLauncher.launch(intent)
                }
                setOnLongClickListener {
                    pendingMemoImages.removeAt(index)
                    renderMemoImages(dialogBinding)
                    true
                }
            }
            frame.addView(
                image,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            val lp = LinearLayout.LayoutParams(size, size)
            lp.marginEnd = (10 * density).toInt()
            container.addView(frame, lp)
        }
        updateMemoPropertiesSummary(dialogBinding)
        scheduleMemoDraftSave(dialogBinding)
    }

    private fun updateLockButton(dialogBinding: DialogMemoBinding) {
        dialogBinding.memoLockButton.text = getString(
            if (memoLocked) R.string.memo_lock_on else R.string.memo_lock,
        )
        updateMemoPropertiesSummary(dialogBinding)
        scheduleMemoDraftSave(dialogBinding)
    }

    private fun toggleMemoLock(dialogBinding: DialogMemoBinding) {
        if (memoLocked) {
            showMemoPasswordDialog(R.string.memo_unlock_title) { password ->
                if (hashPassword(password) == memoPasswordHash) {
                    memoLocked = false
                    memoPasswordHash = ""
                    updateLockButton(dialogBinding)
                    true
                } else {
                    false
                }
            }
        } else {
            showMemoPasswordDialog(R.string.memo_set_password_title) { password ->
                memoLocked = true
                memoPasswordHash = hashPassword(password)
                updateLockButton(dialogBinding)
                true
            }
        }
    }

    private fun showMemoPasswordDialog(
        titleRes: Int,
        onConfirmed: (String) -> Boolean,
    ) {
        val passwordBinding = DialogMemoPasswordBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(titleRes)
            .setView(passwordBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = passwordBinding.passwordInput.text.toString()
                if (password.length < 4) {
                    passwordBinding.passwordLayout.error =
                        getString(R.string.memo_password_short)
                    return@setOnClickListener
                }
                if (onConfirmed(password)) {
                    dialog.dismiss()
                } else {
                    passwordBinding.passwordLayout.error =
                        getString(R.string.memo_password_wrong)
                }
            }
        }
        dialog.show()
    }

    private fun hashPassword(password: String): String = MessageDigest.getInstance("SHA-256")
        .digest(password.toByteArray())
        .joinToString("") { String.format(Locale.getDefault(), "%02x", it.toInt() and 0xFF) }

    private fun exportMemoImage(dialogBinding: DialogMemoBinding) {
        val text = dialogBinding.memoInput.text.toString().trim()
        if (text.isEmpty()) {
            dialogBinding.memoInputLayout.error = getString(R.string.memo_content_required)
            return
        }
        val fileName = suggestedMemoFileName("png")
        confirmMemoExport(fileName, R.string.memo_export_location_image) {
            AppAlert.show(dialogBinding.root, "正在后台导出图片…")
            Thread {
                val saved = runCatching { saveMemoBitmap(text, fileName) }.isSuccess
                dialogBinding.root.post {
                    if (memoImagePickerBinding === dialogBinding) {
                        AppAlert.show(
                            dialogBinding.root,
                            if (saved) R.string.memo_export_image_saved else R.string.memo_export_failed,
                        )
                    }
                }
            }.start()
        }
    }

    private fun exportMemoPdf(dialogBinding: DialogMemoBinding) {
        val text = dialogBinding.memoInput.text.toString().trim()
        if (text.isEmpty()) {
            dialogBinding.memoInputLayout.error = getString(R.string.memo_content_required)
            return
        }
        val fileName = suggestedMemoFileName("pdf")
        confirmMemoExport(fileName, R.string.memo_export_location_pdf) {
            AppAlert.show(dialogBinding.root, "正在后台导出 PDF…")
            Thread {
                val saved = runCatching { saveMemoPdf(text, fileName) }.isSuccess
                dialogBinding.root.post {
                    if (memoImagePickerBinding === dialogBinding) {
                        AppAlert.show(
                            dialogBinding.root,
                            if (saved) R.string.memo_export_pdf_saved else R.string.memo_export_failed,
                        )
                    }
                }
            }.start()
        }
    }

    private fun suggestedMemoFileName(extension: String): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return "memo_$timestamp.$extension"
    }

    private fun confirmMemoExport(fileName: String, locationRes: Int, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_export_confirm_title)
            .setMessage(
                getString(
                    R.string.memo_export_confirm_message,
                    fileName,
                    getString(locationRes),
                ),
            )
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.memo_export_action) { _, _ -> onConfirm() }
            .show()
    }

    private fun saveMemoBitmap(text: String, fileName: String) {
        val width = 1080
        val padding = 72
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 56f
            color = Color.parseColor("#EA580C")
            isFakeBoldText = true
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 30f
            color = Color.parseColor("#8A817A")
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 40f
            color = Color.parseColor("#1C1917")
        }
        val bodyLayout = StaticLayout.Builder.obtain(
            text,
            0,
            text.length,
            bodyPaint,
            width - padding * 2,
        ).setLineSpacing(14f, 1f).setIncludePad(true).build()
        val height = (220 + bodyLayout.height + padding).coerceAtLeast(640)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#FFFBF3"))
        canvas.drawText(
            getString(R.string.memo_export_title),
            padding.toFloat(),
            110f,
            titlePaint,
        )
        canvas.drawText(
            timeFormat.format(Date()),
            padding.toFloat(),
            158f,
            metaPaint,
        )
        canvas.save()
        canvas.translate(padding.toFloat(), 210f)
        bodyLayout.draw(canvas)
        canvas.restore()

        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                fileName,
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/persistence",
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = requireContext().contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values,
        ) ?: error("insert image failed")
        val output = requireContext().contentResolver.openOutputStream(uri)
            ?: error("open image output failed")
        output.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        requireContext().contentResolver.update(uri, values, null, null)
        bitmap.recycle()
    }

    private fun saveMemoPdf(text: String, fileName: String) {
        val pageWidth = 595
        val pageHeight = 842
        val document = PdfDocument()
        try {
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 20f
                color = Color.parseColor("#EA580C")
                isFakeBoldText = true
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 10f
                color = Color.parseColor("#8A817A")
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 13f
                color = Color.BLACK
            }
            val bodyLayout = StaticLayout.Builder.obtain(
                text,
                0,
                text.length,
                bodyPaint,
                pageWidth - 96,
            ).setLineSpacing(6f, 1f).build()
            val bodyTop = 124f
            val bodyBottom = pageHeight - 60f
            var firstLine = 0
            var pageNumber = 1
            while (firstLine < bodyLayout.lineCount) {
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create(),
                )
                val canvas = page.canvas
                canvas.drawText(getString(R.string.memo_export_title), 48f, 72f, titlePaint)
                canvas.drawText(timeFormat.format(Date()), 48f, 96f, metaPaint)

                val firstLineTop = bodyLayout.getLineTop(firstLine)
                var endLine = firstLine
                while (endLine < bodyLayout.lineCount) {
                    val lineBottom = bodyTop +
                        (bodyLayout.getLineBottom(endLine) - firstLineTop)
                    if (lineBottom > bodyBottom && endLine > firstLine) break
                    endLine++
                }
                canvas.save()
                canvas.clipRect(48f, bodyTop, pageWidth - 48f, bodyBottom)
                canvas.translate(48f, bodyTop - firstLineTop)
                bodyLayout.draw(canvas)
                canvas.restore()
                canvas.drawText(
                    getString(R.string.memo_export_page, pageNumber),
                    pageWidth - 92f,
                    pageHeight - 28f,
                    metaPaint,
                )
                document.finishPage(page)
                firstLine = endLine
                pageNumber++
            }

            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/persistence",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = requireContext().contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values,
            ) ?: error("insert pdf failed")
            val output = requireContext().contentResolver.openOutputStream(uri)
                ?: error("open pdf output failed")
            output.use { document.writeTo(it) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            requireContext().contentResolver.update(uri, values, null, null)
        } finally {
            document.close()
        }
    }

    private fun applySpan(dialogBinding: DialogMemoBinding, span: Any) {
        val edit = dialogBinding.memoInput
        val text = edit.text ?: return
        val start = edit.selectionStart
        val end = edit.selectionEnd
        if (start < 0 || end <= start) {
            AppAlert.show(dialogBinding.root, R.string.memo_select_text_first)
            return
        }
        val spannable = text as Spannable
        spannable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        edit.setText(spannable)
        edit.setSelection(end)
    }

    /** 为选中区域所在的每一行添加前缀（列表/引用/代码块），纯文本前缀可随 Html 正常往返。 */
    private fun prefixSelectedLines(edit: TextInputEditText, prefix: String) {
        val text = edit.text ?: return
        val layout = edit.layout ?: return
        var start = edit.selectionStart.coerceAtLeast(0)
        var end = edit.selectionEnd.coerceAtLeast(0)
        if (start > end) {
            val tmp = start
            start = end
            end = tmp
        }
        val startLine = layout.getLineForOffset(start)
        val endLine = layout.getLineForOffset(end)
        for (line in endLine downTo startLine) {
            text.insert(layout.getLineStart(line), prefix)
        }
    }

    private fun showMemoLinkDialog(dialogBinding: DialogMemoBinding) {
        val options = arrayOf(
            getString(R.string.memo_link_none),
            getString(R.string.memo_link_date),
            getString(R.string.memo_link_task),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_link)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        memoLinkedDate = null
                        memoLinkedTaskId = null
                        updateMemoLinkLabel(dialogBinding)
                    }
                    1 -> showMemoDatePicker(dialogBinding)
                    2 -> showMemoTaskPicker(dialogBinding)
                }
            }
            .show()
    }

    private fun showMemoDatePicker(dialogBinding: DialogMemoBinding) {
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.memo_link_date)
            .build()
        picker.addOnPositiveButtonClickListener { selection ->
            val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = selection
            }
            memoLinkedDate = String.format(
                Locale.getDefault(),
                "%04d-%02d-%02d",
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH),
            )
            memoLinkedTaskId = null
            updateMemoLinkLabel(dialogBinding)
        }
        picker.show(childFragmentManager, "memo_link_date")
    }

    private fun showMemoTaskPicker(dialogBinding: DialogMemoBinding) {
        val candidates = tasks.filter { !it.isHabit }
        if (candidates.isEmpty()) {
            AppAlert.show(dialogBinding.root, R.string.memo_link_no_task)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_link_task)
            .setItems(candidates.map { it.title }.toTypedArray()) { _, which ->
                memoLinkedTaskId = candidates[which].id
                memoLinkedDate = null
                updateMemoLinkLabel(dialogBinding)
            }
            .show()
    }

    private fun updateMemoLinkLabel(dialogBinding: DialogMemoBinding) {
        dialogBinding.memoLinkButton.text = when {
            memoLinkedDate != null ->
                getString(R.string.memo_linked_date, formatDateKey(memoLinkedDate!!))
            memoLinkedTaskId != null ->
                getString(R.string.memo_linked_task, taskTitle(memoLinkedTaskId!!))
            else -> getString(R.string.memo_link_none)
        }
        updateMemoPropertiesSummary(dialogBinding)
        scheduleMemoDraftSave(dialogBinding)
    }

    private fun taskTitle(taskId: String): String =
        tasks.firstOrNull { it.id == taskId }?.title
            ?: getString(R.string.memo_link_task_missing)

    private fun renderMemos() {
        val query = memoQuery.trim()
        val active = memos.filter { it.deletedAt == null }
        val folders = active.map { it.folder }.filter { it.isNotBlank() }.distinct()
        val tags = active.flatMap { it.tags }.filter { it.isNotBlank() }.distinct()
        if (selectedFolder.isNotEmpty() && selectedFolder !in folders) selectedFolder = ""
        if (selectedTag.isNotEmpty() && selectedTag !in tags) selectedTag = ""
        val list = active
            .filter { selectedFolder.isEmpty() || it.folder == selectedFolder }
            .filter { selectedTag.isEmpty() || selectedTag in it.tags }
            .filter { memo ->
                query.isEmpty() ||
                    memo.content.contains(query, true) ||
                    memo.folder.contains(query, true) ||
                    memo.tags.any { it.contains(query, true) }
            }
            .sortedWith(
                compareByDescending<MemoItem> { it.pinned }.thenByDescending { it.updatedAt },
            )
        val activeFilters = buildList {
            if (selectedTag.isNotEmpty()) {
                add(getString(R.string.memo_filter_tag, selectedTag))
            }
            if (selectedFolder.isNotEmpty()) {
                add(getString(R.string.memo_filter_folder, selectedFolder))
            }
            if (query.isNotEmpty()) add(getString(R.string.memo_filter_keyword, query))
        }
        binding.memoFilterBar.visibility =
            if (activeFilters.isEmpty()) View.GONE else View.VISIBLE
        if (activeFilters.isNotEmpty()) {
            binding.memoFilterSummary.text = getString(
                R.string.memo_filter_summary,
                list.size,
                activeFilters.joinToString(" · "),
            )
        }
        binding.memoTrashButton.text = getString(
            R.string.memo_trash_count,
            memos.count { it.deletedAt != null },
        )
        binding.memoEmpty.setText(
            if (activeFilters.isEmpty()) R.string.memo_empty else R.string.memo_no_filter_results,
        )
        renderFolderChips(folders)
        renderTagChips(tags)
        binding.memoEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.memoListCard.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        binding.memoListContainer.removeAllViews()

        list.forEach { memo ->
            val row = ViewMemoItemBinding.inflate(
                layoutInflater,
                binding.memoListContainer,
                false,
            )
            if (memo.locked) {
                row.memoContent.text = getString(R.string.memo_locked_preview)
            } else {
                row.memoContent.text = if (memo.richHtml.isBlank()) {
                    memo.content
                } else {
                    Html.fromHtml(memo.richHtml, Html.FROM_HTML_MODE_LEGACY)
                }
            }
            val previewImage = memo.imagePaths.firstOrNull()
            if (!memo.locked && !previewImage.isNullOrBlank()) {
                decodeMemoImage(previewImage)?.let { bitmap ->
                    row.memoImage.setImageBitmap(bitmap)
                    row.memoImage.visibility = View.VISIBLE
                }
            }
            if (!memo.locked && memo.tags.isNotEmpty()) {
                row.memoTags.text = getString(
                    R.string.memo_tag_prefix,
                    memo.tags.joinToString(" · "),
                )
                row.memoTags.visibility = View.VISIBLE
            }
            val link = when {
                memo.locked -> null
                memo.linkedDate != null ->
                    getString(R.string.memo_linked_date, formatDateKey(memo.linkedDate!!))
                memo.linkedTaskId != null ->
                    getString(R.string.memo_linked_task, taskTitle(memo.linkedTaskId!!))
                else -> null
            }
            if (link != null) {
                row.memoLink.text = link
                row.memoLink.visibility = View.VISIBLE
            }
            val folderLabel = memo.folder.takeIf { it.isNotBlank() }?.let {
                getString(R.string.memo_folder_tag, it)
            }
            row.memoTime.text = buildString {
                append(
                    if (memo.updatedAt > memo.createdAt) {
                        getString(
                            R.string.memo_updated_at,
                            timeFormat.format(Date(memo.updatedAt)),
                        )
                    } else {
                        getString(
                            R.string.memo_created_at,
                            timeFormat.format(Date(memo.createdAt)),
                        )
                    },
                )
                if (folderLabel != null) append(" · ").append(folderLabel)
            }
            val pinTint = if (memo.pinned) {
                MaterialColors.getColor(row.root, androidx.appcompat.R.attr.colorPrimary)
            } else {
                MaterialColors.getColor(
                    row.root,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                )
            }
            row.pinMemoButton.imageTintList = ColorStateList.valueOf(pinTint)
            row.pinMemoButton.contentDescription = getString(
                if (memo.pinned) R.string.memo_unpin else R.string.memo_pin,
            )
            row.pinMemoButton.setOnClickListener {
                togglePin(memo)
            }
            row.root.setOnClickListener {
                if (memo.locked) {
                    showMemoPasswordDialog(R.string.memo_unlock_title) { password ->
                        if (hashPassword(password) == memo.passwordHash) {
                            showMemoDialog(memo)
                            true
                        } else {
                            false
                        }
                    }
                } else {
                    showMemoDialog(memo)
                }
            }
            row.deleteMemoButton.setOnClickListener {
                deleteMemo(memo.id)
            }
            attachMemoGestures(row, memo)
            binding.memoListContainer.addView(row.root)
        }
    }

    /** 备忘列表手势：左滑删除，长按唤起置顶 / 删除菜单。 */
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

    private fun renderFolderChips(folders: List<String>) {
        renderMemoFilterChips(
            binding.memoFolderChips,
            folders,
            selectedFolder,
            getString(R.string.memo_folder_all),
        ) { value ->
            selectedFolder = value
            renderMemos()
        }
    }

    private fun renderTagChips(tags: List<String>) {
        renderMemoFilterChips(
            binding.memoTagChips,
            tags,
            selectedTag,
            getString(R.string.memo_tag_all),
        ) { value ->
            selectedTag = value
            renderMemos()
        }
    }

    private fun renderMemoFilterChips(
        container: LinearLayout,
        values: List<String>,
        selectedValue: String,
        allLabel: String,
        onSelected: (String) -> Unit,
    ) {
        container.removeAllViews()
        container.visibility = if (values.isEmpty()) View.GONE else View.VISIBLE
        if (values.isEmpty()) return
        val density = resources.displayMetrics.density
        val onPrimary = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnPrimary,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        val entries = listOf("" to allLabel) + values.sorted().map { it to it }
        entries.forEach { (value, label) ->
            val chip = TextView(requireContext()).apply {
                text = label
                textSize = 13f
                minHeight = (48 * density).toInt()
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(
                    (14 * density).toInt(),
                    (8 * density).toInt(),
                    (14 * density).toInt(),
                    (8 * density).toInt(),
                )
                setBackgroundResource(R.drawable.bg_chip)
                isSelected = selectedValue == value
                setTextColor(
                    ColorStateList.valueOf(if (isSelected) onPrimary else onSurfaceVariant),
                )
                setOnClickListener { onSelected(value) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            lp.marginEnd = (8 * density).toInt()
            container.addView(chip, lp)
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

    /** 回收站：列出已删除备忘，支持恢复、彻底删除与清空。 */
    private fun showTrashDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val primary = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val danger = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorError)
        val onSurface = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurface,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(requireContext()).apply {
            addView(container)
        }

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
                    text = memo.content
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(onSurface)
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
            }.apply {
                setPadding(dp(4), dp(16), dp(4), dp(8))
            })
        }

        populate()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.memo_trash_title)
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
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

    private fun copyImageToFiles(uri: Uri): String? = runCatching {
        val file = File(requireContext().filesDir, "memo_${UUID.randomUUID()}.jpg")
        val input = requireContext().contentResolver.openInputStream(uri)
            ?: return@runCatching null
        input.use { source ->
            FileOutputStream(file).use { output -> source.copyTo(output) }
        }
        file.absolutePath
    }.getOrNull()

    private fun decodeMemoImage(path: String) = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1000 || bounds.outHeight / sample > 1000) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(path, options)
    }.getOrNull()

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
            persistMemoDraft(showStatus = false)
            outState.putBoolean(STATE_MEMO_EDITOR_OPEN, true)
            outState.putString(STATE_MEMO_EDITOR_ID, memoEditorExistingId.orEmpty())
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        if (memoImagePickerBinding != null) {
            persistMemoDraft(showStatus = false)
            dismissMemoEditor(clearDraft = false)
        }
        memoDraftHandler.removeCallbacks(memoDraftSaveRunnable)
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val MAX_MEMO_IMAGES = 6
        const val DRAFT_SAVE_DELAY_MS = 500L
        const val STATE_MEMO_EDITOR_OPEN = "memo_editor_open"
        const val STATE_MEMO_EDITOR_ID = "memo_editor_id"
    }
}
