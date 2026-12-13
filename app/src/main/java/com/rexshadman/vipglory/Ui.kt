package com.rexshadman.vipglory

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object Ui {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun screenBg() = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(10, 10, 25), Color.rgb(28, 12, 48), Color.rgb(8, 20, 38))
    )

    fun card(ctx: Context, fill: Int = 0x33FFFFFF, stroke: Int = 0xFF8A62FF.toInt()): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fill)
        d.cornerRadius = dp(ctx, 12).toFloat()
        d.setStroke(dp(ctx, 1), stroke)
        return d
    }

    /**
     * প্রিমিয়াম বাটন: গ্রেডিয়েন্ট + হালকা সাদা/সোনালি বর্ডার (glow), ripple, চাপলে ছোট হয়ে আবার ফিরে আসে।
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun button(
        ctx: Context,
        label: String,
        colors: IntArray = intArrayOf(0xFF8A2BE2.toInt(), 0xFF00BCD4.toInt()),
        size: Float = 14f,
        stroke: Int = 0x66FFFFFF
    ): Button {
        val b = Button(ctx)
        b.text = label
        b.setTextColor(Color.WHITE)
        b.textSize = size
        b.isAllCaps = false
        b.typeface = Typeface.DEFAULT_BOLD
        b.letterSpacing = 0.03f
        b.setShadowLayer(4f, 0f, 2f, 0x88000000.toInt())
        b.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0)
        val r = dp(ctx, 16).toFloat()
        val bg = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors)
        bg.cornerRadius = r
        bg.setStroke(dp(ctx, 1), stroke)
        val mask = GradientDrawable()
        mask.setColor(Color.WHITE)
        mask.cornerRadius = r
        b.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x66FFFFFF), bg, mask
        )
        b.stateListAnimator = null
        b.elevation = dp(ctx, 4).toFloat()
        b.setOnTouchListener { v, e ->
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(70).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        return b
    }

    /** ডায়ালগের প্রিমিয়াম ব্যাকগ্রাউন্ড: গাঢ় গ্রেডিয়েন্ট + সোনালি বর্ডার + গোল কোণা। */
    fun premiumDialogBg(ctx: Context): GradientDrawable {
        val g = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF1A0B38.toInt(), 0xFF0B1A3A.toInt(), 0xFF240F33.toInt())
        )
        g.cornerRadius = dp(ctx, 20).toFloat()
        g.setStroke(dp(ctx, 1), 0xFFFFD36B.toInt())
        return g
    }

    fun matchWrap() = LinearLayout.LayoutParams(-1, -2)

    /** ছোট গ্রেডিয়েন্ট বাটন (TextView), overlay/ইনপুট বারে ব্যবহার হয়। */
    fun chip(ctx: Context, label: String, colors: IntArray, sizeSp: Float = 14f): TextView {
        val t = TextView(ctx)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = sizeSp
        t.gravity = Gravity.CENTER
        t.typeface = Typeface.DEFAULT_BOLD
        t.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
        val bg = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors)
        bg.cornerRadius = dp(ctx, 8).toFloat()
        t.background = bg
        t.isClickable = true
        return t
    }

    /** লেখার রঙ নিজে নিজে রেইনবো হয়ে বয়ে যায়। */
    fun rainbowText(tv: TextView) {
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2500
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        tv.post {
            val w = tv.paint.measureText(tv.text.toString()).coerceAtLeast(1f)
            val shader = LinearGradient(0f, 0f, w, 0f, RainbowFrame.COLORS, null, Shader.TileMode.REPEAT)
            tv.paint.shader = shader
            val m = Matrix()
            anim.addUpdateListener {
                m.setTranslate(w * it.animatedFraction, 0f)
                shader.setLocalMatrix(m)
                tv.invalidate()
            }
            anim.start()
        }
        tv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                anim.cancel()
            }
        })
    }

    /** হেডার/বাবলে বসানোর গোল লোগো (res/drawable-nodpi/logo_round.png)। */
    fun logoView(ctx: Context, sizeDp: Int): ImageView {
        val iv = ImageView(ctx)
        iv.setImageResource(R.drawable.logo_round)
        iv.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return iv
    }
}

/**
 * টার্মিনাল অটো-স্ক্রল: নতুন লেখা এলে নিজে নিচে নামে। ইউজার নিজে উপরে স্ক্রল করলে জোর করে নামায় না,
 * আবার একদম নিচে নামালে নিজে থেকেই ফলো করা শুরু করে। jump() = সবসময় নিচে ধরে রাখো।
 */
class AutoFollow(private val sv: ScrollView, private val content: View) {
    private var follow = true
    private val slack = (60 * sv.resources.displayMetrics.density).toInt()

    private fun maxScroll(): Int = content.height + sv.paddingTop + sv.paddingBottom - sv.height

    init {
        sv.setOnScrollChangeListener { _, _, y, _, _ ->
            val m = maxScroll()
            follow = m <= 0 || y >= m - slack
        }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (follow) sv.post { sv.scrollTo(0, maxScroll().coerceAtLeast(0)) }
        }
    }

    fun jump() {
        follow = true
        sv.post { sv.scrollTo(0, maxScroll().coerceAtLeast(0)) }
    }
}
