package com.rexshadman.vipglory

import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val version: Int,
    val entry: String,
    val notes: String,
    val sha256: String,
    val size: Long,
    val published: String,
    val file: String = "app.zip",
    val slot: Int = 1,
    val label: String = ""
)

/** mode: "chain" = Start চাপলে স্লটগুলো ১,২,৩... ক্রমে নিজে একটার পর একটা চলে; "pick" = ইউজার নাম্বার দিয়ে বাছে। */
data class Manifest(val slots: List<ReleaseInfo>, val mode: String = "pick", val counter: Int = 0) {
    val isChain: Boolean get() = mode == "chain"
}

/**
 * GitHub repository-ই আমাদের "সার্ভার"।
 *  - ইউজার: raw.githubusercontent.com থেকে পড়ে (token লাগে না, rate-limit সমস্যা নেই)
 *  - অ্যাডমিন: GitHub API দিয়ে আপলোড করে (admin token লাগে)
 */
object GitHubApi {
    private const val API = "https://api.github.com"

    private fun apiContents(path: String) =
        "$API/repos/${Config.OWNER}/${Config.REPO}/contents/$path"

    private fun rawUrl(path: String) =
        "https://raw.githubusercontent.com/${Config.OWNER}/${Config.REPO}/${Config.BRANCH}/$path?t=${System.currentTimeMillis()}"

    private fun connect(
        url: String,
        token: String? = null,
        method: String = "GET",
        accept: String = "application/vnd.github+json"
    ): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 20000
        c.readTimeout = 90000
        c.useCaches = false
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("User-Agent", "REX-App")
        c.setRequestProperty("Cache-Control", "no-cache")
        if (!token.isNullOrBlank()) {
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        return c
    }

