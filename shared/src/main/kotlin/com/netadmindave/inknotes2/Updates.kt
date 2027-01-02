package com.netadmindave.inknotes2

import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException

/**
 * Update check against the GitHub releases of netadmindave/InkNotes.
 * Android builds are tagged v3.0.N (asset .apk), Windows builds win-3.0.N (asset .msi); N is the build number.
 */
object Updates {
    const val REPO = "netadmindave/InkNotes"

    data class Release(val tag: String, val number: Int, val title: String, val notes: String, val assetUrl: String, val assetName: String, val size: Long, val page: String)

    /** The newest release whose tag starts with `prefix` (e.g. "v3.0.") and has an asset ending in `ext`. */
    fun latest(prefix: String, ext: String): Release? {
        val r = Request.Builder().url("https://api.github.com/repos/$REPO/releases?per_page=40")
            .header("Accept", "application/vnd.github+json").header("User-Agent", "InkNotes-update-check").build()
        val arr = Net.client.newCall(r).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) throw IOException("GitHub is limiting requests — try again in an hour")
            if (!resp.isSuccessful) throw IOException("GitHub answered ${resp.code}")
            JSONArray(resp.body!!.string())
        }
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optBoolean("draft")) continue
            val tag = o.optString("tag_name")
            if (!tag.startsWith(prefix)) continue
            val n = tag.removePrefix(prefix).takeWhile { it.isDigit() }.toIntOrNull() ?: continue
            val assets = o.optJSONArray("assets") ?: continue
            val a = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").lowercase().endsWith(ext) } ?: continue
            if (best == null || n > best.number) best = Release(tag, n, o.optString("name").ifBlank { tag }, o.optString("body").trim(),
                a.optString("browser_download_url"), a.optString("name"), a.optLong("size"), o.optString("html_url"))
        }
        return best
    }

    /** Download the release file, reporting progress 0..1. */
    fun download(r: Release, to: File, progress: (Float) -> Unit) {
        to.parentFile?.mkdirs()
        val req = Request.Builder().url(r.assetUrl).header("User-Agent", "InkNotes-update-check").build()
        Net.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download failed (${resp.code})")
            val body = resp.body ?: throw IOException("Empty download")
            val total = body.contentLength().takeIf { it > 0 } ?: r.size
            val tmp = File(to.parentFile, to.name + ".part")
            body.byteStream().use { inp -> tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L; var last = 0L
                while (true) { val k = inp.read(buf); if (k < 0) break; out.write(buf, 0, k); done += k
                    if (total > 0 && done - last > 256 * 1024) { progress(done.toFloat() / total); last = done } }
            } }
            if (total > 0 && tmp.length() != total) { tmp.delete(); throw IOException("Download was cut off — try again") }
            to.delete(); tmp.renameTo(to)
            progress(1f)
        }
    }
}
