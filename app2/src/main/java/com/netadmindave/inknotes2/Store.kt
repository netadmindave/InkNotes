package com.netadmindave.inknotes2

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where a note's files (pictures, PDFs, recordings, attachments) live: the open note's folder, with the
 *  old shared media folder (InkNotes 2.0) and the PDF cache as fallbacks. */
object MediaPath {
    @Volatile var noteDir: File? = null
    @Volatile var legacy: File? = null
    fun resolve(name: String): File {
        noteDir?.let { File(it, name) }?.takeIf { it.exists() }?.let { return it }
        legacy?.let { File(it, name) }?.takeIf { it.exists() }?.let { return it }
        return File(noteDir ?: legacy ?: File("."), name)
    }
}

/** Notes live in the vault (Markdown + ink JSON folders, synced with Nextcloud); settings in SharedPreferences. */
class Store(val ctx: Context) {
    /** InkNotes 2.0 storage, kept untouched as a backup after the move to the vault */
    val notesDir = File(ctx.filesDir, "notes")
    /** PDFs picked for "question from PDF" (a cache, not synced) */
    val mediaDir = File(ctx.filesDir, "media").apply { mkdirs() }
    val vault = Vault(File(ctx.filesDir, "vault"))
    private val prefs = ctx.getSharedPreferences("inknotes2", Context.MODE_PRIVATE)

    init { MediaPath.legacy = mediaDir }

    fun pref(k: String, d: String) = prefs.getString(k, d) ?: d
    fun pref(k: String, d: Boolean) = prefs.getBoolean(k, d)
    fun pref(k: String, d: Float) = prefs.getFloat(k, d)
    fun pref(k: String, d: Long) = prefs.getLong(k, d)
    fun set(k: String, v: Any) {
        prefs.edit().apply {
            when (v) { is String -> putString(k, v); is Boolean -> putBoolean(k, v); is Float -> putFloat(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v) }
        }.apply()
    }

    val cloud: CloudConfig get() = CloudConfig(pref("ncServer", ""), pref("ncUser", ""), pref("ncPassword", ""), pref("ncFolder", "InkNotes"), pref("ncCalendar", ""))

    /** First launch of the vault version: notebooks, then every old note moved in (old files kept as a backup). */
    fun migrateOnce(): Int {
        vault.ensureDefaults()
        if (pref("vaultMigrated", false)) return 0
        val n = if (notesDir.exists()) vault.migrateLegacy(notesDir, mediaDir) else 0
        set("vaultMigrated", true)
        return n
    }

    fun setPinned(path: String, pinned: Boolean) {
        val j = JSONObject(vault.load(path) ?: return)
        j.put("pinned", pinned)
        vault.save(path, j.toString())
    }

