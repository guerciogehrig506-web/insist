package com.example.persistence

import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 轻量 Root 检测：只在获得实际 su 授权（uid=0）时判定为已获取 Root，
 * 仅存在 su 文件或 Magisk 目录时作为附加信息展示。
 */
object RootDetector {
    data class Status(
        val hasRoot: Boolean,
        val suPath: String?,
        val magisk: Boolean,
        val buildTags: String,
    )

    private val suPaths = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/system/sbin/su",
        "/vendor/bin/su",
        "/system_ext/bin/su",
        "/data/local/su",
        "/data/local/bin/su",
        "/data/local/xbin/su",
        "/su/bin/su",
    )

    @Volatile
    private var cached: Status? = null

    fun cachedStatus(): Status? = cached

    fun detect(): Status {
        val status = Status(
            hasRoot = canExecuteAsRoot(),
            suPath = suPaths.firstOrNull { File(it).exists() } ?: whichSu(),
            magisk = MAGISK_PATHS.any { File(it).exists() },
            buildTags = Build.TAGS.orEmpty(),
        )
        cached = status
        return status
    }

    private fun whichSu(): String? = try {
        val process = ProcessBuilder("which", "su").redirectErrorStream(true).start()
        val finished = process.waitFor(2, TimeUnit.SECONDS)
        if (!finished) {
            process.destroy()
            null
        } else {
            val output = process.inputStream.bufferedReader().use { it.readLine() }
            output?.trim()?.takeIf { process.exitValue() == 0 && it.isNotEmpty() }
        }
    } catch (_: Exception) {
        null
    }

    private fun canExecuteAsRoot(): Boolean = try {
        val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val finished = process.waitFor(3, TimeUnit.SECONDS)
        if (!finished) {
            process.destroy()
            false
        } else {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.exitValue() == 0 && output.contains("uid=0")
        }
    } catch (_: Exception) {
        false
    }

    private val MAGISK_PATHS = listOf(
        "/data/adb/magisk",
        "/sbin/.magisk",
        "/data/adb/modules",
    )
}
