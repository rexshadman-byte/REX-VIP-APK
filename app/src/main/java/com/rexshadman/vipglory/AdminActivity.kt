package com.rexshadman.vipglory

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class AdminActivity : Activity() {
    private lateinit var tokenLabel: TextView
    private lateinit var infoLabel: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var publishBtn: Button
    private lateinit var loginBtn: Button
    private lateinit var modeBtn: Button
    private lateinit var deleteBtn: Button

    private class Item(val zip: ByteArray, val entry: String, val label: String)

    private val prefs by lazy { getSharedPreferences("rex_admin", MODE_PRIVATE) }
    private var token: String? = null
    private val PICK = 4711
    private val MAX_BYTES = 40 * 1024 * 1024

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        token = prefs.getString("gh_token", null)
        buildScreen()
        updateLoginState()
        if (token != null) refreshPublished()
    }

    private fun buildScreen() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 12))
        root.background = Ui.screenBg()

        val title = TextView(this)
        title.text = "ADMIN PANEL"
        title.textSize = 22f
        title.setTextColor(0xFFFFD36E.toInt())
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        title.setPadding(0, 0, 0, Ui.dp(this, 12))
        root.addView(title, Ui.matchWrap())

        tokenLabel = TextView(this)
        tokenLabel.setTextColor(Color.WHITE)
        tokenLabel.textSize = 14f
        tokenLabel.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        tokenLabel.background = Ui.card(this)
        root.addView(tokenLabel, Ui.matchWrap())

        infoLabel = TextView(this)
        infoLabel.setTextColor(Color.WHITE)
        infoLabel.textSize = 14f
        infoLabel.text = "Published: —"
        infoLabel.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        infoLabel.background = Ui.card(this)
        val ilp = Ui.matchWrap()
        ilp.topMargin = Ui.dp(this, 8)
        root.addView(infoLabel, ilp)

        loginBtn = Ui.button(this, "🔑  Admin Login (GitHub token)")
        loginBtn.setOnClickListener { askToken() }
        root.addView(loginBtn, btnLp())

        publishBtn = Ui.button(
            this, "⬆  Select files (main + helper) and Publish",
            intArrayOf(0xFF00A878.toInt(), 0xFF00C6A2.toInt())
        )
        publishBtn.setOnClickListener { pickFile() }
        root.addView(publishBtn, btnLp())

        modeBtn = Ui.button(this, "⚙  Run mode", intArrayOf(0xFF6A4CFF.toInt(), 0xFF9B6BFF.toInt()), 13f)
        modeBtn.setOnClickListener { toggleMode() }
        deleteBtn = Ui.button(this, "🗑  Delete slots", intArrayOf(0xFFB03060.toInt(), 0xFFFF6B6B.toInt()), 13f)
        deleteBtn.setOnClickListener { askDelete() }
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        val r1 = LinearLayout.LayoutParams(0, -1, 1f)
        r1.rightMargin = Ui.dp(this, 3)
        val r2 = LinearLayout.LayoutParams(0, -1, 1f)
        r2.leftMargin = Ui.dp(this, 3)
        row2.addView(modeBtn, r1)
        row2.addView(deleteBtn, r2)
        root.addView(row2, btnLp())

        val refresh = Ui.button(this, "↻  Refresh published info", size = 13f)
        refresh.setOnClickListener { refreshPublished() }
        root.addView(refresh, btnLp())

        val logout = Ui.button(this, "Logout", intArrayOf(0xFFD84343.toInt(), 0xFFFF6B6B.toInt()), 13f)
        logout.setOnClickListener {
            prefs.edit().remove("gh_token").apply()
            token = null
            updateLoginState()
            infoLabel.text = "Published: —"
        }
        root.addView(logout, btnLp())

        logView = TextView(this)
        logView.textSize = 12f
        logView.typeface = Typeface.MONOSPACE
        logView.setTextColor(0xFFB9FFD9.toInt())
        logView.text = "Log...\n"
        logScroll = ScrollView(this)
        logScroll.background = Ui.card(this, 0xFF05070D.toInt(), 0xFF493B72.toInt())
        logScroll.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10))
        logScroll.addView(logView)
        val lp = LinearLayout.LayoutParams(-1, 0, 1f)
        lp.topMargin = Ui.dp(this, 10)
        root.addView(logScroll, lp)

        setContentView(root)
    }

    private fun btnLp(): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(-1, Ui.dp(this, 48))
        lp.topMargin = Ui.dp(this, 8)
        return lp
    }

    private fun log(msg: String) {
        runOnUiThread {
            logView.append(msg + "\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun updateLoginState() {
        val ok = token != null
        tokenLabel.text = if (ok) "Admin: logged in ✔  (${Config.OWNER}/${Config.REPO})" else "Admin: not logged in"
        publishBtn.isEnabled = ok
        publishBtn.alpha = if (ok) 1f else 0.4f
        for (b in listOf(modeBtn, deleteBtn)) {
            b.isEnabled = ok
            b.alpha = if (ok) 1f else 0.4f
        }
    }

    private fun setBusy(busy: Boolean) {
        runOnUiThread {
            for (b in listOf(publishBtn, modeBtn, deleteBtn)) {
                b.isEnabled = !busy && token != null
                b.alpha = if (b.isEnabled) 1f else 0.4f
            }
        }
    }

    // ------------------------------------------------------------ dialogs

    private fun askText(title: String, hint: String, multiline: Boolean, onOk: (String) -> Unit) {
        val et = EditText(this)
        et.hint = hint
        if (multiline) {
            et.minLines = 3
            et.gravity = Gravity.TOP
        } else {
            et.setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("OK") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askToken() {
        if (!Config.isConfigured) {
            log("✘ আগে Config.kt-এ OWNER ও REPO বসিয়ে অ্যাপ আবার build করুন।")
            return
        }
        askText("GitHub token paste করুন", "github_pat_...", false) { t ->
            if (t.isBlank()) return@askText
            log("Token যাচাই হচ্ছে...")
            Thread {
                val err = GitHubApi.checkToken(t)
                runOnUiThread {
                    if (err == null) {
                        prefs.edit().putString("gh_token", t).apply()
                        token = t
                        updateLoginState()
                        log("✔ Login সফল")
                        refreshPublished()
                    } else {
                        log("✘ $err")
                    }
                }
            }.start()
        }
    }

    // ------------------------------------------------------------ publish flow

    private fun modeText(m: String) =
        if (m == "chain") "Serial — Start দিলে ১→২→৩ নিজে চলে" else "Pick — ইউজার নাম্বার দিয়ে বাছে"

    private fun refreshPublished() {
        val t = token ?: return
        Thread {
            try {
                val man = GitHubApi.fetchAdminManifest(t)
                val list = man.slots
                runOnUiThread {
                    modeBtn.text = if (man.isChain) "⚙  Mode: Serial" else "⚙  Mode: Pick"
                    infoLabel.text = if (list.isEmpty()) "Published: কিছু নেই" else
                        "Mode: ${modeText(man.mode)}\n" + list.sortedBy { it.slot }.joinToString("\n") {
                            "Slot ${it.slot}: ${it.label.ifBlank { it.entry }}  •  v${it.version}  •  ${it.published}"
                        }
                }
            } catch (e: Exception) {
                log("✘ Info load failed: ${e.message}")
            }
        }.start()
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)   // main ফাইল + সহায়ক ফাইল একসাথে বাছা যায়
        startActivityForResult(i, PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK && resultCode == RESULT_OK && data != null) {
            val uris = ArrayList<Uri>()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            } else {
                data.data?.let { uris.add(it) }
            }
            if (uris.isNotEmpty()) onFilesPicked(uris)
        }
    }

    private fun displayName(uri: Uri): String {
        var name = "script.py"
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
        }
        return name
    }

    /** একাধিক ফাইল বাছলে সব একটা ZIP-এ জুড়ে মেইন ফাইল বাছাইয়ের ধাপে যায়। */
    private fun onFilesPicked(uris: List<Uri>) {
        if (uris.size == 1) {
            onFilePicked(uris[0])
            return
        }
        AlertDialog.Builder(this)
            .setTitle("${uris.size}টা ফাইল — কীভাবে দেবেন?")
            .setItems(
                arrayOf(
                    "📦 একটা প্রজেক্ট (main + helper ফাইল জুড়ে)",
                    "🔗 আলাদা আলাদা স্লটে, সিরিয়ালে (১ম আগে চলবে)"
                )
            ) { _, which ->
                if (which == 0) mergeFiles(uris) else serialFiles(uris)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ সিরিয়াল (একাধিক স্লট একসাথে)

    /** প্রতিটা ফাইল আলাদা Item হবে: .py → একফাইলের zip, .zip → main বেছে নেওয়া হবে। বাছাইয়ের ক্রমই চলার ক্রম। */
    private fun serialFiles(uris: List<Uri>) {
        val items = ArrayList<Item>()
        fun next(i: Int) {
            if (i >= uris.size) {
                confirmSerial(items)
                return
            }
            val uri = uris[i]
            try {
                val name = displayName(uri)
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("$name পড়া যায়নি")
                require(bytes.size <= MAX_BYTES) { "$name খুব বড় (সর্বোচ্চ 40MB)" }
                if (name.endsWith(".py", true)) {
                    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val bos = ByteArrayOutputStream()
                    ZipOutputStream(bos).use { z ->
                        z.putNextEntry(ZipEntry(safe))
                        z.write(bytes)
                        z.closeEntry()
                    }
                    items.add(Item(bos.toByteArray(), safe, name.removeSuffix(".py")))
                    log("${i + 1}. $name")
                    next(i + 1)
                } else if (name.endsWith(".zip", true)) {
                    val entries = pyEntries(bytes)
                    require(entries.isNotEmpty()) { "$name-এর ভেতরে কোনো .py নেই" }
                    val label = name.removeSuffix(".zip").removeSuffix(".ZIP")
                    if (entries.size == 1) {
                        items.add(Item(bytes, entries[0], label))
                        log("${i + 1}. $name → ${entries[0]}")
                        next(i + 1)
                    } else {
                        chooseMainsOrdered(name, entries) { chosen ->
                            items.addAll(itemsFromZip(bytes, label, chosen))
                            log("${i + 1}. $name → ${chosen.joinToString(", ")}")
                            next(i + 1)
                        }
                    }
                } else {
                    throw IllegalArgumentException("$name: শুধু .py বা .zip দিন")
                }
            } catch (e: Exception) {
                log("✘ ${e.message}")
            }
        }
        next(0)
    }

    /**
     * ZIP-এর ভেতর থেকে এক বা একাধিক "মেইন" ফাইল বাছা। যেটা আগে চাপবেন সেটা আগে চলবে (১, ২, ৩...)।
     * আবার চাপলে বাদ যায়। যত খুশি বাছা যায়। বাকি সব ফাইল জিপের সাথেই থাকে।
     */
    private fun chooseMainsOrdered(zipName: String, entries: List<String>, onChosen: (List<String>) -> Unit) {
        val order = ArrayList<String>()
        val first = entries.firstOrNull { it.equals("main.py", true) }
        if (first != null) order.add(first)

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(8), dp(14), dp(4))
        val hint = TextView(this)
        hint.text = "যেটা আগে চাপবেন সেটা আগে চলবে। আবার চাপলে বাদ যাবে।"
        hint.textSize = 12f
        hint.setPadding(0, 0, 0, dp(8))
        box.addView(hint)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val sv = ScrollView(this)
        sv.addView(list)
        box.addView(sv, LinearLayout.LayoutParams(-1, dp(340)))

        val rows = HashMap<String, TextView>()
        fun refresh() {
            for (e in entries) {
                val idx = order.indexOf(e)
                val tv = rows[e] ?: continue
                tv.text = if (idx >= 0) "  ${idx + 1}   ✔  $e" else "       ○  $e"
                tv.setBackgroundColor(if (idx >= 0) 0x3300C6A2 else 0x00000000)
            }
        }
        for (e in entries) {
            val tv = TextView(this)
            tv.textSize = 15f
            tv.setPadding(dp(8), dp(11), dp(8), dp(11))
            tv.setOnClickListener {
                if (!order.remove(e)) order.add(e)
                refresh()
            }
            rows[e] = tv
            list.addView(tv, LinearLayout.LayoutParams(-1, -2))
        }
        refresh()

        val dlg = AlertDialog.Builder(this)
            .setTitle("$zipName — কোন কোন ফাইল চলবে?")
            .setView(box)
            .setPositiveButton("✔ এগুলো দিন", null)
            .setNegativeButton("Cancel", null)
            .setCancelable(false)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (order.isEmpty()) {
                android.widget.Toast.makeText(this, "অন্তত একটা বাছুন", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                dlg.dismiss()
                onChosen(ArrayList(order))
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** একই জিপ থেকে বাছা ফাইলগুলোকে ক্রমানুসারে Item বানায় (নামে ফাইলের নাম জোড়া হয়)। */
    private fun itemsFromZip(bytes: ByteArray, label: String, chosen: List<String>): List<Item> =
        chosen.map { e ->
            val short = e.substringAfterLast('/').removeSuffix(".py")
            Item(bytes, e, if (chosen.size > 1) "$label ▸ $short" else label)
        }

    private fun confirmSerial(items: List<Item>) {
        if (items.isEmpty()) return
        if (items.size > Updater.MAX_SLOTS) {
            log("✘ সর্বোচ্চ ${Updater.MAX_SLOTS}টা স্লট — ${items.size}টা দেওয়া যাবে না")
            return
        }
        val msg = items.mapIndexed { i, it -> "${i + 1}) ${it.label}" }.joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle("এই ক্রমে চলবে")
            .setMessage(msg)
            .setPositiveButton("পরের ধাপ") { _, _ ->
                askText("Update note (ইউজার দেখবে — খালি রাখা যাবে)", "যেমন: new feature", true) { notes ->
                    askSerialPlacement(items, notes)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askSerialPlacement(items: List<Item>, notes: String) {
        AlertDialog.Builder(this)
            .setTitle("কোথায় বসবে?")
            .setItems(
                arrayOf(
                    "১ থেকে নতুন করে (পুরনো সব স্লট মুছে যাবে)",
                    "পুরনোগুলোর পরে যোগ হবে"
                )
            ) { _, which ->
                val replaceAll = which == 0
                val t = token ?: return@setItems
                setBusy(true)
                Thread {
                    try {
                        val man = GitHubApi.fetchAdminManifest(t)
                        val base = if (replaceAll) 0 else (man.slots.maxOfOrNull { it.slot } ?: 0)
                        if (base + items.size > Updater.MAX_SLOTS) {
                            log("✘ জায়গা নেই — মাত্র ${Updater.MAX_SLOTS}টা স্লট। আগে কিছু Delete করুন।")
                            setBusy(false)
                            return@Thread
                        }
                        val slots = items.indices.map { base + it + 1 }
                        publishMany(items, slots, notes, replaceAll, "chain")
                    } catch (e: Exception) {
                        log("✘ ${e.message}")
                        setBusy(false)
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ Mode / Delete

    private fun toggleMode() {
        val t = token ?: return
        setBusy(true)
        Thread {
            try {
                val man = GitHubApi.fetchAdminManifest(t)
                val newMode = if (man.isChain) "pick" else "chain"
                GitHubApi.putFile(
                    t, "${Config.RELEASE_DIR}/manifest.json",
                    GitHubApi.manifestJson(man.slots, newMode, man.counter).toByteArray(Charsets.UTF_8),
                    "Mode $newMode"
                )
                log("✔ Mode: ${modeText(newMode)}")
            } catch (e: Exception) {
                log("✘ ${e.message}")
            } finally {
                setBusy(false)
                refreshPublished()
            }
        }.start()
    }

    private fun askDelete() {
        val t = token ?: return
        log("স্লটের তালিকা আনা হচ্ছে...")
        Thread {
            try {
                val man = GitHubApi.fetchAdminManifest(t)
                val list = man.slots.sortedBy { it.slot }
                runOnUiThread {
                    if (list.isEmpty()) {
                        log("মোছার মতো কিছু নেই")
                        return@runOnUiThread
                    }
                    val labels = list.map { "Slot ${it.slot}  —  ${it.label.ifBlank { it.entry }}  (v${it.version})" }.toTypedArray()
                    val checked = BooleanArray(list.size)
                    AlertDialog.Builder(this)
                        .setTitle("কোনগুলো মুছবেন?")
                        .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                        .setPositiveButton("Delete selected") { _, _ ->
                            val pick = list.filterIndexed { i, _ -> checked[i] }.map { it.slot }.toSet()
                            if (pick.isEmpty()) log("কিছু বাছা হয়নি") else confirmDelete(pick)
                        }
                        .setNeutralButton("Delete ALL") { _, _ -> confirmDelete(list.map { it.slot }.toSet()) }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            } catch (e: Exception) {
                log("✘ ${e.message}")
            }
        }.start()
    }

    private fun confirmDelete(slots: Set<Int>) {
        AlertDialog.Builder(this)
            .setTitle("নিশ্চিত?")
            .setMessage("Slot ${slots.sorted().joinToString(", ")} মুছে যাবে। ইউজাররা আর এগুলো পাবে না।")
            .setPositiveButton("হ্যাঁ, মুছুন") { _, _ -> deleteSlots(slots) }
            .setNegativeButton("না", null)
            .show()
    }

    private fun deleteSlots(slots: Set<Int>) {
        val t = token ?: return
        setBusy(true)
        Thread {
            try {
                val man = GitHubApi.fetchAdminManifest(t)
                val gone = man.slots.filter { it.slot in slots }
                val keep = man.slots.filter { it.slot !in slots }
                // আগে manifest থেকে সরাই (ইউজাররা আর দেখবে না), তারপর zip ফাইল মুছি
                GitHubApi.putFile(
                    t, "${Config.RELEASE_DIR}/manifest.json",
                    GitHubApi.manifestJson(keep, man.mode, man.counter).toByteArray(Charsets.UTF_8),
                    "Delete slots ${slots.sorted().joinToString(",")}"
                )
                for (g in gone) {
                    GitHubApi.deleteFile(t, "${Config.RELEASE_DIR}/${g.file}", "Remove ${g.file}")
                    log("🗑 Slot ${g.slot} (${g.label.ifBlank { g.entry }}) মোছা হয়েছে")
                }
                log("✔ শেষ")
            } catch (e: Exception) {
                log("✘ ${e.message}")
            } finally {
                setBusy(false)
                refreshPublished()
            }
        }.start()
    }

    private fun mergeFiles(uris: List<Uri>) {
        try {
            val bos = ByteArrayOutputStream()
            val seen = HashSet<String>()
            var total = 0L
            ZipOutputStream(bos).use { z ->
                for (u in uris) {
                    val name = displayName(u)
                    val bytes = contentResolver.openInputStream(u)?.use { it.readBytes() }
                        ?: throw IllegalStateException("$name পড়া যায়নি")
                    total += bytes.size
                    require(total <= MAX_BYTES) { "ফাইলগুলো মিলিয়ে খুব বড় (সর্বোচ্চ 40MB)" }
                    if (name.endsWith(".zip", true)) {
                        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
                            var en = zin.nextEntry
                            while (en != null) {
                                if (!en.isDirectory && !en.name.startsWith("__MACOSX") && seen.add(en.name)) {
                                    z.putNextEntry(ZipEntry(en.name))
                                    zin.copyTo(z)
                                    z.closeEntry()
                                }
                                zin.closeEntry()
                                en = zin.nextEntry
                            }
                        }
                    } else {
                        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        if (seen.add(safe)) {
                            z.putNextEntry(ZipEntry(safe))
                            z.write(bytes)
                            z.closeEntry()
                        }
                    }
                    log("+ $name (${bytes.size / 1024} KB)")
                }
            }
            val zip = bos.toByteArray()
            val entries = pyEntries(zip)
            require(entries.isNotEmpty()) { "কোনো .py ফাইল পাওয়া যায়নি" }
            log("${uris.size}টা ফাইল একসাথে জোড়া হয়েছে")
            if (entries.size == 1) askNotes(zip, entries[0]) else chooseMain(zip, entries)
        } catch (e: Exception) {
            log("✘ ${e.message}")
        }
    }

    private fun onFilePicked(uri: Uri) {
        try {
            val name = displayName(uri)
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("ফাইল পড়া যায়নি")
            require(bytes.size <= MAX_BYTES) { "ফাইল খুব বড় (সর্বোচ্চ 40MB)" }
            log("Selected: $name (${bytes.size / 1024} KB)")

            if (name.endsWith(".zip", true)) {
                val entries = pyEntries(bytes)
                require(entries.isNotEmpty()) { "ZIP-এর ভেতরে কোনো .py ফাইল নেই" }
                log("ZIP-এ ${entries.size}টা .py ফাইল পাওয়া গেছে")
                if (entries.size == 1) {
                    askNotes(bytes, entries[0])
                } else {
                    val label = name.removeSuffix(".zip").removeSuffix(".ZIP")
                    chooseMainsOrdered(name, entries) { chosen ->
                        if (chosen.size == 1) {
                            prefs.edit().putString("last_entry", chosen[0]).apply()
                            log("Main file: ${chosen[0]}")
                            askNotes(bytes, chosen[0])
                        } else {
                            log("${chosen.size}টা ফাইল ক্রমানুসারে: ${chosen.joinToString(" → ")}")
                            confirmSerial(itemsFromZip(bytes, label, chosen))
                        }
                    }
                }
            } else if (name.endsWith(".py", true)) {
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val bos = ByteArrayOutputStream()
                ZipOutputStream(bos).use { z ->
                    z.putNextEntry(ZipEntry(safe))
                    z.write(bytes)
                    z.closeEntry()
                }
                log("টিপ: মাত্র ১টা ফাইল যাচ্ছে। script অন্য ফাইল (যেমন xxx_pb2.py) import করলে সেগুলো সহ একসাথে সিলেক্ট করুন।")
                askNotes(bos.toByteArray(), safe)
            } else {
                throw IllegalArgumentException("শুধু .py বা .zip দিন")
            }
        } catch (e: Exception) {
            log("✘ ${e.message}")
        }
    }

    /** ZIP-এর সব .py ফাইলের তালিকা থেকে "মেইন ফাইল" বাছাই — শুধু এটাই Start-এ চলবে, বাকি ফাইল সাথে থাকবে। */
    private fun chooseMain(zip: ByteArray, entries: List<String>) {
        val last = prefs.getString("last_entry", null)
        var sel = entries.indexOf(last).takeIf { it >= 0 }
            ?: entries.indexOfFirst { it.equals("main.py", true) }.takeIf { it >= 0 }
            ?: 0
        val labels = entries.map { if (it.equals("main.py", true)) "$it   ★" else it }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("মেইন ফাইল বাছুন (এটাই Start হবে)")
            .setSingleChoiceItems(labels, sel) { _, which -> sel = which }
            .setPositiveButton("এটাই মেইন") { _, _ ->
                val entry = entries[sel]
                prefs.edit().putString("last_entry", entry).apply()
                log("Main file: $entry")
                askNotes(zip, entry)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pyEntries(zip: ByteArray): List<String> {
        val out = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.endsWith(".py", true) && !e.name.startsWith("__MACOSX")) {
                    out.add(e.name)
                }
                z.closeEntry()
                e = z.nextEntry
            }
        }
        // root-এর ফাইল আগে, তারপর বাকি; main.py সবার আগে
        return out.sortedWith(
            compareBy<String>(
                { !it.equals("main.py", true) },
                { it.contains("/") },
                { it.lowercase() }
            )
        )
    }

    private fun askNotes(zip: ByteArray, entry: String) {
        askText("Update note (ইউজার দেখবে — খালি রাখা যাবে)", "যেমন: bug fix, new feature", true) { notes ->
            chooseSlot(zip, entry, notes)
        }
    }

    /**
     * একই অ্যাপে একাধিক আলাদা script রাখা যায় — প্রতিটা একটা "স্লট" (1-9)।
     * ইউজার Start চাপলে একাধিক স্লট থাকলে নাম্বার দিয়ে বাছাইয়ের মেনু দেখবে।
     * একই স্লটে আবার Publish করলে সেটা শুধু আপডেট হয়, নতুন স্লট তৈরি হয় না।
     */
    private fun chooseSlot(zip: ByteArray, entry: String, notes: String) {
        val t = token ?: return
        log("বিদ্যমান স্লট দেখা হচ্ছে...")
        Thread {
            val existing = try {
                GitHubApi.fetchAdminAll(t)
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread {
                val byslot = existing.associateBy { it.slot }
                val labels = (1..Updater.MAX_SLOTS).map { n ->
                    val e = byslot[n]
                    if (e == null) "Slot $n  —  ফাঁকা (নতুন)"
                    else "Slot $n  —  ${e.label.ifBlank { e.entry }}  (v${e.version})"
                }.toTypedArray()
                var sel = (1..Updater.MAX_SLOTS).firstOrNull { it !in byslot.keys }?.minus(1) ?: 0
                AlertDialog.Builder(this)
                    .setTitle("কোন স্লটে Publish করবেন?")
                    .setSingleChoiceItems(labels, sel) { _, which -> sel = which }
                    .setPositiveButton("পরের ধাপ") { _, _ ->
                        val slot = sel + 1
                        val old = byslot[slot]
                        askText(
                            "স্লট $slot-এর নাম (ইউজার মেনুতে দেখবে)",
                            old?.label?.ifBlank { entry } ?: entry, false
                        ) { label ->
                            publish(zip, entry, notes, slot, label.ifBlank { entry })
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }.start()
    }

    private fun publish(zip: ByteArray, entry: String, notes: String, slot: Int, label: String) {
        val t = token ?: return
        setBusy(true)
        Thread {
            publishMany(listOf(Item(zip, entry, label)), listOf(slot), notes, false, null)
        }.start()
    }

    /**
     * একসাথে একাধিক স্লটে publish। অ্যাপের ব্যাকগ্রাউন্ড thread থেকে ডাকতে হবে।
     * replaceAll = true হলে পুরনো সব স্লট মুছে শুধু এগুলো থাকবে।
     * modeOverride = null হলে আগের mode-ই থাকে।
     */
    private fun publishMany(items: List<Item>, slots: List<Int>, notes: String, replaceAll: Boolean, modeOverride: String?) {
        val t = token ?: return
        try {
            log("বর্তমান স্লটগুলো দেখা হচ্ছে...")
            val man = GitHubApi.fetchAdminManifest(t)
            val existing = man.slots
            val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val newInfos = ArrayList<ReleaseInfo>()
            // সব স্লট মিলিয়ে একটাই বাড়তে থাকা নম্বর — স্লট মুছে/নতুন করে দিলেও কখনো ১-এ ফিরে যায় না
            var counter = maxOf(man.counter, existing.maxOfOrNull { it.version } ?: 0)
            for ((i, item) in items.withIndex()) {
                val slot = slots[i]
                counter += 1
                val ver = counter
                val fileName = "app-slot${slot}-v$ver.zip"   // প্রতি ভার্সনের আলাদা নাম = পুরনো cache-এর ঝামেলা নেই
                log("Uploading $fileName (${item.zip.size / 1024} KB)...")
                GitHubApi.putFile(t, "${Config.RELEASE_DIR}/$fileName", item.zip, "Release slot$slot v$ver")
                newInfos.add(
                    ReleaseInfo(
                        version = ver, entry = item.entry, notes = notes,
                        sha256 = Updater.sha256(item.zip), size = item.zip.size.toLong(),
                        published = date, file = fileName, slot = slot, label = item.label
                    )
                )
            }
            val kept = if (replaceAll) emptyList() else existing.filter { it.slot !in slots }
            val mode = modeOverride ?: man.mode
            log("Publishing manifest...")
            GitHubApi.putFile(
                t, "${Config.RELEASE_DIR}/manifest.json",
                GitHubApi.manifestJson(kept + newInfos, mode, counter).toByteArray(Charsets.UTF_8),
                "Manifest slots ${slots.joinToString(",")}"
            )
            // যেসব পুরনো zip আর কাজে লাগছে না সেগুলো মুছে repo ছোট রাখা (ব্যর্থ হলেও সমস্যা নেই)
            val stale = if (replaceAll) existing else existing.filter { it.slot in slots }
            for (o in stale) {
                if (newInfos.none { it.file == o.file }) {
                    GitHubApi.deleteFile(t, "${Config.RELEASE_DIR}/${o.file}", "Remove old ${o.file}")
                }
            }
            for (n in newInfos) {
                log("✔ Slot ${n.slot} Published v${n.version} (${n.label})")
            }
            log("ইউজাররা এখন Start/Update চাপলেই পাবে।")
        } catch (e: Exception) {
            log("✘ ${e.message}")
        } finally {
            setBusy(false)
            refreshPublished()
        }
    }
}
