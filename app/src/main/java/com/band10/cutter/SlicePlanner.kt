package com.band10.cutter

import kotlin.math.max
import kotlin.math.roundToInt

enum class BandOrientation {
    LANDSCAPE_90,
    PORTRAIT,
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
    val orientation: BandOrientation = BandOrientation.LANDSCAPE_90,
    val preset: QualityPreset = QualityPreset.HD_424,
    val trimMargins: Boolean = true,
    val enhanceText: Boolean = true,
    val invertForOled: Boolean = false,
    val overlapRatio: Float = 0.10f,
)

data class SliceRect(
    val top: Int,
    val bottom: Int,
    val pageIndex: Int,
    val totalPages: Int,
)

data class SlicePlan(
    val scaledWidth: Int,
    val scaledHeight: Int,
    val pageHeight: Int,
    val slices: List<SliceRect>,
    val outputWidth: Int,
    val outputHeight: Int,
)

object SlicePlanner {
    fun planSlices(
        srcWidth: Int,
        srcHeight: Int,
        options: ProcessOptions = ProcessOptions(),
    ): SlicePlan {
        require(srcWidth > 0 && srcHeight > 0) {
            "Image dimensions must be positive: ${srcWidth}x${srcHeight}"
        }
        require(options.overlapRatio in 0.0f..0.5f) {
            "overlapRatio must be in [0.0, 0.5]: ${options.overlapRatio}"
        }

        val scaledWidth: Int
        val pageHeight: Int
        when (options.orientation) {
            BandOrientation.LANDSCAPE_90 -> {
                // Map original width to the band's long edge (520 / 1040) for readable horizontal text
                scaledWidth = options.preset.longSide
                pageHeight = options.preset.shortSide
            }
            BandOrientation.PORTRAIT -> {
                scaledWidth = options.preset.shortSide
                pageHeight = options.preset.longSide
            }
        }

        val scaledHeight = max(1, (srcHeight * (scaledWidth.toDouble() / srcWidth)).roundToInt())
        val rawSlices = mutableListOf<Pair<Int, Int>>()

        if (scaledHeight <= pageHeight) {
            rawSlices.add(0 to scaledHeight)
        } else {
            val step = max(1, (pageHeight * (1.0f - options.overlapRatio)).roundToInt())
            var top = 0
            while (top + pageHeight < scaledHeight) {
                rawSlices.add(top to (top + pageHeight))
                top += step
            }
            val lastTop = scaledHeight - pageHeight
            if (rawSlices.isEmpty() || rawSlices.last().second < scaledHeight) {
                rawSlices.add(lastTop to scaledHeight)
            }
        }

        val total = rawSlices.size
        val slices = rawSlices.mapIndexed { idx, (t, b) ->
            SliceRect(top = t, bottom = b, pageIndex = idx, totalPages = total)
        }

        return SlicePlan(
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            pageHeight = pageHeight,
            slices = slices,
            outputWidth = options.preset.shortSide,
            outputHeight = options.preset.longSide,
        )
    }
}
