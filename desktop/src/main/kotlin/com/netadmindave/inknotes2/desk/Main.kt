@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.netadmindave.inknotes2.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.netadmindave.inknotes2.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Properties

val Hand = FontFamily(Font("fonts/caveat.ttf"))
val PaperC = Color(0xFFFBF8F1)
val DeskC = Color(0xFFECE7DC)
val Accent = Color(0xFF5B2A6E)
val InkC = Color(0xFF1D3557)
val Muted = Color(0xFF7A7263)
val COLORS = listOf("#1d3557", "#111111", "#c2410c", "#2f7d32", "#7b2cbf", "#2563eb", "#db2777", "#f5c518")
const val LINE = 32f
const val MARGIN_L = 96f

/** Settings on this computer (Nextcloud account, last page, tool). */
object Prefs {
    private val f = File(System.getProperty("user.home"), ".inknotes-desktop.properties")
    private val p = Properties().apply { try { f.inputStream().use { load(it) } } catch (_: Exception) {} }
    operator fun get(k: String, d: String = ""): String = p.getProperty(k, d)
    operator fun set(k: String, v: String) { p.setProperty(k, v); try { f.outputStream().use { p.store(it, "InkNotes") } } catch (_: Exception) {} }
    val cloud get() = CloudConfig(this["ncServer"], this["ncUser"], this["ncPassword"], this["ncFolder", "InkNotes"], this["ncCalendar"])
}

fun main() {
    // the engine DLL ships in the app's resources folder
    System.getProperty("compose.application.resources.dir")?.let { dir ->
        val dll = File(dir, "inkcore.dll").takeIf { it.exists() } ?: File(dir, "libinkcore.so").takeIf { it.exists() }
        if (dll != null) System.setProperty("inkcore.path", dll.absolutePath)
    }
    val root = File(Prefs["vault", File(System.getProperty("user.home"), "Documents/InkNotes").path])
    val app = DeskApp(Vault(root))
    application {
        val state = rememberWindowState(width = 1400.dp, height = 900.dp)
        Window(onCloseRequest = { app.close(); exitApplication() }, state = state, title = "InkNotes") {
            MaterialTheme(colorScheme = lightColorScheme(primary = Accent, secondary = InkC, surface = PaperC, background = DeskC)) { app.Root() }
        }
    }
}

class Page(val w: Float, val h: Float, val items: JSONArray, val bg: JSONObject?, val paper: String)

class DeskApp(val vault: Vault) {
    var h = 0L
    var path by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var notes by mutableStateOf(listOf<NoteEntry>())
    var folders by mutableStateOf(listOf<Folder>())
    var folder by mutableStateOf(".recent")
    var pages by mutableStateOf(listOf<Page>())
    var geom by mutableStateOf(mapOf<Int, FloatArray>())
    var live by mutableStateOf<Pair<Int, FloatArray>?>(null)
    var rev by mutableStateOf(0)
    var tool by mutableStateOf(Prefs["tool", "pen"])
    var color by mutableStateOf(Prefs["color", "#1d3557"])
    var size by mutableStateOf(Prefs["size", "2.5"].toFloatOrNull() ?: 2.5f)
    var kind by mutableStateOf("")
    var fields by mutableStateOf(listOf<Triple<String, String, String>>())
    var tags by mutableStateOf(listOf<String>())
    var paperMeta by mutableStateOf<JSONObject?>(null)
    var search by mutableStateOf("")
    var hits by mutableStateOf<List<Vault.Hit>?>(null)
    var syncMsg by mutableStateOf("")
    var syncing by mutableStateOf(false)
    var editing by mutableStateOf<Pair<Int, JSONObject>?>(null)
    var settings by mutableStateOf(false)
    var history by mutableStateOf(false)
    var views by mutableStateOf<String?>(null)
    var plot by mutableStateOf<File?>(null)
    var message by mutableStateOf<String?>(null)
    var manual by mutableStateOf(false)
    var update by mutableStateOf<Updates.Release?>(null)
    var updateProgress by mutableStateOf<Float?>(null)
    val version: String = System.getProperty("jpackage.app-version") ?: "dev"
    val buildNo: Int = version.substringAfterLast('.').toIntOrNull() ?: 0
    var edited = false
    var lastSaved: String? = null
    var lastMtime = 0L
    val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var saveJob: Job? = null

    init {
        vault.ensureDefaults()
        refresh()
        val last = Prefs["lastPath"]
        open(if (last.isNotEmpty() && vault.exists(last)) last else notes.firstOrNull()?.path ?: vault.create("Notes", ""))
        refresh()
        scope.launch { while (true) { delay(5 * 60_000L); sync(quiet = true) } }
        scope.launch { while (true) { delay(4000); checkChanged() } }
        scope.launch { delay(1500); sync(quiet = true) }
        scope.launch { delay(5000); checkUpdates(manual = false) }
    }

    fun toast(s: String) { message = s; scope.launch { delay(3500); if (message == s) message = null } }

    fun refresh() { notes = vault.scan(); folders = vault.folders() }

    fun open(p: String) {
        closeNote()
        val json = vault.load(p) ?: return toast("Couldn't open that page")
        h = Core.open(json)
        if (h == 0L) return toast("Couldn't open that page")
        path = p; Prefs["lastPath"] = p
        lastSaved = json; lastMtime = vault.file(p, Vault.INK).lastModified(); edited = false
        pushTool(); reload()
    }

