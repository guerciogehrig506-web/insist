package com.example.persistence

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
import com.google.android.material.progressindicator.LinearProgressIndicator
import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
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
    private val progressAnimators = mutableMapOf<LinearProgressIndicator, ValueAnimator>()
    private var progressRevealed = false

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
        applyProgressColors()
        updateRealtime()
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
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, REFRESH_INTERVAL_MS)
    }

    override fun onPause() {
        super.onPause()
        refreshHandler.removeCallbacks(refreshRunnable)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        refreshHandler.removeCallbacks(refreshRunnable)
        progressAnimators.values.forEach { it.cancel() }
        progressAnimators.clear()
        realtimeValues.clear()
        progressRevealed = false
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

        binding.batteryValue.text = battery?.let { "${it.percent}%" }
            ?: getString(R.string.unknown_value)
        bindProgress(binding.batteryProgress, battery?.percent ?: 0)
        binding.memoryValue.text = "${formatBytes(memory.used)} / ${formatBytes(memory.total)}"
        bindProgress(binding.memoryProgress, memory.percent)
        binding.storageValue.text = "${formatBytes(storage.used)} / ${formatBytes(storage.total)}"
        bindProgress(binding.storageProgress, storage.percent)
        progressRevealed = true

        binding.headerBattery.text = battery?.let { "${it.percent}%" } ?: getString(R.string.unknown_value)
        binding.headerMemory.text = "${memory.percent}%"
        binding.headerStorage.text = "${storage.percent}%"
    }

    /** 进度条颜色只在视图创建时设置一次，避免每次 3s 刷新都重置指示器绘制状态。 */
    private fun applyProgressColors() {
        val primary = MaterialColors.getColor(
            binding.memoryProgress,
            androidx.appcompat.R.attr.colorPrimary,
        )
        binding.batteryProgress.setIndicatorColor(primary)
        binding.memoryProgress.setIndicatorColor(primary)
        binding.storageProgress.setIndicatorColor(primary)
    }

    /**
     * 进度条动画完全由 ValueAnimator 驱动，并复用首页待办进度条的观感：
     * - 采用与首页一致的 Material 标准减速曲线（先快后缓），不再线性匀速生硬跳变；
     * - 每次数值变化时取当前动画位置作为起点，实现轻微“跟手”的连续过渡；
     * - 逐帧 setProgressCompat(value, false)，避免 Material 内部动画被反复重置；
     * - 入场从 0 一次性补到目标值，后续仅在真正变化时才做动画。
     */
    private fun bindProgress(
        indicator: LinearProgressIndicator,
        value: Int,
    ) {
        val target = value.coerceIn(indicator.min, indicator.max)
        if (!progressRevealed) {
            // 首次挂载：先把 indicator 重置到 0，等布局完成再播放入场动画
            indicator.setProgressCompat(0, false)
            indicator.post {
                animProgress(indicator, 0, target)
            }
        } else if (indicator.progress != target) {
            animProgress(indicator, indicator.progress, target)
        }
    }

    private fun animProgress(indicator: LinearProgressIndicator, from: Int, to: Int) {
        progressAnimators[indicator]?.cancel()
        val animator = ValueAnimator.ofInt(from, to)
        animator.duration = PROGRESS_ANIM_DURATION_MS.toLong()
        animator.interpolator = PROGRESS_INTERPOLATOR
        animator.addUpdateListener { a ->
            indicator.setProgressCompat(a.animatedValue as Int, false)
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                progressAnimators.remove(indicator)
            }
        })
        animator.start()
        progressAnimators[indicator] = animator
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
        const val PROGRESS_ANIM_DURATION_MS = 520

        /** 与 Material3 进度条一致的减速缓动：起步轻快、收尾柔和。 */
        val PROGRESS_INTERPOLATOR = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        const val SECTION_PREFERENCES = "device_sections"
        const val KEY_REALTIME_EXPANDED = "realtime_expanded"
        const val KEY_SYSTEM_EXPANDED = "system_expanded"
        const val KEY_ROOT_EXPANDED = "root_expanded"
    }
}
