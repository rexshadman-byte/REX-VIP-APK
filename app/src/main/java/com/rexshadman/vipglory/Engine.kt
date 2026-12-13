package com.rexshadman.vipglory

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import com.chaquo.python.Python
import com.chaquo.python.PyObject
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** Python runner-এর সব কন্ট্রোল এক জায়গায় (MainActivity ও Bubble দুটোই এটা ব্যবহার করে)। */
object Engine {
    const val IDLE_TEXT = "REX Terminal ready...\n"

    // একাধিক script publish করা থাকলে, কোনটা চালু হবে সেটা ইউজারকে নাম্বার লিখে বাছতে হয়।
    // পিকার চালু থাকা অবস্থায় (pickerSlots != null) কোনো python চলে না, নিচের মেনুটাই টার্মিনালে দেখা যায়।
    @Volatile
    private var pickerSlots: List<ReleaseInfo>? = null
    @Volatile
    private var pickerText: String = ""

    fun ensure(ctx: Context) {
        if (!Python.isStarted()) {
            // নতুন প্রসেস = কোনো script চলছে না; আগের ক্র্যাশের পুরনো ফ্ল্যাগ থাকলে মুছে দিই
            try { File(ctx.filesDir, "rex_state.txt").delete() } catch (_: Exception) {}
            Python.start(AndroidPlatform(ctx.applicationContext))
        }
    }

    private fun runner(ctx: Context): PyObject {
        ensure(ctx)
        return Python.getInstance().getModule("runner")
    }

    // Python-কে না ডেকে ফাইল দেখেই বলে — script ভারী কাজ করলেও UI আটকায় না (ল্যাগ কমে)
    fun isRunning(ctx: Context): Boolean = File(ctx.filesDir, "rex_state.txt").exists()

    /** script চলছে, বা ইউজারের নাম্বার-বাছাইয়ের অপেক্ষায় আছে — দুটোর যেকোনোটা হলে true। */
    fun isBusy(ctx: Context): Boolean = pickerSlots != null || isRunning(ctx)

    fun stop(ctx: Context): Boolean {
        if (pickerSlots != null) {
            pickerSlots = null
            pickerText = ""
            return true
        }
        return try {
            runner(ctx).callAttr("stop", ctx.filesDir.absolutePath).toBoolean()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * End: শুধু এখনকার script শেষ করে। সিরিয়াল চেইনে পরেরটা থাকলে সেটা নিজে চালু হয়,
     * না থাকলে সব শেষ। (Stop = পুরো চেইন বন্ধ)
     */
    fun endCurrent(ctx: Context): Boolean {
        if (pickerSlots != null) return stop(ctx)
        return try {
            runner(ctx).callAttr("skip_current", ctx.filesDir.absolutePath).toBoolean()
        } catch (e: Exception) {
            false
        }
    }

    /** চেইন চলার সময় "2/3  নাম" — একটাই script হলে খালি। */
    fun chainStatus(ctx: Context): String = try {
        val t = File(ctx.filesDir, "rex_state.txt").readText().trim()
        if (t == "-") "" else t
    } catch (e: Exception) {
        ""
    }

    /** লগ বদলেছে কি না বোঝার সস্তা চিহ্ন — না বদলালে টার্মিনাল আবার আঁকা হয় না। */
    fun logStamp(ctx: Context): Long {
        if (pickerSlots != null) return pickerText.hashCode().toLong()
        val f = File(ctx.filesDir, "python_output.log")
        return if (f.exists()) f.length() * 31 + f.lastModified() else -1L
    }

    private var lastSize = ""

    /** টার্মিনালের কলাম/সারি Python-কে জানায় (shutil.get_terminal_size এটাই ফেরত দেয়)। */
    fun setTermSize(ctx: Context, cols: Int, rows: Int) {
        val v = "$cols $rows"
        if (v == lastSize) return
        lastSize = v
        try { File(ctx.filesDir, "rex_term.txt").writeText(v) } catch (_: Exception) {}
    }

    /** Restart-এর বাছাইয়ের জন্য স্লটের তালিকা (অফলাইন হলে ইনস্টল করা স্লটগুলো)। main thread-এ কল হয়। */
    fun fetchSlotsAsync(ctx: Context, onDone: (List<ReleaseInfo>) -> Unit) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val slots = try {
                GitHubApi.fetchPublicManifest().slots
            } catch (e: Exception) {
                Updater.installedInfos(app)
            }
            main.post { onDone(slots) }
        }.start()
    }

    /**
     * বাছা script-গুলো বাছাইয়ের ক্রমে চালায় (১ম বাছা আগে, তারপর ২য়...)। একটা বাছলে সেটা একাই চলে।
     * দরকার হলে আগে আপডেট নামায়। যেকোনো thread থেকে ডাকা যায়।
     */
    fun startSelected(ctx: Context, chosen: List<ReleaseInfo>, onStatus: (String) -> Unit, onResult: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        Thread { installAllAndStartChain(app, chosen, onStatus, onResult, keepOrder = true) }.start()
    }