    fun closeNote() {
        val p = path ?: return
        if (h == 0L) return
        if (edited) {
            stamp(closing = true)
            if (p.startsWith("Lab/")) LabSessions(vault).touch(p, title)
        }
        save()
        vault.snapshot(p, force = true)
        vault.renameToTitle(p, title)
        Core.free(h); h = 0L; path = null
        if (edited) scope.launch { sync(quiet = true) }
        edited = false
    }

    fun close() { closeNote() }

    fun reload() {
        val m = Core.call(h, "meta") as? JSONObject ?: return
        title = m.optString("title")
        val n = m.optInt("pages")
        pages = (0 until n).map { i ->
            val pg = Core.call(h, "page", jo("page" to i)) as JSONObject
            Page(pg.optDouble("w", 816.0).toFloat(), pg.optDouble("h", 1056.0).toFloat(), pg.optJSONArray("items") ?: JSONArray(), pg.optJSONObject("bg"), pg.optString("paper"))
        }
        geom = (0 until n).associateWith { Core.pageGeom(h, it) }
        val nm = Core.call(h, "noteMeta") as? JSONObject
        kind = nm?.optString("kind") ?: ""
        val fa = nm?.optJSONArray("fields") ?: JSONArray()
        fields = (0 until fa.length()).map { fa.getJSONObject(it).let { o -> Triple(o.optString("k"), o.optString("v"), o.optString("t")) } }
        val ta = nm?.optJSONArray("tags") ?: JSONArray()
        tags = (0 until ta.length()).map { ta.getString(it) }
        paperMeta = nm?.optJSONObject("paperMeta")
        rev++
    }

    fun pushTool() {
        if (h == 0L) return
        Core.call(h, "tool", jo("kind" to (if (tool == "text") "pen" else tool), "color" to color, "size" to size.toDouble(), "dash" to "", "shapes" to false,
            "eraserSize" to 12.0, "eraserWhole" to false, "lassoRect" to true))
        Prefs["tool"] = tool; Prefs["color"] = color; Prefs["size"] = size.toString()
    }

    fun changed() {
        edited = true
        reload()
        saveJob?.cancel()
        saveJob = scope.launch { delay(800); save() }
    }

    fun save() {
        if (h == 0L || !Core.takeDirty(h)) return
        val p = path ?: return
        val o = JSONObject(Core.call(h, "json") as String).put("updated", System.currentTimeMillis()).toString()
        vault.save(p, o)
        lastSaved = o; lastMtime = vault.file(p, Vault.INK).lastModified()
        refresh()
    }

    fun op(name: String, arg: JSONObject = JSONObject()) { Core.call(h, name, arg); changed() }

    fun checkChanged() {
        val p = path ?: return
        if (syncing || h == 0L) return
        val f = vault.file(p, Vault.INK)
        if (!f.exists() || f.lastModified() == lastMtime) return
        val theirs = f.readText()
        if (theirs == lastSaved) { lastMtime = f.lastModified(); return }
        val ours = Core.call(h, "json") as String
        val merged = if (ours == lastSaved) theirs else (Core.util("merge3", jo("base" to (lastSaved ?: ours), "ours" to ours, "theirs" to theirs)) as? JSONObject)?.optString("note") ?: theirs
        Core.free(h); h = Core.open(merged); pushTool()
        if (merged != theirs) vault.save(p, merged)
        lastSaved = merged; lastMtime = f.lastModified()
        reload()
    }

    suspend fun sync(quiet: Boolean = false) {
        val cfg = Prefs.cloud
        if (!cfg.ok) { if (!quiet) { settings = true; toast("Add your Nextcloud server in Settings first") }; return }
        if (syncing) return
        save()
        syncing = true
        val r = withContext(Dispatchers.IO) { Sync(vault, cfg, "Windows " + (System.getenv("COMPUTERNAME") ?: "PC")).run() }
        withContext(Dispatchers.IO) { try { LabSessions(vault).push(cfg) } catch (_: Exception) {} }
        syncing = false
        syncMsg = r.toString()
        refresh(); checkChanged()
        if (!quiet || r.error != null && !r.error!!.startsWith("Offline")) toast(syncMsg)
    }

    fun nowLabel() = Core.util("fmtLocal", jo("ms" to System.currentTimeMillis(), "tz" to vault.tz())) as? String ?: ""

    fun stamp(closing: Boolean = false, page: Int = pages.size - 1) {
        if (h == 0L || pages.isEmpty()) return
        val pg = page.coerceIn(0, pages.size - 1)
        val bottom = (Core.call(h, "contentBottom", jo("page" to pg)) as? Double)?.toFloat() ?: 0f
        val y = Math.ceil((bottom + LINE * 0.5) / LINE) * LINE
        if (y + LINE > pages[pg].h - 40f && closing) return
        Core.call(h, "upsertItem", jo("page" to pg, "item" to jo("id" to Vault.newId("i"), "type" to "stamp", "x" to MARGIN_L.toDouble(), "y" to y, "w" to 0,
            "src" to (if (closing) "Closed " else "⏱ ") + nowLabel())))
        if (!closing) changed()
    }

    fun newPage(folderPath: String, kind: String? = null) { save(); val p = vault.create(folderPath, "", kind); refresh(); open(p) }
    fun today() { save(); val p = vault.dayPage(); refresh(); open(p) }
    fun defaultFolder() = folder.takeIf { !it.startsWith(".") } ?: path?.substringBeforeLast('/', "Notes") ?: "Notes"

    fun updateFields(l: List<Triple<String, String, String>>) { fields = l; Core.call(h, "setFields", jo("fields" to JSONArray(l.map { jo("k" to it.first, "v" to it.second, "t" to it.third) }))); changed() }
    fun updateTags(l: List<String>) { Core.call(h, "setTags", jo("tags" to JSONArray(l))); changed() }

