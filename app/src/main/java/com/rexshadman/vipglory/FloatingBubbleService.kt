package com.rexshadman.vipglory

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * REX bubble:
 *  - ছোট রেইনবো বাবল: drag = সরানো, tap = ছোট টার্মিনাল প্যানেল খোলা, long-press = বন্ধ
 *  - প্যানেলে: লাইভ টার্মিনাল + কিবোর্ড ইনপুট + ▶ Start / ■ Stop / ⤢ অ্যাপ খোলা / — ছোট করা / ✕ বন্ধ
 */
class FloatingBubbleService : Service() {
    companion object {
        @Volatile
        var running = false
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var bubble: View? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams

    private var panel: View? = null
    private lateinit var panelParams: WindowManager.LayoutParams
    private var panelFocusable = false
    private var panelTerm: TextView? = null
    private var panelScroll: ScrollView? = null
    private var panelFollow: AutoFollow? = null
    private var panelStatus: TextView? = null
    private var panelBar: InputBar? = null
    private var lastShown = ""
    private var msg = "○ Idle — ▶ চাপুন"

    private val overlayType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private val poller = object : Runnable {
        override fun run() {
            if (panel == null) return
            refreshPanel()
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        bubbleParams.gravity = Gravity.TOP or Gravity.START
        bubbleParams.x = 24
        bubbleParams.y = 220
        showBubble()
    }

    // ------------------------------------------------------------ Bubble

    private fun buildBubble(): View {
        val frame = RainbowFrame(this, radiusDp = 30, strokeDp = 2, fillColor = 0xEE0B0C1A.toInt(), durationMs = 2200L)
        val logoSize = Ui.dp(this, 40)
        val logo = Ui.logoView(this, 40)
        frame.addView(logo, FrameLayout.LayoutParams(logoSize, logoSize))

        var downX = 0
        var downY = 0
        var startX = 0
        var startY = 0
        var downTime = 0L
        frame.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX.toInt()
                    downY = event.rawY.toInt()
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    downTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    bubbleParams.x = startX + event.rawX.toInt() - downX
                    bubbleParams.y = startY + event.rawY.toInt() - downY
                    try {
                        wm.updateViewLayout(v, bubbleParams)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.abs(event.rawX.toInt() - downX) > 12 ||
                        kotlin.math.abs(event.rawY.toInt() - downY) > 12
                    if (!moved) {
                        if (System.currentTimeMillis() - downTime > 700) stopSelf() else showPanel()
                    }
                    true
                }
                else -> false
            }
        }
        return frame
    }

    private fun showBubble() {
        if (bubble != null) return
        val b = buildBubble()
        bubble = b
        try {
            wm.addView(b, bubbleParams)
        } catch (_: Exception) {
            bubble = null
        }
    }

    private fun hideBubble() {
        bubble?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubble = null
    }

    // ------------------------------------------------------------ Mini terminal panel

