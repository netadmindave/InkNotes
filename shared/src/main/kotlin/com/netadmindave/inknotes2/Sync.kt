package com.netadmindave.inknotes2

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Nextcloud account details. `server` like https://cloud.example.com, `folder` is the vault folder in Files. */
data class CloudConfig(val server: String, val user: String, val password: String, val folder: String = "InkNotes", val calendar: String = "") {
    val ok get() = server.isNotBlank() && user.isNotBlank() && password.isNotBlank()
    val base get() = server.trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
    val filesRoot get() = "$base/remote.php/dav/files/${enc(user)}/" + folder.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("/") { enc(it) } + "/"
    val calendarsRoot get() = "$base/remote.php/dav/calendars/${enc(user)}/"

    companion object {
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        fun encPath(rel: String) = rel.split('/').joinToString("/") { enc(it) }
    }
}

class SyncResult(val uploaded: Int, val downloaded: Int, val deleted: Int, val merged: Int, val conflicts: Int, val changedNotes: Set<String>, val error: String?) {
    override fun toString() = error ?: buildList {
        if (uploaded > 0) add("$uploaded sent")
        if (downloaded > 0) add("$downloaded received")
        if (deleted > 0) add("$deleted removed")
        if (merged > 0) add("$merged merged")
        if (conflicts > 0) add("$conflicts kept twice")
    }.joinToString(", ").ifEmpty { "Up to date" }
}

/** Shared HTTP client for Nextcloud (files, calendar) and paper lookups. */
object Net {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(300, TimeUnit.SECONDS).build()
    }
    val xml = "application/xml; charset=utf-8".toMediaType()

    fun parseXml(body: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(body.byteInputStream()).documentElement

    fun Element.child(ns: String, name: String): Element? {
        val l = getElementsByTagNameNS(ns, name)
        return if (l.length > 0) l.item(0) as Element else null
    }
}

/**
 * Two-way sync of the vault with a Nextcloud folder over WebDAV. Works offline: everything lives on the
 * device and is reconciled when a connection is back.
 *  - changed on one side → copied to the other
 *  - a note (ink.json) changed on both → three-way merge (base = the copy at the last sync)
 *  - any other file changed on both → both kept ("name (conflict …).ext")
 *  - deleted on one side and unchanged on the other → deleted; deleted but changed → kept
 */
class Sync(private val vault: Vault, private val cfg: CloudConfig, private val device: String) {
    private val stateFile = File(vault.local, "sync.json")
    private val baseDir = File(vault.local, "base")
    private val auth = Credentials.basic(cfg.user, cfg.password)
    private val client = Net.client

    private class FileState(var etag: String, var mtime: Long, var size: Long, var hash: String)

    private val files = HashMap<String, FileState>()
    private val dirEtags = HashMap<String, String>()

    private fun loadState() {
        files.clear(); dirEtags.clear()
        try {
            val o = JSONObject(stateFile.readText())
            if (o.optString("root") != cfg.filesRoot) return
            o.optJSONObject("files")?.let { f -> f.keys().forEach { k -> val e = f.getJSONObject(k); files[k] = FileState(e.optString("e"), e.optLong("m"), e.optLong("s"), e.optString("h")) } }
            o.optJSONObject("dirs")?.let { d -> d.keys().forEach { k -> dirEtags[k] = d.getString(k) } }
        } catch (_: Exception) {}
    }

    private fun saveState(keepDirs: Boolean) {
        val f = JSONObject(); files.forEach { (k, v) -> f.put(k, JSONObject().put("e", v.etag).put("m", v.mtime).put("s", v.size).put("h", v.hash)) }
        val d = JSONObject(); if (keepDirs) dirEtags.forEach { (k, v) -> d.put(k, v) }
        Vault.atomicWrite(stateFile, JSONObject().put("root", cfg.filesRoot).put("files", f).put("dirs", d).put("last", System.currentTimeMillis()).toString().toByteArray())
    }

    fun lastSync(): Long = try { JSONObject(stateFile.readText()).optLong("last") } catch (e: Exception) { 0L }

