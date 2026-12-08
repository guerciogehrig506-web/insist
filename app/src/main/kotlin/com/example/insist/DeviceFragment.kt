package com.example.insist

import android.app.ActivityManager
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import com.example.insist.databinding.FragmentDeviceBinding
import com.example.insist.databinding.ViewInfoRowBinding
import com.example.insist.databinding.ViewPermissionRowBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class DeviceFragment : Fragment() {
    private var _binding: FragmentDeviceBinding? = null
    private val binding get() = _binding!!

    private val refreshHandler = Handler(Looper.getMainLooper())
    private val realtimeValues = mutableMapOf<RealtimeKey, TextView>()
    private val permissionPreferences by lazy {
        requireContext().applicationContext.getSharedPreferences(
            RUNTIME_PERMISSIONS,
            Context.MODE_PRIVATE,
        )
    }
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (_binding != null) buildPermissionRows()
    }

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
        bindStaticInfo()
        buildRealtimeRows()
        buildPermissionRows()
        buildSystemRows()
        setupSectionToggles()
        updateRealtime()
    }

    private fun setupSectionToggles() {
        val preferences = requireContext().getSharedPreferences(
            SECTION_PREFERENCES,
            Context.MODE_PRIVATE,
        )
        var permissionExpanded = preferences.getBoolean(KEY_PERMISSION_EXPANDED, false)
        var systemExpanded = preferences.getBoolean(KEY_SYSTEM_EXPANDED, false)

        fun applyState(expanded: Boolean, card: View, chevron: View) {
            card.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (expanded) 90f else 0f).setDuration(160L).start()
        }

        applyState(permissionExpanded, binding.permissionCard, binding.permissionChevron)
        applyState(systemExpanded, binding.systemCard, binding.systemChevron)

        binding.permissionSectionHeader.setOnClickListener {
            permissionExpanded = !permissionExpanded
            applyState(permissionExpanded, binding.permissionCard, binding.permissionChevron)
            preferences.edit { putBoolean(KEY_PERMISSION_EXPANDED, permissionExpanded) }
        }
        binding.systemSectionHeader.setOnClickListener {
            systemExpanded = !systemExpanded
            applyState(systemExpanded, binding.systemCard, binding.systemChevron)
            preferences.edit { putBoolean(KEY_SYSTEM_EXPANDED, systemExpanded) }
        }
    }

    override fun onResume() {
        super.onResume()
        buildPermissionRows()
        refreshHandler.post(refreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        refreshHandler.removeCallbacks(refreshRunnable)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        refreshHandler.removeCallbacks(refreshRunnable)
        realtimeValues.clear()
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

    private fun buildPermissionRows() {
        val permissions = listOf(
            getString(R.string.perm_notification) to Manifest.permission.POST_NOTIFICATIONS,
            getString(R.string.perm_camera) to Manifest.permission.CAMERA,
            getString(R.string.perm_microphone) to Manifest.permission.RECORD_AUDIO,
            getString(R.string.perm_location) to Manifest.permission.ACCESS_FINE_LOCATION,
            getString(R.string.perm_contacts) to Manifest.permission.READ_CONTACTS,
            getString(R.string.perm_phone_state) to Manifest.permission.READ_PHONE_STATE,
            getString(R.string.perm_activity) to Manifest.permission.ACTIVITY_RECOGNITION,
            getString(R.string.perm_bluetooth) to Manifest.permission.BLUETOOTH_CONNECT,
            getString(R.string.perm_bluetooth_scan) to Manifest.permission.BLUETOOTH_SCAN,
            getString(R.string.perm_calendar) to Manifest.permission.READ_CALENDAR,
            getString(R.string.perm_sms) to Manifest.permission.READ_SMS,
            getString(R.string.perm_call_log) to Manifest.permission.READ_CALL_LOG,
            getString(R.string.perm_body_sensors) to Manifest.permission.BODY_SENSORS,
            getString(R.string.perm_nearby_wifi) to Manifest.permission.NEARBY_WIFI_DEVICES,
            getString(R.string.perm_storage) to Manifest.permission.READ_MEDIA_IMAGES,
            getString(R.string.perm_media_video) to Manifest.permission.READ_MEDIA_VIDEO,
            getString(R.string.perm_media_audio) to Manifest.permission.READ_MEDIA_AUDIO,
        )

        binding.permissionContainer.removeAllViews()
        permissions.forEach { (label, permission) ->
            val row = ViewPermissionRowBinding.inflate(layoutInflater, binding.permissionContainer, false)
            val granted = ContextCompat.checkSelfPermission(
                requireContext(),
                permission,
            ) == PackageManager.PERMISSION_GRANTED

            row.permissionLabel.text = label
            row.permissionStatus.setText(
                if (granted) R.string.permission_granted else R.string.permission_denied,
            )
            row.permissionStatus.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    requireContext(),
                    if (granted) R.color.status_granted_bg else R.color.status_denied_bg,
                ),
            )
            row.permissionStatus.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (granted) R.color.status_granted_fg else R.color.status_denied_fg,
                ),
            )
            row.root.setOnClickListener {
                if (granted) {
                    Snackbar.make(
                        binding.root,
                        R.string.permission_already_granted,
                        Snackbar.LENGTH_SHORT,
                    ).show()
                } else {
                    requestPermission(permission)
                }
            }
            binding.permissionContainer.addView(row.root)
        }
    }

    private fun requestPermission(permission: String) {
        val requestedBefore = permissionPreferences.getBoolean(permission, false)
        if (!requestedBefore || shouldShowRequestPermissionRationale(permission)) {
            permissionPreferences.edit {
                putBoolean(permission, true)
            }
            permissionLauncher.launch(permission)
        } else {
            showPermissionSettingsDialog()
        }
    }

    private fun showPermissionSettingsDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.permission_settings_title)
            .setMessage(R.string.permission_settings_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.permission_settings_action) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().packageName, null),
                )
                startActivity(intent)
            }
            .show()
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

        binding.memoryValue.text = "${formatBytes(memory.used)} / ${formatBytes(memory.total)}"
        binding.memoryProgress.setProgressCompat(memory.percent, true)
        binding.storageValue.text = "${formatBytes(storage.used)} / ${formatBytes(storage.total)}"
        binding.storageProgress.setProgressCompat(storage.percent, true)

        binding.headerBattery.text = battery?.let { "${it.percent}%" } ?: getString(R.string.unknown_value)
        binding.headerMemory.text = "${memory.percent}%"
        binding.headerStorage.text = "${storage.percent}%"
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

    private companion object {
        const val REFRESH_INTERVAL_MS = 3000L
        const val RUNTIME_PERMISSIONS = "runtime_permissions"
        const val SECTION_PREFERENCES = "device_sections"
        const val KEY_PERMISSION_EXPANDED = "permission_expanded"
        const val KEY_SYSTEM_EXPANDED = "system_expanded"
    }
}