    fun attach() {
        val fd = java.awt.FileDialog(null as java.awt.Frame?, "Attach a file", java.awt.FileDialog.LOAD)
        fd.isVisible = true
        val name = fd.file ?: return
        val src = File(fd.directory, name)
        val p = path ?: return
        val saved = vault.addFile(p, name, src.inputStream())
        val pg = (pages.size - 1).coerceAtLeast(0)
        val bottom = (Core.call(h, "contentBottom", jo("page" to pg)) as? Double) ?: 0.0
        Core.call(h, "upsertItem", jo("page" to pg, "item" to jo("id" to Vault.newId("i"), "type" to "file", "x" to MARGIN_L.toDouble(), "y" to (Math.ceil((bottom + 16) / LINE) * LINE), "w" to 0, "file" to saved, "src" to saved)))
        changed()
        if (saved.lowercase().endsWith(".csv")) plot = vault.file(p, saved)
    }

    fun openFile(name: String) {
        val f = vault.file(path ?: return, name)
        if (!f.exists()) return toast("That file hasn't synced to this computer yet")
        if (f.extension.lowercase() in listOf("csv", "tsv", "dat", "txt")) plot = f else try { java.awt.Desktop.getDesktop().open(f) } catch (e: Exception) { toast("No program opens ${f.name}") }
    }

    fun exportBib(paths: List<String>? = null) {
        val bib = vault.bibtexAll(paths)
        if (bib.isBlank()) return toast("No paper details yet")
        val fd = java.awt.FileDialog(null as java.awt.Frame?, "Save BibTeX", java.awt.FileDialog.SAVE).apply { file = "references.bib" }
        fd.isVisible = true
        val n = fd.file ?: return
        File(fd.directory, n).writeText(bib); toast("Saved ${File(fd.directory, n).name}")
    }

    fun lookupDoi(doi: String) {
        scope.launch {
            val m = withContext(Dispatchers.IO) { try { Papers.lookup(doi) } catch (e: Exception) { null } } ?: return@launch toast("Couldn't find that DOI")
            Core.call(h, "setPaperMeta", jo("meta" to m))
            if (title.isBlank() || title.startsWith("Note ")) Core.call(h, "title", jo("title" to m.optString("title")))
            changed(); toast("Found: " + m.optString("title").take(60))
        }
    }

    /* ======================================================== UI */

