package com.netadmindave.inknotes2

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One page (note) found in the vault. `path` is the note folder relative to the vault root, with "/". */
data class NoteEntry(
    val path: String, val id: String, val title: String, val kind: String, val updated: Long, val created: Long,
    val tags: List<String>, val fields: Map<String, String>, val preview: String, val pinned: Boolean, val pages: Int,
    val paperKey: String = "", val paperAuthors: String = "", val paperYear: String = "",
) {
    val notebook: String get() = path.substringBefore('/')
    val folder: String get() = path.substringBeforeLast('/', "")
}

/** A folder of notes. The top-level folders are notebooks; their type decides what new pages look like. */
data class Folder(val path: String, val name: String, val type: String, val depth: Int)

data class Version(val file: File, val time: Long)

/**
 * The notes on disk. Each note is a folder:
 *   note.md      readable Markdown (front matter + all text) — regenerated on every save
 *   ink.json     the full note the app opens (pages, ink, items)
 *   other files  attachments, pictures, PDFs, recordings
 *   .versions/   edit history: gzipped ink.json snapshots
 * `.inknotes/` at the root is local-only (index cache, sync state, trash) and is never synced.
 */
class Vault(val root: File, private val tzMinutes: () -> Int = { java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000 }) {
    val local = File(root, ".inknotes").apply { mkdirs() }
    private val indexFile = File(local, "index.json")
    private var index: MutableMap<String, Pair<Long, NoteEntry>> = mutableMapOf()
    private val lock = Any()

    init { root.mkdirs(); loadIndex() }

    /* ------------------------------------------------------------ layout */

    companion object {
        const val INK = "ink.json"
        const val MD = "note.md"
        const val VERSIONS = ".versions"
        const val NOTEBOOK = ".notebook.json"
        val TYPES = listOf("general", "homework", "lab", "papers", "templates")
        const val SNAPSHOT_EVERY_MS = 10 * 60_000L

        fun sha1(b: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

        fun atomicWrite(f: File, bytes: ByteArray) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { f.writeBytes(bytes); tmp.delete() } }
        }

