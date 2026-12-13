package com.rexshadman.vipglory

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan

/** ANSI রঙ পার্সার: 16 রঙ + 256 রঙ + TrueColor (RGB) + background + bold/dim/italic/underline/reverse। */
object AnsiTerm {
    // CSI (রঙ/কার্সর...) আর OSC (টাইটেল ইত্যাদি) — সবই ধরে; শুধু SGR ("m") রঙ হিসেবে কাজ করে, বাকিগুলো মুছে যায়
    private val SEQ = Regex("\u001B\\[[0-9;:?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|\u001B[()][A-Za-z0-9]|\u001B[=>78]")

    private val BASIC = intArrayOf(
        0xFF2E3436.toInt(), 0xFFFF5C5C.toInt(), 0xFF4EE16A.toInt(), 0xFFF2C94C.toInt(),
        0xFF5B9DF9.toInt(), 0xFFC97BE4.toInt(), 0xFF3BE0E0.toInt(), 0xFFD9D9D9.toInt(),
        0xFF8A8F98.toInt(), 0xFFFF8585.toInt(), 0xFF8CF29E.toInt(), 0xFFF7DE8A.toInt(),
        0xFF8EBBFF.toInt(), 0xFFE0A8F2.toInt(), 0xFF8CF2F2.toInt(), 0xFFFFFFFF.toInt()
    )

    private fun color256(n: Int): Int {
        if (n < 0) return BASIC[7]
        if (n < 16) return BASIC[n]
        if (n < 232) {
            val k = n - 16
            val lv = intArrayOf(0, 95, 135, 175, 215, 255)
            return (0xFF shl 24) or (lv[k / 36] shl 16) or (lv[(k / 6) % 6] shl 8) or lv[k % 6]
        }
        val g = (8 + (n - 232) * 10).coerceAtMost(255)
        return (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }

    private fun rgb(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** \r দিয়ে ওভাররাইট করা লাইন (progress bar ইত্যাদি) আর \r\n ঠিক করে, ANSI কোডের রঙ রেখে দেয়। */
    fun collapseOverwrites(raw: String): String =
        raw.replace("\r\n", "\n")
            .split("\n")
            .joinToString("\n") { it.substringAfterLast('\r') }

    fun render(text: String, defaultColor: Int): SpannableStringBuilder {
        val out = SpannableStringBuilder()
        var fg = defaultColor
        var bg = 0
        var bold = false
        var dim = false
        var italic = false
        var underline = false
        var reverse = false

        fun reset() {
            fg = defaultColor; bg = 0; bold = false; dim = false; italic = false; underline = false; reverse = false
        }

        fun dimmed(c: Int): Int {
            val r = ((c shr 16) and 0xFF) * 6 / 10
            val g = ((c shr 8) and 0xFF) * 6 / 10
            val b = (c and 0xFF) * 6 / 10
            return rgb(r, g, b)
        }

        fun flushRun(s: String) {
            if (s.isEmpty()) return
            val start = out.length
            out.append(s)
            val end = out.length
            var f = fg
            var b = bg
            if (reverse) {
                val tmp = if (b == 0) 0xFF05070D.toInt() else b
                b = f
                f = tmp
            }
            if (dim) f = dimmed(f)
            out.setSpan(ForegroundColorSpan(f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (b != 0) out.setSpan(BackgroundColorSpan(b), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold || italic) {
                val style = if (bold && italic) Typeface.BOLD_ITALIC else if (bold) Typeface.BOLD else Typeface.ITALIC
                out.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (underline) out.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        var i = 0
        for (m in SEQ.findAll(text)) {
            if (m.range.first > i) flushRun(text.substring(i, m.range.first))
            i = m.range.last + 1
            val seq = m.value
            if (!seq.startsWith("\u001B[") || !seq.endsWith("m")) continue
            val body = seq.substring(2, seq.length - 1)
            if (body.startsWith("?") || body.startsWith(">")) continue
            val codes = body.replace(':', ';').split(";").map { if (it.isEmpty()) 0 else (it.toIntOrNull() ?: 0) }
            var k = 0
            if (codes.isEmpty()) reset()
            while (k < codes.size) {
                val c = codes[k]
                when {
                    c == 0 -> reset()
                    c == 1 -> bold = true
                    c == 2 -> dim = true
                    c == 3 -> italic = true
                    c == 4 -> underline = true
                    c == 7 -> reverse = true
                    c == 22 -> { bold = false; dim = false }
                    c == 23 -> italic = false
                    c == 24 -> underline = false
                    c == 27 -> reverse = false
                    c in 30..37 -> fg = BASIC[c - 30]
                    c == 39 -> fg = defaultColor
                    c in 40..47 -> bg = BASIC[c - 40]
                    c == 49 -> bg = 0
                    c in 90..97 -> fg = BASIC[c - 90 + 8]
                    c in 100..107 -> bg = BASIC[c - 100 + 8]
                    c == 38 || c == 48 -> {
                        val isFg = c == 38
                        if (k + 2 < codes.size && codes[k + 1] == 5) {
                            val col = color256(codes[k + 2])
                            if (isFg) fg = col else bg = col
                            k += 2
                        } else if (k + 4 < codes.size && codes[k + 1] == 2) {
                            val col = rgb(codes[k + 2], codes[k + 3], codes[k + 4])
                            if (isFg) fg = col else bg = col
                            k += 4
                        }
                    }
                }
                k++
            }
        }
        if (i < text.length) flushRun(text.substring(i))
        return out
    }
}
