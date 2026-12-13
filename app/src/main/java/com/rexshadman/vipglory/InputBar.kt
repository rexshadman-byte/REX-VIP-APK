package com.rexshadman.vipglory

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** টার্মিনালের কিবোর্ড ইনপুট বার: টাইপ করে Enter/SEND চাপলে script-এর input()-এ যায়। */
class InputBar(ctx: Context, private val onSend: (String) -> Unit) : LinearLayout(ctx) {
    val edit = EditText(ctx)
    var onTouchDown: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.card(ctx, 0xFF05070D.toInt(), 0xFF493B72.toInt())
        setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 2), Ui.dp(ctx, 5), Ui.dp(ctx, 2))

        val prompt = TextView(ctx)
        prompt.text = "❯"
        prompt.setTextColor(0xFF6DFFC8.toInt())
        prompt.typeface = Typeface.MONOSPACE
        prompt.textSize = 14f
        addView(prompt, LinearLayout.LayoutParams(-2, -2))

        edit.hint = "type here, press Enter"
        edit.setHintTextColor(0x66B9FFD9)
        edit.setTextColor(Color.WHITE)
        edit.typeface = Typeface.MONOSPACE
        edit.textSize = 13f
        edit.setBackgroundColor(Color.TRANSPARENT)
        edit.isSingleLine = true
        edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        edit.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        edit.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8))
        edit.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                submit()
                true
            } else false
        }
        edit.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) onTouchDown?.invoke()
            false
        }
        addView(edit, LinearLayout.LayoutParams(0, -2, 1f))

        val send = Ui.chip(ctx, "SEND", intArrayOf(0xFF00A878.toInt(), 0xFF00C6A2.toInt()), 12f)
        send.setOnClickListener { submit() }
        addView(send, LinearLayout.LayoutParams(-2, Ui.dp(ctx, 34)))
    }

    private fun submit() {
        val t = edit.text.toString()
        edit.setText("")
        onSend(t)
    }
}