    /** একটা নির্দিষ্ট স্লট একাই চালায় (দরকার হলে আগে আপডেট নামায়)। */
    fun startOne(ctx: Context, info: ReleaseInfo, onStatus: (String) -> Unit, onResult: (Boolean) -> Unit) =
        downloadAndStart(ctx, info, onStatus, onResult)

    /** pip install (pure-Python প্যাকেজ) — ব্যাকগ্রাউন্ড thread-এ চলে, শেষে main thread-এ log দেয়। */
    fun pip(ctx: Context, spec: String, onDone: (String) -> Unit) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val out = try {
                ensure(app)
                Python.getInstance().getModule("rex_pip")
                    .callAttr("install_text", spec, app.filesDir.absolutePath).toString()
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
            main.post { onDone(out) }
        }.start()
    }

    /**
     * কিবোর্ডে টাইপ করা লাইন পাঠায়।
     *  - পিকার মেনু দেখানো অবস্থায় থাকলে: লেখাটা নাম্বার হিসেবে ধরে সেই script চালু করে।
     *  - script চলমান থাকলে: সরাসরি script-এর input()-এ যায়।
     *  - কিছুই না চললে: false।
     */
    fun send(ctx: Context, text: String, onStatus: (String) -> Unit = {}): Boolean {
        val slots = pickerSlots
        if (slots != null) {
            val n = text.trim().toIntOrNull()
            val chosen = n?.let { num -> slots.firstOrNull { it.slot == num } }
            if (chosen == null) {
                pickerText += "\n✘ ভুল নাম্বার, আবার চেষ্টা করুন (১ থেকে ${slots.size})\n"
                return true
            }
            pickerSlots = null
            pickerText = ""
            downloadAndStart(ctx, chosen, onStatus) { }
            return true
        }
        return try {
            runner(ctx).callAttr("send_input", text).toBoolean()
        } catch (e: Exception) {
            false
        }
    }

    /** টার্মিনালের লেখা পুরোপুরি ফাঁকা করে দেয় (script চলমান থাকলেও)। */
    fun clearLog(ctx: Context) {
        pickerText = ""
        val cleared = try {
            runner(ctx).callAttr("clear_log").toBoolean()
        } catch (e: Exception) {
            false
        }
        if (!cleared) {
            try {
                File(ctx.filesDir, "python_output.log").writeText("")
            } catch (_: Exception) {
            }
        }
    }

    /** লগের শেষ অংশ, \r দিয়ে ওভাররাইট করা লাইন ঠিক করে দেয়; ANSI কোড অক্ষতই থাকে (রঙ দেখানোর জন্য)। */
    fun readLog(ctx: Context): String? {
        if (pickerSlots != null) return pickerText
        val f = File(ctx.filesDir, "python_output.log")
        if (!f.exists()) return IDLE_TEXT
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                val n = minOf(len, 20000L).toInt()
                raf.seek(len - n)
                val buf = ByteArray(n)
                raf.readFully(buf)
                AnsiTerm.collapseOverwrites(String(buf, Charsets.UTF_8))
            }
        } catch (e: Exception) {
            null
        }
    }

    /** readLog()-এর লেখাটা রঙিন Spannable বানিয়ে দেয়, টার্মিনাল TextView-তে বসানোর জন্য। */
    fun renderAnsi(text: String, defaultColor: Int): SpannableStringBuilder =
        AnsiTerm.render(text, defaultColor)

    /**
     * Start চাপলেই সব হয়ে যায়: নতুন ভার্সন থাকলে নিজে নামায় → install করে → script চালু করে।
     * একটার বেশি script publish করা থাকলে, আগে নাম্বার দিয়ে বাছাইয়ের মেনু দেখায়।
     * onStatus / onResult সবসময় main thread-এ কল হয়।
     */
    fun startLatest(ctx: Context, onStatus: (String) -> Unit, onResult: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        if (isRunning(app)) {
            onStatus("Already running")
            onResult(true)
            return
        }
        if (pickerSlots != null) {
            onStatus("সংখ্যা লিখে একটা script বাছুন")
            onResult(true)
            return
        }
        if (!Config.isConfigured) {
            onStatus("Admin এখনো কিছু publish করেনি")
            onResult(false)
            return
        }
        onStatus("Preparing...")
        Thread {
            val manifest = try {
                GitHubApi.fetchPublicManifest()
            } catch (e: Exception) {
                main.post {
                    onStatus("ডাউনলোড হয়নি (${e.message}) — একটু পরে আবার চেষ্টা করুন")
                    onResult(false)
                }
                return@Thread
            }
            val slots = manifest.slots
            if (slots.isEmpty()) {
                main.post {
                    onStatus("Admin এখনো কিছু publish করেনি")
                    onResult(false)
                }
                return@Thread
            }
            if (slots.size == 1) {
                downloadAndStart(app, slots[0], onStatus, onResult)
                return@Thread
            }
            if (manifest.isChain) {
                // সিরিয়াল মোড: ১ → ২ → ৩ ... নিজে নিজে একটার পর একটা চলবে
                installAllAndStartChain(app, slots, onStatus, onResult)
                return@Thread
            }
            val menu = buildString {
                append("একাধিক script পাওয়া গেছে, কোনটা চালাবেন?\n\n")
                for (s in slots) {
                    val label = s.label.ifBlank { s.entry }
                    append("${s.slot}) $label\n")
                }
                append("\nনিচে নাম্বার লিখে Send করুন।\n")
            }
            pickerText = menu
            pickerSlots = slots
            main.post {
                onStatus("সংখ্যা লিখে একটা script বাছুন")
                onResult(true)
            }
        }.start()
    }

    /** সব স্লট নামিয়ে/আপডেট করে, তারপর স্লট-নম্বরের ক্রমে চেইন চালু করে। (ব্যাকগ্রাউন্ড thread থেকে ডাকতে হবে) */
    private fun installAllAndStartChain(
        app: Context,
        slots: List<ReleaseInfo>,
        onStatus: (String) -> Unit,
        onResult: (Boolean) -> Unit,
        keepOrder: Boolean = false
    ) {
        val main = Handler(Looper.getMainLooper())
        val items = JSONArray()
        var warn = ""
        for (info in (if (keepOrder) slots else slots.sortedBy { it.slot })) {
            try {
                if (Updater.needsUpdate(app, info)) {
                    main.post { onStatus("Downloading slot ${info.slot} v${info.version}...") }
                    Updater.install(app, info)
                }
            } catch (e: Exception) {
                warn = e.message ?: "offline"
            }
            val entry = Updater.installedEntry(app, info.slot)
            if (entry == null) {
                warn = "slot ${info.slot} ডাউনলোড হয়নি"
                continue
            }
            items.put(
                JSONObject()
                    .put("entry", entry.absolutePath)
                    .put("root", Updater.projectDir(app, info.slot).absolutePath)
                    .put("shipped", Updater.shippedFile(app, info.slot).absolutePath)
                    .put("label", info.label.ifBlank { info.entry })
            )
        }
        // সব স্লট নামানো শেষ হওয়ার পর: প্রতিটা script অন্য সবার ফোল্ডার দেখতে পাবে
        val allRoots = Updater.otherRoots(app, -1)
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            val me = o.getString("root")
            o.put("others", JSONArray(allRoots.filter { it != me }))
        }
        if (items.length() == 0) {
            main.post {
                onStatus(if (warn.isBlank()) "ডাউনলোড হয়নি" else "ডাউনলোড হয়নি ($warn)")
                onResult(false)
            }
            return
        }
        try {
            runner(app).callAttr("start_chain", items.toString(), app.filesDir.absolutePath)
            try {
                val svc = Intent(app, RunnerService::class.java)
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(svc) else app.startService(svc)
            } catch (_: Exception) {
            }
            main.post {
                onStatus(if (warn.isBlank()) "Running (সিরিয়াল ${items.length()}টা)" else "Running — $warn")
                onResult(true)
            }
        } catch (e: Exception) {
            main.post {
                onStatus(e.message ?: "Start failed")
                onResult(false)
            }
        }
    }

    private fun downloadAndStart(
        ctx: Context,
        info: ReleaseInfo,
        onStatus: (String) -> Unit,
        onResult: (Boolean) -> Unit
    ) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            var warn = ""
            try {
                if (Updater.needsUpdate(app, info)) {
                    main.post { onStatus("Downloading v${info.version}...") }
                    Updater.install(app, info)
                }
            } catch (e: Exception) {
                warn = e.message ?: "offline"
            }
            val entry = Updater.installedEntry(app, info.slot)
            if (entry == null) {
                val msg = if (warn.isBlank()) "ডাউনলোড হয়নি" else "ডাউনলোড হয়নি ($warn)"
                main.post {
                    onStatus(msg)
                    onResult(false)
                }
                return@Thread
            }
            try {
                val one = JSONArray().put(
                    JSONObject()
                        .put("entry", entry.absolutePath)
                        .put("root", Updater.projectDir(app, info.slot).absolutePath)
                        .put("shipped", Updater.shippedFile(app, info.slot).absolutePath)
                        .put("others", JSONArray(Updater.otherRoots(app, info.slot)))
                        .put("label", info.label.ifBlank { info.entry })
                )
                runner(app).callAttr("start_chain", one.toString(), app.filesDir.absolutePath)
                try {
                    val svc = Intent(app, RunnerService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(svc) else app.startService(svc)
                } catch (_: Exception) {
                    // background keep-alive না পেলেও script চলবে
                }
                main.post {
                    onStatus(if (warn.isBlank()) "Running" else "Running (old version — $warn)")
                    onResult(true)
                }
            } catch (e: Exception) {
                main.post {
                    onStatus(e.message ?: "Start failed")
                    onResult(false)
                }
            }
        }.start()
    }
}
