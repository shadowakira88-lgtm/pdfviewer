package com.elena.pdfviewer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.OverScroller
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * RecyclerView yang boleh di-zoom dan di-pan bebas (kiri/kanan/atas/bawah serentak).
 * Zoom dilukis pada kanvas (GPU) supaya licin; selepas zoom berhenti, [onSettled]
 * dipanggil supaya halaman dirender semula dengan resolusi tajam.
 */
class ZoomRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : RecyclerView(context, attrs) {

    var scale = 1f
        private set
    var posX = 0f
        private set
    var maxScale = 5f
    var onSettled: ((Float) -> Unit)? = null
    /** Ketikan tunggal; (x, y) dalam koordinat paparan ini. */
    var onTap: ((Float, Float) -> Unit)? = null
    /** Dipanggil bila zoom/anjakan melintang berubah (untuk menyelaraskan tindihan suntingan). */
    var onTransform: (() -> Unit)? = null

    /** Padding bawah asas (inset bar navigasi); jarak tambahan dikira mengikut zoom. */
    var basePadBottom = 0
        set(v) { field = v; updatePad() }

    private fun updatePad() {
        // Bila di-zoom, hanya H/skala kandungan kelihatan: tambah ruang supaya halaman terakhir boleh digulung hingga hujung
        val extra = if (scale > 1f && height > 0) (height - height / scale).toInt() else 0
        val b = basePadBottom + extra
        if (paddingBottom != b) setPadding(paddingLeft, paddingTop, paddingRight, b)
    }

    private var vRem = 0f
    private var lastFx = 0f
    private var lastFy = 0f
    private var lastX = 0f
    private var multi = false
    private val hScroller = OverScroller(context)
    private var anim: ValueAnimator? = null

    private val settle = Runnable { onSettled?.invoke(scale) }

    private val flingStep = object : Runnable {
        override fun run() {
            if (hScroller.computeScrollOffset()) {
                posX = hScroller.currX.toFloat()
                invalidate()
                onTransform?.invoke()
                postOnAnimation(this)
            }
        }
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
                anim?.cancel()
                hScroller.forceFinished(true)
                lastFx = d.focusX
                lastFy = d.focusY
                removeCallbacks(settle)
                return true
            }

            override fun onScale(d: ScaleGestureDetector): Boolean {
                // pan dua jari
                posX += d.focusX - lastFx
                val dyScreen = d.focusY - lastFy
                lastFx = d.focusX
                lastFy = d.focusY
                vRem += -dyScreen / scale
                zoomBy(d.scaleFactor, d.focusX, d.focusY)
                flushScroll()
                return true
            }

            override fun onScaleEnd(d: ScaleGestureDetector) {
                scheduleSettled()
            }
        }
    ).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onTap?.invoke(e.x, e.y)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                animateZoom(if (scale > 1.2f) 1f else 2.5f, e.x, e.y)
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (scale > 1.01f && abs(vx) > abs(vy) * 0.4f) {
                    hScroller.fling(posX.toInt(), 0, vx.toInt(), 0, minX().toInt(), 0, 0, 0)
                    postOnAnimation(flingStep)
                }
                return false
            }
        }
    )

    private fun minX(): Float = if (scale <= 1f) 0f else width - width * scale

    private fun clampPos() {
        posX = if (scale <= 1.001f) 0f else posX.coerceIn(minX(), 0f)
    }

    private fun flushScroll() {
        val dy = vRem.toInt()
        if (dy != 0) {
            vRem -= dy
            scrollBy(0, dy)
        }
    }

    /** Skala tetap pada titik fokus (fx, fy). */
    private fun zoomBy(factor: Float, fx: Float, fy: Float) {
        val old = scale
        val ns = (old * factor).coerceIn(1f, maxScale)
        if (ns != old) {
            val r = ns / old
            posX = fx - (fx - posX) * r
            vRem += fy * (1f / old - 1f / ns)
            scale = ns
        }
        clampPos()
        updatePad()
        invalidate()
        onTransform?.invoke()
    }

    private fun animateZoom(target: Float, fx: Float, fy: Float) {
        anim?.cancel()
        removeCallbacks(settle)
        val start = scale
        val a = ValueAnimator.ofFloat(0f, 1f).setDuration(200)
        a.addUpdateListener {
            val t = it.animatedValue as Float
            val ns = start + (target - start) * t
            zoomBy(ns / scale, fx, fy)
            flushScroll()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                scheduleSettled()
            }
        })
        anim = a
        a.start()
    }

    fun resetZoom() {
        anim?.cancel()
        scale = 1f
        posX = 0f
        updatePad()
        invalidate()
        onTransform?.invoke()
    }

    private fun scheduleSettled() {
        removeCallbacks(settle)
        postDelayed(settle, 160)
    }

    override fun dispatchDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(posX, 0f)
        canvas.scale(scale, scale)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clampPos()
        updatePad()
    }

    private fun scaled(ev: MotionEvent, action: Int = ev.actionMasked): MotionEvent {
        val t = MotionEvent.obtain(ev)
        t.action = action
        t.setLocation(ev.x / scale, ev.y / scale)
        return t
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestures.onTouchEvent(ev)
        scaleDetector.onTouchEvent(ev)
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            multi = false
            lastX = ev.x
            hScroller.forceFinished(true)
        }
        if (ev.pointerCount > 1 || scaleDetector.isInProgress) {
            if (!multi) {
                multi = true
                val c = scaled(ev, MotionEvent.ACTION_CANCEL)
                super.dispatchTouchEvent(c)
                c.recycle()
            }
            return true
        }
        if (multi) {
            // satu jari tinggal selepas cubit: abaikan sehingga sentuhan baharu
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) multi = false
            lastX = ev.x
            return true
        }
        if (action == MotionEvent.ACTION_MOVE && scale > 1f) {
            posX += ev.x - lastX
            clampPos()
            invalidate()
            onTransform?.invoke()
        }
        lastX = ev.x
        val t = scaled(ev)
        val r = super.dispatchTouchEvent(t)
        t.recycle()
        return r
    }
}
