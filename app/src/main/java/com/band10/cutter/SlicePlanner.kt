package com.band10.cutter

import kotlin.math.max
import kotlin.math.min

enum class BandDisplayMode {
    /** 横屏铺满手环长边：横框裁完顺时针旋转 90° → shortSide×longSide (424×1040 / 212×520) */
    BAND_LANDSCAPE_ROTATED_90,

    /** 手环竖屏正看：横框裁完不旋转 → longSide×shortSide (1040×424 / 520×212)，手环相册左右滑看 */
    BAND_PORTRAIT_UNROTATED,
}

enum class QualityPreset(
    val shortSide: Int,
    val longSide: Int,
    val targetMaxBytes: Int,
    val label: String,
) {
    SAFE_212(212, 520, 45 * 1024, "极速最稳 (212×520)"),
    HD_424(424, 1040, 110 * 1024, "高清看字 (424×1040)"),
}

data class ProcessOptions(
    val displayMode: BandDisplayMode = BandDisplayMode.BAND_LANDSCAPE_ROTATED_90,
    val preset: QualityPreset = QualityPreset.HD_424,
    val enhanceText: Boolean = true,
    val invertForOled: Boolean = false,
    val overlapRatio: Float = 0.12f,
) {
    val outputWidth: Int
        get() = when (displayMode) {
            BandDisplayMode.BAND_LANDSCAPE_ROTATED_90 -> preset.shortSide
            BandDisplayMode.BAND_PORTRAIT_UNROTATED -> preset.longSide
        }

    val outputHeight: Int
        get() = when (displayMode) {
            BandDisplayMode.BAND_LANDSCAPE_ROTATED_90 -> preset.longSide
            BandDisplayMode.BAND_PORTRAIT_UNROTATED -> preset.shortSide
        }
}

/**
 * 归一化裁剪区域（相对于原图宽高，正常范围为 0f..1f；
 * 允许 <0 或 >1，用于用户缩小图片留白时保留完整横框比例）。
 */
data class CropRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

data class AdvanceResult(
    val nextRegion: CropRegion,
    val reachedBottom: Boolean,
)

object SlicePlanner {
    const val CROP_ASPECT_RATIO: Float = 520f / 212f

    fun initialFitWidthRegion(srcWidth: Int, srcHeight: Int): CropRegion {
        require(srcWidth > 0 && srcHeight > 0) {
            "Image dimensions must be positive: ${srcWidth}x${srcHeight}"
        }
        val heightNorm = (srcWidth.toFloat() / CROP_ASPECT_RATIO) / srcHeight.toFloat()
        return if (heightNorm <= 1.0f) {
            CropRegion(left = 0f, top = 0f, right = 1f, bottom = heightNorm)
        } else {
            val top = (1f - heightNorm) * 0.5f
            CropRegion(left = 0f, top = top, right = 1f, bottom = top + heightNorm)
        }
    }

    fun advanceRegion(current: CropRegion, overlapRatio: Float = 0.12f): AdvanceResult {
        require(overlapRatio in 0.0f..0.5f) {
            "overlapRatio must be in [0.0, 0.5]: $overlapRatio"
        }
        require(current.height > 0f) {
            "CropRegion height must be positive: ${current.height}"
        }

        if (current.height >= 1.0f || current.bottom >= 1.0f - 0.002f) {
            return AdvanceResult(current, reachedBottom = true)
        }

        val step = current.height * (1.0f - overlapRatio)
        val newBottom = min(1.0f, current.bottom + step)
        val newTop = newBottom - current.height
        val next = current.copy(top = newTop, bottom = newBottom)
        return AdvanceResult(nextRegion = next, reachedBottom = newBottom >= 1.0f - 0.002f)
    }

    fun planVerticalSlicesFromRegion(
        current: CropRegion,
        overlapRatio: Float = 0.12f,
    ): List<CropRegion> {
        require(overlapRatio in 0.0f..0.5f) {
            "overlapRatio must be in [0.0, 0.5]: $overlapRatio"
        }
        require(current.width > 0f && current.height > 0f) {
            "CropRegion dimensions must be positive: ${current.width}x${current.height}"
        }

        val h = current.height
        if (h >= 1.0f) {
            val top = (1.0f - h) * 0.5f
            return listOf(current.copy(top = top, bottom = top + h))
        }

        val slices = mutableListOf<CropRegion>()
        val step = max(0.001f, h * (1.0f - overlapRatio))
        var top = 0f
        while (top + h < 1.0f - 0.001f) {
            slices.add(current.copy(top = top, bottom = top + h))
            top += step
        }
        val lastTop = 1.0f - h
        if (slices.isEmpty() || slices.last().bottom < 1.0f - 0.001f) {
            slices.add(current.copy(top = lastTop, bottom = 1.0f))
        }
        return slices
    }
}
