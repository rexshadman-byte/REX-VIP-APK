package com.rexshadman.vipglory

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import android.app.AlertDialog
import android.graphics.drawable.BitmapDrawable
import android.text.Spannable
import android.widget.ImageView
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var terminal: TextView
    private lateinit var termScroll: ScrollView
    private lateinit var infoLabel: TextView
    private lateinit var updateBox: LinearLayout
    private lateinit var updateText: TextView
    private lateinit var updateBtn: Button
    private lateinit var inputBar: InputBar
    private var pendingDownload: File? = null
    private val DOWNLOAD_REQ = 5201
    private val ZIP_REQ = 5203
    private var pendingZip: List<Pair<String, File>> = emptyList()
    private var filesDialog: AlertDialog? = null
    private lateinit var follow: AutoFollow
    private lateinit var drawer: SideDrawer
    private var pendingList: List<ReleaseInfo> = emptyList()
    private val TERMINAL_COLOR = 0xFFE0FFE8.toInt()

    private val handler = Handler(Looper.getMainLooper())
    private var wasRunning = false
    private var lastShown = ""
    private var titleTaps = 0
    private var lastTap = 0L
    private var redirectPosted = false
    private var player: MediaPlayer? = null
    private var musicOn = false
    private lateinit var soundBtn: Button
    private val redirectRunnable = Runnable {
        redirectPosted = false
        openTelegram()
    }

    private val poller = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 350)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Engine.ensure(this)
        } catch (e: Exception) {
            Toast.makeText(this, "Python startup failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
        buildScreen()
        refreshInfo()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        handler.post(poller)
        checkUpdates()
    }

    // ---------------------------------------------------------------- গান
    // গান APK-র ভেতরেই বসানো (res/raw/rex_music.mp3), বদলানোর অপশন নেই। বাটন চাপলে বাজে/থামে।

    private fun setSoundIcon() {
        soundBtn.text = if (musicOn) "🔊" else "🔇"
    }

    private fun toggleMusic() {
        try {
            if (musicOn) {
                player?.pause()
                musicOn = false
            } else {
                if (player == null) {
                    player = MediaPlayer.create(this, R.raw.rex_music)?.apply {
                        isLooping = true
                        setVolume(0.7f, 0.7f)
                    }
                }
                player?.start()
                musicOn = player != null
            }
        } catch (e: Exception) {
            musicOn = false
            Toast.makeText(this, "গান চালানো যায়নি", Toast.LENGTH_SHORT).show()
        }
        setSoundIcon()
    }

    override fun onStop() {
        super.onStop()
        if (musicOn) try { player?.pause() } catch (_: Exception) {}
    }

    override fun onStart() {
        super.onStart()
        if (musicOn) try { player?.start() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        try { player?.release() } catch (_: Exception) {}
        player = null
        handler.removeCallbacks(poller)
        handler.removeCallbacks(redirectRunnable)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun buildScreen() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 12))
        root.background = Ui.screenBg()

        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER

        val logo = Ui.logoView(this, 34)
        val logoLp = LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34))
        logoLp.rightMargin = Ui.dp(this, 8)
        titleRow.addView(logo, logoLp)

        val title = TextView(this)
        title.text = "REX SHADMAN VIP GLORY"
        title.textSize = 20f
        title.setTextColor(Color.WHITE)
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        Ui.rainbowText(title)
        // টাইটেলে ৫ বার দ্রুত ট্যাপ = Admin Panel
        title.setOnClickListener {
            val now = System.currentTimeMillis()
            titleTaps = if (now - lastTap < 800) titleTaps + 1 else 1
            lastTap = now
            if (titleTaps >= 2) cancelRedirect()   // Admin ঢুকতে চাইলে অটো-রিডাইরেক্ট বন্ধ
            if (titleTaps >= 5) {
                titleTaps = 0
                startActivity(Intent(this, AdminActivity::class.java))
            }
        }
        titleRow.addView(title, LinearLayout.LayoutParams(-2, -2))
        root.addView(titleRow, Ui.matchWrap())

        val sub = TextView(this)
        sub.text = "PYTHON PROJECT RUNNER  •  RAINBOW EDITION"
        sub.textSize = 10f
        sub.setTextColor(0xFFB9A7D8.toInt())
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12))
        root.addView(sub, Ui.matchWrap())

        // ---- উপরে টেলিগ্রাম চ্যানেল বাটন (আপডেটের জন্য)
        val tgTop = Ui.button(
            this, "👑  Support  •  Updates   ❯",
            intArrayOf(0xFF1274C0.toInt(), 0xFF2AA8D8.toInt(), 0xFF1274C0.toInt()), 13f,
            stroke = 0xFFFFD36B.toInt()   // সোনালি বর্ডার = প্রিমিয়াম লুক
        )
        tgTop.setOnClickListener { drawer.open() }

        // সাউন্ড বাটন: চাপলে গান বাজে, আবার চাপলে মিউট
        soundBtn = Ui.button(this, "🔇", intArrayOf(0xFF2B2B4A.toInt(), 0xFF6A5ACD.toInt()), 18f, stroke = 0xFFFFD36B.toInt())
        soundBtn.setOnClickListener { toggleMusic() }

        val topRow = LinearLayout(this)
        topRow.orientation = LinearLayout.HORIZONTAL
        val tgLp = LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f)
        val sLp = LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 46))
        sLp.leftMargin = Ui.dp(this, 6)
        topRow.addView(tgTop, tgLp)
        topRow.addView(soundBtn, sLp)
        val rowLp = LinearLayout.LayoutParams(-1, -2)
        rowLp.bottomMargin = Ui.dp(this, 8)
        root.addView(topRow, rowLp)

        infoLabel = TextView(this)
        infoLabel.setTextColor(Color.WHITE)
        infoLabel.textSize = 14f
        infoLabel.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12))
        infoLabel.background = Ui.card(this)
        root.addView(infoLabel, Ui.matchWrap())

        // ---- Update banner
        updateBox = LinearLayout(this)
        updateBox.orientation = LinearLayout.VERTICAL
        updateBox.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        updateBox.background = Ui.card(this, 0x33FFC247, 0xFFFFC247.toInt())
        updateBox.visibility = View.GONE
        updateText = TextView(this)
        updateText.setTextColor(Color.WHITE)
        updateText.textSize = 13f
        updateBox.addView(updateText, Ui.matchWrap())
        updateBtn = Ui.button(this, "⬇  Update now", intArrayOf(0xFFFF8C00.toInt(), 0xFFFFC247.toInt()), 15f)
        updateBtn.setOnClickListener { installUpdate() }
        val ulp = LinearLayout.LayoutParams(-1, Ui.dp(this, 46))
        ulp.topMargin = Ui.dp(this, 8)
        updateBox.addView(updateBtn, ulp)
        val ublp = Ui.matchWrap()
        ublp.topMargin = Ui.dp(this, 8)
        root.addView(updateBox, ublp)

        // ---- Start / Stop / Restart
        val start = Ui.button(this, "▶  Start", intArrayOf(0xFF00A878.toInt(), 0xFF00E0B0.toInt()), 15f)
        val stop = Ui.button(this, "■  Stop", intArrayOf(0xFFD02F4F.toInt(), 0xFFFF6B6B.toInt()), 15f)
        val restart = Ui.button(this, "↻  Restart", intArrayOf(0xFFFF8C00.toInt(), 0xFFFFC247.toInt()), 15f)
        start.setOnClickListener { startScript() }
        stop.setOnClickListener { stopScript() }
        restart.setOnClickListener { restartScript() }
        addRow(root, listOf(start, stop, restart), 56, 10)

        // ---- Check update / Bubble
        val check = Ui.button(this, "⟳  Check update", intArrayOf(0xFF7B2FF7.toInt(), 0xFF00B4DB.toInt()), 14f)
        val bubble = Ui.button(
            this, "◉  REX Bubble",
            intArrayOf(0xFFFF3CAC.toInt(), 0xFF784BA0.toInt(), 0xFF2B86C5.toInt()), 14f
        )
        check.setOnClickListener { checkUpdates() }
        bubble.setOnClickListener { toggleBubble() }
        addRow(root, listOf(check, bubble), 50, 8)

        val files = Ui.button(this, "📁 Files", intArrayOf(0xFF3A3F6C.toInt(), 0xFF6A74B0.toInt()), 13f)
        files.setOnClickListener { showFiles() }
        val clearLog = Ui.button(this, "🧹 Clear Log", intArrayOf(0xFF6A3A4A.toInt(), 0xFFB05A6A.toInt()), 13f)
        clearLog.setOnClickListener {
            Engine.clearLog(this)
            lastShown = ""
            terminal.text = Engine.IDLE_TEXT
            follow.jump()
            status.text = "Status: Log clear করা হয়েছে"
        }
        val pip = Ui.button(this, "📦 Pip install", intArrayOf(0xFF1E7D5B.toInt(), 0xFF3FD0A0.toInt()), 13f)
        pip.setOnClickListener { showPip() }
        val frow = LinearLayout(this)
        frow.orientation = LinearLayout.HORIZONTAL
        val m3 = Ui.dp(this, 3)
        val fl = LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f)
        fl.rightMargin = m3
        val fm = LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f)
        fm.leftMargin = m3; fm.rightMargin = m3
        val fr = LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f)
        fr.leftMargin = m3
        frow.addView(files, fl)
        frow.addView(clearLog, fm)
        frow.addView(pip, fr)
        val flp = Ui.matchWrap()
        flp.topMargin = Ui.dp(this, 8)
        root.addView(frow, flp)

        status = TextView(this)
        status.text = "Status: Ready"
        status.textSize = 13f
        status.setTextColor(0xFF6DFFC8.toInt())
        status.setPadding(Ui.dp(this, 2), Ui.dp(this, 12), Ui.dp(this, 2), Ui.dp(this, 6))
        root.addView(status, Ui.matchWrap())

        terminal = TextView(this)
        terminal.text = Engine.IDLE_TEXT
        terminal.textSize = 11f          // আসল Termux-এর কাছাকাছি সাইজ, বেশি কলাম ধরে, ফাটে না
        terminal.typeface = Typeface.MONOSPACE
        terminal.setTextColor(TERMINAL_COLOR)
        terminal.setHorizontallyScrolling(false)   // লেখা wrap হবে, পাশ দিয়ে ফেটে বেরোবে না
        terminal.setTextIsSelectable(true)
        termScroll = ScrollView(this)
        termScroll.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6))
        termScroll.addView(terminal)
        follow = AutoFollow(termScroll, terminal)
        val termFrame = RainbowFrame(this, radiusDp = 12, strokeDp = 3, fillColor = 0xFF05070D.toInt())
        // টার্মিনালের পেছনে হালকা লোগো (watermark) — লেখার নিচে, তাই পড়তে অসুবিধা হয় না
        val mark = ImageView(this)
        mark.setImageResource(R.drawable.logo_round)
        mark.alpha = 0.13f
        mark.scaleType = ImageView.ScaleType.FIT_CENTER
        termFrame.addView(mark, FrameLayout.LayoutParams(Ui.dp(this, 230), Ui.dp(this, 230), Gravity.CENTER))
        termFrame.addView(termScroll, FrameLayout.LayoutParams(-1, -1))
        // টার্মিনালের আসল কলাম/সারি Python-কে জানাই, যাতে banner/মেনু ঠিক মাঝখানে বসে
        termScroll.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = (r - l) - termScroll.paddingLeft - termScroll.paddingRight
            val h = (b - t) - termScroll.paddingTop - termScroll.paddingBottom
            val cw = terminal.paint.measureText("M")
            val lh = terminal.lineHeight
            if (cw > 0f && lh > 0 && w > 0 && h > 0) Engine.setTermSize(this, (w / cw).toInt(), h / lh)
        }
        root.addView(termFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- কিবোর্ড ইনপুট (script-এর input() এ যায়)
        inputBar = InputBar(this) { text -> sendInput(text) }
        val ilp = Ui.matchWrap()
        ilp.topMargin = Ui.dp(this, 8)
        root.addView(inputBar, ilp)

        val host = FrameLayout(this)
        host.addView(root, FrameLayout.LayoutParams(-1, -1))
        drawer = SideDrawer(this, host, buildDrawerContent())
        setContentView(host)
    }

    /** ডান পাশের ড্রয়ারের ভেতরের প্রিমিয়াম মেনু: Updates / Support / Check update। */
    private fun buildDrawerContent(): LinearLayout {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(Ui.dp(this, 18), Ui.dp(this, 40), Ui.dp(this, 18), Ui.dp(this, 24))

        val logo = Ui.logoView(this, 78)
        col.addView(logo, LinearLayout.LayoutParams(Ui.dp(this, 78), Ui.dp(this, 78)))

        val title = TextView(this)
        title.text = "REX PREMIUM"
        title.textSize = 22f
        title.setTextColor(Color.WHITE)
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        title.setPadding(0, Ui.dp(this, 10), 0, 0)
        Ui.rainbowText(title)
        col.addView(title, Ui.matchWrap())

        val sub = TextView(this)
        sub.text = "SUPPORT  •  UPDATES"
        sub.textSize = 11f
        sub.letterSpacing = 0.2f
        sub.setTextColor(0xFFFFD36B.toInt())
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 18))
        col.addView(sub, Ui.matchWrap())

        val line = View(this)
        line.setBackgroundColor(0x55FFD36B)
        col.addView(line, LinearLayout.LayoutParams(-1, Ui.dp(this, 1)))

        fun item(label: String, colors: IntArray, stroke: Int, action: () -> Unit) {
            val b = Ui.button(this, label, colors, 15f, stroke)
            b.setOnClickListener {
                drawer.close()
                action()
            }
            val lp = LinearLayout.LayoutParams(-1, Ui.dp(this, 54))
            lp.topMargin = Ui.dp(this, 14)
            col.addView(b, lp)
        }
        item("📢   Updates Channel", intArrayOf(0xFF1274C0.toInt(), 0xFF2AA8D8.toInt()), 0xFFBFE8FF.toInt()) {
            openTelegram(Config.TELEGRAM)
        }
        item("💬   Support Chat", intArrayOf(0xFFB8860B.toInt(), 0xFFFFD36B.toInt()), 0xFFFFF1C0.toInt()) {
            openTelegram(Config.SUPPORT)
        }
        item("⟳   Check update", intArrayOf(0xFF7B2FF7.toInt(), 0xFF00B4DB.toInt()), 0x88FFFFFF.toInt()) {
            checkUpdates()
        }

        val note = TextView(this)
        note.text = "নতুন আপডেট, সাপোর্ট ও নোটিস\nTelegram-এ পাবেন"
        note.textSize = 12f
        note.setTextColor(0xFFB9A7D8.toInt())
        note.gravity = Gravity.CENTER
        note.setPadding(0, Ui.dp(this, 22), 0, 0)
        col.addView(note, Ui.matchWrap())

        val spacer = View(this)
        col.addView(spacer, LinearLayout.LayoutParams(-1, 0, 1f))

        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
        val foot = TextView(this)
        foot.text = "VIP GLORY  •  v$ver"
        foot.textSize = 11f
        foot.setTextColor(0x99FFFFFF.toInt())
        foot.gravity = Gravity.CENTER
        col.addView(foot, Ui.matchWrap())
        return col
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::drawer.isInitialized && drawer.isOpen) drawer.close() else super.onBackPressed()
    }

    private fun addRow(parent: LinearLayout, buttons: List<Button>, heightDp: Int, topDp: Int) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val m = Ui.dp(this, 3)
        buttons.forEachIndexed { i, b ->
            val lp = LinearLayout.LayoutParams(0, Ui.dp(this, heightDp), 1f)
            if (i > 0) lp.leftMargin = m
            if (i < buttons.size - 1) lp.rightMargin = m
            row.addView(b, lp)
        }
        val lp = Ui.matchWrap()
        lp.topMargin = Ui.dp(this, topDp)
        parent.addView(row, lp)
    }

    // ---------------------------------------------------------------- Telegram

    private fun openTelegram(url: String = Config.TELEGRAM) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Telegram খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    private fun cancelRedirect() {
        if (redirectPosted) {
            handler.removeCallbacks(redirectRunnable)
            redirectPosted = false
        }
    }

    /** অ্যাপ দিয়ে কিছুই চালানো যাচ্ছে না (কিছু publish নেই / ডাউনলোড হয়নি) — তখন নিজে টেলিগ্রাম চ্যানেলে নিয়ে যায়। */
    private fun autoRedirectToTelegram(reason: String) {
        if (redirectPosted) return
        redirectPosted = true
        status.text = "Status: $reason — Telegram চ্যানেলে নিয়ে যাচ্ছি..."
        Toast.makeText(this, "Telegram চ্যানেলে নিয়ে যাচ্ছি...", Toast.LENGTH_SHORT).show()
        handler.postDelayed(redirectRunnable, 2500)
    }

    // ---------------------------------------------------------------- Files

    // শুধু script-এর নিজের বানানো ফাইল (Admin-এর দেওয়া ফাইল/কোড ইউজার দেখতে পায় না)
    private fun listAllFiles(): List<Pair<String, File>> = Updater.userFiles(this)

    private fun fmtSize(f: File): String {
        val n = f.length()
        return if (n < 1024) "$n B" else if (n < 1024 * 1024) "${n / 1024} KB" else "%.1f MB".format(n / 1048576.0)
    }

    /** সব ফাইল এক তালিকায়: প্রতিটার পাশে ⬇ / 🗑, আর উপরে একবারে সব ডাউনলোড (zip) / সব ডিলিট। */
    private fun showFiles() {
        filesDialog?.dismiss()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 4))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        val dlAll = Ui.chip(this, "⬇ Download ALL", intArrayOf(0xFF2E7D5B.toInt(), 0xFF3FA37A.toInt()), 13f)
        val delAll = Ui.chip(this, "🗑 Delete ALL", intArrayOf(0xFFB03060.toInt(), 0xFFFF6B6B.toInt()), 13f)
        val l1 = LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f)
        l1.rightMargin = Ui.dp(this, 4)
        val l2 = LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f)
        l2.leftMargin = Ui.dp(this, 4)
        bar.addView(dlAll, l1)
        bar.addView(delAll, l2)
        box.addView(bar, Ui.matchWrap())

        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val sv = ScrollView(this)
        sv.addView(list)
        val svLp = LinearLayout.LayoutParams(-1, -2)
        svLp.topMargin = Ui.dp(this, 8)
        box.addView(sv, svLp)

        fun render() {
            list.removeAllViews()
            val all = listAllFiles()
            if (all.isEmpty()) {
                val t = TextView(this)
                t.text = "এখনো কোনো ফাইল নেই"
                t.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16))
                list.addView(t, Ui.matchWrap())
                return
            }
            for ((name, f) in all) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4))
                val tv = TextView(this)
                tv.text = "$name\n${fmtSize(f)}"
                tv.textSize = 13f
                tv.setOnClickListener { showFile(name, f) }
                row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
                val d = Ui.chip(this, "⬇", intArrayOf(0xFF2E7D5B.toInt(), 0xFF3FA37A.toInt()), 16f)
                d.setOnClickListener { downloadFile(name, f) }
                val x = Ui.chip(this, "🗑", intArrayOf(0xFFB03060.toInt(), 0xFFFF6B6B.toInt()), 16f)
                x.setOnClickListener {
                    f.delete()
                    Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    render()
                }
                val bl = LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 38))
                bl.leftMargin = Ui.dp(this, 6)
                row.addView(d, bl)
                row.addView(x, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 38)).also { it.leftMargin = Ui.dp(this, 6) })
                list.addView(row, Ui.matchWrap())
            }
        }

        dlAll.setOnClickListener { downloadAllZip(listAllFiles()) }
        delAll.setOnClickListener {
            val all = listAllFiles()
            if (all.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("সব ফাইল মুছবেন?")
                .setMessage("${all.size}টা ফাইল মুছে যাবে।")
                .setPositiveButton("হ্যাঁ, সব মুছুন") { _, _ ->
                    all.forEach { it.second.delete() }
                    Toast.makeText(this, "সব মোছা হয়েছে", Toast.LENGTH_SHORT).show()
                    render()
                }
                .setNegativeButton("না", null)
                .show()
        }

        render()
        filesDialog = AlertDialog.Builder(this)
            .setTitle("📁 Files")
            .setView(box)
            .setNegativeButton("Close", null)
            .show()
        filesDialog?.window?.setBackgroundDrawable(Ui.premiumDialogBg(this))
    }

    /** সব ফাইল একটা zip করে ফোনের যেকোনো জায়গায় সেভ। */
    private fun downloadAllZip(all: List<Pair<String, File>>) {
        if (all.isEmpty()) {
            Toast.makeText(this, "এখনো কোনো ফাইল নেই", Toast.LENGTH_SHORT).show()
            return
        }
        pendingZip = all
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "application/zip"
        i.putExtra(Intent.EXTRA_TITLE, "rex_files.zip")
        try {
            startActivityForResult(i, ZIP_REQ)
        } catch (e: Exception) {
            Toast.makeText(this, "Save করা যায়নি: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showFile(name: String, f: File) {
        val text = try {
            val bytes = f.readBytes()
            String(bytes, 0, minOf(bytes.size, 30000), Charsets.UTF_8)
        } catch (e: Exception) {
            "পড়া যায়নি: ${e.message}"
        }
        val tv = TextView(this)
        tv.text = text
        tv.typeface = Typeface.MONOSPACE
        tv.textSize = 12f
        tv.setTextIsSelectable(true)
        tv.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8))
        val sv = ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle(name)
            .setView(sv)
            .setPositiveButton("Close", null)
            .setNeutralButton("⬇ Download") { _, _ -> downloadFile(name, f) }
            .setNegativeButton("Delete") { _, _ ->
                f.delete()
                Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                showFiles()
            }
            .show()
    }

    /** ফোনে কোথাও সেভ করার জন্য সিস্টেমের ফাইল-পিকার খোলে — কোনো এক্সট্রা permission লাগে না। */
    private fun downloadFile(name: String, f: File) {
        pendingDownload = f
        val safeName = name.substringAfterLast("/")
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_TITLE, safeName)
        try {
            startActivityForResult(i, DOWNLOAD_REQ)
        } catch (e: Exception) {
            Toast.makeText(this, "Save করা যায়নি: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == DOWNLOAD_REQ) pendingDownload = null
            if (requestCode == ZIP_REQ) pendingZip = emptyList()
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            DOWNLOAD_REQ -> {
                val f = pendingDownload
                if (f != null) {
                    try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            f.inputStream().use { it.copyTo(out) }
                        }
                        Toast.makeText(this, "Saved ✔", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(this, "Save ব্যর্থ: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                pendingDownload = null
            }
            ZIP_REQ -> {
                val files = pendingZip
                pendingZip = emptyList()
                try {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        ZipOutputStream(os.buffered()).use { zos ->
                            val used = HashSet<String>()
                            for ((name, f) in files) {
                                if (!f.isFile) continue
                                var entry = name.replace('\\', '/').trimStart('/')
                                var n = 1
                                while (!used.add(entry)) entry = "${n++}_$name"
                                zos.putNextEntry(ZipEntry(entry))
                                f.inputStream().use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    }
                    Toast.makeText(this, "${files.size}টা ফাইল zip করে Saved ✔", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Save ব্যর্থ: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- Pip

    private fun showPip() {
        val et = EditText(this)
        et.hint = "requests  flask==3.0.0"
        et.setSingleLine(false)
        et.minLines = 2
        AlertDialog.Builder(this)
            .setTitle("📦 pip install")
            .setMessage("Package-এর নাম লিখুন (একাধিক হলে space/নতুন লাইন দিয়ে)")
            .setView(et)
            .setPositiveButton("Install") { _, _ -> runPip(et.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runPip(spec: String) {
        if (spec.isBlank()) return
        status.text = "Status: pip install চলছে..."
        Engine.pip(this, spec) { log ->
            status.text = "Status: pip শেষ"
            val tv = TextView(this)
            tv.text = log
            tv.typeface = Typeface.MONOSPACE
            tv.textSize = 12f
            tv.setTextIsSelectable(true)
            tv.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8))
            val sv = ScrollView(this)
            sv.addView(tv)
            AlertDialog.Builder(this)
                .setTitle("pip result")
                .setView(sv)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun refreshInfo() {
        val lines = ArrayList<String>()
        for (slot in 1..9) {
            val v = Updater.installedVersion(this, slot)
            val entry = Updater.installedEntry(this, slot)
            if (v > 0 && entry != null) lines.add(if (slot == 1) "v$v  •  ${entry.name}" else "Slot $slot: v$v  •  ${entry.name}")
        }
        infoLabel.text = when {
            lines.isEmpty() -> "No script installed yet"
            lines.size == 1 -> "Installed: ${lines[0]}"
            else -> "Installed:\n" + lines.joinToString("\n")
        }
    }

    private fun showError(e: Exception) {
        status.text = "Status: ${e.message ?: "Error"}"
        terminal.append("\n[ERROR] ${e.message}\n")
    }

    // ---------------------------------------------------------------- Python control

    private fun isRunning(): Boolean = Engine.isRunning(this)

    /** Start: script বাছাইয়ের মেনু (একটাই থাকলে সরাসরি চলে)। বাছা ক্রমে এক এক করে চলে। */
    private fun startScript() {
        if (Engine.isRunning(this)) {
            status.text = "Status: Already running"
            return
        }
        openRunChooser(false)
    }

    /** Restart: চলতে থাকলে থামিয়ে, তারপর একই বাছাইয়ের মেনু। */
    private fun restartScript() {
        if (Engine.isBusy(this)) Engine.stop(this)
        status.text = "Status: Restart..."
        waitStopped(0)
    }

    private fun waitStopped(n: Int) {
        if (Engine.isRunning(this) && n < 30) {
            handler.postDelayed({ waitStopped(n + 1) }, 300)
            return
        }
        openRunChooser(true)
    }

    private fun openRunChooser(restart: Boolean) {
        if (!Config.isConfigured) {
            status.text = "Status: Config.kt-এ GitHub OWNER/REPO বসানো হয়নি"
            autoRedirectToTelegram("অ্যাপ এখনো তৈরি নয়")
            return
        }
        status.text = "Status: Script-এর তালিকা আনা হচ্ছে..."
        Engine.fetchSlotsAsync(this) { slots ->
            when {
                slots.isEmpty() -> {
                    status.text = "Status: Admin এখনো কিছু publish করেনি"
                    if (Updater.installedEntry(this) == null) autoRedirectToTelegram("কিছু চালানো যাচ্ছে না")
                }
                slots.size == 1 -> runSelected(slots)
                else -> showRunChooser(slots.sortedBy { it.slot }, restart)
            }
        }
    }

    /**
     * ক্রমানুসারে বাছাই: যেটা আগে চাপবেন সেটা আগে চলবে (১, ২, ৩...), আবার চাপলে বাদ যাবে।
     * একটা বাছলে শুধু সেটাই চলবে। "সব সিরিয়ালে" চাপলে সবগুলো স্লটের ক্রমে চলবে।
     */
    private fun showRunChooser(slots: List<ReleaseInfo>, restart: Boolean) {
        val order = ArrayList<ReleaseInfo>()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 4))
        val hint = TextView(this)
        hint.text = "যেটা আগে চাপবেন সেটা আগে চলবে। আবার চাপলে বাদ যাবে।"
        hint.textSize = 12f
        hint.setTextColor(0xFFFFD36B.toInt())
        hint.setPadding(0, 0, 0, Ui.dp(this, 8))
        box.addView(hint)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val sv = ScrollView(this)
        sv.addView(list)
        box.addView(sv, LinearLayout.LayoutParams(-1, Ui.dp(this, 320)))

        val rows = HashMap<Int, TextView>()
        fun refresh() {
            for (s in slots) {
                val idx = order.indexOfFirst { it.slot == s.slot }
                val tv = rows[s.slot] ?: continue
                val name = s.label.ifBlank { s.entry }
                tv.text = if (idx >= 0) "  ${idx + 1}   ✔  $name" else "       ○  $name"
                tv.setBackgroundColor(if (idx >= 0) 0x3300C6A2 else 0x00000000)
            }
        }
        for (s in slots) {
            val tv = TextView(this)
            tv.textSize = 15f
            tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12))
            tv.setOnClickListener {
                if (!order.removeAll { it.slot == s.slot }) order.add(s)
                refresh()
            }
            rows[s.slot] = tv
            list.addView(tv, LinearLayout.LayoutParams(-1, -2))
        }
        refresh()

        val dlg = AlertDialog.Builder(this)
            .setTitle(if (restart) "↻ Restart — কোনটা চালাবেন?" else "▶ Start — কোনটা চালাবেন?")
            .setView(box)
            .setPositiveButton("▶ চালান", null)
            .setNeutralButton("সব সিরিয়ালে", null)
            .setNegativeButton("Cancel") { _, _ -> status.text = "Status: Ready" }
            .create()
        dlg.show()
        dlg.window?.setBackgroundDrawable(Ui.premiumDialogBg(this))
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (order.isEmpty()) {
                Toast.makeText(this, "অন্তত একটা বাছুন", Toast.LENGTH_SHORT).show()
            } else {
                dlg.dismiss()
                runSelected(ArrayList(order))
            }
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            dlg.dismiss()
            runSelected(slots)
        }
    }

    private fun runSelected(chosen: List<ReleaseInfo>) {
        Engine.startSelected(
            this, chosen,
            { s -> runOnUiThread { status.text = "Status: $s" } },
            { started ->
                runOnUiThread {
                    if (started) wasRunning = true
                    if (!started && Updater.installedEntry(this) == null) {
                        autoRedirectToTelegram("কিছু চালানো যাচ্ছে না")
                    }
                    refreshInfo()
                    if (pendingList.isNotEmpty() && pendingList.none { Updater.needsUpdate(this, it) }) {
                        pendingList = emptyList()
                        updateBox.visibility = View.GONE
                    }
                }
            }
        )
    }

    private fun sendInput(text: String) {
        follow.jump()
        val ok = Engine.send(this, text) { s -> status.text = "Status: $s" }
        if (ok) wasRunning = true
        if (!ok) {
            status.text = "Status: Script চলছে না — আগে ▶ Start চাপুন"
        }
    }

    private var lastStamp = Long.MIN_VALUE
    private var lastBusy = false

    private fun tick() {
        val busy = Engine.isBusy(this)   // ফাইল দেখে, Python ডাকে না → ল্যাগ নেই
        if (busy) wasRunning = true
        if (busy != lastBusy) {
            lastBusy = busy
            // চলার সময় selectable বন্ধ (প্রতি আপডেটে ভারী হতো), থামলে কপি করা যায়
            terminal.setTextIsSelectable(!busy)
        }
        val stamp = Engine.logStamp(this)
        if (stamp != lastStamp) {
            lastStamp = stamp
            val text = Engine.readLog(this)
            if (text != null && text != lastShown) {
                lastShown = text
                terminal.text = Engine.renderAnsi(text, TERMINAL_COLOR)
            }
        }
        if (wasRunning && !busy) {
            wasRunning = false
            status.text = "Status: Stopped / Finished"
            try {
                stopService(Intent(this, RunnerService::class.java))
            } catch (_: Exception) {
            }
        } else if (busy) {
            val cs = Engine.chainStatus(this)
            val st = status.text.toString()
            if (cs.isNotBlank()) {
                val want = "Status: Running ▸ $cs"
                if (st != want) status.text = want
            } else if (st.contains("Stopped") || st.contains("Ready")) {
                status.text = "Status: Running"
            }
        }
    }

    // ---------------------------------------------------------------- Updates

    private fun checkUpdates() {
        if (!Config.isConfigured) {
            status.text = "Status: Config.kt-এ GitHub OWNER/REPO বসানো হয়নি"
            autoRedirectToTelegram("অ্যাপ এখনো তৈরি নয়")
            return
        }
        status.text = "Status: Checking for updates..."
        Thread {
            try {
                val slots = GitHubApi.fetchPublicAll()   // সব স্লট চেক হয়, শুধু প্রথমটা না
                runOnUiThread { onReleaseInfo(slots) }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Status: Update check failed (${e.message})"
                    if (Updater.installedEntry(this) == null) autoRedirectToTelegram("সার্ভারে পৌঁছানো যায়নি")
                }
            }
        }.start()
    }

    private fun onReleaseInfo(slots: List<ReleaseInfo>) {
        if (slots.isEmpty()) {
            pendingList = emptyList()
            updateBox.visibility = View.GONE
            status.text = "Status: Admin এখনো কিছু publish করেনি"
            if (Updater.installedVersion(this) == 0) autoRedirectToTelegram("এখনো কিছু publish হয়নি")
            return
        }
        // নম্বর বা checksum আলাদা হলেই আপডেট (Admin নম্বর রিসেট করলেও ধরা পড়ে)
        val need = slots.filter { Updater.needsUpdate(this, it) }
        if (need.isNotEmpty()) {
            pendingList = need
            val fresh = need.all { Updater.installedVersion(this, it.slot) == 0 }
            val head = if (fresh) "Install now" else "Update available"
            val detail = need.joinToString("\n") {
                val name = it.label.ifBlank { it.entry }
                if (slots.size > 1) "Slot ${it.slot}: $name  →  v${it.version}" else "v${it.version}"
            }
            val notes = need.firstOrNull { it.notes.isNotBlank() }?.notes ?: ""
            updateText.text = buildString {
                append(head).append(":  ").append(detail)
                if (notes.isNotBlank()) append("\n").append(notes)
            }
            updateBtn.isEnabled = true
            updateBtn.text = if (fresh) "⬇  Install now" else "⬇  Update now"
            updateBox.visibility = View.VISIBLE
            status.text = "Status: $head"
        } else {
            pendingList = emptyList()
            updateBox.visibility = View.GONE
            status.text = "Status: Up to date ✔"
        }
    }

    private fun installUpdate() {
        val todo = pendingList
        if (todo.isEmpty()) return
        updateBtn.isEnabled = false
        status.text = "Status: Downloading..."
        Thread {
            try {
                if (isRunning()) {
                    Engine.stop(this)
                    var i = 0
                    while (isRunning() && i < 20) {
                        Thread.sleep(500)
                        i++
                    }
                }
                for (info in todo) {
                    runOnUiThread { status.text = "Status: Downloading slot ${info.slot} v${info.version}..." }
                    Updater.install(this, info)
                }
                runOnUiThread {
                    pendingList = emptyList()
                    updateBox.visibility = View.GONE
                    refreshInfo()
                    status.text = "Status: Updated ✔  — Start চাপুন"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updateBtn.isEnabled = true
                    showError(e)
                }
            }
        }.start()
    }

    // ---------------------------------------------------------------- Bubble

    private fun toggleBubble() {
        if (FloatingBubbleService.running) {
            stopService(Intent(this, FloatingBubbleService::class.java))
            status.text = "Status: REX bubble off"
            return
        }
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, FloatingBubbleService::class.java))
            status.text = "Status: REX bubble on (tap = mini terminal, long-press = close)"
        } else {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Allow display over other apps, then tap REX Bubble again.", Toast.LENGTH_LONG).show()
        }
    }
}