    private fun buildPanel(): View {
        val frame = RainbowFrame(this, radiusDp = 16, strokeDp = 3, fillColor = 0xF2070812.toInt(), durationMs = 3200L)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        // ---- header (drag করে সরানো যায়)
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val panelLogo = Ui.logoView(this, 20)
        head.addView(panelLogo, LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)))

        val title = TextView(this)
        title.text = "  REX TERMINAL"
        title.textSize = 13f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setPadding(Ui.dp(this, 4), 0, 0, 0)
        Ui.rainbowText(title)
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))

        val bStart = Ui.chip(this, "▶", intArrayOf(0xFF00A878.toInt(), 0xFF00C6A2.toInt()))
        val bStop = Ui.chip(this, "■", intArrayOf(0xFFD84343.toInt(), 0xFFFF6B6B.toInt()))
        val bOpen = Ui.chip(this, "⤢", intArrayOf(0xFF8A2BE2.toInt(), 0xFF00BCD4.toInt()))
        val bMin = Ui.chip(this, "—", intArrayOf(0xFF3A3F5C.toInt(), 0xFF5A6080.toInt()))
        val bClose = Ui.chip(this, "✕", intArrayOf(0xFF7A1F3D.toInt(), 0xFFB03060.toInt()))
        for (b in listOf(bStart, bStop, bOpen, bMin, bClose)) {
            val lp = LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 30))
            lp.leftMargin = Ui.dp(this, 4)
            head.addView(b, lp)
        }
        bStart.setOnClickListener {
            Engine.startLatest(this, { s ->
                msg = s
                refreshPanel()
            }, { })
        }
        bStop.setOnClickListener {
            msg = if (Engine.stop(this)) "Stopping..." else "○ চলছে না"
            refreshPanel()
        }
        bOpen.setOnClickListener {
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
            minimize()
        }
        bMin.setOnClickListener { minimize() }
        bClose.setOnClickListener { stopSelf() }

        var dx = 0
        var dy = 0
        var sx = 0
        var sy = 0
        head.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX.toInt()
                    dy = e.rawY.toInt()
                    sx = panelParams.x
                    sy = panelParams.y
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = sx + e.rawX.toInt() - dx
                    panelParams.y = sy + e.rawY.toInt() - dy
                    panel?.let {
                        try {
                            wm.updateViewLayout(it, panelParams)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            true
        }
        col.addView(head, LinearLayout.LayoutParams(-1, -2))

        // ---- status
        val st = TextView(this)
        st.textSize = 11f
        st.setTextColor(0xFF6DFFC8.toInt())
        st.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 2))
        panelStatus = st
        col.addView(st, LinearLayout.LayoutParams(-1, -2))

        // ---- terminal
        val term = TextView(this)
        term.textSize = 10f           // ছোট প্যানেল, Termux-এর মতো কমপ্যাক্ট রাখা
        term.typeface = Typeface.MONOSPACE
        term.setTextColor(0xFFE0FFE8.toInt())
        term.setHorizontallyScrolling(false)
        term.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.TRANSPARENT)
        scroll.addView(term)
        // টার্মিনালে ট্যাপ করলে কিবোর্ড নেমে যায় এবং পেছনের অ্যাপ আবার কিবোর্ড/Back পায়
        scroll.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN && panelFocusable) releasePanelFocus()
            false
        }
        panelTerm = term
        panelScroll = scroll
        panelFollow = AutoFollow(scroll, term)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- keyboard input
        val bar = InputBar(this) { text -> sendInput(text) }
        bar.onTouchDown = {
            setPanelFocusable(true)
            handler.postDelayed({
                bar.edit.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(bar.edit, InputMethodManager.SHOW_IMPLICIT)
            }, 120)
        }
        panelBar = bar
        val blp = LinearLayout.LayoutParams(-1, -2)
        blp.topMargin = Ui.dp(this, 4)
        col.addView(bar, blp)

        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
        return frame
    }

    private fun showPanel() {
        if (panel != null) return
        hideBubble()
        val dm = resources.displayMetrics
        val land = dm.widthPixels > dm.heightPixels
        val w = minOf(dm.widthPixels - Ui.dp(this, 20), Ui.dp(this, 340))
        val h = (dm.heightPixels * (if (land) 0.62f else 0.42f)).toInt()
            .coerceIn(Ui.dp(this, 210), Ui.dp(this, 340))
        panelFocusable = false
        panelParams = WindowManager.LayoutParams(
            w, h, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        panelParams.gravity = Gravity.TOP or Gravity.START
        panelParams.x = (dm.widthPixels - w) / 2
        panelParams.y = Ui.dp(this, 48)
        panelParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        lastShown = ""
        val p = buildPanel()
        panel = p
        try {
            wm.addView(p, panelParams)
        } catch (_: Exception) {
            panel = null
            showBubble()
            return
        }
        refreshPanel()
        handler.removeCallbacks(poller)
        handler.postDelayed(poller, 400)
    }

    private fun minimize() {
        handler.removeCallbacks(poller)
        panel?.let {
            hideKeyboard(it)
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        panelTerm = null
        panelScroll = null
        panelFollow = null
        panelStatus = null
        panelBar = null
        panelFocusable = false
        showBubble()
    }

    private fun hideKeyboard(v: View) {
        try {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(v.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    private fun setPanelFocusable(on: Boolean) {
        val p = panel ?: return
        if (panelFocusable == on) return
        panelFocusable = on
        panelParams.flags = if (on) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        try {
            wm.updateViewLayout(p, panelParams)
        } catch (_: Exception) {
        }
    }

    private fun releasePanelFocus() {
        panel?.let { hideKeyboard(it) }
        setPanelFocusable(false)
    }

    private fun sendInput(text: String) {
        val ok = Engine.send(this, text) { s -> msg = s }
        if (!ok) {
            msg = "Script চলছে না — ▶ চাপুন"
        }
        refreshPanel()
    }

    private fun refreshPanel() {
        if (panel == null) return
        val busy = Engine.isBusy(this)
        panelStatus?.text = if (busy) "● Running" else msg
        val text = Engine.readLog(this) ?: return
        if (text != lastShown) {
            lastShown = text
            panelTerm?.text = Engine.renderAnsi(text, 0xFFE0FFE8.toInt())
        }
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        panel?.let {
            hideKeyboard(it)
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        hideBubble()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