        fun newId(prefix: String = "n") = prefix + java.lang.Long.toString(System.currentTimeMillis(), 36) +
            (Math.random() * 46656).toInt().toString(36)
    }

    fun tz() = tzMinutes()
    fun dir(path: String) = File(root, path)
    fun file(path: String, name: String) = File(dir(path), name)
    fun exists(path: String) = File(dir(path), INK).exists() || File(dir(path), MD).exists()

    private fun isNoteDir(d: File) = File(d, INK).exists() || File(d, MD).exists()

    /** First run: the four notebooks, each with its type. */
    fun ensureDefaults() {
        val defaults = listOf("Notes" to "general", "Homework" to "homework", "Lab" to "lab", "Papers" to "papers", "Templates" to "templates")
        if (folders().isEmpty()) for ((n, t) in defaults) createFolder(n, t)
        if (!dir("Lab/Days").exists()) dir("Lab/Days").mkdirs()
        if (!dir("Lab/Experiments").exists()) dir("Lab/Experiments").mkdirs()
    }

    fun createFolder(path: String, type: String = "") {
        val d = dir(path); d.mkdirs()
        if (type.isNotEmpty() && !path.contains('/')) atomicWrite(File(d, NOTEBOOK), JSONObject().put("type", type).toString().toByteArray())
    }

    fun notebookType(path: String): String {
        val top = path.substringBefore('/')
        return try { JSONObject(File(dir(top), NOTEBOOK).readText()).optString("type", "general") } catch (e: Exception) { "general" }
    }

    fun setNotebookType(top: String, type: String) = createFolder(top, type)

    /** All folders that are not note folders, depth-first. */
    fun folders(): List<Folder> {
        val out = mutableListOf<Folder>()
        fun walk(d: File, rel: String, depth: Int) {
            (d.listFiles() ?: emptyArray()).filter { it.isDirectory && !it.name.startsWith(".") && !isNoteDir(it) }
                .sortedBy { it.name.lowercase() }.forEach { c ->
                    val p = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                    out += Folder(p, c.name, notebookType(p), depth)
                    walk(c, p, depth + 1)
                }
        }
        walk(root, "", 0)
        return out
    }

    /* ------------------------------------------------------------- index */

    private fun loadIndex() {
        try {
            val o = JSONObject(indexFile.readText())
            o.keys().forEach { k -> val e = o.getJSONObject(k); entryFrom(k, e.getJSONObject("e"))?.let { index[k] = e.getLong("m") to it } }
        } catch (_: Exception) {}
    }

    private fun saveIndex() {
        val o = JSONObject()
        synchronized(lock) { index.forEach { (k, v) -> o.put(k, JSONObject().put("m", v.first).put("e", entryJson(v.second))) } }
        try { atomicWrite(indexFile, o.toString().toByteArray()) } catch (_: Exception) {}
    }

    private fun entryJson(e: NoteEntry) = JSONObject().put("id", e.id).put("title", e.title).put("kind", e.kind).put("updated", e.updated)
        .put("created", e.created).put("tags", JSONArray(e.tags)).put("fields", JSONObject(e.fields as Map<*, *>)).put("preview", e.preview)
        .put("pinned", e.pinned).put("pages", e.pages).put("pk", e.paperKey).put("pa", e.paperAuthors).put("py", e.paperYear)

    private fun entryFrom(path: String, p: JSONObject): NoteEntry? = try {
        val tags = p.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val fields = p.optJSONObject("fields")?.let { f -> f.keys().asSequence().associateWith { f.optString(it) } } ?: emptyMap()
        val paper = p.optJSONObject("paper")
        NoteEntry(path, p.optString("id"), p.optString("title"), p.optString("kind"), p.optLong("updated"), p.optLong("created"),
            tags, fields, p.optString("preview"), p.optBoolean("pinned"), p.optInt("pages", 1),
            paper?.optString("key") ?: p.optString("pk"),
            paper?.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString("; ") { a.getString(it) } } ?: p.optString("pa"),
            paper?.optString("year") ?: p.optString("py"))
    } catch (e: Exception) { null }

    /** Every note, refreshed from disk (only changed files are re-read). */
    fun scan(): List<NoteEntry> {
        val seen = HashSet<String>()
        var changed = false
        fun walk(d: File, rel: String) {
            (d.listFiles() ?: emptyArray()).filter { it.isDirectory && !it.name.startsWith(".") }.forEach { c ->
                val p = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                if (isNoteDir(c)) {
                    seen += p
                    val ink = File(c, INK)
                    if (!ink.exists()) { importMarkdown(p); changed = true }
                    val m = ink.lastModified()
                    val cur = synchronized(lock) { index[p] }
                    if (cur == null || cur.first != m) {
                        val e = Core.utilRaw("preview", ink.readText()) as? JSONObject
                        e?.let { entryFrom(p, it) }?.let { synchronized(lock) { index[p] = m to it }; changed = true }
                    }
                } else walk(c, p)
            }
        }
        walk(root, "")
        synchronized(lock) { val gone = index.keys - seen; if (gone.isNotEmpty()) { gone.forEach { index.remove(it) }; changed = true } }
        if (changed) saveIndex()
        return synchronized(lock) { index.values.map { it.second } }.sortedWith(compareByDescending<NoteEntry> { it.pinned }.thenByDescending { it.updated })
    }

    fun entries(): List<NoteEntry> = synchronized(lock) { index.values.map { it.second } }.sortedByDescending { it.updated }
    fun entry(path: String): NoteEntry? = synchronized(lock) { index[path]?.second }
    fun pathOfId(id: String): String? = synchronized(lock) { index.entries.firstOrNull { it.value.second.id == id }?.key }

    private fun reindex(path: String) {
        val ink = File(dir(path), INK)
        val e = (Core.utilRaw("preview", ink.readText()) as? JSONObject)?.let { entryFrom(path, it) } ?: return
        synchronized(lock) { index[path] = ink.lastModified() to e }
        saveIndex()
    }

    /** A note folder that only has note.md (e.g. written by an AI assistant) gets an ink.json made from it. */
    private fun importMarkdown(path: String) {
        val md = File(dir(path), MD).takeIf { it.exists() }?.readText() ?: return
        val json = Core.util("fromMarkdown", JSONObject().put("md", md).put("now", System.currentTimeMillis()).put("stem", path.substringAfterLast('/'))) as? String ?: return
        atomicWrite(File(dir(path), INK), json.toByteArray())
    }

    /* ------------------------------------------------------- read / write */

    fun load(path: String): String? {
        val d = dir(path)
        if (!File(d, INK).exists()) importMarkdown(path)
        return File(d, INK).takeIf { it.exists() }?.readText()
    }

    /** Save the note: ink.json, the Markdown view, and a history snapshot when one is due. */
    fun save(path: String, json: String, forceSnapshot: Boolean = false, history: Boolean = true) {
        val d = dir(path); d.mkdirs()
        val bytes = json.toByteArray()
        val ink = File(d, INK)
        if (!(ink.exists() && ink.length() == bytes.size.toLong() && ink.readBytes().contentEquals(bytes))) atomicWrite(ink, bytes)
        writeMarkdown(path, json)
        if (history) snapshot(path, json, forceSnapshot)
        reindex(path)
    }

    fun writeMarkdown(path: String, given: String? = null) {
        val json = given ?: load(path) ?: return
        val md = Core.util("toMarkdown", JSONObject().put("note", json).put("tz", tz())) as? String ?: return
        val f = File(dir(path), MD)
        val b = md.toByteArray()
        if (!(f.exists() && f.readBytes().contentEquals(b))) atomicWrite(f, b)
    }

    fun newNoteJson(title: String, kind: String, paper: String = "lined", size: String = "letter"): String {
        val now = System.currentTimeMillis()
        val j = JSONObject(Core.util("newNote", JSONObject().put("now", now).put("paper", paper).put("size", size).put("title", title)) as String)
        j.put("id", newId())
        if (kind.isNotEmpty()) {
            j.put("kind", kind)
            (Core.util("defaultFields", kind) as? JSONArray)?.takeIf { it.length() > 0 }?.let { j.put("fields", it) }
        }
        return j.toString()
    }

    fun uniquePath(folder: String, name: String): String {
        val base = Core.util("safeName", name) as? String ?: "Untitled"
        var p = if (folder.isEmpty()) base else "$folder/$base"
        var i = 2
        while (dir(p).exists()) { p = (if (folder.isEmpty()) "" else "$folder/") + "$base $i"; i++ }
        return p
    }

    /** New page in a folder. Kind follows the notebook type unless given. */
    fun create(folder: String, title: String, kind: String? = null, paper: String = "lined", size: String = "letter"): String {
        val k = kind ?: when (notebookType(folder)) { "homework" -> "homework"; "papers" -> "paper"; "lab" -> "experiment"; else -> "" }
        val name = title.ifBlank { "Note " + (Core.util("fmtLocal", JSONObject().put("ms", System.currentTimeMillis()).put("tz", tz())) as? String ?: "") }
        val path = uniquePath(folder, name)
        save(path, newNoteJson(title, k, paper, size), forceSnapshot = false)
        return path
    }

    /** New page that starts as a copy of a template page (fields, text, ink, layout). */
    fun createFromTemplate(templatePath: String, folder: String, title: String): String? {
        val src = load(templatePath) ?: return null
        val j = JSONObject(src)
        val now = System.currentTimeMillis()
        j.put("id", newId()).put("title", title).put("created", now).put("updated", now).remove("pinned")
        j.remove("ink_text"); j.remove("ink_seen")
        val path = uniquePath(folder, title.ifBlank { j.optString("title", "Note") })
        // attachments in the template folder come along
        (dir(templatePath).listFiles() ?: emptyArray()).filter { it.isFile && it.name != INK && it.name != MD }.forEach { it.copyTo(File(dir(path), it.name), true) }
        save(path, j.toString())
        return path
    }

    /** Today's lab-day page (made if missing). */
    fun dayPage(dayMs: Long = System.currentTimeMillis()): String {
        val day = Core.util("fmtDay", JSONObject().put("ms", dayMs).put("tz", tz())) as? String ?: "today"
        val path = "Lab/Days/$day"
        if (!exists(path)) {
            val tpl = entries().firstOrNull { it.notebook == "Templates" && it.kind == "day" }
            if (tpl == null || createFromTemplate(tpl.path, "Lab/Days", day) != path) {
                if (!exists(path)) save(path, newNoteJson(day, "day"))
            }
        }
        return path
    }

    /** Move/rename a note folder (history and attachments go with it). Returns the new path. */
    fun move(path: String, toFolder: String, newName: String? = null): String {
        val name = newName?.let { Core.util("safeName", it) as? String } ?: path.substringAfterLast('/')
        val target = if ("$toFolder/$name".trimStart('/') == path) path else uniquePath(toFolder, name)
        if (target == path) return path
        dir(target).parentFile?.mkdirs()
        if (!dir(path).renameTo(dir(target))) { dir(path).copyRecursively(dir(target), true); dir(path).deleteRecursively() }
        synchronized(lock) { index.remove(path) }
        reindex(target)
        return target
    }

    /** Folder name follows the title (called when a note is closed). */
    fun renameToTitle(path: String, title: String): String {
        if (title.isBlank() || path.startsWith("Lab/Days/")) return path
        val want = Core.util("safeName", title) as? String ?: return path
        val cur = path.substringAfterLast('/')
        if (cur == want || cur.matches(Regex("${Regex.escape(want)} \\d+"))) return path
        return move(path, path.substringBeforeLast('/', ""), title)
    }

    /** Deleted notes go to a local trash folder for 30 days. */
    fun delete(path: String) {
        val t = File(local, "trash/${System.currentTimeMillis()}-${path.replace('/', '_')}")
        t.parentFile.mkdirs()
        if (!dir(path).renameTo(t)) { dir(path).copyRecursively(t, true); dir(path).deleteRecursively() }
        synchronized(lock) { index.remove(path) }
        saveIndex()
        (File(local, "trash").listFiles() ?: emptyArray()).filter { System.currentTimeMillis() - it.lastModified() > 30L * 86400_000 }.forEach { it.deleteRecursively() }
    }

    /* ---------------------------------------------------------- history */

    fun versions(path: String): List<Version> =
        (File(dir(path), VERSIONS).listFiles() ?: emptyArray()).filter { it.name.endsWith(".json.gz") }
            .mapNotNull { f -> f.name.substringBefore('-').substringBefore('.').toLongOrNull()?.let { Version(f, it) } }
            .sortedByDescending { it.time }

    fun readVersion(v: Version): String = GZIPInputStream(v.file.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }

    /** Keep a snapshot of the note: forced (on close / before restore) or every 10 minutes while editing. */
    fun snapshot(path: String, given: String? = null, force: Boolean = true) {
        val json = given ?: load(path) ?: return
        val vd = File(dir(path), VERSIONS)
        val list = versions(path)
        val hash = sha1(json.toByteArray()).take(10)
        val last = list.firstOrNull()
        if (last != null && last.file.name.contains(hash)) return
        if (!force && last != null && System.currentTimeMillis() - last.time < SNAPSHOT_EVERY_MS) return
        vd.mkdirs()
        val f = File(vd, "${System.currentTimeMillis()}-$hash.json.gz")
        GZIPOutputStream(f.outputStream()).use { it.write(json.toByteArray()) }
        prune(list + Version(f, System.currentTimeMillis()))
    }

    /** All versions from the last 2 weeks; before that one per day; before 6 months one per week. */
    private fun prune(list: List<Version>) {
        val now = System.currentTimeMillis()
        val keep = HashSet<String>()
        val buckets = HashSet<Long>()
        for (v in list.sortedByDescending { it.time }) {
            val age = now - v.time
            val b = when {
                age < 14L * 86400_000 -> { keep += v.file.name; continue }
                age < 180L * 86400_000 -> v.time / 86400_000
                else -> -(v.time / (7 * 86400_000L))
            }
            if (buckets.add(b)) keep += v.file.name
        }
        list.filter { it.file.name !in keep }.forEach { it.file.delete() }
    }

    fun restore(path: String, v: Version) {
        snapshot(path, force = true)
        val j = JSONObject(readVersion(v)).put("updated", System.currentTimeMillis())
        save(path, j.toString(), forceSnapshot = true)
    }

    /* ------------------------------------------------------ attachments */

    /** Copy a file into the note folder; returns the (unique) file name used. */
    fun addFile(path: String, name: String, input: InputStream): String {
        val safe = (Core.util("safeName", name) as? String ?: "file").ifBlank { "file" }
        val stem = safe.substringBeforeLast('.', safe)
        val ext = safe.substringAfterLast('.', "").let { if (it.isEmpty() || it == safe) "" else ".$it" }
        var f = File(dir(path), safe)
        var i = 2
        while (f.exists() || f.name == INK || f.name == MD) { f = File(dir(path), "$stem ($i)$ext"); i++ }
        dir(path).mkdirs()
        input.use { inp -> f.outputStream().use { inp.copyTo(it) } }
        return f.name
    }

    fun attachments(path: String): List<File> =
        (dir(path).listFiles() ?: emptyArray()).filter { it.isFile && it.name != INK && it.name != MD && !it.name.endsWith(".tmp") }.sortedBy { it.name.lowercase() }

    /* ------------------------------------------------------------ search */

    data class Hit(val entry: NoteEntry, val snippet: String)

    /** Search titles, fields, tags, typed and converted text, handwriting read while charging, and paper details. */
    fun search(query: String, limit: Int = 200): List<Hit> {
        if (query.isBlank()) return emptyList()
        val out = mutableListOf<Hit>()
        for (e in scan()) {
            val txt = File(dir(e.path), INK).takeIf { it.exists() }?.readText()?.let { Core.utilRaw("searchText", it) as? String } ?: continue
            val names = attachments(e.path).joinToString(" ") { it.name }
            val snip = Core.util("searchMatch", JSONObject().put("text", "${e.path}\n$txt\n$names").put("q", query)) as? String ?: continue
            out += Hit(e, snip)
            if (out.size >= limit) break
        }
        return out
    }

    /** BibTeX for every paper in the vault (or the given ones). */
    fun bibtexAll(paths: List<String>? = null): String {
        val sb = StringBuilder()
        for (e in scan().filter { it.kind == "paper" && (paths == null || it.path in paths) }.sortedBy { it.paperKey }) {
            val meta = load(e.path)?.let { JSONObject(it).optJSONObject("paper_meta") } ?: continue
            (Core.util("bibtex", meta) as? String)?.let { sb.append(it).append('\n') }
        }
        return sb.toString()
    }

    /* --------------------------------------------------------- migration */

    /** InkNotes 2.0 notes (one JSON per note + a shared media folder) → note folders in "Notes". */
    fun migrateLegacy(notesDir: File, mediaDir: File): Int {
        var n = 0
        (notesDir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.forEach { f ->
            try {
                val json = Core.utilRaw("migrate", f.readText()) as? String ?: return@forEach
                val j = JSONObject(json)
                if (pathOfId(j.optString("id")) != null) return@forEach
                val title = j.optString("title").ifBlank { "Note " + (Core.util("fmtLocal", JSONObject().put("ms", j.optLong("updated")).put("tz", tz())) as? String ?: "") }
                val path = uniquePath("Notes", title)
                dir(path).mkdirs()
                val p = Core.utilRaw("preview", json) as? JSONObject
                val files = p?.optJSONArray("files")
                if (files != null) for (i in 0 until files.length()) {
                    val name = files.getString(i)
                    val src = File(mediaDir, name)
                    if (src.exists()) src.copyTo(File(dir(path), name), true)
                }
                save(path, json, forceSnapshot = true)
                File(dir(path), INK).setLastModified(j.optLong("updated", System.currentTimeMillis()))
                n++
            } catch (_: Exception) {}
        }
        scan()
        return n
    }
}
