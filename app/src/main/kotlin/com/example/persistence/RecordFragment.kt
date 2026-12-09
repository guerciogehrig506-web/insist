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
import android.os.Build
import android.os.Bundle
import android.os.Environment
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
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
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
    private var memos = mutableListOf<MemoItem>()
    private var tasks = mutableListOf<TaskItem>()

    private var memoQuery = ""
    private var historyQuery = ""
    private var historyFilterDate: String? = null

    private var memoImagePickerBinding: DialogMemoBinding? = null
    private var pendingMemoImages = mutableListOf<String>()
    private var pendingCropIndex = -1
    private var memoLocked = false
    private var memoPasswordHash = ""
    private var selectedFolder = ""
    private var memoLinkedDate: String? = null
    private var memoLinkedTaskId: String? = null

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
            showMemoDialog(null)
        }
        binding.memoTrashButton.setOnClickListener {
            showTrashDialog()
        }
        binding.memoSearchInput.doAfterTextChanged {
            memoQuery = it?.toString().orEmpty()
            renderMemos()
        }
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

    private fun showMemoDialog(existing: MemoItem?) {
        val dialogBinding = DialogMemoBinding.inflate(layoutInflater)
        memoImagePickerBinding = dialogBinding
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
        dialogBinding.memoInput.setSelection(dialogBinding.memoInput.text?.length ?: 0)
        dialogBinding.memoTagsInput.setText(existing?.tags?.joinToString("，").orEmpty())
        dialogBinding.memoFolderInput.setText(existing?.folder.orEmpty())
        updateMemoLinkLabel(dialogBinding)
        renderMemoImages(dialogBinding)
        updateLockButton(dialogBinding)
        dialogBinding.memoInput.doAfterTextChanged {
            dialogBinding.memoInputLayout.error = null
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

        // 全屏便签样式，替代原来的小弹窗
        val dialog = Dialog(requireContext())
        dialog.setContentView(dialogBinding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            if (memoImagePickerBinding === dialogBinding) {
                memoImagePickerBinding = null
                pendingMemoImages = mutableListOf()
                pendingCropIndex = -1
                memoLinkedDate = null
                memoLinkedTaskId = null
            }
        }
        dialogBinding.memoCloseButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.memoCancelButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.memoSaveButton.setOnClickListener {
            val editable = dialogBinding.memoInput.text ?: return@setOnClickListener
            val plain = editable.toString().trim()
            if (plain.isEmpty()) {
                dialogBinding.memoInputLayout.error =
                    getString(R.string.memo_content_required)
                return@setOnClickListener
            }
            val richHtml = Html.toHtml(
                SpannableString(editable),
                Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE,
            )
            val tags = dialogBinding.memoTagsInput.text.toString()
                .split(",", "，", ";", "；")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val folder = dialogBinding.memoFolderInput.text.toString().trim()
            val images = pendingMemoImages.toList()
            val now = System.currentTimeMillis()
            if (existing == null) {
                memos.add(
                    0,
                    MemoItem(
                        id = UUID.randomUUID().toString(),
                        content = plain,
                        createdAt = now,
                        updatedAt = now,
                        richHtml = richHtml,
                        tags = tags,
                        imagePaths = images,
                        linkedDate = memoLinkedDate,
                        linkedTaskId = memoLinkedTaskId,
                        folder = folder,
                        locked = memoLocked,
                        passwordHash = memoPasswordHash,
                    ),
                )
            } else {
                existing.content = plain
                existing.updatedAt = now
                existing.richHtml = richHtml
                existing.tags = tags
                existing.imagePaths = images
                existing.linkedDate = memoLinkedDate
                existing.linkedTaskId = memoLinkedTaskId
                existing.folder = folder
                existing.locked = memoLocked
                existing.passwordHash = memoPasswordHash
            }
            recordStore.saveMemos(memos)
            memos = recordStore.loadMemos()
            renderMemos()
            dialog.dismiss()
            hideKeyboard()
            AppAlert.show(binding.root, R.string.memo_saved)
        }
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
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
    }

    private fun updateLockButton(dialogBinding: DialogMemoBinding) {
        dialogBinding.memoLockButton.text = getString(
            if (memoLocked) R.string.memo_lock_on else R.string.memo_lock,
        )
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
            AppAlert.show(binding.root, R.string.memo_content_required)
            return
        }
        val saved = runCatching { saveMemoBitmap(text) }.isSuccess
        AppAlert.show(
            binding.root,
            if (saved) R.string.memo_export_image_saved else R.string.memo_export_failed,
        )
    }

    private fun exportMemoPdf(dialogBinding: DialogMemoBinding) {
        val text = dialogBinding.memoInput.text.toString().trim()
        if (text.isEmpty()) {
            AppAlert.show(binding.root, R.string.memo_content_required)
            return
        }
        val saved = runCatching { saveMemoPdf(text) }.isSuccess
        AppAlert.show(
            binding.root,
            if (saved) R.string.memo_export_pdf_saved else R.string.memo_export_failed,
        )
    }

    private fun saveMemoBitmap(text: String) {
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
                "memo_${System.currentTimeMillis()}.png",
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
        requireContext().contentResolver.openOutputStream(uri)?.use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        requireContext().contentResolver.update(uri, values, null, null)
        bitmap.recycle()
    }

    private fun saveMemoPdf(text: String) {
        val pageWidth = 595
        val pageHeight = 842
        val document = PdfDocument()
        val page = document.startPage(
            PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create(),
        )
        val canvas = page.canvas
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
        canvas.drawText(getString(R.string.memo_export_title), 48f, 72f, titlePaint)
        canvas.drawText(timeFormat.format(Date()), 48f, 96f, metaPaint)
        val bodyLayout = StaticLayout.Builder.obtain(
            text,
            0,
            text.length,
            bodyPaint,
            pageWidth - 96,
        ).setLineSpacing(6f, 1f).build()
        canvas.save()
        canvas.translate(48f, 124f)
        bodyLayout.draw(canvas)
        canvas.restore()
        document.finishPage(page)

        val values = ContentValues().apply {
            put(
                MediaStore.Downloads.DISPLAY_NAME,
                "memo_${System.currentTimeMillis()}.pdf",
            )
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
        requireContext().contentResolver.openOutputStream(uri)?.use { output ->
            document.writeTo(output)
        }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        requireContext().contentResolver.update(uri, values, null, null)
        document.close()
    }

    private fun applySpan(dialogBinding: DialogMemoBinding, span: Any) {
        val edit = dialogBinding.memoInput
        val text = edit.text ?: return
        val start = edit.selectionStart
        val end = edit.selectionEnd
        if (start < 0 || end <= start) {
            AppAlert.show(binding.root, R.string.memo_select_text_first)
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
            AppAlert.show(binding.root, R.string.memo_link_no_task)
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
    }

    private fun taskTitle(taskId: String): String =
        tasks.firstOrNull { it.id == taskId }?.title
            ?: getString(R.string.memo_link_task_missing)

    private fun renderMemos() {
        val query = memoQuery.trim()
        val active = memos.filter { it.deletedAt == null }
        val folders = active.map { it.folder }.filter { it.isNotBlank() }.distinct()
        if (selectedFolder.isNotEmpty() && selectedFolder !in folders) {
            selectedFolder = ""
        }
        val list = active
            .filter { selectedFolder.isEmpty() || it.folder == selectedFolder }
            .filter { memo ->
                query.isEmpty() ||
                    memo.content.contains(query, true) ||
                    memo.tags.any { it.contains(query, true) }
            }
            .sortedWith(
                compareByDescending<MemoItem> { it.pinned }.thenByDescending { it.updatedAt },
            )
        renderFolderChips(folders)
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
        val container = binding.memoFolderChips
        container.removeAllViews()
        container.visibility = if (folders.isEmpty()) View.GONE else View.VISIBLE
        if (folders.isEmpty()) return
        val density = resources.displayMetrics.density
        val onPrimary = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnPrimary,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        val entries = listOf("" to getString(R.string.memo_folder_all)) +
            folders.sorted().map { it to it }
        entries.forEach { (value, label) ->
            val chip = TextView(requireContext()).apply {
                text = label
                textSize = 13f
                setPadding(
                    (14 * density).toInt(),
                    (8 * density).toInt(),
                    (14 * density).toInt(),
                    (8 * density).toInt(),
                )
                setBackgroundResource(R.drawable.bg_chip)
                isSelected = selectedFolder == value
                setTextColor(
                    ColorStateList.valueOf(if (isSelected) onPrimary else onSurfaceVariant),
                )
                setOnClickListener {
                    selectedFolder = value
                    renderMemos()
                }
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

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val MAX_MEMO_IMAGES = 6
    }
}
