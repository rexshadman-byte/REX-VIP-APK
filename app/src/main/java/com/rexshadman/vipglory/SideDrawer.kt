package com.rexshadman.vipglory

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * ডান পাশের প্রিমিয়াম ড্রয়ার (Support / Updates)। ডান কিনারার সোনালি ট্যাব টেনে খোলা যায়, প্যানেল বা
 * পেছনের অন্ধকার জায়গা টেনে/চেপে বন্ধ করা যায়। ট্যাবে ট্যাপ করলেও খোলে/বন্ধ হয়।
 */
@SuppressLint("ClickableViewAccessibility")
class SideDrawer(private val ctx: Context, host: FrameLayout, content: View) {
    private val w = minOf(Ui.dp(ctx, 280), (ctx.resources.displayMetrics.widthPixels * 0.82f).toInt())
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val scrim = View(ctx)
    private val panel = FrameLayout(ctx)
    private val handle = TextView(ctx)
    private var anim: ValueAnimator? = null

    val isOpen: Boolean get() = panel.translationX < w * 0.5f

    init {
        scrim.setBackgroundColor(Color.BLACK)
        scrim.alpha = 0f
        scrim.visibility = View.GONE
        scrim.setOnTouchListener(dragListener(false))
        host.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val r = Ui.dp(ctx, 22).toFloat()
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF1A0B38.toInt(), 0xFF0B1A3A.toInt(), 0xFF240F33.toInt())
        )
        bg.cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        bg.setStroke(Ui.dp(ctx, 1), 0xFFFFD36B.toInt())
        panel.background = bg
        panel.elevation = Ui.dp(ctx, 18).toFloat()
        panel.addView(content, FrameLayout.LayoutParams(-1, -1))
        panel.setOnTouchListener(dragListener(false))
        host.addView(panel, FrameLayout.LayoutParams(w, -1, Gravity.END))

        val hbg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFFFE08A.toInt(), 0xFFE0A93B.toInt()))
        val hr = Ui.dp(ctx, 12).toFloat()
        hbg.cornerRadii = floatArrayOf(hr, hr, 0f, 0f, 0f, 0f, hr, hr)
        handle.background = hbg
        handle.gravity = Gravity.CENTER
        handle.setTextColor(0xFF2A1A00.toInt())
        handle.typeface = Typeface.DEFAULT_BOLD
        handle.textSize = 16f
        handle.alpha = 0.92f
        handle.elevation = Ui.dp(ctx, 19).toFloat()
        handle.setOnTouchListener(dragListener(true))
        host.addView(handle, FrameLayout.LayoutParams(Ui.dp(ctx, 26), Ui.dp(ctx, 110), Gravity.END or Gravity.CENTER_VERTICAL))

        apply(w.toFloat())
    }

    private fun apply(tx: Float) {
        val t = tx.coerceIn(0f, w.toFloat())
        panel.translationX = t
        handle.translationX = t - w
        val p = 1f - t / w
        scrim.alpha = 0.6f * p
        scrim.visibility = if (p > 0.01f) View.VISIBLE else View.GONE
        handle.text = if (p > 0.5f) "❯" else "❮"
    }

    private fun animateTo(target: Float) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(panel.translationX, target).apply {
            duration = 230
            interpolator = DecelerateInterpolator()
            addUpdateListener { apply(it.animatedValue as Float) }
            start()
        }
    }

    fun open() = animateTo(0f)
    fun close() = animateTo(w.toFloat())
    fun toggle() = if (isOpen) close() else open()

    private fun dragListener(isHandle: Boolean): View.OnTouchListener {
        var downX = 0f
        var startTx = 0f
        var moved = false
        return View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.cancel()
                    downX = e.rawX
                    startTx = panel.translationX
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    if (abs(dx) > slop) moved = true
                    if (moved) apply(startTx + dx)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        if (panel.translationX < w * 0.5f) open() else close()
                    } else if (isHandle) {
                        toggle()
                    } else if (v === scrim) {
                        close()
                    }
                    true
                }
                else -> true
            }
        }
    }
}
