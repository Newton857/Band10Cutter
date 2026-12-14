package com.band10.cutter

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SourceImageInfo(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

data class ProcessedSlice(
    val sourceIndex: Int,
    val pageIndex: Int,
    val totalPages: Int,
    val bitmap: Bitmap,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
)

data class ProcessBatchResult(
    val sources: List<SourceImageInfo>,
    val slices: List<ProcessedSlice>,
)

object ImageProcessor {
    private const val MAX_DECODE_DIM = 2600
    private val JPEG_QUALITIES = intArrayOf(88, 82, 76, 70, 65)

    fun processImages(
        context: Context,
        uris: List<Uri>,
        options: ProcessOptions,
    ): ProcessBatchResult {
        val resolver = context.contentResolver
        val sources = mutableListOf<SourceImageInfo>()
        val allSlices = mutableListOf<ProcessedSlice>()

        uris.forEachIndexed { sourceIndex, uri ->
            val info = inspectImage(resolver, uri)
            sources.add(info)
            val decoded = decodeOrientedBitmap(resolver, uri)
                ?: throw IllegalStateException("无法读取图片：${info.displayName}")

            var working = decoded
            try {
                if (options.trimMargins) {
                    val trimmed = trimMarginsIfSafe(working)
                    if (trimmed !== working) {
                        working.recycle()
                        working = trimmed
                    }
                }

                val plan = SlicePlanner.planSlices(working.width, working.height, options)
                val scaled = if (working.width == plan.scaledWidth && working.height == plan.scaledHeight) {
                    working
                } else {
                    Bitmap.createScaledBitmap(working, plan.scaledWidth, plan.scaledHeight, true)
                }

                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }

                val isDarkBg = detectDarkBackground(working)
                val baseBg = if (isDarkBg) Color.BLACK else Color.WHITE

                plan.slices.forEach { rect ->
                    val sliceBmp = renderSliceBitmap(
                        scaled = working,
                        rect = rect,
                        plan = plan,
                        baseBg = baseBg,
                        options = options,
                    )
                    val jpegBytes = compressWithinTarget(sliceBmp, options.preset.targetMaxBytes)
                    allSlices.add(
                        ProcessedSlice(
                            sourceIndex = sourceIndex,
                            pageIndex = rect.pageIndex,
                            totalPages = rect.totalPages,
                            bitmap = sliceBmp,
                            jpegBytes = jpegBytes,
                            width = sliceBmp.width,
                            height = sliceBmp.height,
                        )
                    )
                }
            } finally {
                if (!working.isRecycled) {
                    working.recycle()
                }
            }
        }

        return ProcessBatchResult(sources = sources, slices = allSlices)
    }

    private fun inspectImage(resolver: ContentResolver, uri: Uri): SourceImageInfo {
        var displayName = "截图"
        var sizeBytes = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        var w = max(0, bounds.outWidth)
        var h = max(0, bounds.outHeight)
        val rotation = readExifRotation(resolver, uri)
        if (rotation == 90 || rotation == 270) {
            val tmp = w
            w = h
            h = tmp
        }
        return SourceImageInfo(uri, displayName, w, h, sizeBytes)
    }

    private fun decodeOrientedBitmap(resolver: ContentResolver, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > MAX_DECODE_DIM || bounds.outHeight / sample > MAX_DECODE_DIM) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val rotation = readExifRotation(resolver, uri)
        if (rotation == 0) return raw

        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun readExifRotation(resolver: ContentResolver, uri: Uri): Int {
        return try {
            resolver.openInputStream(uri)?.use { stream ->
                when (
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun trimMarginsIfSafe(src: Bitmap): Bitmap {
        var left = 0
        var top = 0
        var right = src.width
        var bottom = src.height

        // Phone screenshot heuristic: trim status bar (4.5%) and gesture bar (2.0%)
        if (src.height.toFloat() / src.width >= 1.6f && src.height >= 800) {
            top = (src.height * 0.045f).roundToInt()
            bottom = src.height - (src.height * 0.020f).roundToInt()
        }

        val bg = src.getPixel(left + 4, top + 4)
        val rowStride = max(1, (right - left) / 48)
        val colStride = max(1, (bottom - top) / 64)

        while (top < bottom - 40 && isUniformRow(src, top, left, right, rowStride, bg)) {
            top += 2
        }
        while (bottom > top + 40 && isUniformRow(src, bottom - 1, left, right, rowStride, bg)) {
            bottom -= 2
        }
        while (left < right - 40 && isUniformCol(src, left, top, bottom, colStride, bg)) {
            left += 2
        }
        while (right > left + 40 && isUniformCol(src, right - 1, top, bottom, colStride, bg)) {
            right -= 2
        }

        val pad = 8
        left = max(0, left - pad)
        top = max(0, top - pad)
        right = min(src.width, right + pad)
        bottom = min(src.height, bottom + pad)

        val newW = right - left
        val newH = bottom - top
        val areaRatio = (newW.toLong() * newH) / (src.width.toLong() * src.height).toFloat()
        if (newW < 80 || newH < 80 || areaRatio < 0.20f) {
            return src
        }
        if (left == 0 && top == 0 && newW == src.width && newH == src.height) {
            return src
        }
        return Bitmap.createBitmap(src, left, top, newW, newH)
    }

    private fun isUniformRow(
        bmp: Bitmap,
        y: Int,
        left: Int,
        right: Int,
        stride: Int,
        refColor: Int,
    ): Boolean {
        var x = left
        while (x < right) {
            if (!colorClose(bmp.getPixel(x, y), refColor)) return false
            x += stride
        }
        return true
    }

    private fun isUniformCol(
        bmp: Bitmap,
        x: Int,
        top: Int,
        bottom: Int,
        stride: Int,
        refColor: Int,
    ): Boolean {
        var y = top
        while (y < bottom) {
            if (!colorClose(bmp.getPixel(x, y), refColor)) return false
            y += stride
        }
        return true
    }

    private fun colorClose(c1: Int, c2: Int): Boolean {
        return abs(Color.red(c1) - Color.red(c2)) <= 16 &&
            abs(Color.green(c1) - Color.green(c2)) <= 16 &&
            abs(Color.blue(c1) - Color.blue(c2)) <= 16
    }

    private fun detectDarkBackground(bmp: Bitmap): Boolean {
        val samplePoints = listOf(
            bmp.getPixel(2, 2),
            bmp.getPixel(max(0, bmp.width - 3), 2),
            bmp.getPixel(2, max(0, bmp.height - 3)),
            bmp.getPixel(max(0, bmp.width - 3), max(0, bmp.height - 3)),
        )
        val avgLum = samplePoints.map { c ->
            0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        }.average()
        return avgLum < 96.0
    }

    private fun renderSliceBitmap(
        scaled: Bitmap,
        rect: SliceRect,
        plan: SlicePlan,
        baseBg: Int,
        options: ProcessOptions,
    ): Bitmap {
        val sliceH = rect.bottom - rect.top
        val sub = Bitmap.createBitmap(scaled, 0, rect.top, plan.scaledWidth, sliceH)
        val pageCanvasBmp = Bitmap.createBitmap(plan.scaledWidth, plan.pageHeight, Bitmap.Config.ARGB_8888)
        val effectiveBg = if (options.invertForOled) {
            if (baseBg == Color.WHITE) Color.BLACK else Color.WHITE
        } else {
            baseBg
        }
        try {
            val canvas = Canvas(pageCanvasBmp)
            canvas.drawColor(effectiveBg)
            val offsetY = max(0f, (plan.pageHeight - sliceH) / 2f)

            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            buildColorFilter(options)?.let { paint.colorFilter = it }
            canvas.drawBitmap(sub, 0f, offsetY, paint)
        } finally {
            sub.recycle()
        }

        if (options.orientation == BandOrientation.PORTRAIT) {
            return pageCanvasBmp
        }

        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(
            pageCanvasBmp,
            0,
            0,
            pageCanvasBmp.width,
            pageCanvasBmp.height,
            matrix,
            true
        )
        if (rotated !== pageCanvasBmp) {
            pageCanvasBmp.recycle()
        }
        return rotated
    }

    private fun buildColorFilter(options: ProcessOptions): ColorMatrixColorFilter? {
        if (!options.enhanceText && !options.invertForOled) return null
        val cm = ColorMatrix()
        if (options.enhanceText) {
            val contrast = 1.28f
            val translate = (-0.5f * contrast + 0.5f) * 255f
            cm.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
        }
        if (options.invertForOled) {
            cm.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
        }
        return ColorMatrixColorFilter(cm)
    }

    private fun compressWithinTarget(bitmap: Bitmap, targetMaxBytes: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        var best = ByteArray(0)
        for (q in JPEG_QUALITIES) {
            baos.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, baos)
            best = baos.toByteArray()
            if (best.size <= targetMaxBytes) {
                return best
            }
        }
        return best
    }
}
