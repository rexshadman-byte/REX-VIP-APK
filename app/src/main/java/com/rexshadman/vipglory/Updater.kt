package com.rexshadman.vipglory

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

object Updater {
    private const val PREFS = "rex_installed"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // slot 1 = আগের single-script আমলের পথ, পুরনো ইউজারের ডেটা যাতে নষ্ট না হয়
    fun projectDir(ctx: Context, slot: Int = 1): File =
        File(ctx.filesDir, if (slot == 1) "current" else "current_slot$slot")

    private fun key(name: String, slot: Int) = if (slot == 1) name else "${name}_$slot"

    fun installedVersion(ctx: Context, slot: Int = 1): Int = prefs(ctx).getInt(key("version", slot), 0)

    fun installedSha(ctx: Context, slot: Int = 1): String = prefs(ctx).getString(key("sha", slot), "") ?: ""

    /**
     * আপডেট দরকার কি না: আগে "বড় নম্বর হলে" দেখা হতো, তাই Admin নম্বর রিসেট করলে (স্লট মুছে নতুন করে দিলে)
     * কখনো আপডেট আসত না। এখন নম্বর বা ফাইলের checksum — যেকোনোটা আলাদা হলেই আপডেট।
     */
    fun needsUpdate(ctx: Context, info: ReleaseInfo): Boolean {
        val v = installedVersion(ctx, info.slot)
        if (v == 0 || installedEntry(ctx, info.slot) == null) return true
        if (info.version != v) return true
        val sha = installedSha(ctx, info.slot)
        return info.sha256.isNotBlank() && sha.isNotBlank() && !sha.equals(info.sha256, true)
    }

    /** অফলাইনে Restart বাছাইয়ের জন্য: ইনস্টল করা স্লটগুলোর তালিকা। */
    const val MAX_SLOTS = 30

    /** চলার সময় অন্য সব ইনস্টল-করা স্লট/জিপের ফোল্ডারও দেখা যাবে — একটা জিপের ফাইল আরেকটা পাবে। */
    fun otherRoots(ctx: Context, exceptSlot: Int): List<String> =
        (1..MAX_SLOTS).filter { it != exceptSlot && installedEntry(ctx, it) != null }
            .map { projectDir(ctx, it).absolutePath }

    fun installedInfos(ctx: Context): List<ReleaseInfo> = (1..MAX_SLOTS).mapNotNull { slot ->
        val v = installedVersion(ctx, slot)
        val e = installedEntry(ctx, slot)
        if (v > 0 && e != null) ReleaseInfo(
            v, prefs(ctx).getString(key("entry", slot), "") ?: "", "", installedSha(ctx, slot), 0, "",
            "app.zip", slot, prefs(ctx).getString(key("label", slot), "") ?: ""
        ) else null
    }

    fun installedEntry(ctx: Context, slot: Int = 1): File? {
        val rel = prefs(ctx).getString(key("entry", slot), null) ?: return null
        val f = File(projectDir(ctx, slot), rel)
        return if (f.isFile) f else null
    }

    fun shippedFile(ctx: Context, slot: Int = 1) =
        File(ctx.filesDir, if (slot == 1) "shipped_files.txt" else "shipped_files_$slot.txt")