    /* ----------------------------------------------------------- WebDAV */

    private fun req(rel: String) = Request.Builder().url(cfg.filesRoot + CloudConfig.encPath(rel)).header("Authorization", auth)

    private fun exec(r: Request): Response {
        val resp = client.newCall(r).execute()
        if (resp.code == 401) { resp.close(); throw IOException("Nextcloud refused the user name or app password") }
        return resp
    }

    private class Remote(val etag: String, val dir: Boolean)

    private val PROPFIND = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"""

    /** One folder level: rel path → (etag, isDir). */
    private fun listDir(rel: String): Map<String, Remote>? {
        val r = req(if (rel.isEmpty()) "" else "$rel/").method("PROPFIND", PROPFIND.toRequestBody(Net.xml)).header("Depth", "1").build()
        exec(r).use { resp ->
            if (resp.code == 404) return null
            if (resp.code != 207) throw IOException("Nextcloud answered ${resp.code} listing /$rel")
            val root = Net.parseXml(resp.body!!.string())
            val out = LinkedHashMap<String, Remote>()
            val rootPath = java.net.URI(cfg.filesRoot).rawPath
            val list = root.getElementsByTagNameNS("DAV:", "response")
            for (i in 0 until list.length) {
                val e = list.item(i) as Element
                val href = e.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent ?: continue
                val path = java.net.URI(href).rawPath ?: href
                if (!path.startsWith(rootPath)) continue
                val relp = URLDecoder.decode(path.removePrefix(rootPath).trimEnd('/').replace("+", "%2B"), "UTF-8")
                if (relp == rel) continue
                val isDir = e.getElementsByTagNameNS("DAV:", "collection").length > 0
                val etag = e.getElementsByTagNameNS("DAV:", "getetag").item(0)?.textContent?.let { clean(it) } ?: ""
                out[relp] = Remote(etag, isDir)
            }
            return out
        }
    }

    private fun skip(rel: String): Boolean {
        val name = rel.substringAfterLast('/')
        return rel == ".inknotes" || rel.startsWith(".inknotes/") || name.endsWith(".tmp") || name == ".DS_Store" ||
            name == "desktop.ini" || name.startsWith("~$") || (name.startsWith(".") && name != Vault.VERSIONS && name != Vault.NOTEBOOK && name != ".views.json")
    }

    /** All remote files, re-listing only folders whose etag changed since the last sync. */
    private fun listRemote(): Map<String, String> {
        val out = HashMap<String, String>()
        val newDirs = HashMap<String, String>()
        fun walk(rel: String) {
            val entries = listDir(rel) ?: return
            for ((p, r) in entries) {
                if (skip(p)) continue
                if (r.dir) {
                    newDirs[p] = r.etag
                    if (dirEtags[p] == r.etag && r.etag.isNotEmpty()) {
                        // unchanged subtree: reuse what we knew
                        files.filterKeys { it.startsWith("$p/") }.forEach { (k, v) -> out[k] = v.etag }
                        dirEtags.filterKeys { it.startsWith("$p/") }.forEach { (k, v) -> newDirs[k] = v }
                    } else walk(p)
                } else out[p] = r.etag
            }
        }
        if (listDir("") == null) mkcol("")
        walk("")
        dirEtags.clear(); dirEtags.putAll(newDirs)
        return out
    }

    private val made = HashSet<String>()
    private fun mkcol(rel: String) {
        if (rel in made) return
        if (rel.isNotEmpty()) rel.substringBeforeLast('/', "").let { if (it.isNotEmpty() || rel.contains('/')) mkcol(it) }
        if (rel.isEmpty()) {
            // make the vault folder itself (and its parents) under the user's files
            val parts = cfg.folder.trim('/').split('/').filter { it.isNotEmpty() }
            var url = "${cfg.base}/remote.php/dav/files/${CloudConfig.enc(cfg.user)}/"
            for (p in parts) { url += CloudConfig.enc(p) + "/"; exec(Request.Builder().url(url).header("Authorization", auth).method("MKCOL", null).build()).close() }
        } else exec(req("$rel/").method("MKCOL", null).build()).close()
        made += rel
    }

    private fun upload(rel: String, f: File): String {
        rel.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { mkcol(it) }
        val r = req(rel).put(f.asRequestBody("application/octet-stream".toMediaType())).header("X-OC-Mtime", (f.lastModified() / 1000).toString()).build()
        exec(r).use { resp ->
            if (!resp.isSuccessful) throw IOException("Upload of $rel failed (${resp.code})")
            return clean(resp.header("OC-ETag") ?: resp.header("ETag") ?: "").ifEmpty { etagOf(rel) }
        }
    }

    private fun clean(e: String) = e.removePrefix("W/").trim('"')

    /** The server's etag for one file (when an upload answer doesn't include it). */
    private fun etagOf(rel: String): String = try {
        exec(req(rel).method("PROPFIND", PROPFIND.toRequestBody(Net.xml)).header("Depth", "0").build()).use { resp ->
            if (resp.code != 207) "" else Net.parseXml(resp.body!!.string()).getElementsByTagNameNS("DAV:", "getetag").item(0)?.textContent?.let { clean(it) } ?: ""
        }
    } catch (e: Exception) { "" }

    private fun download(rel: String, to: File): String {
        exec(req(rel).get().build()).use { resp ->
            if (!resp.isSuccessful) throw IOException("Download of $rel failed (${resp.code})")
            to.parentFile?.mkdirs()
            val tmp = File(to.parentFile, to.name + ".tmp")
            resp.body!!.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to) }
            return clean(resp.header("OC-ETag") ?: resp.header("ETag") ?: "")
        }
    }

    private fun downloadBytes(rel: String): ByteArray = exec(req(rel).get().build()).use { resp ->
        if (!resp.isSuccessful) throw IOException("Download of $rel failed (${resp.code})"); resp.body!!.bytes()
    }

    private fun deleteRemote(rel: String) { exec(req(rel).delete().build()).close() }

    /* ------------------------------------------------------------ local */

    private fun listLocal(): Map<String, File> {
        val out = HashMap<String, File>()
        fun walk(d: File, rel: String) {
            (d.listFiles() ?: emptyArray()).forEach { c ->
                val p = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                if (skip(p)) return@forEach
                if (c.isDirectory) walk(c, p) else out[p] = c
            }
        }
        walk(vault.root, "")
        return out
    }

    private fun localChanged(rel: String, f: File, s: FileState?): Boolean {
        if (s == null) return true
        if (f.lastModified() == s.mtime && f.length() == s.size) return false
        val h = Vault.sha1(f.readBytes())
        if (h == s.hash) { s.mtime = f.lastModified(); s.size = f.length(); return false }
        return true
    }

    private fun record(rel: String, f: File, etag: String) {
        files[rel] = FileState(etag, f.lastModified(), f.length(), Vault.sha1(f.readBytes()))
        if (rel.endsWith("/" + Vault.INK)) File(baseDir, rel).let { it.parentFile.mkdirs(); f.copyTo(it, true) }
    }

    private fun conflictName(rel: String): String {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date())
        val name = rel.substringAfterLast('/')
        val stem = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        val dir = rel.substringBeforeLast('/', "")
        return (if (dir.isEmpty()) "" else "$dir/") + "$stem (conflict $stamp $device)$ext"
    }

    /* ------------------------------------------------------------- run */

    @Synchronized
    fun run(): SyncResult {
        if (!cfg.ok) return SyncResult(0, 0, 0, 0, 0, emptySet(), "Nextcloud isn't set up")
        var up = 0; var down = 0; var del = 0; var merged = 0; var conflicts = 0
        val changed = HashSet<String>()
        val mdToRegen = HashSet<String>()
        loadState()
        return try {
            val remote = listRemote()
            val local = listLocal()
            val all = (remote.keys + local.keys + files.keys).toSortedSet()
            for (rel in all) {
                if (skip(rel)) continue
                val l = local[rel]; val r = remote[rel]; val s = files[rel]
                val noteDir = rel.substringBeforeLast('/', "")
                val name = rel.substringAfterLast('/')
                val isMd = name == Vault.MD
                when {
                    l != null && r == null -> {
                        if (s == null || localChanged(rel, l, s)) { record(rel, l, upload(rel, l)); up++ }
                        else { l.delete(); files.remove(rel); del++; changed += noteDir }
                    }
                    l == null && r != null -> {
                        if (s == null || s.etag != r) {
                            val f = File(vault.root, rel); val e = download(rel, f); record(rel, f, e.ifEmpty { r }); down++; changed += noteDir
                        } else { deleteRemote(rel); files.remove(rel); del++ }
                    }
                    l != null && r != null -> {
                        val lc = localChanged(rel, l, s)
                        val rc = s == null || s.etag != r
                        when {
                            !lc && !rc -> {}
                            lc && !rc -> { record(rel, l, upload(rel, l)); up++ }
                            !lc && rc -> { val e = download(rel, l); record(rel, l, e.ifEmpty { r }); down++; changed += noteDir }
                            else -> {
                                val theirs = downloadBytes(rel)
                                if (theirs.contentEquals(l.readBytes())) { record(rel, l, r) }
                                else if (name == Vault.INK) {
                                    val baseF = File(baseDir, rel)
                                    val ours = l.readText()
                                    val base = if (baseF.exists()) baseF.readText() else ours.let { o ->
                                        // no common ancestor: merge against an empty copy, so both sides' content survives
                                        JSONObject(o).put("pages", org.json.JSONArray()).put("tags", org.json.JSONArray()).put("fields", org.json.JSONArray()).toString()
                                    }
                                    val m = Core.util("merge3", JSONObject().put("base", base).put("ours", ours).put("theirs", String(theirs))) as? JSONObject
                                    if (m != null) {
                                        Vault.atomicWrite(l, m.getString("note").toByteArray())
                                        conflicts += m.optInt("conflicts"); merged++
                                        record(rel, l, upload(rel, l)); up++
                                        changed += noteDir; mdToRegen += noteDir
                                    }
                                } else if (isMd || name == Vault.NOTEBOOK || name == ".views.json") {
                                    // regenerated / tiny settings: the newer local copy wins, note.md is rebuilt from the merged note
                                    record(rel, l, upload(rel, l)); up++
                                } else {
                                    val c = conflictName(rel)
                                    File(vault.root, c).writeBytes(theirs)
                                    record(c, File(vault.root, c), upload(c, File(vault.root, c)))
                                    record(rel, l, upload(rel, l)); up++; conflicts++
                                    changed += noteDir
                                }
                            }
                        }
                    }
                    else -> files.remove(rel)
                }
            }
            // rebuild Markdown for merged notes and send it
            for (d in mdToRegen) {
                vault.writeMarkdown(d)
                val md = File(vault.dir(d), Vault.MD)
                if (md.exists()) record("$d/${Vault.MD}", md, upload("$d/${Vault.MD}", md))
            }
            // remove local note folders emptied by remote deletions (never a notebook or a folder the user made empty)
            for (d in changed) {
                var dir = vault.dir(d)
                while (dir != vault.root && dir.parentFile != vault.root && dir.isDirectory && (dir.listFiles()?.all { it.name == Vault.VERSIONS && it.listFiles().isNullOrEmpty() } == true)) {
                    dir.deleteRecursively(); dir = dir.parentFile
                }
            }
            saveState(keepDirs = up == 0 && del == 0 && merged == 0)
            SyncResult(up, down, del, merged, conflicts, changed.filter { it.isNotEmpty() }.toSet(), null)
        } catch (e: Exception) {
            saveState(keepDirs = false)
            SyncResult(up, down, del, merged, conflicts, changed, (e.message ?: e.javaClass.simpleName).let { if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) "Offline — will sync when the server is reachable" else it })
        }
    }

    /** Quick check of the account details (used by the settings screen). */
    fun test(): String = try {
        if (listDir("") == null) { mkcol(""); "Connected — made the folder ${cfg.folder}" } else "Connected"
    } catch (e: Exception) { e.message ?: "Couldn't connect" }
}
