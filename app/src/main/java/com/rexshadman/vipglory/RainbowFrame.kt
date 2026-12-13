package com.rexshadman.vipglory

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

/** চারপাশ ঘুরে ঘুরে চলা রেইনবো বর্ডার + glow, ভেতরে যেকোনো view রাখা যায়। */
class RainbowFrame(
    context: Context,
    radiusDp: Int = 14,
    strokeDp: Int = 3,
    fillColor: Int = 0xFF05070D.toInt(),
    private val durationMs: Long = 2800L
) : FrameLayout(context) {

    companion object {
        val COLORS = intArrayOf(
            0xFFFF2D55.toInt(), 0xFFFF9500.toInt(), 0xFFFFE600.toInt(),
            0xFF34C759.toInt(), 0xFF00D4FF.toInt(), 0xFF3B6CFF.toInt(),
            0xFFA855F7.toInt(), 0xFFFF2DD1.toInt(), 0xFFFF2D55.toInt()
        )
    }

    private val strokePx = Ui.dp(context, strokeDp).toFloat()
    private val glowPx = strokePx * 2.8f
    private val radiusPx = Ui.dp(context, radiusDp).toFloat()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = glowPx
        alpha = 70
    }
    private val box = RectF()
    private val shaderMatrix = Matrix()
    private var sweep: SweepGradient? = null
    private var angle = 0f
    private var animator: ValueAnimator? = null

    init {
        setWillNotDraw(false)
        val pad = (glowPx / 2f + strokePx / 2f).toInt() + Ui.dp(context, 1)
        setPadding(pad, pad, pad, pad)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val sg = SweepGradient(w / 2f, h / 2f, COLORS, null)
        sweep = sg
        linePaint.shader = sg
        glowPaint.shader = sg
        val inset = glowPx / 2f
        box.set(inset, inset, w - inset, h - inset)
    }

    override fun onDraw(canvas: Canvas) {
        shaderMatrix.setRotate(angle, width / 2f, height / 2f)
        sweep?.setLocalMatrix(shaderMatrix)
        canvas.drawRoundRect(box, radiusPx, radiusPx, fillPaint)
        canvas.drawRoundRect(box, radiusPx, radiusPx, glowPaint)
        canvas.drawRoundRect(box, radiusPx, radiusPx, linePaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                angle = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
