package com.example.pdfreader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs

/**
 * Page view with pinch-to-zoom, double-tap zoom and panning, built on Matrix +
 * ScaleGestureDetector (no third-party library).
 *
 * The displayed matrix is baseMatrix (fit the bitmap in the view) followed by suppMatrix
 * (the user's zoom and pan, in view pixels). Because suppMatrix does not depend on the
 * bitmap size, a sharper bitmap can replace the current one while zoomed without any jump.
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatImageView(context, attrs) {

    /** Single tap, with x as a fraction of the view width (0 = left edge, 1 = right edge). */
    var onSingleTap: ((xFraction: Float) -> Unit)? = null

    /** Called when a zoom gesture or animation ends, with the final zoom level. */
    var onZoomSettled: ((scale: Float) -> Unit)? = null

    private val baseMatrix = Matrix()
    private val suppMatrix = Matrix()
    private val drawMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val bounds = RectF()
    private var animator: ValueAnimator? = null

    /** Current zoom level, 1 = whole page visible. */
    val scale: Float
        get() {
            suppMatrix.getValues(matrixValues)
            return matrixValues[Matrix.MSCALE_X]
        }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val current = scale
                val target = (current * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                val factor = target / current
                suppMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                fixBoundsAndApply()
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                onZoomSettled?.invoke(scale)
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke(if (width > 0) e.x / width else 0.5f)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val target = if (scale > MIN_SCALE + 0.05f) MIN_SCALE else DOUBLE_TAP_SCALE
                animateScaleTo(target, e.x, e.y)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (scale <= MIN_SCALE + 0.01f || scaleDetector.isInProgress) return false
                suppMatrix.postTranslate(-distanceX, -distanceY)
                fixBoundsAndApply()
                // At the page edge, give the horizontal swipe back to the ViewPager.
                if (abs(distanceX) > abs(distanceY) && isAtHorizontalEdge(distanceX)) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
        // Double-tap-and-drag zoom would fight with double-tap zoom.
        scaleDetector.isQuickScaleEnabled = false
    }

    /**
     * Shows a bitmap. With [keepZoom] the current zoom and pan stay as they are, which is used
     * to swap in a sharper rendering of the same page.
     */
    fun setPageBitmap(bitmap: Bitmap?, keepZoom: Boolean = false) {
        if (!keepZoom) {
            animator?.cancel()
            suppMatrix.reset()
        }
        setImageBitmap(bitmap)
        updateBaseMatrix()
    }

    fun resetZoom() {
        animator?.cancel()
        suppMatrix.reset()
        fixBoundsAndApply()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateBaseMatrix()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                // While zoomed, this view pans; otherwise the ViewPager may take the swipe.
                parent?.requestDisallowInterceptTouchEvent(scale > MIN_SCALE + 0.01f)
            }
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    private fun animateScaleTo(target: Float, focusX: Float, focusY: Float) {
        animator?.cancel()
        val from = scale
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val wanted = from + (target - from) * (anim.animatedValue as Float)
                val factor = wanted / scale
                suppMatrix.postScale(factor, factor, focusX, focusY)
                fixBoundsAndApply()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onZoomSettled?.invoke(scale)
                }
            })
        }
        animator?.start()
    }

    private fun isAtHorizontalEdge(distanceX: Float): Boolean {
        displayedBounds() ?: return true
        return if (distanceX > 0) bounds.right <= width + 1f else bounds.left >= -1f
    }

    /** Fills [bounds] with where the bitmap is drawn now; null when there is nothing drawn. */
    private fun displayedBounds(): RectF? {
        val d = drawable ?: return null
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(suppMatrix)
        bounds.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        drawMatrix.mapRect(bounds)
        return bounds
    }

    private fun updateBaseMatrix() {
        val d = drawable
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (d == null || vw <= 0f || vh <= 0f || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) {
            return
        }
        baseMatrix.setRectToRect(
            RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()),
            RectF(0f, 0f, vw, vh),
            Matrix.ScaleToFit.CENTER
        )
        fixBoundsAndApply()
    }

    /** Keeps the page inside the view (centred when smaller) and applies the matrix. */
    private fun fixBoundsAndApply() {
        val r = displayedBounds()
        if (r != null && width > 0 && height > 0) {
            val w = width.toFloat()
            val h = height.toFloat()
            val dx = when {
                r.width() <= w -> (w - r.width()) / 2f - r.left
                r.left > 0f -> -r.left
                r.right < w -> w - r.right
                else -> 0f
            }
            val dy = when {
                r.height() <= h -> (h - r.height()) / 2f - r.top
                r.top > 0f -> -r.top
                r.bottom < h -> h - r.bottom
                else -> 0f
            }
            suppMatrix.postTranslate(dx, dy)
        }
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(suppMatrix)
        imageMatrix = drawMatrix
    }

    companion object {
        const val MIN_SCALE = 1f
        const val MAX_SCALE = 5f
        const val DOUBLE_TAP_SCALE = 2.5f
    }
}