    private fun errorText(c: HttpURLConnection): String = try {
        c.errorStream?.bufferedReader()?.use { it.readText() }?.take(300) ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun parseOne(j: JSONObject, fallbackSlot: Int = 1): ReleaseInfo {
        return ReleaseInfo(
            j.getInt("version"),
            j.getString("entry"),
            j.optString("notes", ""),
            j.optString("sha256", ""),
            j.optLong("size", 0),
            j.optString("published", ""),
            j.optString("file", "app.zip").ifBlank { "app.zip" },
            j.optInt("slot", fallbackSlot),
            j.optString("label", "")
        )
    }

    /** পুরনো manifest (একটাই script) আর নতুন manifest (একাধিক slot + mode) দুটোই বোঝে। */
    private fun parseManifest(text: String): Manifest {
        val j = JSONObject(text)
        val mode = if (j.optString("mode", "pick") == "chain") "chain" else "pick"
        val arr = j.optJSONArray("slots")
        if (arr != null) {
            val out = ArrayList<ReleaseInfo>()
            for (i in 0 until arr.length()) out.add(parseOne(arr.getJSONObject(i), i + 1))
            return Manifest(out.sortedBy { it.slot }, mode, j.optInt("counter", 0))
        }
        if (j.has("version")) return Manifest(listOf(parseOne(j, 1)), mode, j.optInt("counter", 0))
        return Manifest(emptyList(), mode, j.optInt("counter", 0))
    }

    private fun parseAll(text: String): List<ReleaseInfo> = parseManifest(text).slots

    /** manifest.json-এর লেখা বানায় (Admin Publish/Delete/Mode বদলের সময়)। */
    fun manifestJson(slots: List<ReleaseInfo>, mode: String, counter: Int = 0): String {
        val arr = org.json.JSONArray()
        for (s in slots.sortedBy { it.slot }) {
            arr.put(
                JSONObject()
                    .put("slot", s.slot)
                    .put("label", s.label)
                    .put("version", s.version)
                    .put("entry", s.entry)
                    .put("notes", s.notes)
                    .put("file", s.file)
                    .put("sha256", s.sha256)
                    .put("size", s.size)
                    .put("published", s.published)
            )
        }
        // counter: স্লট মুছে আবার publish করলেও ভার্সন নম্বর কখনো পিছিয়ে যায় না
        val c = maxOf(counter, slots.maxOfOrNull { it.version } ?: 0)
        return JSONObject().put("mode", mode).put("counter", c).put("slots", arr).toString(2)
    }

    private fun parse(text: String): ReleaseInfo = parseAll(text).firstOrNull()
        ?: throw IOException("manifest-এ কোনো slot নেই")

    /**
     * ইউজারদের জন্য: সর্বশেষ release info (null = কিছু publish হয়নি)।
     * আগে GitHub API (সবসময় নতুন, cache নেই) → না পারলে raw (CDN cache থাকতে পারে, ~৫ মিনিট পর্যন্ত)।
     */
    fun fetchPublic(): ReleaseInfo? = fetchPublicAll().firstOrNull()

    /** ইউজারদের জন্য: সব প্রকাশিত slot-এর তালিকা (খালি = কিছু publish হয়নি)। */
    fun fetchPublicAll(): List<ReleaseInfo> = fetchPublicManifest().slots

    /** ইউজারদের জন্য: slot-এর তালিকা + mode। */
    fun fetchPublicManifest(): Manifest {
        val path = "${Config.RELEASE_DIR}/manifest.json"
        try {
            val c = connect(
                apiContents(path) + "?ref=${Config.BRANCH}&t=${System.currentTimeMillis()}",
                accept = "application/vnd.github.raw+json"
            )
            try {
                val code = c.responseCode
                if (code == 404) return Manifest(emptyList())
                if (code in 200..299) return parseManifest(c.inputStream.bufferedReader().use { it.readText() })
                // 403/429 = rate limit → raw-তে fallback
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            // নেটওয়ার্ক সমস্যা হলে raw-তে চেষ্টা
        }
        val c = connect(rawUrl(path), accept = "*/*")
        try {
            val code = c.responseCode
            if (code == 404) return Manifest(emptyList())
            if (code !in 200..299) throw IOException("Server error HTTP $code")
            return parseManifest(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun downloadFrom(c: HttpURLConnection, dest: File) {
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("Download failed HTTP $code")
            c.inputStream.use { input -> dest.outputStream().use { out -> input.copyTo(out) } }
        } finally {
            c.disconnect()
        }
    }

    /**
     * ইউজারদের জন্য: release zip ডাউনলোড + checksum যাচাই।
     * API ও raw — দুই পথেই চেষ্টা করে; একটা ব্যর্থ বা checksum না মিললে অন্যটা।
     */
    fun downloadRelease(info: ReleaseInfo, dest: File) {
        val path = "${Config.RELEASE_DIR}/${info.file}"
        var last: Exception? = null
        for (attempt in 0 until 4) {
            try {
                val c = if (attempt % 2 == 0)
                    connect(apiContents(path) + "?ref=${Config.BRANCH}", accept = "application/vnd.github.raw+json")
                else
                    connect(rawUrl(path), accept = "*/*")
                downloadFrom(c, dest)
                if (info.sha256.isNotBlank() && !Updater.sha256(dest).equals(info.sha256, true)) {
                    throw IOException("checksum mismatch")
                }
                return
            } catch (e: Exception) {
                last = e
                try {
                    Thread.sleep(1500)
                } catch (_: InterruptedException) {
                }
            }
        }
        throw IOException("ডাউনলোড/verify হয়নি (${last?.message}) — একটু পরে আবার চেষ্টা করুন")
    }

    /** অ্যাডমিনের জন্য */
    fun fetchAdmin(token: String): ReleaseInfo? = fetchAdminAll(token).firstOrNull()

    fun fetchAdminAll(token: String): List<ReleaseInfo> = fetchAdminManifest(token).slots

    fun fetchAdminManifest(token: String): Manifest {
        val c = connect(
            apiContents("${Config.RELEASE_DIR}/manifest.json") + "?ref=${Config.BRANCH}",
            token,
            accept = "application/vnd.github.raw+json"
        )
        try {
            val code = c.responseCode
            if (code == 404) return Manifest(emptyList())
            if (code !in 200..299) throw IOException("GitHub error $code ${errorText(c)}")
            return parseManifest(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun getSha(token: String, path: String): String? {
        val c = connect(apiContents(path) + "?ref=${Config.BRANCH}", token)
        try {
            val code = c.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("GitHub error $code ${errorText(c)}")
            val sha = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optString("sha")
            return if (sha.isBlank()) null else sha
        } finally {
            c.disconnect()
        }
    }

    fun putFile(token: String, path: String, data: ByteArray, message: String) {
        val sha = getSha(token, path)
        val body = JSONObject()
            .put("message", message)
            .put("content", Base64.encodeToString(data, Base64.NO_WRAP))
            .put("branch", Config.BRANCH)
        if (sha != null) body.put("sha", sha)
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val c = connect(apiContents(path), token, "PUT")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            if (code !in 200..299) {
                val t = errorText(c)
                val hint = if (code == 403 && t.contains("not accessible", true))
                    "\n→ এই token-এ ফাইল লেখার অনুমতি নেই। নতুন token বানান: repo = শুধু ${Config.REPO}, Contents = Read and write।"
                else ""
                throw IOException("Upload failed ($code): $t$hint")
            }
        } finally {
            c.disconnect()
        }
    }

    /** পুরনো ভার্সনের ফাইল মোছা (না মুছলেও সমস্যা নেই, তাই error ধরা হয় না) */
    fun deleteFile(token: String, path: String, message: String) {
        try {
            val sha = getSha(token, path) ?: return
            val body = JSONObject()
                .put("message", message)
                .put("sha", sha)
                .put("branch", Config.BRANCH)
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            val c = connect(apiContents(path), token, "DELETE")
            try {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
                c.responseCode
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
        }
    }

    /** null = token ঠিক আছে, নাহলে error message */
    fun checkToken(token: String): String? {
        val c = connect("$API/repos/${Config.OWNER}/${Config.REPO}", token)
        try {
            val code = c.responseCode
            if (code == 401) return "Token ভুল বা মেয়াদ শেষ"
            if (code == 404) return "Repo পাওয়া যায়নি (Config.kt-এর OWNER/REPO বা token-এর repo access চেক করুন)"
            if (code !in 200..299) return "GitHub error $code"
            val perms = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONObject("permissions")
            if (perms != null && !perms.optBoolean("push", false)) return "এই token-এ write permission নেই (Contents: Read and write দিন)"
            return null
        } catch (e: Exception) {
            return "Network error: ${e.message}"
        } finally {
            c.disconnect()
        }
    }
}
