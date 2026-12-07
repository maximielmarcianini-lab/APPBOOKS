package com.example.pdfreader

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max

/**
 * Root of the reader. A vertical drag that starts on the left edge changes the screen
 * brightness; every other touch goes to the pages as usual.
 */
class ReaderTouchLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    interface BrightnessListener {
        fun onBrightnessStart()

        /** [delta] is the drag distance as a fraction of the view height; up is positive. */
        fun onBrightnessChange(delta: Float)
        fun onBrightnessEnd()
    }

    var brightnessListener: BrightnessListener? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minEdge = 32f * resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var tracking = false
    private var dragging = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                tracking = brightnessListener != null && ev.x <= max(width * 0.1f, minEdge)
            }
            MotionEvent.ACTION_MOVE -> if (tracking && !dragging) {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 2) {
                    dragging = true
                    lastY = ev.y
                    brightnessListener?.onBrightnessStart()
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val delta = (lastY - ev.y) / height.coerceAtLeast(1)
                lastY = ev.y
                brightnessListener?.onBrightnessChange(delta)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                tracking = false
                brightnessListener?.onBrightnessEnd()
            }
        }
        return true
    }
}
