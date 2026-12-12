package com.example.persistence

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * 「画境观屿」流体进度胶囊（移植自 yizhe21803/nebula-capsules）。
 * 三个预设分别对应 NC-10 / NC-11 / NC-12，在设备页映射为电量 / 内存 / 存储。
 */
internal enum class FluidPreset(
    val profileIndex: Int,
    val seedKey: String,
    val motionFactor: Double,
    val dark: String,
    val accentA: String,
    val accentB: String,
    val glow: String,
    val motionSeed: Double,
    val broad: Double,
    val middle: Double,
    val detail: Double,
    val lobe: Double,
) {
    MODEL_TRAINING(
        profileIndex = 0,
        seedKey = "model-training-shader",
        motionFactor = 1.05,
        dark = "#2B1025",
        accentA = "#FF3F94",
        accentB = "#FF8A3D",
        glow = "#FFD8C2",
        motionSeed = 0.37,
        broad = 0.58,
        middle = 0.25,
        detail = 0.13,
        lobe = 0.24,
    ),
    AGENT_MIGRATION(
        profileIndex = 1,
        seedKey = "agent-migration-shader",
        motionFactor = 1.04,
        dark = "#0E1730",
        accentA = "#245BFF",
        accentB = "#00CFFF",
        glow = "#C2EEFF",
        motionSeed = 1.71,
        broad = 0.72,
        middle = 0.10,
        detail = 0.03,
        lobe = 0.18,
    ),
    VISUAL_TRAINING(
        profileIndex = 2,
        seedKey = "visual-training-shader",
        motionFactor = 1.04,
        dark = "#1A1330",
        accentA = "#7042FF",
        accentB = "#42F58D",
        glow = "#E1C2FF",
        motionSeed = 2.83,
        broad = 0.66,
        middle = 0.16,
        detail = 0.06,
        lobe = 0.23,
    ),
    ;

    val colors01: Array<FloatArray> by lazy {
        arrayOf(
            hexToRgb01(dark),
            hexToRgb01(accentA),
            hexToRgb01(accentB),
            hexToRgb01(glow),
        )
    }

    val seed: Float by lazy {
        (stringSeed(seedKey) * 13.7 + 1.0).toFloat()
    }

    val motionScale: Float by lazy {
        (PROGRESS_MOTION_MAX_PX * motionFactor / 1257.0).toFloat()
    }
}

internal fun hexToRgb01(hex: String): FloatArray {
    val value = hex.removePrefix("#").toLong(16)
    return floatArrayOf(
        ((value shr 16) and 0xFF) / 255f,
        ((value shr 8) and 0xFF) / 255f,
        (value and 0xFF) / 255f,
    )
}

/** FNV-1a 32 位哈希，与上游 stringSeed 完全一致。 */
internal fun stringSeed(value: String): Double {
    var hash = 2_166_136_261L
    for (ch in value) {
        hash = hash xor ch.code.toLong()
        hash = (hash * 1_677_7619L) and 0xFFFFFFFFL
    }
    return hash / 4_294_967_295.0
}

private const val PROGRESS_MOTION_WIDTH = 240
private const val PROGRESS_MOTION_HEIGHT = 80
internal const val PROGRESS_MOTION_DURATION = 12.0f
private const val PROGRESS_MOTION_MAX_PX = 40.0

private val MOTION_CACHE = ConcurrentHashMap<FluidPreset, ByteArray>()

/** 与上游 createMotionData 逐像素一致的运动数据纹理（240×80，单通道）。 */
internal fun motionData(preset: FluidPreset): ByteArray =
    MOTION_CACHE.getOrPut(preset) {
        val data = ByteArray(PROGRESS_MOTION_WIDTH * PROGRESS_MOTION_HEIGHT)
        for (x in 0 until PROGRESS_MOTION_WIDTH) {
            val time = (x.toDouble() / PROGRESS_MOTION_WIDTH) * PI * 2.0
            val centerA = 0.28 + sin(time * 0.53 + preset.motionSeed) * 0.13
            val centerB = 0.70 + cos(time * 0.47 + preset.motionSeed * 1.7) * 0.12
            for (y in 0 until PROGRESS_MOTION_HEIGHT) {
                val ratio = y.toDouble() / (PROGRESS_MOTION_HEIGHT - 1).coerceAtLeast(1)
                val envelope = sin(PI * ratio).coerceAtLeast(0.0).pow(0.48)
                val broad = sin(ratio * PI * 2 * 1.35 + time * 0.58 + preset.motionSeed) * preset.broad
                val middle =
                    sin(ratio * PI * 2 * 3.2 - time * 0.91 + preset.motionSeed * 2.1) * preset.middle
                val detail =
                    sin(ratio * PI * 2 * 6.1 + time * 1.31 + preset.motionSeed * 3.2) * preset.detail
                val lobes = (
                    gaussian(ratio, centerA, 0.09) * sin(time * 1.11 + preset.motionSeed * 4.0) -
                        gaussian(ratio, centerB, 0.10) * cos(time * 0.97 + preset.motionSeed * 3.3)
                    ) * preset.lobe
                val normalized =
                    ((broad + middle + detail + lobes) * envelope).coerceIn(-1.0, 1.0)
                data[y * PROGRESS_MOTION_WIDTH + x] =
                    ((normalized * 0.5 + 0.5) * 255).toInt().toByte()
            }
        }
        data
    }

private fun gaussian(value: Double, center: Double, width: Double): Double {
    val delta = (value - center) / width.coerceAtLeast(0.001)
    return exp(-delta * delta)
}

internal const val MOTION_TEXTURE_WIDTH = PROGRESS_MOTION_WIDTH
internal const val MOTION_TEXTURE_HEIGHT = PROGRESS_MOTION_HEIGHT
