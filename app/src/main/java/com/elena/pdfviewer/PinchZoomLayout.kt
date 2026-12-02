package com.elena.pdfviewer

import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Pembungkus yang mengesan cubit-untuk-zoom dan ketik dua kali.
 * Semasa mencubit, anak pertama di-skala sebagai pratonton; bila jari diangkat,
 * listener diberitahu supaya halaman dilukis semula pada saiz sebenar (jelas).
 */
class PinchZoomLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onPinchCommit(ratio: Float, focusX: Float, focusY: Float)
        fun onDoubleTap(x: Float, y: Float)
    }

    var listener: Listener? = null

    /** Zoom semasa (dikemas kini oleh activity). */
    var zoom = 1f
    var minZoom = 1f
    var maxZoom = 5f

    private var live = 1f
    private var fx = 0f
    private var fy = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                live = 1f
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val child = getChildAt(0) ?: return false
                live = (live * detector.scaleFactor).coerceIn(minZoom / zoom, maxZoom / zoom)
                fx = detector.focusX
                fy = detector.focusY
                child.pivotX = fx
                child.pivotY = fy
                child.scaleX = live
                child.scaleY = live
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                val child = getChildAt(0)
                val ratio = live
                child?.scaleX = 1f
                child?.scaleY = 1f
                live = 1f
                if (abs(ratio - 1f) > 0.01f) listener?.onPinchCommit(ratio, fx, fy)
            }
        }
    ).apply { isQuickScaleEnabled = false }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                listener?.onDoubleTap(e.x, e.y)
                return true
            }
        }
    )

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        scaleDetector.onTouchEvent(ev)
        return scaleDetector.isInProgress
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        return true
    }
}
