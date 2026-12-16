package com.band10.cutter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

class FixedFrameCropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onZoomChanged: ((zoomVsFitWidth: Float) -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var pendingRegion: CropRegion? = null
    private var capturedBands: List<Pair<Float, Float>> = emptyList()

    private val frameRect = RectF()
    private val drawMatrix = Matrix()

    private var scale = 1f
    private var fitWidthScale = 1f
    private var minScale = 0.5f
    private var maxScale = 5f
    private var offsetX = 0f
    private var offsetY = 0f

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val density = resources.displayMetrics.density

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint().apply {
        color = Color.argb(153, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val frameBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(85, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#60A5FA")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val capturedBandPaint = Paint().apply {
        color = Color.argb(175, 34, 197, 94)
        style = Paint.Style.FILL
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val bmp = bitmap ?: return false
                if (frameRect.isEmpty) return false
                val oldScale = scale
                val targetScale = (oldScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                val factor = targetScale / oldScale
                offsetX = detector.focusX - (detector.focusX - offsetX) * factor
                offsetY = detector.focusY - (detector.focusY - offsetY) * factor
                scale = targetScale
                clampOffsets(bmp)
                notifyZoomChanged()
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetToFitWidth()
                return true
            }
        }
    )

    fun setImageBitmap(newBitmap: Bitmap?, initialRegion: CropRegion? = null) {
        bitmap = newBitmap
        pendingRegion = initialRegion
        if (newBitmap == null) {
            capturedBands = emptyList()
            invalidate()
            return
        }
        if (!frameRect.isEmpty) {
            configureScaleBounds(newBitmap)
            val region = initialRegion ?: SlicePlanner.initialFitWidthRegion(newBitmap.width, newBitmap.height)
            applyCropRegionInternal(newBitmap, region)
            pendingRegion = null
        }
        invalidate()
    }

    fun setCropRegion(region: CropRegion) {
        val bmp = bitmap
        if (bmp == null || frameRect.isEmpty) {
            pendingRegion = region
            return
        }
        applyCropRegionInternal(bmp, region)
        invalidate()
    }

    fun getCurrentCropRegion(): CropRegion? {
        val bmp = bitmap ?: return null
        if (frameRect.isEmpty || scale <= 0f) return pendingRegion
        val bmpW = bmp.width.toFloat()
        val bmpH = bmp.height.toFloat()
        val left = (frameRect.left - offsetX) / (bmpW * scale)
        val top = (frameRect.top - offsetY) / (bmpH * scale)
        val right = (frameRect.right - offsetX) / (bmpW * scale)
        val bottom = (frameRect.bottom - offsetY) / (bmpH * scale)
        return CropRegion(left, top, right, bottom)
    }

    fun resetToFitWidth() {
        val bmp = bitmap ?: return
        if (frameRect.isEmpty) {
            pendingRegion = SlicePlanner.initialFitWidthRegion(bmp.width, bmp.height)
            return
        }
        applyCropRegionInternal(bmp, SlicePlanner.initialFitWidthRegion(bmp.width, bmp.height))
        invalidate()
    }

    fun setCapturedBands(bands: List<Pair<Float, Float>>) {
        capturedBands = bands
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val horizPad = 14f * density
        var frameW = max(40f, w - horizPad * 2f)
        var frameH = frameW / SlicePlanner.CROP_ASPECT_RATIO
        val maxFrameH = h * 0.72f
        if (frameH > maxFrameH) {
            frameH = maxFrameH
            frameW = frameH * SlicePlanner.CROP_ASPECT_RATIO
        }
        val left = (w - frameW) * 0.5f
        val top = (h - frameH) * 0.5f
        frameRect.set(left, top, left + frameW, top + frameH)

        val bmp = bitmap ?: return
        configureScaleBounds(bmp)
        val region = pendingRegion ?: SlicePlanner.initialFitWidthRegion(bmp.width, bmp.height)
        applyCropRegionInternal(bmp, region)
        pendingRegion = null
    }

    private fun configureScaleBounds(bmp: Bitmap) {
        fitWidthScale = frameRect.width() / bmp.width.toFloat()
        minScale = fitWidthScale * 0.45f
        maxScale = fitWidthScale * 5.0f
    }

    private fun applyCropRegionInternal(bmp: Bitmap, region: CropRegion) {
        configureScaleBounds(bmp)
        val regionW = max(0.05f, region.width)
        scale = (frameRect.width() / (bmp.width.toFloat() * regionW)).coerceIn(minScale, maxScale)
        offsetX = frameRect.centerX() - region.centerX * bmp.width.toFloat() * scale
        offsetY = frameRect.centerY() - region.centerY * bmp.height.toFloat() * scale
        clampOffsets(bmp)
        notifyZoomChanged()
    }

    private fun clampOffsets(bmp: Bitmap) {
        if (frameRect.isEmpty) return
        val scaledW = bmp.width * scale
        val scaledH = bmp.height * scale
        val minOverlapX = min(frameRect.width() * 0.25f, scaledW * 0.5f)
        val minOverlapY = min(frameRect.height() * 0.25f, scaledH * 0.5f)

        val minOffsetX = frameRect.left + minOverlapX - scaledW
        val maxOffsetX = frameRect.right - minOverlapX
        val minOffsetY = frameRect.top + minOverlapY - scaledH
        val maxOffsetY = frameRect.bottom - minOverlapY

        offsetX = offsetX.coerceIn(min(minOffsetX, maxOffsetX), max(minOffsetX, maxOffsetX))
        offsetY = offsetY.coerceIn(min(minOffsetY, maxOffsetY), max(minOffsetY, maxOffsetY))
    }

    private fun notifyZoomChanged() {
        if (fitWidthScale > 0f) {
            onZoomChanged?.invoke(scale / fitWidthScale)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#111827"))

        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled && !frameRect.isEmpty) {
            drawMatrix.reset()
            drawMatrix.setScale(scale, scale)
            drawMatrix.postTranslate(offsetX, offsetY)
            canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)

            // Draw captured band markers on the left margin of the crop window
            val scaledH = bmp.height * scale
            val markerLeft = max(0f, frameRect.left - 6f * density)
            val markerRight = frameRect.left - 1.5f * density
            if (markerRight > markerLeft) {
                capturedBands.forEach { (bandTopNorm, bandBottomNorm) ->
                    val y1 = (offsetY + bandTopNorm * scaledH).coerceIn(0f, height.toFloat())
                    val y2 = (offsetY + bandBottomNorm * scaledH).coerceIn(0f, height.toFloat())
                    if (y2 > y1 + 1f) {
                        canvas.drawRect(markerLeft, y1, markerRight, y2, capturedBandPaint)
                    }
                }
            }
        }

        if (frameRect.isEmpty) return

        val w = width.toFloat()
        val h = height.toFloat()
        // Scrim outside the fixed horizontal crop frame
        canvas.drawRect(0f, 0f, w, frameRect.top, scrimPaint)
        canvas.drawRect(0f, frameRect.bottom, w, h, scrimPaint)
        canvas.drawRect(0f, frameRect.top, frameRect.left, frameRect.bottom, scrimPaint)
        canvas.drawRect(frameRect.right, frameRect.top, w, frameRect.bottom, scrimPaint)

        // Subtle alignment guides inside frame
        val thirdH = frameRect.height() / 3f
        val thirdW = frameRect.width() / 3f
        canvas.drawLine(frameRect.left, frameRect.top + thirdH, frameRect.right, frameRect.top + thirdH, guidePaint)
        canvas.drawLine(frameRect.left, frameRect.top + thirdH * 2f, frameRect.right, frameRect.top + thirdH * 2f, guidePaint)
        canvas.drawLine(frameRect.left + thirdW, frameRect.top, frameRect.left + thirdW, frameRect.bottom, guidePaint)
        canvas.drawLine(frameRect.left + thirdW * 2f, frameRect.top, frameRect.left + thirdW * 2f, frameRect.bottom, guidePaint)

        // Bright border + corner handles
        canvas.drawRect(frameRect, frameBorderPaint)
        val cLen = 14f * density
        // Top-left
        canvas.drawLine(frameRect.left, frameRect.top, frameRect.left + cLen, frameRect.top, cornerPaint)
        canvas.drawLine(frameRect.left, frameRect.top, frameRect.left, frameRect.top + cLen, cornerPaint)
        // Top-right
        canvas.drawLine(frameRect.right - cLen, frameRect.top, frameRect.right, frameRect.top, cornerPaint)
        canvas.drawLine(frameRect.right, frameRect.top, frameRect.right, frameRect.top + cLen, cornerPaint)
        // Bottom-left
        canvas.drawLine(frameRect.left, frameRect.bottom, frameRect.left + cLen, frameRect.bottom, cornerPaint)
        canvas.drawLine(frameRect.left, frameRect.bottom - cLen, frameRect.left, frameRect.bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(frameRect.right - cLen, frameRect.bottom, frameRect.right, frameRect.bottom, cornerPaint)
        canvas.drawLine(frameRect.right, frameRect.bottom - cLen, frameRect.right, frameRect.bottom, cornerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        val dx = x - lastTouchX
                        val dy = y - lastTouchY
                        offsetX += dx
                        offsetY += dy
                        clampOffsets(bmp)
                        lastTouchX = x
                        lastTouchY = y
                        invalidate()
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIdx = event.actionIndex
                val pointerId = event.getPointerId(pointerIdx)
                if (pointerId == activePointerId) {
                    val newIdx = if (pointerIdx == 0) 1 else 0
                    if (newIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(newIdx)
                        lastTouchX = event.getX(newIdx)
                        lastTouchY = event.getY(newIdx)
                    } else {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }
}
