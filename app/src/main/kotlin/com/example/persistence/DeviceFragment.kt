package com.example.persistence

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.FragmentDeviceBinding
import com.example.persistence.databinding.ViewInfoRowBinding
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class DeviceFragment : Fragment() {
    private var _binding: FragmentDeviceBinding? = null
    private val binding get() = _binding!!

    private val refreshHandler = Handler(Looper.getMainLooper())
    private val realtimeValues = mutableMapOf<RealtimeKey, TextView>()
    private val rootValues = mutableMapOf<RootKey, TextView>()
    private var progressRevealed = false

    /** 顶部统计数字的当前显示值，用于「从旧值滚动到新值」而不是直接替换文字。 */
    private val headerValues = mutableMapOf<TextView, Int>()
    private val headerAnimators = mutableMapOf<TextView, ValueAnimator>()
    private var warningPulsed = false

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (_binding != null) {
                updateRealtime()
                refreshHandler.postDelayed(this, REFRESH_INTERVAL_MS)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDeviceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        AppSettings.applyHeaderGradient(binding.deviceHeader)
        CardTouchEffect.attach(binding.deviceHeader, binding.deviceFireworks)
        bindStaticInfo()
        buildRealtimeRows()
        buildSystemRows()
        buildRootRows()
        setupSectionToggles()
        setupCollapsingTitle()
        setupFluidBars()
        // 首次进入必会走到 onResume，那里已调用 updateRealtime，此处不再重复调用
        loadRootStatus()
    }

    private fun setupSectionToggles() {
        val preferences = requireContext().getSharedPreferences(
            SECTION_PREFERENCES,
            Context.MODE_PRIVATE,
        )
        var realtimeExpanded = preferences.getBoolean(KEY_REALTIME_EXPANDED, true)
        var systemExpanded = preferences.getBoolean(KEY_SYSTEM_EXPANDED, true)
        var rootExpanded = preferences.getBoolean(KEY_ROOT_EXPANDED, true)

        fun applyState(expanded: Boolean, card: View, chevron: View) {
            card.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.animate()
                .rotation(if (expanded) 90f else 0f)
                .setDuration(160L)
                .start()
        }

        applyState(realtimeExpanded, binding.realtimeCard, binding.realtimeChevron)
        applyState(systemExpanded, binding.systemCard, binding.systemChevron)
        applyState(rootExpanded, binding.rootCard, binding.rootChevron)

        binding.realtimeSectionHeader.setOnClickListener {
            realtimeExpanded = !realtimeExpanded
            applyState(realtimeExpanded, binding.realtimeCard, binding.realtimeChevron)
            preferences.edit { putBoolean(KEY_REALTIME_EXPANDED, realtimeExpanded) }
        }
        binding.systemSectionHeader.setOnClickListener {
            systemExpanded = !systemExpanded
            applyState(systemExpanded, binding.systemCard, binding.systemChevron)
            preferences.edit { putBoolean(KEY_SYSTEM_EXPANDED, systemExpanded) }
        }
        binding.rootSectionHeader.setOnClickListener {
            rootExpanded = !rootExpanded
            applyState(rootExpanded, binding.rootCard, binding.rootChevron)
            preferences.edit { putBoolean(KEY_ROOT_EXPANDED, rootExpanded) }
        }
    }

    override fun onResume() {
        super.onResume()
        // 每次进入设备页都重新播放入场填充动画（ViewPager2 切页时 Fragment 会经历
        // STARTED -> RESUMED，因此这里能覆盖“再次进入”的场景）
        progressRevealed = false
        updateRealtime()
        resumeFluidRendering()
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, REFRESH_INTERVAL_MS)
    }

    override fun onPause() {
        super.onPause()
        pauseFluidRendering()
        refreshHandler.removeCallbacks(refreshRunnable)
    }

    private fun resumeFluidRendering() {
        binding.batteryProgress.resumeRendering()
        binding.memoryProgress.resumeRendering()
        binding.storageProgress.resumeRendering()
    }

    private fun pauseFluidRendering() {
        _binding?.batteryProgress?.pauseRendering()
        _binding?.memoryProgress?.pauseRendering()
        _binding?.storageProgress?.pauseRendering()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        refreshHandler.removeCallbacks(refreshRunnable)
        realtimeValues.clear()
        headerAnimators.values.forEach { it.cancel() }
        headerAnimators.clear()
        headerValues.clear()
        progressRevealed = false
        warningPulsed = false
        _binding = null
    }

    private fun bindStaticInfo() {
        binding.deviceModel.text = Build.MODEL
        binding.deviceSubtitle.text = getString(R.string.device_android_summary, Build.VERSION.RELEASE, Build.BRAND)
    }

    private fun buildRealtimeRows() {
        addRealtimeRow(RealtimeKey.BATTERY, R.string.realtime_battery)
        addRealtimeRow(RealtimeKey.BATTERY_TEMP, R.string.realtime_battery_temp)
        addRealtimeRow(RealtimeKey.BATTERY_VOLTAGE, R.string.realtime_battery_voltage)
        addRealtimeRow(RealtimeKey.BATTERY_TECH, R.string.realtime_battery_tech)
        addRealtimeRow(RealtimeKey.NETWORK, R.string.realtime_network)
        addRealtimeRow(RealtimeKey.UPTIME, R.string.realtime_uptime)
        addRealtimeRow(RealtimeKey.SCREEN, R.string.realtime_screen)
        addRealtimeRow(RealtimeKey.REFRESH_RATE, R.string.realtime_refresh_rate)
    }

    private fun addRealtimeRow(key: RealtimeKey, labelRes: Int) {
        val row = ViewInfoRowBinding.inflate(layoutInflater, binding.realtimeContainer, false)
        row.infoLabel.setText(labelRes)
        binding.realtimeContainer.addView(row.root)
        realtimeValues[key] = row.infoValue
    }

    private fun buildSystemRows() {
        addSystemRow(R.string.info_model, Build.MODEL)
        addSystemRow(R.string.info_manufacturer, Build.MANUFACTURER)
        addSystemRow(R.string.info_brand, Build.BRAND)
        addSystemRow(R.string.info_device, Build.DEVICE)
        addSystemRow(R.string.info_product, Build.PRODUCT)
        addSystemRow(R.string.info_hardware, Build.HARDWARE)
        addSystemRow(R.string.info_board, Build.BOARD)
        addSystemRow(
            R.string.info_android_version,
            "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        )
        addSystemRow(
            R.string.info_security_patch,
            Build.VERSION.SECURITY_PATCH.ifBlank { getString(R.string.unknown_value) },
        )
        addSystemRow(
            R.string.info_kernel,
            System.getProperty("os.version") ?: getString(R.string.unknown_value),
        )
        addSystemRow(R.string.info_build_id, Build.ID)
        addSystemRow(R.string.info_build_type, Build.TYPE)
        addSystemRow(
            R.string.info_build_time,
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(Build.TIME)),
        )
        addSystemRow(R.string.info_fingerprint, Build.FINGERPRINT)
        addSystemRow(R.string.info_abi, Build.SUPPORTED_ABIS.joinToString(", "))
        addSystemRow(
            R.string.info_cpu_cores,
            Runtime.getRuntime().availableProcessors().toString(),
        )
        val metrics = resources.displayMetrics
        addSystemRow(R.string.info_resolution, "${metrics.widthPixels} × ${metrics.heightPixels}")
        addSystemRow(R.string.info_density, "${metrics.densityDpi} dpi")
        addSystemRow(R.string.info_locale, Locale.getDefault().toLanguageTag())
        addSystemRow(R.string.info_timezone, TimeZone.getDefault().id)
        addSystemRow(
            R.string.info_java_vm,
            System.getProperty("java.vm.version") ?: getString(R.string.unknown_value),
        )
        addSystemRow(
            R.string.info_bootloader,
            Build.BOOTLOADER.ifBlank { getString(R.string.unknown_value) },
        )
        addSystemRow(R.string.info_total_memory, formatBytes(totalMemory()))
        addSystemRow(R.string.info_total_storage, formatBytes(totalStorage().total))
    }

    private fun addSystemRow(labelRes: Int, value: String) {
        val row = ViewInfoRowBinding.inflate(layoutInflater, binding.systemContainer, false)
        row.infoLabel.setText(labelRes)
        row.infoValue.text = value
        binding.systemContainer.addView(row.root)
    }

    private fun buildRootRows() {
        addRootRow(RootKey.ACCESS, R.string.root_access)
        addRootRow(RootKey.SU_PATH, R.string.root_su_path)
        addRootRow(RootKey.MAGISK, R.string.root_magisk)
        addRootRow(RootKey.BUILD_TAGS, R.string.root_build_tags)
    }

    private fun addRootRow(key: RootKey, labelRes: Int) {
        val row = ViewInfoRowBinding.inflate(layoutInflater, binding.rootContainer, false)
        row.infoLabel.setText(labelRes)
        binding.rootContainer.addView(row.root)
        rootValues[key] = row.infoValue
    }

    private fun loadRootStatus() {
        val cached = RootDetector.cachedStatus()
        if (cached != null) {
            renderRootStatus(cached)
            return
        }
        rootValues.values.forEach { it.text = getString(R.string.root_checking) }
        Thread {
            val status = RootDetector.detect()
            refreshHandler.post {
                if (_binding != null) renderRootStatus(status)
            }
        }.start()
    }

    private fun renderRootStatus(status: RootDetector.Status) {
        rootValues[RootKey.ACCESS]?.let { view ->
            view.text = getString(
                if (status.hasRoot) R.string.root_granted else R.string.root_not_granted,
            )
            view.setTextColor(
                if (status.hasRoot) stateColor(UsageState.SAFE) else onSurfaceColor(view),
            )
        }
        rootValues[RootKey.SU_PATH]?.text = status.suPath ?: getString(R.string.root_none)
        rootValues[RootKey.MAGISK]?.text = getString(
            if (status.magisk) R.string.root_detected else R.string.root_not_detected,
        )
        rootValues[RootKey.BUILD_TAGS]?.text =
            status.buildTags.ifBlank { getString(R.string.unknown_value) }
        // 头部卡片右下角的对勾只在真正取得 Root 权限时展示
        binding.deviceHeaderCheck.visibility = if (status.hasRoot) View.VISIBLE else View.GONE
    }

    private fun updateRealtime() {
        val battery = readBattery()
        val memory = memoryUsage()
        val storage = storageUsage()

        realtimeValues[RealtimeKey.BATTERY]?.text = if (battery == null) {
            getString(R.string.unknown_value)
        } else {
            val state = if (battery.charging) {
                getString(R.string.charging_state)
            } else {
                getString(R.string.discharging_state)
            }
            "${battery.percent}%（$state）"
        }
        // 电量偏低时以状态色弱化提醒（≤50 黄、≤20 红），否则恢复默认文字色
        realtimeValues[RealtimeKey.BATTERY]?.let { view ->
            view.setTextColor(
                when {
                    battery == null -> onSurfaceColor(view)
                    battery.percent <= 20 -> stateColor(UsageState.DANGER)
                    battery.percent <= 50 -> stateColor(UsageState.WARNING)
                    else -> onSurfaceColor(view)
                },
            )
        }
        realtimeValues[RealtimeKey.BATTERY_TEMP]?.text = battery?.let {
            if (it.temperature == Int.MIN_VALUE) {
                getString(R.string.unknown_value)
            } else {
                String.format(Locale.getDefault(), "%.1f ℃", it.temperature / 10f)
            }
        } ?: getString(R.string.unknown_value)
        realtimeValues[RealtimeKey.BATTERY_VOLTAGE]?.text = battery?.let {
            if (it.voltage <= 0) {
                getString(R.string.unknown_value)
            } else {
                String.format(Locale.getDefault(), "%.2f V", it.voltage / 1000f)
            }
        } ?: getString(R.string.unknown_value)
        realtimeValues[RealtimeKey.BATTERY_TECH]?.text =
            battery?.technology?.takeIf { it.isNotBlank() } ?: getString(R.string.unknown_value)
        realtimeValues[RealtimeKey.NETWORK]?.text = networkLabel()
        realtimeValues[RealtimeKey.UPTIME]?.text = formatUptime(SystemClock.elapsedRealtime())

        val metrics = resources.displayMetrics
        realtimeValues[RealtimeKey.SCREEN]?.text =
            "${metrics.widthPixels} × ${metrics.heightPixels} · ${metrics.densityDpi} dpi"
        realtimeValues[RealtimeKey.REFRESH_RATE]?.text = requireActivity().display?.refreshRate?.let {
            String.format(Locale.getDefault(), "%.0f Hz", it)
        } ?: getString(R.string.unknown_value)

        val batteryPercent = battery?.percent ?: 0
        val batteryState = battery?.let {
            if (it.charging) getString(R.string.charging_state) else getString(R.string.discharging_state)
        } ?: getString(R.string.unknown_value)
        val batteryWarning = batteryPercent <= 15
        binding.batteryProgress.setMetric(
            "POWER / BATTERY",
            getString(R.string.realtime_battery),
            batteryState,
            if (batteryWarning) "电量偏低，建议充电" else "剩余 $batteryPercent%",
            "$batteryPercent%",
            batteryWarning,
        )
        bindProgress(binding.batteryProgress, batteryPercent, startDelay = 0L)

        val memoryFree = (memory.total - memory.used).coerceAtLeast(0L)
        binding.memoryProgress.setMetric(
            "MEMORY / RAM",
            getString(R.string.label_memory),
            "${formatBytes(memory.used)} / ${formatBytes(memory.total)}",
            "可用 ${formatBytes(memoryFree)}",
            "${memory.percent}%",
        )
        bindProgress(binding.memoryProgress, memory.percent, startDelay = 110L)

        val storageFree = (storage.total - storage.used).coerceAtLeast(0L)
        val storageWarning = storage.percent >= 90
        binding.storageProgress.setMetric(
            "STORAGE / DISK",
            getString(R.string.label_storage),
            "${formatBytes(storage.used)} / ${formatBytes(storage.total)}",
            if (storageWarning) "空间不足 · 仅剩 ${formatBytes(storageFree)}" else "剩余 ${formatBytes(storageFree)}",
            "${storage.percent}%",
            storageWarning,
        )
        bindProgress(binding.storageProgress, storage.percent, startDelay = 220L)
        if (!progressRevealed) {
            playBarsEntrance()
            progressRevealed = true
            // 阈值提醒：异常项轻微「呼吸」一次，把注意力引导过去（每个视图生命周期只播一次，
            // 且延后到入场动画结束后，避免和淡入抢同一个 ViewPropertyAnimator）
            if (!warningPulsed) {
                warningPulsed = true
                listOfNotNull(
                    if (batteryWarning) binding.batteryProgress else null,
                    if (storageWarning) binding.storageProgress else null,
                ).forEachIndexed { index, bar ->
                    bar.postDelayed(
                        { if (_binding != null) pulseCard(bar) },
                        PULSE_DELAY_MS + index * PULSE_STAGGER_MS,
                    )
                }
            }
        }

        battery?.let { animateHeaderValue(binding.headerBattery, it.percent) }
            ?: run {
                headerAnimators.remove(binding.headerBattery)?.cancel()
                binding.headerBattery.text = getString(R.string.unknown_value)
            }
        animateHeaderValue(binding.headerMemory, memory.percent)
        animateHeaderValue(binding.headerStorage, storage.percent)
    }

    /**
     * 顶部统计数字滚动：首次从 0 起跳，之后从旧值平滑过渡到新值，
     * 电量 / 内存 / 存储的定时刷新不再是生硬的文字替换。
     */
    private fun animateHeaderValue(view: TextView, target: Int) {
        val from = headerValues[view] ?: 0
        headerAnimators.remove(view)?.cancel()
        if (from == target || Motion.reducedMotion(requireContext())) {
            headerValues[view] = target
            view.text = "$target%"
            return
        }
        val animator = ValueAnimator.ofInt(from, target).apply {
            duration = COUNT_UP_DURATION_MS
            interpolator = Motion.Standard
            addUpdateListener {
                val value = it.animatedValue as Int
                headerValues[view] = value
                view.text = "$value%"
            }
        }
        headerAnimators[view] = animator
        animator.start()
    }

    /** 三张流体进度卡错峰入场：淡入 + 轻微上移，与进度条生长的节奏对齐。 */
    private fun playBarsEntrance() {
        if (Motion.reducedMotion(requireContext())) return
        val offset = ENTRANCE_OFFSET_DP * resources.displayMetrics.density
        listOf(binding.batteryProgress, binding.memoryProgress, binding.storageProgress)
            .forEachIndexed { index, bar ->
                bar.animate().cancel()
                bar.alpha = 0f
                bar.translationY = offset
                bar.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(index * ENTRANCE_STAGGER_MS)
                    .setDuration(Motion.ENTRANCE)
                    .setInterpolator(Motion.Standard)
                    .start()
            }
    }

    /** 异常项放大一点点再回弹，作为「需要留意」的轻提示。 */
    private fun pulseCard(view: View) {
        if (Motion.reducedMotion(requireContext())) return
        view.animate().cancel()
        view.animate()
            .scaleX(PULSE_SCALE)
            .scaleY(PULSE_SCALE)
            .setDuration(Motion.BASE)
            .setInterpolator(Motion.Standard)
            .withEndAction {
                if (_binding == null) return@withEndAction
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(Motion.SLOW)
                    .setInterpolator(Motion.Spring)
                    .start()
            }
            .start()
    }

    /**
     * 大标题收缩：向上滚动时标题渐缩小并淡出，顶部固定小标题栏同步淡入；
     * 回滚时按相反方向还原。滚动位置恢复后也会重新同步一次。
     */
    private fun setupCollapsingTitle() {
        val collapseDistance = COLLAPSE_DISTANCE_DP * resources.displayMetrics.density
        binding.deviceTitle.pivotX = 0f
        binding.deviceTitle.pivotY = 0f
        binding.deviceScrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            applyCollapsedTitle(scrollY, collapseDistance)
        }
        binding.deviceScrollView.post {
            if (_binding != null) {
                applyCollapsedTitle(binding.deviceScrollView.scrollY, collapseDistance)
            }
        }
    }

    private fun applyCollapsedTitle(scrollY: Int, collapseDistance: Float) {
        val progress = (scrollY / collapseDistance).coerceIn(0f, 1f)
        binding.deviceTitle.apply {
            val scale = 1f - TITLE_SHRINK * progress
            scaleX = scale
            scaleY = scale
            alpha = 1f - progress
        }
        // 固定栏在标题收缩过半后才淡入，避免与尚未收起的大标题叠影
        binding.deviceCollapsedBar.alpha =
            ((progress - COLLAPSED_BAR_FADE_START) / (1f - COLLAPSED_BAR_FADE_START))
                .coerceIn(0f, 1f)
    }

    /** 流体进度条的配色预设只在视图创建时设置一次（渲染器在 attach 时按 preset 懒加载）。 */
    private fun setupFluidBars() {
        binding.batteryProgress.preset = FluidPreset.MODEL_TRAINING
        binding.memoryProgress.preset = FluidPreset.AGENT_MIGRATION
        binding.storageProgress.preset = FluidPreset.VISUAL_TRAINING
    }

    private fun bindProgress(
        bar: FluidProgressView,
        value: Int,
        startDelay: Long = 0L,
    ) {
        val target = value.coerceIn(0, 100)
        if (!progressRevealed) {
            // 入场时三条流体胶囊依次回落到 0，再错峰生长，形成更连贯的节奏
            bar.setProgress(0)
            bar.postDelayed({
                if (_binding != null) bar.setProgress(target)
            }, startDelay)
        } else {
            bar.setProgress(target)
        }
    }

    private fun readBattery(): BatterySnapshot? {
        val intent = requireContext().registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return null

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)

        return BatterySnapshot(
            percent = percent,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE),
            voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1),
            technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
        )
    }

    private fun memoryUsage(): Usage {
        val manager = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return Usage(used = info.totalMem - info.availMem, total = info.totalMem)
    }

    private fun totalMemory(): Long {
        val manager = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }

    private fun storageUsage(): Usage {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        val total = stat.totalBytes
        val available = stat.availableBytes
        return Usage(used = total - available, total = total)
    }

    private fun totalStorage(): Usage {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        return Usage(used = 0L, total = stat.totalBytes)
    }

    private fun networkLabel(): String {
        val manager = requireContext().getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val network = manager.activeNetwork ?: return getString(R.string.network_none)
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return getString(R.string.network_none)

        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                getString(R.string.network_wifi)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                getString(R.string.network_cellular)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                getString(R.string.network_ethernet)
            else -> getString(R.string.network_other)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val gb = bytes / 1024.0 / 1024.0 / 1024.0
        return if (gb >= 1.0) {
            String.format(Locale.getDefault(), "%.1f GB", gb)
        } else {
            String.format(Locale.getDefault(), "%.0f MB", bytes / 1024.0 / 1024.0)
        }
    }

    private fun formatUptime(millis: Long): String {
        val totalMinutes = millis / 60_000
        val days = totalMinutes / (60 * 24)
        val hours = (totalMinutes % (60 * 24)) / 60
        val minutes = totalMinutes % 60
        return when {
            days > 0 -> "${days} 天 ${hours} 小时"
            hours > 0 -> "${hours} 小时 ${minutes} 分钟"
            else -> "${minutes} 分钟"
        }
    }

    private enum class UsageState { SAFE, WARNING, DANGER }

    private fun stateColor(state: UsageState): Int = ContextCompat.getColor(
        requireContext(),
        when (state) {
            UsageState.SAFE -> R.color.status_success
            UsageState.WARNING -> R.color.status_warning
            UsageState.DANGER -> R.color.status_danger
        },
    )

    private fun onSurfaceColor(view: View): Int =
        MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface)

    private data class BatterySnapshot(
        val percent: Int,
        val charging: Boolean,
        val temperature: Int,
        val voltage: Int,
        val technology: String?,
    )

    private data class Usage(val used: Long, val total: Long) {
        val percent: Int
            get() = if (total > 0L) (used * 100 / total).toInt() else 0
    }

    private enum class RealtimeKey {
        BATTERY,
        BATTERY_TEMP,
        BATTERY_VOLTAGE,
        BATTERY_TECH,
        NETWORK,
        UPTIME,
        SCREEN,
        REFRESH_RATE,
    }

    private enum class RootKey {
        ACCESS,
        SU_PATH,
        MAGISK,
        BUILD_TAGS,
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 3000L
        const val SECTION_PREFERENCES = "device_sections"
        const val KEY_REALTIME_EXPANDED = "realtime_expanded"
        const val KEY_SYSTEM_EXPANDED = "system_expanded"
        const val KEY_ROOT_EXPANDED = "root_expanded"
        const val COLLAPSE_DISTANCE_DP = 72f
        const val TITLE_SHRINK = 0.38f
        const val COLLAPSED_BAR_FADE_START = 0.45f
        const val COUNT_UP_DURATION_MS = 560L
        const val ENTRANCE_STAGGER_MS = 70L
        const val ENTRANCE_OFFSET_DP = 10f
        const val PULSE_SCALE = 1.015f
        const val PULSE_DELAY_MS = 700L
        const val PULSE_STAGGER_MS = 120L
    }
}
