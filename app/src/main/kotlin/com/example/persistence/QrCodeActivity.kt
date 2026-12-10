package com.example.persistence

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import com.example.persistence.databinding.ActivityQrCodeBinding
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 离线二维码 / 条形码生成器。
 * - 内容类型：文本 / URL / Wi-Fi（仅二维码页）
 * - 条形码：CODE128 / CODE39 / CODE93 / EAN / UPC / ITF / MSI / Codabar 等
 * - 配色：墨黑 / 靛蓝 / 松绿，纯色或渐变两种渲染
 */
class QrCodeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQrCodeBinding

    private var currentTab = Tab.QR
    private var qrType = QrType.TEXT
    private var barcodeFormatIndex = 0
    private var colorScheme = ColorScheme.INK
    private var gradientEnabled = false

    private var currentBitmap: Bitmap? = null
    private var currentContent: String = ""

    private val preferences by lazy {
        getSharedPreferences(PREF_NAME, MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityQrCodeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupTabs()
        setupContentType()
        setupTextInput()
        setupBarcodeFormatButtons()
        setupBarcodeInput()
        setupWifiInputs()
        setupColorScheme()
        setupGradientToggle()
        setupTopBar()
        setupBottomBar()

        restoreState()
        bindListeners()
        render()
    }

    // ---------- 初始化 ----------

    private fun setupTopBar() {
        binding.qrBack.setOnClickListener { finish() }
    }

    private fun setupTabs() {
        binding.qrTab.addTab(
            binding.qrTab.newTab().setText(getString(R.string.qr_title_qr_short)),
        )
        binding.qrTab.addTab(
            binding.qrTab.newTab().setText(getString(R.string.qr_title_barcode_short)),
        )
        binding.qrTab.addOnTabSelectedListener(
            object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                    currentTab = if (tab.position == 0) Tab.QR else Tab.BARCODE
                    syncVisibility()
                    render()
                }
                override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
                override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
            },
        )
        binding.qrTab.selectTab(binding.qrTab.getTabAt(0), false)
    }

    private fun setupContentType() {
        binding.qrContentTypeGroup.check(buttonIdForQrType(qrType))
        binding.qrContentTypeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            qrType = qrTypeForButton(checkedId) ?: return@addOnButtonCheckedListener
            syncContentTypeVisibility()
            render()
        }
    }

    private fun setupTextInput() {
        listOf(binding.qrTextEt, binding.qrUrlEt).forEach { et ->
            et.setOnEditorActionListener { _, _, _ -> render(); false }
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { render() }
            })
        }
    }

    private fun setupBarcodeInput() {
        binding.qrBarcodeEt.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { render() }
        })
    }

    private fun setupBarcodeFormatButtons() {
        val formats = BARCODE_FORMATS
        val grid = binding.qrBarcodeGrid
        grid.removeAllViews()
        val m = dp(4f)
        formats.forEachIndexed { index, format ->
            val btn = com.google.android.material.button.MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            )
            btn.text = format.displayName
            btn.setAllCaps(false)
            btn.textSize = 12f
            val lp = android.widget.GridLayout.LayoutParams()
            lp.columnSpec = android.widget.GridLayout.spec(index % 3, 1f)
            lp.rowSpec = android.widget.GridLayout.spec(index / 3)
            (lp as android.view.ViewGroup.MarginLayoutParams).setMargins(m, m, m, m)
            btn.layoutParams = lp
            btn.setOnClickListener {
                barcodeFormatIndex = index
                refreshBarcodeButtons()
                render()
            }
            grid.addView(btn)
        }
        refreshBarcodeButtons()
    }

    private fun refreshBarcodeButtons() {
        val primary = getColorFromAttr(androidx.appcompat.R.attr.colorPrimary)
        val onSurface = getColorFromAttr(com.google.android.material.R.attr.colorOnSurface)
        for (i in 0 until binding.qrBarcodeGrid.childCount) {
            val btn = binding.qrBarcodeGrid.getChildAt(i) as? com.google.android.material.button.MaterialButton ?: continue
            val selected = i == barcodeFormatIndex
            btn.isSelected = selected
            btn.setStrokeColor(android.content.res.ColorStateList.valueOf(
                if (selected) primary else Color.LTGRAY,
            ))
            btn.setTextColor(if (selected) primary else onSurface)
        }
    }

    private fun setupWifiInputs() {
        val items = arrayOf(
            getString(R.string.qr_wifi_wpa),
            getString(R.string.qr_wifi_wep),
            getString(R.string.qr_wifi_none),
        )
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.qrWifiType.adapter = adapter
        binding.qrWifiType.setSelection(0)
        binding.qrWifiType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // 无加密时隐藏密码输入
                binding.qrWifiPasswordInput.visibility = if (position == 2) View.GONE else View.VISIBLE
                render()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        listOf(binding.qrWifiSsid, binding.qrWifiPassword).forEach { et ->
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { render() }
            })
        }
    }

    private fun setupColorScheme() {
        val radios: List<Pair<RadioButton, ColorScheme>> = listOf(
            binding.qrColorInk to ColorScheme.INK,
            binding.qrColorIndigo to ColorScheme.INDIGO,
            binding.qrColorPine to ColorScheme.PINE,
        )
        radios.forEach { (radio, scheme) ->
            radio.isChecked = scheme == colorScheme
            radio.setOnClickListener {
                colorScheme = scheme
                radios.forEach { (r, s) -> r.isChecked = s == scheme }
                saveState()
                render()
            }
        }
    }

    private fun setupGradientToggle() {
        binding.qrGradientGroup.check(
            if (gradientEnabled) R.id.qrModeGradient else R.id.qrModeSolid,
        )
        binding.qrGradientGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            gradientEnabled = checkedId == R.id.qrModeGradient
            saveState()
            render()
        }
    }

    private fun setupBottomBar() {
        binding.qrCopyBtn.setOnClickListener { copyContent() }
        binding.qrSaveBtn.setOnClickListener { saveToGallery() }
    }

    private fun bindListeners() {
        // 暂无额外点击监听（都在各自 setup 里了）
    }

    private fun syncContentTypeVisibility() {
        binding.qrTextInput.visibility = if (qrType == QrType.TEXT) View.VISIBLE else View.GONE
        binding.qrUrlInput.visibility = if (qrType == QrType.URL) View.VISIBLE else View.GONE
        binding.qrWifiGroup.visibility = if (qrType == QrType.WIFI) View.VISIBLE else View.GONE
    }

    private fun syncVisibility() {
        val isQr = currentTab == Tab.QR
        binding.qrContentTypeLabel.visibility = if (isQr) View.VISIBLE else View.GONE
        binding.qrContentTypeGroup.visibility = if (isQr) View.VISIBLE else View.GONE
        if (isQr) syncContentTypeVisibility() else {
            binding.qrTextInput.visibility = View.GONE
            binding.qrUrlInput.visibility = View.GONE
            binding.qrWifiGroup.visibility = View.GONE
        }
        binding.qrBarcodeFormatLabel.visibility = if (!isQr) View.VISIBLE else View.GONE
        binding.qrBarcodeGrid.visibility = if (!isQr) View.VISIBLE else View.GONE
        binding.qrBarcodeInput.visibility = if (!isQr) View.VISIBLE else View.GONE
    }

    // ---------- 生成逻辑 ----------

    private fun buildContent(): String {
        return when (currentTab) {
            Tab.QR -> when (qrType) {
                QrType.TEXT -> binding.qrTextEt.text?.toString().orEmpty()
                QrType.URL -> binding.qrUrlEt.text?.toString().orEmpty().trim()
                QrType.WIFI -> buildWifiString()
            }
            Tab.BARCODE -> binding.qrBarcodeEt.text?.toString().orEmpty().trim()
        }
    }

    private fun buildWifiString(): String {
        val ssid = escapeWifi(binding.qrWifiSsid.text?.toString().orEmpty())
        val password = escapeWifi(binding.qrWifiPassword.text?.toString().orEmpty())
        val type = when (binding.qrWifiType.selectedItemPosition) {
            1 -> "WEP"
            2 -> "nopass"
            else -> "WPA"
        }
        return "WIFI:S:$ssid;T:$type;P:$password;;"
    }

    private fun escapeWifi(value: String): String =
        value.replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(":", "\\:")
            .replace(",", "\\,")
            .replace("\"", "\\\"")

    private fun render() {
        val content = buildContent()
        currentContent = content
        if (content.isBlank()) {
            binding.qrPreview.setImageDrawable(null)
            binding.qrEmptyHint.visibility = View.VISIBLE
            currentBitmap = null
            return
        }
        binding.qrEmptyHint.visibility = View.GONE

        try {
            val hints = mutableMapOf<EncodeHintType, Any>()
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            if (currentTab == Tab.QR) {
                hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
                hints[EncodeHintType.MARGIN] = 2
            } else {
                hints[EncodeHintType.MARGIN] = 2
            }

            val bitMatrix = MultiFormatWriter().encode(
                content,
                if (currentTab == Tab.QR) BarcodeFormat.QR_CODE else BARCODE_FORMATS[barcodeFormatIndex].format,
                1024,
                if (currentTab == Tab.QR) 1024 else 320,
                hints,
            )

            val bitmap = renderBitMatrix(bitMatrix)
            currentBitmap = bitmap
            binding.qrPreview.setImageBitmap(bitmap)
        } catch (e: Exception) {
            binding.qrPreview.setImageDrawable(null)
            binding.qrEmptyHint.visibility = View.VISIBLE
            binding.qrEmptyHint.text = getString(R.string.qr_invalid_input)
            currentBitmap = null
        }
    }

    private fun renderBitMatrix(matrix: BitMatrix): Bitmap {
        val w = matrix.width
        val h = matrix.height
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fg = colorScheme.foreground
        val bg = colorScheme.background
        for (y in 0 until h) {
            for (x in 0 until w) {
                bitmap.setPixel(x, y, if (matrix[x, y]) fg else bg)
            }
        }
        if (gradientEnabled) {
            return applyGradient(bitmap, matrix)
        }
        return bitmap
    }

    private fun applyGradient(bitmap: Bitmap, matrix: BitMatrix): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val total = w + h
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (matrix[x, y]) {
                    val t = ((x + y) / 2f / (total / 2f)).coerceIn(0f, 1f)
                    out.setPixel(x, y, lerpColor(colorScheme.gradientStart, colorScheme.gradientEnd, t))
                }
            }
        }
        return out
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val ar = (a shr 16) and 0xff
        val ag = (a shr 8) and 0xff
        val ab = a and 0xff
        val br = (b shr 16) and 0xff
        val bg = (b shr 8) and 0xff
        val bb = b and 0xff
        val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        return (0xff shl 24) or (r shl 16) or (g shl 8) or bl
    }

    // ---------- 操作 ----------

    private fun copyContent() {
        val content = currentContent
        if (content.isBlank()) {
            Toast.makeText(this, R.string.qr_empty_input, Toast.LENGTH_SHORT).show()
            return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("qr", content))
        Toast.makeText(this, R.string.qr_copy_success, Toast.LENGTH_SHORT).show()
    }

    private fun saveToGallery() {
        val bitmap = currentBitmap ?: run {
            Toast.makeText(this, R.string.qr_empty_input, Toast.LENGTH_SHORT).show()
            return
        }
        val filename = "persistence_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/persistence",
                )
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val uri: Uri? = contentResolver.insert(collection, values)
        if (uri == null) {
            Toast.makeText(this, R.string.qr_save_failed, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            contentResolver.openOutputStream(uri).use { out ->
                if (out == null) {
                    contentResolver.delete(uri, null, null)
                    Toast.makeText(this, R.string.qr_save_failed, Toast.LENGTH_SHORT).show()
                    return
                }
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Toast.makeText(this, R.string.qr_save_success, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            Toast.makeText(this, R.string.qr_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 状态持久化 ----------

    private fun restoreState() {
        // 简化：只恢复配色/渐变/类型
        val savedType = preferences.getString(KEY_QR_TYPE, null)
        savedType?.let { qrType = QrType.valueOf(it) }
        colorScheme = try {
            ColorScheme.valueOf(preferences.getString(KEY_COLOR, ColorScheme.INK.name)!!)
        } catch (_: Exception) { ColorScheme.INK }
        gradientEnabled = preferences.getBoolean(KEY_GRADIENT, false)

        binding.qrContentTypeGroup.check(buttonIdForQrType(qrType))
        syncContentTypeVisibility()

        val radios: List<Pair<RadioButton, ColorScheme>> = listOf(
            binding.qrColorInk to ColorScheme.INK,
            binding.qrColorIndigo to ColorScheme.INDIGO,
            binding.qrColorPine to ColorScheme.PINE,
        )
        radios.forEach { (r, s) -> r.isChecked = s == colorScheme }
        binding.qrGradientGroup.check(
            if (gradientEnabled) R.id.qrModeGradient else R.id.qrModeSolid,
        )
    }

    private fun saveState() {
        preferences.edit {
            putString(KEY_QR_TYPE, qrType.name)
            putString(KEY_COLOR, colorScheme.name)
            putBoolean(KEY_GRADIENT, gradientEnabled)
        }
    }

    // ---------- 工具 ----------

    private fun buttonIdForQrType(t: QrType): Int = when (t) {
        QrType.TEXT -> R.id.qrTypeText
        QrType.URL -> R.id.qrTypeUrl
        QrType.WIFI -> R.id.qrTypeWifi
    }

    private fun qrTypeForButton(id: Int): QrType? = when (id) {
        R.id.qrTypeText -> QrType.TEXT
        R.id.qrTypeUrl -> QrType.URL
        R.id.qrTypeWifi -> QrType.WIFI
        else -> null
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun getColorFromAttr(attr: Int): Int {
        val ta = obtainStyledAttributes(intArrayOf(attr))
        val color = ta.getColor(0, Color.BLACK)
        ta.recycle()
        return color
    }

    // ---------- 枚举 ----------

    private enum class Tab { QR, BARCODE }
    private enum class QrType { TEXT, URL, WIFI }

    private enum class ColorScheme(
        val foreground: Int,
        val background: Int = Color.WHITE,
        val gradientStart: Int,
        val gradientEnd: Int,
    ) {
        INK(Color.BLACK, Color.WHITE, Color.parseColor("#FF111111"), Color.parseColor("#FF616161")),
        INDIGO(
            Color.parseColor("#FF3D5AFE"),
            Color.WHITE,
            Color.parseColor("#FF3D5AFE"),
            Color.parseColor("#FF8C9EFF"),
        ),
        PINE(
            Color.parseColor("#FF2E7D32"),
            Color.WHITE,
            Color.parseColor("#FF2E7D32"),
            Color.parseColor("#FF66BB6A"),
        ),
    }

    private data class BarcodeSpec(val format: BarcodeFormat, val displayName: String)

    companion object {
        private const val PREF_NAME = "qr_code_prefs"
        private const val KEY_QR_TYPE = "qr_type"
        private const val KEY_COLOR = "color"
        private const val KEY_GRADIENT = "gradient"

        /**
         * 条形码格式列表。注意：
         * - CODE128A / CODE128B / CODE128C 在 ZXing 内部由输入字符范围自动选择，
         *   外部统一用 CODE_128；按钮标题只用于提示用户输入约束。
         * - ZXing core 支持编码的条码：CODE_128 / CODE_39 / CODE_93 / CODABAR /
         *   EAN_8 / EAN_13 / UPC_A / UPC_E / ITF；MSI / EAN5 / EAN2 / pharmacode
         *   仅支持解码或根本不在 core 内，未列入。
         */
        private val BARCODE_FORMATS = listOf(
            BarcodeSpec(BarcodeFormat.CODE_128, "CODE128"),
            BarcodeSpec(BarcodeFormat.CODE_128, "CODE128A"),
            BarcodeSpec(BarcodeFormat.CODE_128, "CODE128B"),
            BarcodeSpec(BarcodeFormat.CODE_128, "CODE128C"),
            BarcodeSpec(BarcodeFormat.CODE_39, "CODE39"),
            BarcodeSpec(BarcodeFormat.CODE_93, "CODE93"),
            BarcodeSpec(BarcodeFormat.CODE_93, "CODE93FullASCII"),
            BarcodeSpec(BarcodeFormat.EAN_13, "EAN13"),
            BarcodeSpec(BarcodeFormat.EAN_8, "EAN8"),
            BarcodeSpec(BarcodeFormat.UPC_A, "UPC"),
            BarcodeSpec(BarcodeFormat.UPC_E, "UPCE"),
            BarcodeSpec(BarcodeFormat.ITF, "ITF"),
            BarcodeSpec(BarcodeFormat.ITF, "ITF14"),
            BarcodeSpec(BarcodeFormat.CODABAR, "codabar"),
        )
    }
}