    private fun relFiles(dir: File): List<String> =
        if (!dir.isDirectory) emptyList()
        else dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }.toList()

    private fun skipCarry(rel: String) =
        rel.endsWith(".py") || rel.endsWith(".pyc") || rel.contains("__pycache__")

    /**
     * ইউজারকে দেখানোর ফাইল: শুধু script-এর নিজের বানানো ফাইল।
     * Admin-এর দেওয়া কোনো ফাইল (.py সহ সব) এখানে আসে না।
     */
    fun userFiles(ctx: Context): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()
        // এখন সব স্লটের ফাইল একই শেয়ার্ড ফোল্ডারে (filesDir/data) জমে — সেটাই মূল তালিকা
        val data = File(ctx.filesDir, "data")
        if (data.isDirectory) {
            // script চলার সময় জিপের ফাইল symlink হয়ে এখানে থাকে — সেগুলো (Admin-এর ফাইল) ইউজারকে দেখাই না:
            // আসল ফাইলের canonical পথ data ফোল্ডারের ভেতরে থাকলেই সেটা ইউজারের নিজের বানানো
            val base = data.canonicalPath + File.separator
            data.walkTopDown()
                .onEnter { (it == data || (it.name != "site-packages" && !it.name.startsWith("."))) }
                .filter { it.isFile }
                .forEach { f ->
                    val rel = f.relativeTo(data).invariantSeparatorsPath
                    val real = try { f.canonicalPath.startsWith(base) } catch (_: Exception) { false }
                    if (real && !rel.contains("__pycache__") && !rel.endsWith(".pyc") &&
                        rel.split("/").none { it.startsWith(".") }
                    ) out.add(rel to f)
                }
        }
        // প্রতিটা স্লটের project ফোল্ডার ঘুরে ইউজারের বানানো ফাইল বের করে আনে
        for (slot in 1..MAX_SLOTS) {
            val cur = projectDir(ctx, slot)
            if (!cur.isDirectory) continue
            val shipped: Set<String> = try {
                shippedFile(ctx, slot).readLines().toSet()
            } catch (_: Exception) {
                null
            } ?: continue  // তালিকা না থাকলে (পুরনো install) কিছুই দেখাই না — নিরাপদ দিক
            for (rel in relFiles(cur)) {
                if (rel in shipped || skipCarry(rel)) continue
                val label = if (slot == 1) "old/$rel" else "old/slot$slot/$rel"
                out.add(label to File(cur, rel))
            }
        }
        return out
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun unzip(zipFile: File, dest: File) {
        dest.mkdirs()
        val root = dest.canonicalPath
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val target = File(dest, e.name).canonicalFile
                require(target.path == root || target.path.startsWith(root + File.separator)) {
                    "Unsafe ZIP entry rejected"
                }
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out -> zis.copyTo(out) }
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
    }

    /** ডাউনলোড → verify → আনজিপ → পুরনো ভার্সন বদলে নতুন ভার্সন বসানো (প্রতিটা স্লট আলাদা) */
    fun install(ctx: Context, info: ReleaseInfo) {
        val slot = info.slot
        val tmp = File(ctx.cacheDir, "update_slot$slot.zip")
        val staging = File(ctx.filesDir, "staging_slot$slot")
        try {
            GitHubApi.downloadRelease(info, tmp)   // checksum যাচাই ভেতরেই হয়
            staging.deleteRecursively()
            unzip(tmp, staging)
            require(File(staging, info.entry).isFile) { "Entry file '${info.entry}' ZIP-এর ভেতরে নেই" }
            val cur = projectDir(ctx, slot)
            // script নিজে যে ফাইল বানিয়েছে (json, db, txt ...) সেগুলো নতুন ভার্সনে সাথে যায়, মুছে না
            val prevShipped = try {
                shippedFile(ctx, slot).readLines().toSet()
            } catch (_: Exception) {
                emptySet<String>()
            }
            val newShipped = relFiles(staging)
            for (rel in relFiles(cur)) {
                if (rel in prevShipped || skipCarry(rel)) continue
                val dest = File(staging, rel)
                if (!dest.exists()) {
                    dest.parentFile?.mkdirs()
                    File(cur, rel).copyTo(dest)
                }
            }
            cur.deleteRecursively()
            require(staging.renameTo(cur)) { "নতুন ভার্সন বসানো যায়নি" }
            prefs(ctx).edit()
                .putInt(key("version", slot), info.version)
                .putString(key("entry", slot), info.entry)
                .putString(key("notes", slot), info.notes)
                .putString(key("sha", slot), info.sha256)
                .putString(key("label", slot), info.label)
                .apply()
            try {
                shippedFile(ctx, slot).writeText(newShipped.joinToString("\n"))
            } catch (_: Exception) {
            }
        } finally {
            tmp.delete()
            staging.deleteRecursively()
        }
    }
}