    @Composable
    fun Root() {
        Box(Modifier.fillMaxSize().background(DeskC)) {
            Row(Modifier.fillMaxSize()) {
                Sidebar()
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    TopBar()
                    Fields()
                    Canvas()
                }
            }
            message?.let { Surface(Modifier.align(Alignment.BottomCenter).padding(20.dp), shape = RoundedCornerShape(10.dp), color = Color(0xFF2D2A26)) { Text(it, Modifier.padding(12.dp), color = Color.White) } }
            editing?.let { ItemDialog(it.first, it.second) }
            if (settings) SettingsDialog()
            if (history) HistoryDialog()
            views?.let { ViewsDialog(it) }
            plot?.let { PlotDialog(it) }
            if (manual) ManualDialog()
            update?.let { UpdateDialog(it) }
        }
    }

    @Composable
    fun Sidebar() {
        LaunchedEffect(search) {
            if (search.isBlank()) { hits = null; return@LaunchedEffect }
            delay(250); hits = withContext(Dispatchers.IO) { vault.search(search.trim()) }
        }
        Column(Modifier.width(300.dp).fillMaxHeight().background(Color(0xFFF3EEE2)).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("InkNotes", fontFamily = Hand, fontSize = 32.sp, color = Accent)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { scope.launch { sync() } }) { if (syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.CloudSync, "Sync") }
                IconButton(onClick = { newPage(defaultFolder()) }) { Icon(Icons.Filled.Add, "New page") }
            }
            if (syncMsg.isNotBlank()) Text(syncMsg, fontSize = 11.sp, color = Muted, maxLines = 1)
            FilledTonalButton(onClick = { today() }, Modifier.fillMaxWidth()) { Text("🧪 Today's lab page") }
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search everything") }, leadingIcon = { Icon(Icons.Filled.Search, null) })
            val hs = hits
            if (hs != null) LazyColumn(Modifier.weight(1f)) {
                items(hs, key = { it.entry.path }) { hit ->
                    Column(Modifier.fillMaxWidth().clickable { open(hit.entry.path) }.padding(8.dp)) {
                        Text(hit.entry.title.ifBlank { hit.entry.path.substringAfterLast('/') }, fontFamily = Hand, fontSize = 20.sp, color = InkC)
                        Text(hit.snippet, fontSize = 12.sp, color = Muted, maxLines = 2)
                    }
                }
            } else {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().clickable { folder = ".recent" }.background(if (folder == ".recent") Color(0xFFE6DCC6) else Color.Transparent).padding(6.dp)) { Text("🕘 Recent") }
                    for (f in folders) Row(Modifier.fillMaxWidth().clickable { folder = f.path }.background(if (folder == f.path) Color(0xFFE6DCC6) else Color.Transparent)
                        .padding(start = (6 + f.depth * 16).dp, top = 5.dp, bottom = 5.dp)) { Text((if (f.depth == 0) when (f.type) { "lab" -> "🧪"; "homework" -> "📐"; "papers" -> "📄"; "templates" -> "📋"; else -> "📓" } else "📁") + " " + f.name) }
                }
                HorizontalDivider()
                val list = if (folder == ".recent") notes.sortedByDescending { it.updated }.take(60) else notes.filter { it.folder == folder }
                LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.path }) { n ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (n.path == path) Color(0xFFE6DCC6) else Color.Transparent).clickable { open(n.path) }.padding(8.dp)) {
                            Text(n.title.ifBlank { n.path.substringAfterLast('/') }, fontFamily = Hand, fontSize = 21.sp, color = InkC, maxLines = 1)
                            Text(listOf(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(n.updated)), n.fields["Status"] ?: "", n.preview).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Muted, maxLines = 1)
                        }
                    }
                }
            }
            HorizontalDivider()
            Row {
                TextButton(onClick = { views = "experiment" }) { Text("Experiments", fontSize = 13.sp) }
                TextButton(onClick = { views = "paper" }) { Text("Papers", fontSize = 13.sp) }
                TextButton(onClick = { settings = true }) { Text("Settings", fontSize = 13.sp) }
                TextButton(onClick = { manual = true }) { Text("Manual", fontSize = 13.sp) }
            }
        }
    }

    @Composable
    fun TopBar() {
        var more by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            var t by remember(path) { mutableStateOf(title) }
            BasicTextField(t, { t = it; Core.call(h, "title", jo("title" to it)); changed() }, Modifier.weight(1f), singleLine = true,
                textStyle = TextStyle(fontFamily = Hand, fontSize = 28.sp, color = InkC),
                decorationBox = { inner -> Box { if (t.isEmpty()) Text("Title", fontFamily = Hand, fontSize = 28.sp, color = Color(0xFFB8B1A0)); inner() } })
            for ((k, g) in listOf("pen" to "✒️", "pencil" to "✏️", "hl" to "🖍️", "eraser" to "🧽", "text" to "T"))
                Box(Modifier.padding(2.dp).clip(RoundedCornerShape(8.dp)).background(if (tool == k) Color(0xFFDCCFEA) else Color.Transparent).clickable { tool = k; pushTool() }.padding(8.dp)) { Text(g, fontSize = 16.sp) }
            for (c in COLORS) Box(Modifier.padding(3.dp).size(if (color == c) 26.dp else 20.dp).clip(CircleShape).background(Color(java.lang.Long.parseLong(c.drop(1), 16) or 0xFF000000)).clickable { color = c; if (tool !in listOf("pen", "pencil", "hl")) tool = "pen"; pushTool() })
            TextButton(onClick = { stamp() }) { Text("⏱ Stamp") }
            TextButton(onClick = { attach() }) { Text("📎 Attach") }
            IconButton(onClick = { op("undo") }) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
            IconButton(onClick = { op("redo") }) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("📖 Manual") }, onClick = { more = false; manual = true })
                    DropdownMenuItem(text = { Text("Check for updates") }, onClick = { more = false; scope.launch { checkUpdates(manual = true) } })
                    DropdownMenuItem(text = { Text("Edit history…") }, onClick = { more = false; save(); history = true })
                    DropdownMenuItem(text = { Text("New page at the end") }, onClick = { more = false; op("addPage", jo("at" to 9999, "now" to System.currentTimeMillis())) })
                    DropdownMenuItem(text = { Text("Copy as Markdown (for AI)") }, onClick = {
                        more = false; save()
                        val md = path?.let { vault.file(it, Vault.MD).takeIf { f -> f.exists() }?.readText() } ?: ""
                        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(md), null); toast("Markdown copied")
                    })
                    DropdownMenuItem(text = { Text("Show note folder") }, onClick = { more = false; path?.let { try { java.awt.Desktop.getDesktop().open(vault.dir(it)) } catch (_: Exception) {} } })
                    DropdownMenuItem(text = { Text("Delete page", color = Color(0xFFB91C1C)) }, onClick = { more = false; val p = path ?: return@DropdownMenuItem; Core.free(h); h = 0L; path = null; vault.delete(p); refresh(); notes.firstOrNull()?.let { open(it.path) } })
                }
            }
        }
    }

    @Composable
    fun Fields() {
        if (path == null) return
        var open by remember { mutableStateOf(true) }
        if (fields.isEmpty() && kind != "paper" && tags.isEmpty()) return
        Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), shape = RoundedCornerShape(10.dp), color = Color(0xFFF7F2E7)) {
            Column(Modifier.padding(8.dp)) {
                Text((if (open) "▾ " else "▸ ") + listOf(kind, tags.joinToString(" ") { "#$it" }).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Details" },
                    Modifier.clickable { open = !open }, fontSize = 13.sp, color = Muted)
                if (!open) return@Column
                if (kind == "paper") {
                    var doi by remember(path) { mutableStateOf(paperMeta?.optString("doi") ?: "") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("DOI", Modifier.width(110.dp), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        OutlinedTextField(doi, { doi = it }, Modifier.weight(1f), singleLine = true)
                        TextButton(onClick = { lookupDoi(doi) }) { Text("Look up") }
                        TextButton(onClick = { exportBib(listOfNotNull(path)) }) { Text("Save .bib") }
                    }
                    paperMeta?.optString("title")?.takeIf { it.isNotBlank() }?.let { Text(it, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                }
                fields.forEachIndexed { i, f ->
                    var v by remember(path, f.first) { mutableStateOf(f.second) }
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.first, Modifier.width(110.dp), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        if (f.third.startsWith("choice:")) Row { for (o in f.third.removePrefix("choice:").split('|')) FilterChip(v == o, { v = if (v == o) "" else o; updateFields(fields.mapIndexed { j, x -> if (j == i) x.copy(second = v) else x }) }, { Text(o, fontSize = 12.sp) }, Modifier.padding(end = 4.dp)) }
                        else OutlinedTextField(v, { v = it; updateFields(fields.mapIndexed { j, x -> if (j == i) x.copy(second = it) else x }) }, Modifier.weight(1f), singleLine = f.third != "multiline", textStyle = TextStyle(fontSize = 14.sp))
                    }
                }
                var nt by remember(path) { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    for (t in tags) InputChip(true, { updateTags(tags - t) }, { Text("#$t ✕") }, Modifier.padding(2.dp))
                    OutlinedTextField(nt, { if (it.endsWith(" ")) { val x = it.trim().trim('#'); if (x.isNotEmpty()) updateTags(tags + x); nt = "" } else nt = it }, Modifier.width(160.dp), singleLine = true, placeholder = { Text("+ tag") })
                }
            }
        }
    }

    /* ----------------------------------------------------- page canvas */

    private val texCache = HashMap<String, ImageBitmap?>()
    private val imgCache = HashMap<String, ImageBitmap?>()
    private val pdfCache = HashMap<String, ImageBitmap?>()

    fun tex(src: String): ImageBitmap? = texCache.getOrPut(src) {
        try {
            val f = org.scilab.forge.jlatexmath.TeXFormula(Core.tex(src))
            val icon = f.createTeXIcon(org.scilab.forge.jlatexmath.TeXConstants.STYLE_DISPLAY, 26f)
            val img = java.awt.image.BufferedImage(maxOf(1, icon.iconWidth), maxOf(1, icon.iconHeight), java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics(); icon.setForeground(java.awt.Color(0x1d, 0x35, 0x57)); icon.paintIcon(null, g, 0, 0); g.dispose()
            img.toComposeImageBitmap()
        } catch (e: Exception) { null }
    }

    fun image(name: String): ImageBitmap? = imgCache.getOrPut((path ?: "") + "/" + name) {
        try { org.jetbrains.skia.Image.makeFromEncoded(vault.file(path!!, name).readBytes()).toComposeImageBitmap() } catch (e: Exception) { null }
    }

    fun pdf(name: String, page: Int): ImageBitmap? = pdfCache.getOrPut("${path}/$name#$page") {
        try {
            org.apache.pdfbox.Loader.loadPDF(vault.file(path!!, name)).use { d -> org.apache.pdfbox.rendering.PDFRenderer(d).renderImageWithDPI(page, 110f).toComposeImageBitmap() }
        } catch (e: Exception) { null }
    }

    private fun DrawScope.strokes(g: FloatArray) {
        var i = 0
        while (i + 10 <= g.size) {
            val mode = g[i].toInt(); val n = g[i + 1].toInt(); val rgb = g[i + 2].toLong().toInt(); val opa = g[i + 3]; val w = g[i + 4]
            val closed = g[i + 6] > 0; val smooth = g[i + 7] > 0
            i += 10
            if (i + n * 2 > g.size) break
            val p = Path()
            if (n > 0) {
                p.moveTo(g[i], g[i + 1])
                if (mode == 0 || (smooth && n > 2)) {
                    for (k in 1 until n) { val x0 = g[i + 2 * k - 2]; val y0 = g[i + 2 * k - 1]; val x1 = g[i + 2 * k]; val y1 = g[i + 2 * k + 1]; p.quadraticBezierTo(x0, y0, (x0 + x1) / 2, (y0 + y1) / 2) }
                    if (mode != 0) p.lineTo(g[i + 2 * n - 2], g[i + 2 * n - 1])
                } else for (k in 1 until n) p.lineTo(g[i + 2 * k], g[i + 2 * k + 1])
                if (mode == 0 || closed) p.close()
            }
            i += n * 2
            val c = Color(0xFF000000 or (rgb.toLong() and 0xFFFFFF)).copy(alpha = opa.coerceIn(0f, 1f))
            if (mode == 0) drawPath(p, c) else if (mode == 1) drawPath(p, c, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun Canvas() {
        val measurer = rememberTextMeasurer()
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val avail = maxWidth.value - 40f
            val scale = (avail / (pages.firstOrNull()?.w ?: 816f)).coerceIn(0.6f, 1.6f)
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val r = rev
                pages.forEachIndexed { pi, pg ->
                    val g = geom[pi]
                    val lv = live?.takeIf { it.first == pi }?.second
                    Box(Modifier.padding(bottom = 18.dp).size((pg.w * scale).dp, (pg.h * scale).dp).background(PaperC)
                        .pointerInput(pi, tool, r) { ink(pi, scale) }) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            val k = size.width / pg.w
                            withTransform({ scale(k, k, Offset.Zero) }) {
                                // paper or PDF page
                                if (pg.bg != null) pdf(pg.bg.optString("pdf"), pg.bg.optInt("page"))?.let { b -> drawImage(b, dstSize = IntSize(pg.w.toInt(), pg.h.toInt())) }
                                else if (pg.paper != "plain") { var y = LINE * 3; while (y < pg.h - 40) { drawLine(Color(0x33547AA5), Offset(40f, y), Offset(pg.w - 40, y), 1f); y += LINE } }
                                // items
                                for (j in 0 until pg.items.length()) {
                                    val it = pg.items.getJSONObject(j)
                                    val x = it.optDouble("x").toFloat(); val y = it.optDouble("y").toFloat()
                                    when (it.optString("type")) {
                                        "math" -> tex(it.optString("src"))?.let { b -> drawImage(b, Offset(x, y)) }
                                        "image" -> image(it.optString("file"))?.let { b -> val w = it.optDouble("w", 360.0).toFloat().takeIf { v -> v > 0 } ?: 360f
                                            drawImage(b, dstOffset = IntOffset(x.toInt(), y.toInt()), dstSize = IntSize(w.toInt(), (w * b.height / b.width).toInt())) }
                                        "stamp" -> { val l = measurer.measure(it.optString("src"), TextStyle(fontSize = 15.sp, color = Color(0xFF7A6A8E), fontWeight = FontWeight.Bold))
                                            drawRoundRect(Color(0x1F7A6A8E), Offset(x, y), Size(l.size.width + 20f, 26f), androidx.compose.ui.geometry.CornerRadius(12f))
                                            drawText(l, topLeft = Offset(x + 10, y + 3)); drawLine(Color(0x337A6A8E), Offset(x + l.size.width + 26, y + 13), Offset(pg.w - 56, y + 13), 1.2f) }
                                        "file" -> { val l = measurer.measure("📎 " + it.optString("src").ifBlank { it.optString("file") } + "   (click to open)", TextStyle(fontSize = 17.sp, color = InkC))
                                            drawRoundRect(Color(0xFFF4EFE4), Offset(x, y), Size(l.size.width + 28f, 48f), androidx.compose.ui.geometry.CornerRadius(10f)); drawText(l, topLeft = Offset(x + 14, y + 12)) }
                                        "table" -> { val cells = it.optJSONArray("cells") ?: JSONArray(); var yy = y
                                            for (rr in 0 until cells.length()) { val row = cells.getJSONArray(rr); var xx = x
                                                for (cc in 0 until row.length()) { drawRect(Color(0xFF8A94A6), Offset(xx, yy), Size(140f, LINE), style = Stroke(1f)); drawText(measurer.measure(row.optString(cc), TextStyle(fontFamily = Hand, fontSize = 20.sp, color = InkC), constraints = Constraints(maxWidth = 130)), topLeft = Offset(xx + 5, yy + 2)); xx += 140f }
                                                yy += LINE } }
                                        else -> { val maxW = (pg.w - x - 56f).toInt().coerceAtLeast(60)
                                            drawText(measurer.measure(it.optString("src"), TextStyle(fontFamily = Hand, fontSize = 22.sp, color = InkC, lineHeight = 32.sp), constraints = Constraints(maxWidth = maxW)), topLeft = Offset(x, y)) }
                                    }
                                }
                                if (g != null) strokes(g)
                                if (lv != null) strokes(lv)
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }

    /** Pen, mouse or touch on a page: ink through the engine, or tap to place/edit text and open files. */
    private suspend fun PointerInputScope.ink(pi: Int, scale: Float) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val k = size.width / pages[pi].w
            fun pt(o: Offset) = Offset(o.x / k, o.y / k)
            val p0 = pt(down.position)
            // tap on an item?
            val hit = (0 until pages[pi].items.length()).map { pages[pi].items.getJSONObject(it) }.lastOrNull { o ->
                val x = o.optDouble("x").toFloat(); val y = o.optDouble("y").toFloat()
                p0.x in x..(x + maxOf(o.optDouble("w", 0.0).toFloat(), 260f)) && p0.y in y..(y + 48f)
            }
            if (tool == "text" || (hit != null && hit.optString("type") == "file")) {
                val up = waitForUpOrCancellation()
                if (up != null) {
                    if (hit?.optString("type") == "file") openFile(hit.optString("file"))
                    else editing = pi to (hit ?: jo("id" to Vault.newId("i"), "type" to "text", "x" to p0.x.toDouble(), "y" to (Math.floor(p0.y / LINE.toDouble()) * LINE), "w" to 0, "src" to ""))
                }
                return@awaitEachGesture
            }
            val t0 = System.currentTimeMillis()
            val pressure = if (down.type == PointerType.Stylus) down.pressure.coerceIn(0.05f, 1f) else 0.5f
            Core.begin(h, pi, p0.x, p0.y, pressure, down.type == PointerType.Eraser, -1, 0L)
            down.consume()
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                val pts = ArrayList<Float>()
                for (hh in c.historical) { val q = pt(hh.position); pts += listOf(q.x, q.y, pressure, (hh.uptimeMillis - down.uptimeMillis).toFloat()) }
                val q = pt(c.position); pts += listOf(q.x, q.y, if (c.type == PointerType.Stylus) c.pressure.coerceIn(0.05f, 1f) else 0.5f, (System.currentTimeMillis() - t0).toFloat())
                Core.extend(h, pts.toFloatArray())
                live = pi to Core.liveGeom(h, false)
                c.consume()
            }
            Core.end(h, false, "[]")
            live = null
            geom = geom + (pi to Core.pageGeom(h, pi))
            changed()
        }
    }

    /* --------------------------------------------------------- dialogs */

    @Composable
    fun ItemDialog(page: Int, item: JSONObject) {
        var src by remember(item) { mutableStateOf(item.optString("src")) }
        val math = item.optString("type") == "math"
        DialogWindow(onCloseRequest = { editing = null }, title = if (math) "Formula" else "Text", state = rememberDialogState(width = 640.dp, height = 420.dp)) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                OutlinedTextField(src, { src = it }, Modifier.fillMaxWidth().weight(1f), textStyle = TextStyle(fontFamily = if (math) FontFamily.Monospace else Hand, fontSize = if (math) 16.sp else 22.sp),
                    placeholder = { Text(if (math) "LaTeX or x^2 + 1 = y" else "Type here") })
                if (math && src.isNotBlank()) tex(src)?.let { Image(it, null, Modifier.padding(8.dp)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { op("removeItem", jo("id" to item.optString("id"))); editing = null }) { Text("Delete", color = Color(0xFFB91C1C)) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                    Button(onClick = {
                        if (src.isBlank()) op("removeItem", jo("id" to item.optString("id")))
                        else { Core.call(h, "upsertItem", jo("page" to page, "item" to JSONObject(item.toString()).put("src", src))); changed() }
                        editing = null
                    }) { Text("Done") }
                }
            }
        }
    }

    @Composable
    fun SettingsDialog() {
        var server by remember { mutableStateOf(Prefs["ncServer"]) }
        var user by remember { mutableStateOf(Prefs["ncUser"]) }
        var pass by remember { mutableStateOf(Prefs["ncPassword"]) }
        var dir by remember { mutableStateOf(Prefs["ncFolder", "InkNotes"]) }
        var cal by remember { mutableStateOf(Prefs["ncCalendar"]) }
        var cals by remember { mutableStateOf(listOf<Pair<String, String>>()) }
        var status by remember { mutableStateOf("") }
        fun store() { Prefs["ncServer"] = server.trim(); Prefs["ncUser"] = user.trim(); Prefs["ncPassword"] = pass.trim(); Prefs["ncFolder"] = dir.trim().ifBlank { "InkNotes" }; Prefs["ncCalendar"] = cal }
        DialogWindow(onCloseRequest = { store(); settings = false }, title = "Settings", state = rememberDialogState(width = 600.dp, height = 640.dp)) {
            Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("InkNotes for Windows $version", fontSize = 12.sp, color = Muted)
                    TextButton(onClick = { scope.launch { checkUpdates(manual = true) } }) { Text("Check for updates") }
                }
                Text("Nextcloud sync", fontWeight = FontWeight.Bold)
                Text("Notes are kept in ${vault.root.path} and work offline; they sync with this Nextcloud folder. Use an app password.", fontSize = 12.sp, color = Muted)
                OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server") })
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("User name") })
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("App password") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                OutlinedTextField(dir, { dir = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Folder in Nextcloud Files") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { store(); status = "Checking…"; scope.launch {
                        status = withContext(Dispatchers.IO) { Sync(vault, Prefs.cloud, "Windows").test() }
                        cals = withContext(Dispatchers.IO) { try { CalDav(Prefs.cloud).calendars() } catch (e: Exception) { emptyList() } }
                    } }) { Text("Save & test") }
                    Text(status, fontSize = 12.sp, color = Muted)
                }
                Text("Lab calendar", Modifier.padding(top = 8.dp))
                if (cals.isEmpty()) Text(if (cal.isBlank()) "Save & test to list your calendars" else "Logging to " + cal.trimEnd('/').substringAfterLast('/'), fontSize = 12.sp, color = Muted)
                for ((n, u) in cals) FilterChip(cal == u, { cal = u; Prefs["ncCalendar"] = u }, { Text("📅 $n") }, Modifier.padding(2.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Button(onClick = { store(); settings = false; scope.launch { sync() } }) { Text("Done") } }
            }
        }
    }

    @Composable
    fun HistoryDialog() {
        val p = path ?: return
        val vs = remember(p) { vault.versions(p) }
        DialogWindow(onCloseRequest = { history = false }, title = "Edit history", state = rememberDialogState(width = 480.dp, height = 560.dp)) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Text("Click a version to restore it (the current one is kept too).", fontSize = 12.sp, color = Muted)
                LazyColumn(Modifier.weight(1f)) {
                    items(vs, key = { it.file.name }) { v ->
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(v.time)), Modifier.fillMaxWidth().clickable {
                            history = false; save(); Core.free(h); h = 0L; vault.restore(p, v); path = null; open(p); toast("Restored")
                        }.padding(10.dp))
                    }
                }
            }
        }
    }

    @Composable
    fun ViewsDialog(k: String) {
        var q by remember { mutableStateOf("") }
        val rows = notes.filter { it.kind == k && (q.isBlank() || (it.title + it.fields.values.joinToString(" ") + it.paperAuthors).contains(q, true)) }
        DialogWindow(onCloseRequest = { views = null }, title = if (k == "paper") "Papers" else "Experiments", state = rememberDialogState(width = 900.dp, height = 640.dp)) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Filter") })
                    if (k == "paper") TextButton(onClick = { exportBib(rows.map { it.path }) }) { Text("Export BibTeX") }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(rows, key = { it.path }) { r ->
                        Row(Modifier.fillMaxWidth().clickable { views = null; open(r.path) }.padding(8.dp)) {
                            Text(r.title, Modifier.weight(2f)); Text(if (k == "paper") r.paperAuthors.substringBefore(';') else r.fields["Project"] ?: "", Modifier.weight(1f), color = Muted)
                            Text(if (k == "paper") r.paperYear else r.fields["Status"] ?: "", Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun PlotDialog(f: File) {
        val text = remember(f) { f.readText() }
        var x by remember(f) { mutableStateOf(0) }
        val d = remember(f, x) { Core.util("csvPlot", jo("text" to text, "x" to x, "ys" to JSONArray(), "max" to 2000)) as? JSONObject ?: JSONObject() }
        val headers = d.optJSONArray("headers")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val series = d.optJSONArray("series") ?: JSONArray()
        DialogWindow(onCloseRequest = { plot = null }, title = f.name, state = rememberDialogState(width = 1000.dp, height = 700.dp)) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row { Text("x: "); for (i in headers.indices) FilterChip(x == i, { x = i }, { Text(headers[i]) }, Modifier.padding(2.dp)) }
                val colors = listOf(Color(0xFF2563EB), Color(0xFFC2410C), Color(0xFF2F7D32), Color(0xFF7B2CBF))
                Row { for (s in 0 until series.length()) Text("■ " + series.getJSONObject(s).optString("name") + "   ", color = colors[s % 4]) }
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize().background(Color.White)) {
                    val all = (0 until series.length()).map { s -> series.getJSONObject(s).getJSONArray("pts").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } } }
                    var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                    for (p in all) { var i = 0; while (i + 1 < p.size) { x0 = minOf(x0, p[i]); x1 = maxOf(x1, p[i]); y0 = minOf(y0, p[i + 1]); y1 = maxOf(y1, p[i + 1]); i += 2 } }
                    if (x0 >= x1) { x1 = x0 + 1 }; if (y0 >= y1) { y1 = y0 + 1 }
                    all.forEachIndexed { s, p ->
                        val path = Path(); var i = 0
                        while (i + 1 < p.size) { val X = 40 + (p[i] - x0) / (x1 - x0) * (size.width - 60); val Y = size.height - 30 - (p[i + 1] - y0) / (y1 - y0) * (size.height - 50); if (i == 0) path.moveTo(X, Y) else path.lineTo(X, Y); i += 2 }
                        drawPath(path, colors[s % 4], style = Stroke(2f))
                    }
                }
            }
        }
    }

    @Composable
    fun ManualDialog() {
        val md = remember { DeskApp::class.java.getResourceAsStream("/inknotes/manual.md")?.bufferedReader()?.readText() ?: "# Manual missing" }
        val lines = remember(md) { md.lines().filter { it.isNotBlank() } }
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        val sc = rememberCoroutineScope()
        DialogWindow(onCloseRequest = { manual = false }, title = "InkNotes manual", state = rememberDialogState(width = 900.dp, height = 800.dp)) {
            Row(Modifier.fillMaxSize().background(PaperC)) {
                Column(Modifier.width(220.dp).fillMaxHeight().background(Color(0xFFF3EEE2)).verticalScroll(rememberScrollState()).padding(8.dp)) {
                    lines.forEachIndexed { i, l -> if (l.startsWith("## ")) Text(l.removePrefix("## "), Modifier.fillMaxWidth().clickable { sc.launch { list.animateScrollToItem(i) } }.padding(6.dp), fontSize = 13.sp) }
                }
                LazyColumn(Modifier.weight(1f).padding(16.dp), state = list) {
                    items(lines.size) { i ->
                        val l = lines[i]
                        val txt = l.replace("**", "").replace("`", "").replace("\\\\", "\\")
                        when {
                            l.startsWith("# ") -> Text(txt.removePrefix("# "), fontFamily = Hand, fontSize = 34.sp, color = Accent)
                            l.startsWith("## ") -> Text(txt.removePrefix("## "), fontWeight = FontWeight.Bold, fontSize = 19.sp, color = InkC, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                            l.trimStart().startsWith("- ") -> Text((if (l.startsWith(" ")) "      ◦ " else "•  ") + txt.trimStart().removePrefix("- "), fontSize = 14.sp, modifier = Modifier.padding(vertical = 2.dp))
                            else -> Text(txt, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp))
                        }
                    }
                }
            }
        }
    }

    /** Ask GitHub for a newer Windows build (tags win-3.0.N). */
    suspend fun checkUpdates(manual: Boolean) {
        if (manual) toast("Checking for updates…")
        val r = withContext(Dispatchers.IO) { try { Result.success(Updates.latest("win-3.0.", ".msi")) } catch (e: Exception) { Result.failure(e) } }
        val rel = r.getOrNull()
        when {
            r.isFailure -> if (manual) toast("Couldn't check for updates: " + (r.exceptionOrNull()?.message ?: "no connection"))
            rel == null || buildNo == 0 || rel.number <= buildNo -> if (manual) toast(if (buildNo == 0) "Update check works in the installed app" else "InkNotes $version is the newest version")
            !manual && Prefs["updateSkip"] == rel.tag -> {}
            else -> update = rel
        }
    }

    @Composable
    fun UpdateDialog(r: Updates.Release) {
        val p = updateProgress
        DialogWindow(onCloseRequest = { if (p == null) update = null }, title = "Update InkNotes", state = rememberDialogState(width = 520.dp, height = 380.dp)) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text("InkNotes for Windows 3.0.${r.number} is available", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("You have $version. Download %.0f MB. Your notes stay as they are.".format(r.size / 1_048_576f), fontSize = 13.sp, color = Muted)
                if (r.notes.isNotBlank()) Text(r.notes.take(1200), Modifier.weight(1f).padding(top = 8.dp).verticalScroll(rememberScrollState()), fontSize = 13.sp) else Spacer(Modifier.weight(1f))
                if (p != null) { LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()); Text(if (p >= 1f) "Starting the installer…" else "Downloading… ${(p * 100).toInt()}%", fontSize = 12.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (p == null) {
                        TextButton(onClick = { Prefs["updateSkip"] = r.tag; update = null }) { Text("Skip this one") }
                        TextButton(onClick = { update = null }) { Text("Later") }
                    }
                    Button(enabled = p == null, onClick = {
                        updateProgress = 0f
                        scope.launch {
                            val f = File(System.getProperty("java.io.tmpdir"), r.assetName)
                            val err = withContext(Dispatchers.IO) { try { Updates.download(r, f) { v -> scope.launch { updateProgress = v } }; null } catch (e: Exception) { e.message ?: "Download failed" } }
                            if (err != null) { updateProgress = null; toast(err); return@launch }
                            // save everything, start the installer, and close so it can replace the app
                            closeNote()
                            try { ProcessBuilder("msiexec", "/i", f.absolutePath).start(); delay(1500); kotlin.system.exitProcess(0) }
                            catch (e: Exception) { updateProgress = null; toast("Couldn't start the installer: ${e.message}") }
                        }
                    }) { Text("Update and restart") }
                }
            }
        }
    }
}
