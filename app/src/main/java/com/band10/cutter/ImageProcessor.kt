package com.band10.cutter

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SourceImageInfo(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val exifRotation: Int,
)

data class LoadedSourceImage(
    val info: SourceImageInfo,
    val previewBitmap: Bitmap,
    val previewSampleSize: Int,
    val isDarkBg: Boolean,
)

data class CapturedSliceSpec(
    val id: Long,
    val sourceIndex: Int,
    val uri: Uri,
    val cropRegion: CropRegion,
)

data class ProcessedSlice(
    val id: Long,
    val sourceIndex: Int,
    val uri: Uri,
    val cropRegion: CropRegion,
    val bitmap: Bitmap,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
)

object ImageProcessor {
    // Allow native 1:1 decoding for Xiaomi 15 screenshots (1200x2670) without blur
    private const val MAX_PREVIEW_DIM = 4096
    private val JPEG_QUALITIES = intArrayOf(88, 82, 76, 70, 64, 58, 52, 46, 40)

    fun loadSourceImage(context: Context, uri: Uri): LoadedSourceImage {
        val resolver = context.contentResolver
        val (displayName, sizeBytes) = queryMeta(resolver, uri)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("无法读取图片：$displayName")
        }

        val exifRotation = readExifRotation(resolver, uri)
        val origW: Int
        val origH: Int
        if (exifRotation == 90 || exifRotation == 270) {
            origW = bounds.outHeight
            origH = bounds.outWidth
        } else {
            origW = bounds.outWidth
            origH = bounds.outHeight
        }

        var sample = 1
        while (bounds.outWidth / sample > MAX_PREVIEW_DIM || bounds.outHeight / sample > MAX_PREVIEW_DIM) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalStateException("无法解码图片：$displayName")

        val oriented = if (exifRotation == 0) {
            raw
        } else {
            val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (rotated !== raw) raw.recycle()
            rotated
        }