    var userWords: Set<String>
        get() = try { JSONArray(pref("userDict", "[]")).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } } catch (e: Exception) { emptySet() }
        set(v) = set("userDict", JSONArray(v.toList()).toString())

    /** Copy a picked file into the open note's folder (or the PDF cache); returns the file name used. */
    fun importMedia(uri: Uri, ext: String, cache: Boolean = false, name: String? = null): String? = try {
        val dir = if (cache) mediaDir else (MediaPath.noteDir ?: mediaDir)
        val input = ctx.contentResolver.openInputStream(uri)!!
        if (name != null && !cache) {
            val path = dir.relativeTo(vault.root).invariantSeparatorsPath
            vault.addFile(path, name, input)
        } else {
            val n = "m${System.currentTimeMillis()}.$ext"
            input.use { i -> File(dir, n).outputStream().use { o -> i.copyTo(o) } }
            n
        }
    } catch (e: Exception) { null }

    fun media(name: String) = MediaPath.resolve(name)

    /* ---- training log: every practice attempt, kept so it can be exported and turned into a training set ---- */
    private val trainLog = File(ctx.filesDir, "training-log.jsonl")
    fun logTraining(rec: JSONObject) { rec.put("t", System.currentTimeMillis()); trainLog.appendText(rec.toString() + "\n") }
    fun trainingCount(): Int = if (trainLog.exists()) trainLog.readLines().count { it.isNotBlank() } else 0
    fun exportTraining(): String {
        val recs = JSONArray()
        if (trainLog.exists()) trainLog.readLines().filter { it.isNotBlank() }.forEach { l -> try { recs.put(JSONObject(l)) } catch (_: Exception) {} }
        val dm = ctx.resources.displayMetrics
        return jo("app" to "InkNotes", "type" to "training-log", "version" to 1, "exported" to System.currentTimeMillis(),
            "device" to jo("model" to android.os.Build.MODEL, "density" to dm.density.toDouble(), "xdpi" to dm.xdpi.toDouble()),
            "samples" to (pref("hwSamples", "").takeIf { it.isNotEmpty() }?.let { JSONObject(it) } ?: JSONObject()),
            "corrections" to JSONObject(pref("corrections", "{}")), "passes" to JSONObject(pref("trainPasses", "{}")),
            "confusions" to JSONObject(pref("confusions", "{}")),
            "records" to recs).toString()
    }
    fun clearTraining() { trainLog.delete() }

    /** A training set (made from an exported log) → samples, word corrections and reliability counts merged in. */
    fun importTrainingSet(json: String): String {
        val o = JSONObject(json)
        var n = 0
        o.optJSONObject("samples")?.let { n = (Core.utilRaw("trainMerge", it.toString()) as? Double)?.toInt() ?: 0
            (Core.utilRaw("trainSave", "null") as? JSONObject)?.let { all -> set("hwSamples", all.toString()) } }
        o.optJSONObject("confusions")?.let { Core.utilRaw("confusionsMerge", it.toString())
            (Core.utilRaw("confusionsSave", "null") as? JSONObject)?.let { all -> set("confusions", all.toString()) } }
        var c = 0
        o.optJSONObject("corrections")?.let { add -> val cur = JSONObject(pref("corrections", "{}")); add.keys().forEach { k -> cur.put(k, add.getString(k)); c++ }; set("corrections", cur.toString()) }
        o.optJSONArray("removeCorrections")?.let { rm -> val cur = JSONObject(pref("corrections", "{}")); for (i in 0 until rm.length()) cur.remove(rm.getString(i)); set("corrections", cur.toString()) }
        o.optJSONObject("passes")?.let { add -> val cur = JSONObject(pref("trainPasses", "{}")); add.keys().forEach { k -> cur.put(k, maxOf(cur.optInt(k), add.optInt(k))) }; set("trainPasses", cur.toString()) }
        o.optJSONArray("userDict")?.let { a -> userWords = userWords + (0 until a.length()).map { a.getString(it) } }
        return "Added $n symbol samples and $c word corrections"
    }

    /** InkNotes 1.x or 2.x JSON backup → notes added to the "Notes" notebook. Returns how many. */
    fun importBackup(json: String): Int {
        val o = JSONObject(json)
        val notes = o.optJSONArray("notes") ?: return 0
        val tmp = File(ctx.cacheDir, "restore-${System.currentTimeMillis()}").apply { mkdirs() }
        val tmpMedia = File(tmp, "media").apply { mkdirs() }
        for (i in 0 until notes.length()) {
            val raw = notes.optJSONObject(i)?.toString() ?: continue
            val migrated = Core.utilRaw("migrate", raw) as? String ?: continue
            File(tmp, "$i.json").writeText(migrated)
        }
        o.optJSONObject("media")?.let { md -> md.keys().forEach { k -> File(tmpMedia, k).writeBytes(android.util.Base64.decode(md.getString(k), 0)) } }
        (mediaDir.listFiles() ?: emptyArray()).forEach { f -> val t = File(tmpMedia, f.name); if (!t.exists()) f.copyTo(t) }
        o.optJSONArray("userDict")?.let { a -> userWords = userWords + (0 until a.length()).map { a.getString(it) } }
        o.optJSONObject("hwSamples")?.let { Core.utilRaw("trainLoad", it.toString()); set("hwSamples", it.toString()) }
        val n = vault.migrateLegacy(tmp, tmpMedia)
        tmp.deleteRecursively()
        return n
    }

    /** The whole vault as a zip (every note folder with its Markdown, ink, files and history). */
    fun exportZip(out: java.io.OutputStream) {
        java.util.zip.ZipOutputStream(out.buffered()).use { z ->
            vault.root.walkTopDown().filter { it.isFile && !it.relativeTo(vault.root).invariantSeparatorsPath.startsWith(".inknotes/") }.forEach { f ->
                z.putNextEntry(java.util.zip.ZipEntry("InkNotes/" + f.relativeTo(vault.root).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** A vault zip made by exportZip → files restored (existing files with the same name are kept). */
    fun importZip(input: java.io.InputStream): Int {
        var n = 0
        java.util.zip.ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val rel = e.name.removePrefix("InkNotes/")
                if (e.isDirectory || rel.contains("..") || rel.startsWith(".inknotes/")) continue
                val f = File(vault.root, rel)
                if (!f.exists()) { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) }; if (f.name == Vault.INK) n++ }
            }
        }
        vault.scan()
        return n
    }
}