        val isDark = detectDarkBackground(oriented)
        val info = SourceImageInfo(
            uri = uri,
            displayName = displayName,
            width = origW,
            height = origH,
            sizeBytes = sizeBytes,
            exifRotation = exifRotation,
        )
        return LoadedSourceImage(
            info = info,
            previewBitmap = oriented,
            previewSampleSize = sample,
            isDarkBg = isDark,
        )
    }

    fun renderCropSlice(
        context: Context,
        spec: CapturedSliceSpec,
        source: LoadedSourceImage,
        options: ProcessOptions,
    ): ProcessedSlice {
        val canvasW = options.preset.longSide
        val canvasH = options.preset.shortSide
        val horizontalBmp = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)

        val baseBg = if (source.isDarkBg) Color.BLACK else Color.WHITE
        val effectiveBg = if (options.invertForOled) {
            if (baseBg == Color.WHITE) Color.BLACK else Color.WHITE
        } else {
            baseBg
        }

        val canvas = Canvas(horizontalBmp)
        canvas.drawColor(effectiveBg)

        val region = spec.cropRegion
        val interLeft = max(0f, region.left)
        val interTop = max(0f, region.top)
        val interRight = min(1f, region.right)
        val interBottom = min(1f, region.bottom)

        if (interRight > interLeft && interBottom > interTop && region.width > 0f && region.height > 0f) {
            val dstRect = RectF(
                ((interLeft - region.left) / region.width) * canvasW,
                ((interTop - region.top) / region.height) * canvasH,
                ((interRight - region.left) / region.width) * canvasW,
                ((interBottom - region.top) / region.height) * canvasH,
            )
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            buildColorFilter(options)?.let { paint.colorFilter = it }

            var drewHighRes = false
            if (source.previewSampleSize > 1 && source.info.exifRotation == 0) {
                drewHighRes = tryDrawHighResRegion(
                    resolver = context.contentResolver,
                    source = source.info,
                    interLeft = interLeft,
                    interTop = interTop,
                    interRight = interRight,
                    interBottom = interBottom,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    canvas = canvas,
                    dstRect = dstRect,
                    paint = paint,
                )
            }

            if (!drewHighRes && !source.previewBitmap.isRecycled) {
                val bmp = source.previewBitmap
                val srcW = bmp.width
                val srcH = bmp.height
                val l = (interLeft * srcW).roundToInt().coerceIn(0, max(0, srcW - 1))
                val t = (interTop * srcH).roundToInt().coerceIn(0, max(0, srcH - 1))
                val r = (interRight * srcW).roundToInt().coerceIn(l + 1, srcW)
                val b = (interBottom * srcH).roundToInt().coerceIn(t + 1, srcH)
                if (r > l && b > t) {
                    canvas.drawBitmap(bmp, Rect(l, t, r, b), dstRect, paint)
                }
            }
        }

        val finalBmp = when (options.displayMode) {
            BandDisplayMode.BAND_LANDSCAPE_ROTATED_90 -> {
                val matrix = Matrix().apply { postRotate(90f) }
                val rotated = Bitmap.createBitmap(
                    horizontalBmp,
                    0,
                    0,
                    horizontalBmp.width,
                    horizontalBmp.height,
                    matrix,
                    true,
                )
                if (rotated !== horizontalBmp) {
                    horizontalBmp.recycle()
                }
                rotated
            }

            BandDisplayMode.BAND_PORTRAIT_UNROTATED -> horizontalBmp
        }

        val jpegBytes = compressWithinTarget(finalBmp, options.preset.targetMaxBytes)
        return ProcessedSlice(
            id = spec.id,
            sourceIndex = spec.sourceIndex,
            uri = spec.uri,
            cropRegion = spec.cropRegion,
            bitmap = finalBmp,
            jpegBytes = jpegBytes,
            width = finalBmp.width,
            height = finalBmp.height,
        )
    }

    fun rerenderSpecs(
        context: Context,
        specs: List<CapturedSliceSpec>,
        sources: List<LoadedSourceImage>,
        options: ProcessOptions,
    ): List<ProcessedSlice> {
        return specs.mapNotNull { spec ->
            val src = sources.getOrNull(spec.sourceIndex) ?: return@mapNotNull null
            renderCropSlice(context, spec, src, options)
        }
    }

    private fun tryDrawHighResRegion(
        resolver: ContentResolver,
        source: SourceImageInfo,
        interLeft: Float,
        interTop: Float,
        interRight: Float,
        interBottom: Float,
        canvasW: Int,
        canvasH: Int,
        canvas: Canvas,
        dstRect: RectF,
        paint: Paint,
    ): Boolean {
        return try {
            val l = (interLeft * source.width).roundToInt().coerceIn(0, max(0, source.width - 1))
            val t = (interTop * source.height).roundToInt().coerceIn(0, max(0, source.height - 1))
            val r = (interRight * source.width).roundToInt().coerceIn(l + 1, source.width)
            val b = (interBottom * source.height).roundToInt().coerceIn(t + 1, source.height)
            val regionRect = Rect(l, t, r, b)

            var regionSample = 1
            while (regionRect.width() / regionSample > canvasW * 2 &&
                regionRect.height() / regionSample > canvasH * 2
            ) {
                regionSample *= 2
            }

            val regionOpts = BitmapFactory.Options().apply {
                inSampleSize = regionSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val regionBmp = resolver.openInputStream(source.uri)?.use { stream ->
                val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(stream)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(stream, false)
                }
                try {
                    decoder?.decodeRegion(regionRect, regionOpts)
                } finally {
                    decoder?.recycle()
                }
            } ?: return false

            try {
                canvas.drawBitmap(
                    regionBmp,
                    Rect(0, 0, regionBmp.width, regionBmp.height),
                    dstRect,
                    paint,
                )
                true
            } finally {
                regionBmp.recycle()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun queryMeta(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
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
        return displayName to sizeBytes
    }

    private fun readExifRotation(resolver: ContentResolver, uri: Uri): Int {
        return try {
            resolver.openInputStream(uri)?.use { stream ->
                when (
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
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

    private fun detectDarkBackground(bmp: Bitmap): Boolean {
        val samplePoints = listOf(
            bmp.getPixel(min(2, bmp.width - 1), min(2, bmp.height - 1)),
            bmp.getPixel(max(0, bmp.width - 3), min(2, bmp.height - 1)),
            bmp.getPixel(min(2, bmp.width - 1), max(0, bmp.height - 3)),
            bmp.getPixel(max(0, bmp.width - 3), max(0, bmp.height - 3)),
        )
        val avgLum = samplePoints.map { c ->
            0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        }.average()
        return avgLum < 96.0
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
