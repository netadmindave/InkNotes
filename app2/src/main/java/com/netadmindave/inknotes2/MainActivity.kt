package com.netadmindave.inknotes2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

val Hand = FontFamily(Font(R.font.caveat))
val Paper = Color(0xFFFBF8F1)
val Desk = Color(0xFFECE7DC)
val Accent = Color(0xFF5B2A6E)
val InkC = Color(0xFF1D3557)
val COLORS = listOf("#1d3557", "#111111", "#c2410c", "#2f7d32", "#7b2cbf", "#2563eb", "#db2777", "#f5c518")
val ERASER_SIZES = listOf(5f to "XS", 10f to "S", 18f to "M", 30f to "L", 50f to "XL")

class ItemEdit(val page: Int, val item: JSONObject)

class MainActivity : ComponentActivity() {
    lateinit var store: Store
    lateinit var render: Renderer
    lateinit var ink: InkView
    lateinit var voice: Voice

    // note
    var h = 0L
    var notePath by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    var pageNo by mutableStateOf(0)
    var pageCount by mutableStateOf(1)
    var notes by mutableStateOf(listOf<NoteEntry>())
    var folders by mutableStateOf(listOf<Folder>())
    var folder by mutableStateOf(".recent")
    var noteKind by mutableStateOf("")
    var fields by mutableStateOf(listOf<FieldV>())
    var tags by mutableStateOf(listOf<String>())
    var paperMeta by mutableStateOf<JSONObject?>(null)
    var fieldsOpen by mutableStateOf(true)
    var hits by mutableStateOf<List<Vault.Hit>?>(null)
    var syncMsg by mutableStateOf("")
    var syncing by mutableStateOf(false)
    var showViews by mutableStateOf<String?>(null)
    var showCalendar by mutableStateOf(false)
    var showHistory by mutableStateOf(false)
    var showNew by mutableStateOf(false)
    var moving by mutableStateOf(false)
    var preview by mutableStateOf<java.io.File?>(null)
    var voiceText by mutableStateOf<String?>(null)
    var dictating by mutableStateOf<String?>(null)
    var toolbarHidden by mutableStateOf(setOf<String>())
    var editedThisOpen = false
    var lastSavedJson: String? = null
    var lastSavedMtime = 0L
    lateinit var dictation: Dictation
    var recordings by mutableStateOf(listOf<Pair<String, Long>>())

    // tools
    var tool by mutableStateOf("pen")
    var color by mutableStateOf("#1d3557")
    var size by mutableStateOf(2.5f)
    var dash by mutableStateOf("")
    var shapes by mutableStateOf(false)
    var eraserSize by mutableStateOf(10f)
    var eraserWhole by mutableStateOf(false)
    var fingerDraws by mutableStateOf(false)
    var lock by mutableStateOf(true)

    // ui
    var drawer by mutableStateOf(true)
    var narrow = false
    var showManual by mutableStateOf(false)
    var update by mutableStateOf<Updates.Release?>(null)
    var updateProgress by mutableStateOf<Float?>(null)
    var hasSel by mutableStateOf(false)
    var keepInk by mutableStateOf(false)
    var busy by mutableStateOf<String?>(null)
    var editing by mutableStateOf<ItemEdit?>(null)
    var training by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var askModel by mutableStateOf(false)
    var recMs by mutableStateOf(-1L)
    var playIdx by mutableStateOf(-1)
    var playPos by mutableStateOf(0L)
    var playLen by mutableStateOf(1L)
    var font by mutableStateOf("caveat")
    var textScale by mutableStateOf(0.8f)
    var autoMath by mutableStateOf(true)
    var whitePaper by mutableStateOf(false)
    var search by mutableStateOf("")
    var pdfPick by mutableStateOf<PdfPick?>(null)
    var pdfChooser by mutableStateOf(false)
    var cropping by mutableStateOf<ItemEdit?>(null)
    var pdfAsPicture by mutableStateOf(false)
    var review by mutableStateOf<List<ReviewRow>?>(null)
    var styling by mutableStateOf(false)
    var lassoRect by mutableStateOf(false)
    var trainTab = 0
    var reviewEditFirst = false

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        render = Renderer(this)
        voice = Voice(this, store)
        ink = InkView(this, render)
        dictation = Dictation(this)
        try { Class.forName("ru.noties.jlatexmath.JLatexMathAndroid").getMethod("init", android.content.Context::class.java).invoke(null, this) } catch (_: Throwable) {}
        loadPrefs()
        store.pref("hwSamples", "").takeIf { it.isNotEmpty() }?.let { Core.utilRaw("trainLoad", it) }
        store.pref("confusions", "").takeIf { it.isNotEmpty() }?.let { Core.utilRaw("confusionsLoad", it) }
        wireInk()
        lifecycleScope.launch { Recognizer.init() }
        lifecycleScope.launch(Dispatchers.Default) { FormulaModel.load(applicationContext) }
        val moved = store.migrateOnce()
        if (moved > 0) toast("Moved $moved notes into the new notebooks (old files kept as a backup)")
        refreshList()
        val last = store.pref("lastPath", "")
        if (last.isNotEmpty() && store.vault.exists(last)) openNote(last) else if (notes.isNotEmpty()) openNote(notes[0].path) else openNote(store.vault.create("Notes", ""))
        SyncWorker.schedule(this); InkIndexWorker.schedule(this)
        if (System.currentTimeMillis() - store.pref("updateCheckedAt", 0L) > 12 * 3600_000L) checkForUpdates(manual = false)
        startWatching()
        handleIntent(intent)
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Accent, secondary = InkC, surface = Paper, background = Desk)) { Root() } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }
    /** Opens a screen directly (used by the automated screenshot check in CI). */
    private fun demo(d: String) {
        when (d) {
            "train0", "train1", "train2" -> { trainTab = d.last() - '0'; training = true }
            "review", "review-edit" -> {
                val st = JSONArray()
                fun line(vararg p: Pair<Float, Float>) = JSONObject().put("c", "#1d3557").put("s", 2.5).put("p", JSONArray(p.map { (x, y) -> JSONArray(listOf(x.toDouble(), y.toDouble(), 0.5)) }))
                st.put(line(0f to 10f, 14f to 0f, 20f to 12f, 0f to 34f, 22f to 34f)); st.put(line(30f to 14f, 46f to 34f)); st.put(line(46f to 14f, 30f to 34f))
                reviewEditFirst = d == "review-edit"
                review = listOf(ReviewRow(inkBitmap(st), 0f, 0f, 34f, "math", "", "2x+3y", listOf("2x+3y")),
                    ReviewRow(inkBitmap(st), 0f, 40f, 74f, "text", "Some converted text", "", listOf("Some convented text")))
            }
            "formula" -> { val (p, x, y) = ink.visibleSpot(); editing = ItemEdit(p, jo("id" to newItemId(), "type" to "math", "x" to x.toDouble(), "y" to y.toDouble(), "w" to 0, "src" to "\\[\\frac{a}{b}+x^2\\]")) }
            "settings" -> settings = true
            "textedit" -> { val (p, x, y) = ink.visibleSpot(); editing = ItemEdit(p, jo("id" to newItemId(), "type" to "text", "x" to x.toDouble(), "y" to y.toDouble(), "w" to 0,
                "src" to "Styled text with x^2 + 1 = y inside", "style" to jo("font" to "serif", "size" to 1.3, "bold" to true, "color" to "#2563eb", "align" to "center"))) }
            "pdfpick" -> {}
            "main" -> {}
            "manual" -> showManual = true
            "drawer" -> { drawer = true }
            "views" -> showViews = "experiment"
            "calendar" -> showCalendar = true
            "new" -> showNew = true
            "today" -> openToday()
            "history" -> { saveNow(); showHistory = true }
            "experiment" -> {
                newNote("Lab/Experiments", kind = "experiment", title = "Laser warm-up")
                updateFields(fields.map { when (it.k) { "Project" -> it.copy(v = "dn/dT"); "Status" -> it.copy(v = "In progress"); "Instruments" -> it.copy(v = "Vescent ICE, Thorlabs PM100D"); else -> it } })
                updateTags(listOf("laser", "warmup")); stampAt()
                Core.call(h, "upsertItem", jo("page" to 0, "item" to jo("id" to newItemId(), "type" to "text", "x" to MARGIN_L.toDouble(), "y" to 160.0, "w" to 0, "src" to "Power stable after 20 min at 1550 nm")))
                ink.sync(); changed()
            }
            "csv" -> {
                val f = java.io.File(store.vault.dir(notePath ?: return), "warmup.csv")
                f.writeText("time_s,power_mW,temp_C\n" + (0..600 step 5).joinToString("\n") { t -> "$t,${"%.3f".format(10 - 3 * Math.exp(-t / 120.0) + 0.05 * Math.sin(t / 7.0))},${"%.2f".format(25 + 2 * (1 - Math.exp(-t / 200.0)))}" })
                Core.call(h, "upsertItem", jo("page" to 0, "item" to jo("id" to newItemId(), "type" to "file", "x" to MARGIN_L.toDouble(), "y" to 260.0, "w" to 0, "file" to "warmup.csv", "src" to "warmup.csv")))
                ink.sync(); changed(); preview = f
            }
        }
    }

    private fun handleIntent(i: Intent?) {
        i?.getStringExtra("demo")?.let { demo(it) }
        if (i?.action == Intent.ACTION_VIEW && i.data != null && (i.type == "application/pdf" || i.data.toString().endsWith(".pdf"))) { if (pdfAsPicture) pdfForPicture(i.data!!) else importPdf(i.data!!, true) }
    }

    /** "Question from PDF": recent PDFs first, otherwise the file picker. */
    fun startPdfQuestion() { if (recentPdfs().isEmpty()) pickPdfPicture.launch(arrayOf("application/pdf")) else pdfChooser = true }
    fun pdfForPicture(uri: Uri) {
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { store.importMedia(uri, "pdf", cache = true) } ?: return@launch toast("Couldn't open that PDF")
            choosePage(name, displayName(uri)?.removeSuffix(".pdf") ?: "PDF")
        }
    }

    private fun loadPrefs() {
        tool = store.pref("tool", "pen"); color = store.pref("color", "#1d3557"); size = store.pref("size2", 2.5f)
        dash = store.pref("dash", ""); shapes = store.pref("shapes", false); eraserSize = store.pref("eraserSize", 10f)
        eraserWhole = store.pref("eraserWhole", false); lassoRect = store.pref("lassoRect", false); fingerDraws = store.pref("fingerDraws", false); lock = store.pref("lock", true)
        font = store.pref("font", "caveat"); textScale = store.pref("textScale", 0.8f); autoMath = store.pref("autoMath", true)
        whitePaper = store.pref("whitePaper", false); pdfAsPicture = store.pref("pdfAsPicture", false); drawer = store.pref("drawer", true)
        toolbarHidden = store.pref("toolbarHidden", "").split(',').filter { it.isNotBlank() }.toSet()
        fieldsOpen = store.pref("fieldsOpen", true); folder = store.pref("folder", ".recent")
        render.font = font; render.textScale = textScale; render.autoMath = autoMath
        ink.fingerDraws = fingerDraws; ink.lock = lock; ink.whitePaper = whitePaper
    }

    fun pushTool() {
        if (h == 0L) return
        Core.call(h, "tool", jo("kind" to (if (tool == "text") "pen" else tool), "color" to color, "size" to size.toDouble(), "dash" to dash,
            "shapes" to shapes, "eraserSize" to eraserSize.toDouble(), "eraserWhole" to eraserWhole, "lassoRect" to lassoRect))
        store.set("lassoRect", lassoRect)
        store.set("tool", tool); store.set("color", color); store.set("size2", size); store.set("dash", dash); store.set("shapes", shapes)
        store.set("eraserSize", eraserSize); store.set("eraserWhole", eraserWhole)
        if (tool != "lasso" && hasSel) ink.clearSelection()
    }

    private fun wireInk() {
        ink.toolKind = { tool }
        ink.eraserRadius = { eraserSize }
        ink.recording = { if (voice.recording && voice.recIndex >= 0) voice.recIndex to voice.elapsed() else null }
        ink.onChanged = { changed() }
        ink.onSelection = { hasSel = it }
        ink.onPageChanged = { pageNo = it }
        ink.onPlaceText = { pg, x, y ->
            val item = jo("id" to newItemId(), "type" to "text", "x" to x.toDouble(), "y" to (Math.floor(y / LINE.toDouble()) * LINE), "w" to 0, "src" to "")
            editing = ItemEdit(pg, item)
        }
        ink.onItemTap = { pg, id ->
            val p = Core.call(h, "page", jo("page" to pg)) as? JSONObject
            val arr = p?.optJSONArray("items")
            if (arr != null) for (k in 0 until arr.length()) if (arr.getJSONObject(k).optString("id") == id) {
                val o = arr.getJSONObject(k)
                when (o.optString("type")) {
                    "image" -> cropping = ItemEdit(pg, o)
                    "file" -> preview = store.media(o.optString("file"))
                    else -> editing = ItemEdit(pg, o)
                }
            }
        }
        ink.onSeek = { rec, ms -> playRecording(rec, ms) }
    }

    fun newItemId() = "i" + java.lang.Long.toString(System.currentTimeMillis(), 36) + (Math.random() * 1296).toInt().toString(36)

    /* ---------- notes ---------- */

    fun refreshList() {
        notes = store.vault.scan()
        folders = store.vault.folders()
    }

    /** Open a note folder. The previous note is saved, stamped (if it was edited) and its history kept. */
    fun openNote(path: String) {
        closeNote()
        if (voice.recording) stopRecording()
        stopPlayback()
        val json = store.vault.load(path) ?: return toast("Couldn't open that note")
        h = Core.open(json)
        if (h == 0L) { toast("Couldn't open that note"); return }
        notePath = path
        OpenNote.path = path
        if (narrow && drawer) drawer = false
        MediaPath.noteDir = store.vault.dir(path)
        lastSavedJson = json
        lastSavedMtime = store.vault.file(path, Vault.INK).lastModified()
        editedThisOpen = false
        store.set("lastPath", path)
        pushTool()
        ink.open(h)
        hasSel = false
        refreshMeta()
    }

    /** Leaving a note: final save, "closed" timestamp if it was edited, history snapshot, folder follows the title. */
    fun closeNote() {
        val path = notePath ?: return
        if (h == 0L) return
        if (editedThisOpen) {
            stampAt(closing = true)
            if (path.startsWith("Lab/") || noteKind == "day" || noteKind == "experiment") LabSessions(store.vault).touch(path, title)
        }
        saveNow()
        store.vault.snapshot(path, force = true)
        val renamed = store.vault.renameToTitle(path, title)
        ink.close(); Core.free(h); h = 0L
        notePath = null; OpenNote.path = null
        if (renamed != path) store.set("lastPath", renamed)
        if (editedThisOpen) requestSync()
        editedThisOpen = false
    }

    fun refreshMeta() {
        val m = Core.call(h, "meta") as? JSONObject ?: return
        title = m.optString("title"); canUndo = m.optBoolean("undo"); canRedo = m.optBoolean("redo"); pageCount = m.optInt("pages")
        val r = m.optJSONArray("recordings") ?: JSONArray()
        recordings = (0 until r.length()).map { r.getJSONObject(it).let { o -> o.optString("file") to o.optLong("ms") } }
        val nm = Core.call(h, "noteMeta") as? JSONObject ?: return
        noteKind = nm.optString("kind")
        val fa = nm.optJSONArray("fields") ?: JSONArray()
        fields = (0 until fa.length()).map { fa.getJSONObject(it).let { o -> FieldV(o.optString("k"), o.optString("v"), o.optString("t")) } }
        val ta = nm.optJSONArray("tags") ?: JSONArray()
        tags = (0 until ta.length()).map { ta.getString(it) }
        paperMeta = nm.optJSONObject("paperMeta")
    }

    private var saveJob: kotlinx.coroutines.Job? = null
    fun changed() {
        refreshMeta()
        editedThisOpen = true
        saveJob?.cancel()
        saveJob = lifecycleScope.launch { delay(700); saveNow() }
    }
    fun saveNow() {
        if (h == 0L) return
        if (!Core.takeDirty(h)) return
        val json = Core.call(h, "json") as? String ?: return
        val o = JSONObject(json); o.put("updated", System.currentTimeMillis())
        val path = notePath ?: return
        val out = o.toString()
        store.vault.save(path, out)
        lastSavedJson = out
        lastSavedMtime = store.vault.file(path, Vault.INK).lastModified()
        refreshList()
    }
    override fun onPause() {
        super.onPause()
        saveNow()
        notePath?.let { store.vault.snapshot(it, force = false) }
        if (editedThisOpen) { notePath?.takeIf { it.startsWith("Lab/") }?.let { LabSessions(store.vault).touch(it, title) }; requestSync() }
    }

    /** New page in a folder (kind follows the notebook), or from a template. */
    fun newNote(folderPath: String = defaultFolder(), template: String? = null, kind: String? = null, title: String = "") {
        saveNow()
        val path = if (template != null) store.vault.createFromTemplate(template, folderPath, title.ifBlank { store.vault.entry(template)?.title ?: "" }) ?: return
                   else store.vault.create(folderPath, title, kind, store.pref("paper", "lined"), store.pref("size", "letter"))
        refreshList(); openNote(path)
        fieldsOpen = fields.isNotEmpty()
    }

    fun defaultFolder(): String = folder.takeIf { !it.startsWith(".") && it.isNotEmpty() } ?: notePath?.substringBeforeLast('/', "Notes") ?: "Notes"

    fun openToday() { saveNow(); val p = store.vault.dayPage(); refreshList(); openNote(p) }

    fun deleteNote(path: String) {
        if (path == notePath) { if (h != 0L) { ink.close(); Core.free(h); h = 0L }; notePath = null; OpenNote.path = null }
        store.vault.delete(path)
        refreshList()
        requestSync()
        if (notePath == null) { if (notes.isNotEmpty()) openNote(notes[0].path) else newNote("Notes") }
    }

    fun moveNote(path: String, toFolder: String) {
        val open = path == notePath
        if (open) closeNote()
        val np = store.vault.move(path, toFolder)
        refreshList()
        if (open) openNote(np)
        requestSync()
    }

    /* ---------- sync ---------- */

    fun requestSync() { if (store.cloud.ok) SyncWorker.now(this) }

    /** Sync now in the foreground (from the sync button): the open note is saved first and merged after. */
    fun syncNow() {
        if (!store.cloud.ok) { settings = true; toast("Add your Nextcloud server in Settings first"); return }
        if (syncing) return
        saveNow()
        syncing = true
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { Sync(store.vault, store.cloud, android.os.Build.MODEL).run() }
            val calErr = withContext(Dispatchers.IO) { try { LabSessions(store.vault).push(store.cloud) } catch (e: Exception) { e.message } }
            syncing = false
            syncMsg = r.toString()
            store.set("lastSyncMsg", syncMsg); store.set("lastSyncAt", System.currentTimeMillis())
            refreshList()
            checkOpenNoteChanged()
            toast(syncMsg + (calErr?.let { " · calendar: $it" } ?: ""))
        }
    }

    /** Background sync may change the open note's file: merge it with what's on screen. */
    fun checkOpenNoteChanged() {
        val path = notePath ?: return
        val f = store.vault.file(path, Vault.INK)
        if (!f.exists()) return
        val m = f.lastModified()
        if (m == lastSavedMtime) return
        val theirs = f.readText()
        if (theirs == lastSavedJson) { lastSavedMtime = m; return }
        val ours = Core.call(h, "json") as? String ?: return
        val base = lastSavedJson ?: ours
        val merged = if (ours == base) theirs else (Core.util("merge3", jo("base" to base, "ours" to ours, "theirs" to theirs)) as? JSONObject)?.optString("note") ?: theirs
        val page = pageNo
        ink.close(); Core.free(h)
        h = Core.open(merged)
        pushTool(); ink.open(h); ink.scrollToPage(page)
        if (merged != theirs) store.vault.save(path, merged)
        lastSavedJson = merged
        lastSavedMtime = f.lastModified()
        refreshMeta(); refreshList()
    }

    private fun startWatching() {
        lifecycleScope.launch {
            while (true) {
                delay(4000)
                if (h != 0L && !syncing) try { checkOpenNoteChanged() } catch (_: Exception) {}
                syncMsg = store.pref("lastSyncMsg", "")
            }
        }
    }

    /* ---------- note details: fields, tags, papers ---------- */

    fun updateFields(list: List<FieldV>) {
        fields = list
        Core.call(h, "setFields", jo("fields" to JSONArray(list.map { jo("k" to it.k, "v" to it.v, "t" to it.t) })))
        changed()
    }
    fun updateTags(list: List<String>) { tags = list; Core.call(h, "setTags", jo("tags" to JSONArray(list))); changed() }
    fun updatePaperMeta(m: JSONObject?) { paperMeta = m; Core.call(h, "setPaperMeta", jo("meta" to (m ?: JSONObject.NULL))); changed() }

    /* ---------- timestamps ---------- */

    fun nowLabel(): String = Core.util("fmtLocal", jo("ms" to System.currentTimeMillis(), "tz" to store.vault.tz())) as? String ?: ""

    /** Tap-to-stamp (where you are on the page) or the closing stamp (below the last thing written). */
    fun stampAt(closing: Boolean = false) {
        if (h == 0L) return
        val page = if (closing) pageCount - 1 else pageNo
        val bottom = (Core.call(h, "contentBottom", jo("page" to page)) as? Double)?.toFloat() ?: 0f
        val (vp, vx, vy) = ink.visibleSpot()
        val label = (if (closing) "Closed " else "⏱ ") + nowLabel()
        val y = if (closing || vp != page) bottom + LINE * 0.5f else maxOf(vy, 0f)
        val (pw, ph) = ink.pageSize(page)
        if (y + LINE > ph - 40f) { if (closing) return }
        Core.call(h, "upsertItem", jo("page" to page, "item" to jo("id" to newItemId(), "type" to "stamp", "x" to MARGIN_L.toDouble(),
            "y" to (Math.ceil(y / LINE.toDouble()) * LINE), "w" to 0, "src" to label)))
        ink.sync()
        if (!closing) changed()
    }

    /* ---------- voice ---------- */

    private val dictPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (!it) toast("Microphone permission is needed for dictation") }
    fun micOk(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        dictPerm.launch(Manifest.permission.RECORD_AUDIO); return false
    }

    /** Hands-free voice note: speak, then it lands on the page with the time. */
    fun startVoiceNote() {
        if (!micOk()) return
        voiceText = ""
        dictation.start(true, { voiceText = it }, { t -> voiceText = null; if (t.isNotBlank()) placeVoiceNote(t) }, { e -> voiceText = null; toast(e) })
    }
    fun stopVoiceNote() = dictation.stop()

    fun placeVoiceNote(text: String) {
        if (h == 0L) return
        val page = pageNo
        val bottom = (Core.call(h, "contentBottom", jo("page" to page)) as? Double)?.toFloat() ?: 0f
        var y = Math.ceil((bottom + LINE * 0.5f) / LINE.toDouble()).toFloat() * LINE
        if (y < LINE * 3) y = LINE * 3
        Core.call(h, "upsertItem", jo("page" to page, "item" to jo("id" to newItemId(), "type" to "stamp", "x" to MARGIN_L.toDouble(), "y" to y.toDouble(), "w" to 0, "src" to "🎙 " + nowLabel()), "noCommit" to true))
        Core.call(h, "upsertItem", jo("page" to page, "item" to jo("id" to newItemId(), "type" to "text", "x" to MARGIN_L.toDouble(), "y" to (y + LINE).toDouble(), "w" to 0, "src" to text)))
        ink.sync(); changed()
    }

    /** Dictate into a text field (fields panel, text editor): `put` receives the running text. */
    fun dictateInto(key: String, put: (String) -> Unit) {
        if (dictating == key) { dictation.stop(); return }
        if (!micOk()) return
        dictating = key
        dictation.start(false, { put(it) }, { t -> dictating = null; if (t.isNotBlank()) put(t) }, { e -> dictating = null; toast(e) })
    }

    /* ---------- attachments ---------- */

    val pickAttachment = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> attachFile(u) } }

    fun attachFile(uri: Uri) {
        val name = displayName(uri) ?: "file"
        val saved = store.importMedia(uri, name.substringAfterLast('.', "bin"), name = name) ?: return toast("Couldn't add that file")
        val (pg, x, y) = ink.visibleSpot()
        Core.call(h, "upsertItem", jo("page" to pg, "item" to jo("id" to newItemId(), "type" to "file", "x" to x.toDouble(), "y" to y.toDouble(), "w" to 0, "file" to saved, "src" to saved)))
        ink.sync(); changed()
        if (saved.lowercase().endsWith(".csv") || saved.lowercase().endsWith(".tsv")) preview = store.media(saved)
    }

    fun openExternally(f: java.io.File) {
        try {
            val uri = FileProvider.getUriForFile(this, "com.netadmindave.inknotes2.files", f)
            val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name))
        } catch (e: Exception) { toast("No app can open ${f.name}") }
    }

    /** "Send to AI": the note as Markdown (with its text and fields) to any app, e.g. Claude. */
    fun sendToAi() {
        saveNow()
        val path = notePath ?: return
        val md = store.vault.file(path, Vault.MD).takeIf { it.exists() }?.readText() ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/markdown").putExtra(Intent.EXTRA_TEXT, md)
            .putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "Note" }), "Send to AI or another app"))
    }

    /* ---------- papers ---------- */

    fun lookupDoi(doi: String) {
        busy = "Looking up the paper…"
        lifecycleScope.launch {
            val m = withContext(Dispatchers.IO) { try { Papers.lookup(doi) } catch (e: Exception) { null } }
            busy = null
            if (m == null) { toast("Couldn't find that DOI (check the connection)"); return@launch }
            updatePaperMeta(m)
            if (title.isBlank() || title.startsWith("Note ") || title == "PDF") { val t = m.optString("title"); if (t.isNotBlank()) { Core.call(h, "title", jo("title" to t)); changed() } }
            toast("Found: ${m.optString("title").take(60)}")
        }
    }

    /** A paper PDF → a new page in Papers with the PDF to write on, details filled from its DOI when found. */
    fun importPaper(uri: Uri) {
        busy = "Importing paper…"
        lifecycleScope.launch {
            val name = displayName(uri) ?: "paper.pdf"
            saveNow()
            val path = store.vault.create("Papers", name.removeSuffix(".pdf"), "paper")
            refreshList(); openNote(path)
            val saved = withContext(Dispatchers.IO) { store.importMedia(uri, "pdf", name = name) }
            val f = saved?.let { store.media(it) }
            val info = if (f != null) withContext(Dispatchers.IO) { render.pdfInfo(f) } else emptyList()
            busy = null
            if (saved == null || info.isEmpty()) { toast("Couldn't open that PDF"); return@launch }
            // page 1 stays as the notes page (fields above it); the paper's pages follow to write on
            op("addPdf", jo("pdf" to saved, "pages" to JSONArray(info.map { JSONArray().put(it.first.toDouble()).put(it.second.toDouble()) }), "now" to System.currentTimeMillis(), "replaceBlank" to false))
            ink.sync(true); refreshMeta()
            fieldsOpen = true
            val doi = withContext(Dispatchers.IO) { Papers.doiInPdf(f!!) }
            if (doi != null) { updatePaperMeta(JSONObject().put("doi", doi)); lookupDoi(doi) } else toast("${info.size} pages added — enter the DOI above to fill in the details")
        }
    }
    val pickPaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> importPaper(u) } }

    private var pendingBib: String? = null
    private val saveBib = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-bibtex")) { u ->
        val data = pendingBib; pendingBib = null
        if (u != null && data != null) lifecycleScope.launch(Dispatchers.IO) { contentResolver.openOutputStream(u)?.use { it.write(data.toByteArray()) } }
    }
    fun exportBibtex(paths: List<String>? = null) {
        saveNow()
        val bib = store.vault.bibtexAll(paths)
        if (bib.isBlank()) return toast("No paper details yet — look up a DOI on a paper page first")
        pendingBib = bib
        saveBib.launch("references.bib")
    }

    /* ---------- history ---------- */

    fun restoreVersion(v: Version) {
        val path = notePath ?: return
        saveNow()
        if (h != 0L) { ink.close(); Core.free(h); h = 0L }
        store.vault.restore(path, v)
        notePath = null
        openNote(path)
        toast("Restored the version from " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(v.time)))
    }

    fun op(name: String, arg: JSONObject = JSONObject()) { Core.call(h, name, arg); ink.sync(); changed() }

    /* ---------- conversion ---------- */

    fun convert(mode: String) {
        if (Recognizer.state != "ready") { askModel = true; return }
        val strokes = Core.call(h, "selStrokes") as? JSONArray ?: return
        if (strokes.length() == 0) { toast("Lasso some handwriting first"); return }
        busy = "Reading your writing…"
        lifecycleScope.launch {
            try {
                val pieces = Recognizer.convert(strokes, mode)
                // the same strokes the engine saw (highlighter ignored), for bounds and the "before" picture
                val used = (0 until strokes.length()).map { strokes.getJSONObject(it) }.filter { it.optString("k") != "hl" && (it.optJSONArray("p")?.length() ?: 0) > 0 }
                val words = store.userWords.toList()
                val rows = ArrayList<ReviewRow>()
                for (pc in pieces) {
                    var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                    val mine = JSONArray()
                    for (k in pc.strokes) used.getOrNull(k)?.let { st -> mine.put(st); st.optJSONArray("p")?.let { p -> for (j in 0 until p.length()) { val q = p.getJSONArray(j); val x = q.getDouble(0).toFloat(); val y = q.getDouble(1).toFloat(); x0 = minOf(x0, x); y0 = minOf(y0, y); x1 = maxOf(x1, x); y1 = maxOf(y1, y) } } }
                    if (x0 == Float.MAX_VALUE) continue
                    val src = if (pc.kind == "text") ((Core.util("clean", jo("text" to applyCorrections(pc.src), "words" to JSONArray(words), "autoMath" to autoMath)) as? JSONObject)?.optString("text") ?: pc.src) else pc.src
                    val bm = withContext(Dispatchers.Default) { inkBitmap(mine) }
                    val engineTex = if (pc.kind == "math") srcToLatex(src) else ""
                    val tex = if (pc.kind == "math") pc.tex.ifBlank { engineTex } else ""
                    // the other reading (layout engine vs formula model), offered as a one-tap alternative
                    val other = if (pc.kind != "math") "" else if (pc.tex.isNotBlank()) engineTex else pc.modelTex
                    val texAlts = if (other.isNotBlank() && !FormulaModel.same(other, tex)) listOf(other) else emptyList()
                    rows.add(ReviewRow(bm, x0, y0, y1, pc.kind, if (pc.kind == "text") src else "", tex, pc.alts.filter { it.isNotBlank() && it != src }.take(4), texAlts))
                }
                if (rows.isEmpty()) toast("Couldn't read that — try writing a little larger") else review = rows
            } catch (e: Exception) { toast(e.message ?: "Conversion failed") }
            busy = null
        }
    }

    /** Put the checked conversion on the page (replacing the lassoed ink unless "keep ink"). */
    fun applyReview(rows: List<ReviewRow>) {
        val items = JSONArray()
        for (r in rows) {
            if (r.skip) continue
            if (r.kind == "text") {
                if (r.text.isBlank()) continue
                val top = Math.floor((r.y0 + minOf(r.y1 - r.y0, LINE) * 0.5) / LINE) * LINE
                items.put(jo("id" to newItemId(), "type" to "text", "x" to r.x0.toDouble(), "y" to top, "w" to 0, "src" to r.text))
            } else {
                if (r.tex.isBlank()) continue
                items.put(jo("id" to newItemId(), "type" to "math", "x" to r.x0.toDouble(), "y" to r.y0.toDouble(), "w" to 0, "src" to latexToSrc(r.tex)))
            }
        }
        review = null
        if (items.length() > 0) { Core.call(h, "replaceSel", jo("items" to items, "keepInk" to keepInk)); ink.sync(); changed() }
        ink.clearSelection(); hasSel = false
    }

    /* ---------- media ---------- */

    fun importPdf(uri: Uri, asNewNote: Boolean) {
        busy = "Importing PDF…"
        lifecycleScope.launch {
            val dn = displayName(uri) ?: "document.pdf"
            if (asNewNote) { saveNow(); val p = store.vault.create(defaultFolder(), dn.removeSuffix(".pdf")); refreshList(); openNote(p) }
            val name = withContext(Dispatchers.IO) { store.importMedia(uri, "pdf", name = dn) }
            val info = if (name != null) withContext(Dispatchers.IO) { render.pdfInfo(store.media(name)) } else emptyList()
            busy = null
            if (name == null || info.isEmpty()) { toast("Couldn't open that PDF"); return@launch }
            op("addPdf", jo("pdf" to name, "pages" to JSONArray(info.map { JSONArray().put(it.first.toDouble()).put(it.second.toDouble()) }), "now" to System.currentTimeMillis(), "replaceBlank" to asNewNote))
            ink.sync(true)
            refreshMeta()
            toast("${info.size} page${if (info.size == 1) "" else "s"} added")
        }
    }
    fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) { null }

    fun addImage(uri: Uri) {
        val name = store.importMedia(uri, "jpg") ?: return toast("Couldn't add that picture")
        val (pg, x, y) = ink.visibleSpot()
        val w = minOf(360f, ink.pageSize(pg).first - x - MARGIN_R)
        Core.call(h, "upsertItem", jo("page" to pg, "item" to jo("id" to newItemId(), "type" to "image", "x" to x.toDouble(), "y" to y.toDouble(), "w" to w.toDouble(), "file" to name)))
        ink.sync(); changed()
    }

    fun addTable() {
        val (pg, x, y) = ink.visibleSpot()
        val cells = JSONArray(List(3) { JSONArray(List(3) { "" }) })
        editing = ItemEdit(pg, jo("id" to newItemId(), "type" to "table", "x" to x.toDouble(), "y" to (Math.floor(y / LINE.toDouble()) * LINE), "w" to 0,
            "cells" to cells, "cols" to JSONArray(listOf(140, 140, 140))))
    }

    fun startRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { micPerm.launch(Manifest.permission.RECORD_AUDIO); return }
        stopPlayback()
        val f = voice.start() ?: return toast("Couldn't start recording")
        val idx = (Core.call(h, "addRecording", jo("file" to f, "ms" to 0, "created" to System.currentTimeMillis())) as? Double)?.toInt() ?: 0
        voice.bind(idx)
        recMs = 0
        changed()
        lifecycleScope.launch { while (voice.recording) { recMs = voice.elapsed(); delay(250) }; recMs = -1 }
    }
    fun stopRecording() {
        val idx = voice.recIndex
        val ms = voice.stop()
        if (h != 0L && idx >= 0) { Core.call(h, "setRecordingLength", jo("index" to idx, "ms" to ms)); changed() }
        recMs = -1
    }
    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startRecording() else toast("Microphone permission is needed to record") }

    fun playRecording(idx: Int, from: Long = 0L) {
        val r = recordings.getOrNull(idx) ?: return
        if (!voice.play(idx, r.first, from) { playIdx = -1; ink.playRec = -1; ink.invalidate() }) return toast("Couldn't play that recording")
        playIdx = idx; ink.playRec = idx; playLen = voice.duration().coerceAtLeast(1)
        lifecycleScope.launch { while (voice.playing == idx) { playPos = voice.position(); ink.playMs = playPos.toFloat(); delay(80) } }
    }
    fun stopPlayback() { voice.stopPlay(); playIdx = -1; ink.playRec = -1; ink.invalidate() }

    /* ---------- files ---------- */

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::addImage) }
    private val pickPdfNew = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> importPdf(u, true) } }
    val pickPdfPicture = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> pdfForPicture(u) } }
    private val pickPdfHere = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> importPdf(u, false) } }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@registerForActivityResult
        busy = "Restoring…"
        lifecycleScope.launch {
            val n = withContext(Dispatchers.IO) {
                try {
                    val zip = contentResolver.getType(u)?.contains("zip") == true || (displayName(u) ?: "").endsWith(".zip")
                    if (zip) store.importZip(contentResolver.openInputStream(u)!!) else store.importBackup(contentResolver.openInputStream(u)!!.bufferedReader().readText())
                } catch (e: Exception) { -1 }
            }
            busy = null; refreshList()
            toast(if (n < 0) "That isn't an InkNotes backup" else "Imported $n note${if (n == 1) "" else "s"}")
        }
    }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u ->
        if (u != null) { busy = "Saving backup…"; lifecycleScope.launch { withContext(Dispatchers.IO) { contentResolver.openOutputStream(u)?.use { store.exportZip(it) } }; busy = null; toast("Backup saved") } }
    }
    private var pendingPdf: File? = null
    private val savePdf = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        val f = pendingPdf; pendingPdf = null
        if (u != null && f != null) lifecycleScope.launch(Dispatchers.IO) { contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } } }
    }

    private var pendingTraining: String? = null
    private val saveTraining = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        val data = pendingTraining; pendingTraining = null
        if (u != null && data != null) lifecycleScope.launch(Dispatchers.IO) { contentResolver.openOutputStream(u)?.use { it.write(data.toByteArray()) } }
    }
    fun exportTraining() {
        if (store.trainingCount() == 0) return toast("Nothing recorded yet — do some training first")
        pendingTraining = store.exportTraining()
        saveTraining.launch("InkNotes-training-${java.text.SimpleDateFormat("yyyy-MM-dd-HHmm").format(Date())}.json")
    }
    private val pickTrainingSet = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@registerForActivityResult
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) { try { store.importTrainingSet(contentResolver.openInputStream(u)!!.bufferedReader().readText()) } catch (e: Exception) { "That isn't an InkNotes training set" } }
            toast(msg)
        }
    }
    fun importTraining() = pickTrainingSet.launch(arrayOf("application/json", "*/*"))

    fun pickPdfNewPublic() = pickPdfNew.launch(arrayOf("application/pdf"))
    fun restorePublic() = pickBackup.launch(arrayOf("application/zip", "application/json", "*/*"))

    fun backup() { saveNow(); saveBackup.launch("InkNotes-backup-${java.text.SimpleDateFormat("yyyy-MM-dd").format(Date())}.zip") }

    fun pdfFile(): File? = try {
        saveNow()
        val dir = File(cacheDir, "share").apply { mkdirs() }
        val f = File(dir, (title.ifBlank { "Note" }).replace(Regex("[^A-Za-z0-9 _-]"), "") + ".pdf")
        exportPdf(ink, f); f
    } catch (e: Exception) { toast("Export failed: ${e.message}"); null }

    fun sharePdf() {
        val f = pdfFile() ?: return
        val uri = FileProvider.getUriForFile(this, "com.netadmindave.inknotes2.files", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share PDF"))
    }
    fun savePdfAs() { pendingPdf = pdfFile() ?: return; savePdf.launch(pendingPdf!!.name) }

    fun shareText() {
        val out = StringBuilder()
        if (title.isNotBlank()) out.append("# ").append(title).append("\n\n")
        for (i in 0 until pageCount) {
            val items = (Core.call(h, "page", jo("page" to i)) as? JSONObject)?.optJSONArray("items") ?: continue
            val list = (0 until items.length()).map { items.getJSONObject(it) }.sortedWith(compareBy({ it.optDouble("y") }, { it.optDouble("x") }))
            for (it in list) when (it.optString("type")) {
                "text" -> out.append(it.optString("src")).append("\n\n")
                "math" -> out.append("$$").append(Core.tex(it.optString("src"))).append("$$\n\n")
                "table" -> { val c = it.optJSONArray("cells") ?: JSONArray(); for (r in 0 until c.length()) { val row = c.getJSONArray(r); out.append("| ").append((0 until row.length()).joinToString(" | ") { k -> row.optString(k) }).append(" |\n"); if (r == 0) out.append("|").append(" --- |".repeat(row.length())).append("\n") }; out.append("\n") }
            }
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, out.toString().trim()), "Share text"))
    }

    fun tidyAllText() {
        var n = 0
        val words = JSONArray(store.userWords.toList())
        for (i in 0 until pageCount) {
            val items = (Core.call(h, "page", jo("page" to i)) as? JSONObject)?.optJSONArray("items") ?: continue
            for (k in 0 until items.length()) {
                val it = items.getJSONObject(k)
                if (it.optString("type") != "text") continue
                val r = Core.util("clean", jo("text" to it.optString("src"), "words" to words, "autoMath" to autoMath)) as? JSONObject ?: continue
                if (r.optString("text") != it.optString("src")) { it.put("src", r.optString("text")); Core.call(h, "upsertItem", jo("page" to i, "item" to it, "noCommit" to true)); n++ }
            }
        }
        Core.call(h, "commit")
        val s = (Core.call(h, "smoothAll") as? Double)?.toInt() ?: 0
        ink.sync(); changed()
        toast(if (n == 0 && s == 0) "Already tidy" else "Tidied $n text box${if (n == 1) "" else "es"}" + if (s > 0) " · smoothed handwriting" else "")
    }

    /* ================= UI ================= */

    @Composable
    fun Root() {
        BoxWithConstraints(Modifier.fillMaxSize().background(Desk).systemBarsPadding()) {
            narrow = maxWidth < 720.dp
            Row(Modifier.fillMaxSize()) {
                if (drawer && !narrow) Sidebar()
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    TopBar()
                    ToolBar()
                    FieldsPanel()
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        AndroidView(factory = { ink }, modifier = Modifier.fillMaxSize().clipToBounds())
                        if (hasSel) SelectionBar(Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                        Column(Modifier.align(Alignment.BottomCenter).padding(10.dp)) {
                            voiceText?.let { VoiceBar(it) }
                            if (recMs >= 0) RecordBar()
                            if (playIdx >= 0) PlayBar()
                        }
                        busy?.let { Surface(Modifier.align(Alignment.Center), shape = RoundedCornerShape(12.dp), tonalElevation = 6.dp, shadowElevation = 6.dp) {
                            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(it) } } }
                    }
                }
            }
            // phone: the side panel slides over the page; tap outside to close
            if (drawer && narrow) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { drawer = false; store.set("drawer", false) })
                Surface(shadowElevation = 12.dp) { Sidebar() }
            }
            if (showManual) ManualDialog()
            update?.let { UpdateDialog(it) }
            editing?.let { ItemEditor(it) }
            if (training) Trainer()
            if (pdfChooser) PdfChooser()
            pdfPick?.let { PdfPagePicker(it) }
            cropping?.let { CropDialog(it) }
            review?.let { ReviewDialog(it) }
            if (styling) StyleDialog()
            if (settings) Settings()
            showViews?.let { ViewsDialog(it) }
            if (showCalendar) CalendarDialog()
            if (showHistory) HistoryDialog()
            if (showNew) NewPageDialog()
            if (moving) MoveDialog()
            preview?.let { FilePreview(it) }
            if (askModel) AlertDialog(onDismissRequest = { askModel = false },
                title = { Text("Handwriting model") },
                text = { Text(when (Recognizer.state) { "unavailable" -> "Handwriting recognition isn't available on this device."; "downloading" -> "Downloading… try again in a moment."; else -> "Converting handwriting needs Google's on-device English model (about 20 MB, downloaded once, then works offline). Download it now?" }) },
                confirmButton = { TextButton(onClick = { askModel = false; lifecycleScope.launch { toast("Downloading handwriting model…"); toast(if (Recognizer.download()) "Model ready" else "Download failed — check the connection") } }) { Text("Download") } },
                dismissButton = { TextButton(onClick = { askModel = false }) { Text("Not now") } })
        }
    }

    @Composable
    fun TopBar() {
        var insert by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { drawer = !drawer; store.set("drawer", drawer) }) { Icon(Icons.Filled.Menu, "Notes") }
            var t by remember(notePath) { mutableStateOf(title) }
            BasicTextField(t, { t = it; Core.call(h, "title", jo("title" to it)); changed() }, Modifier.weight(1f).padding(horizontal = 6.dp),
                singleLine = true, textStyle = TextStyle(fontFamily = Hand, fontSize = 28.sp, color = InkC),
                decorationBox = { inner -> Box { if (t.isEmpty()) Text("Title", fontFamily = Hand, fontSize = 28.sp, color = Color(0xFFB8B1A0)); inner() } })
            IconButton(onClick = { op("undo"); ink.refreshSelection() }, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
            IconButton(onClick = { op("redo"); ink.refreshSelection() }, enabled = canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
            Text("${pageNo + 1}/$pageCount", fontSize = 13.sp, color = Color(0xFF7A7263), modifier = Modifier.padding(horizontal = 6.dp))
            IconButton(onClick = { if (recMs >= 0) stopRecording() else startRecording() }) {
                Icon(if (recMs >= 0) Icons.Filled.Stop else Icons.Filled.Mic, "Record", tint = if (recMs >= 0) Color(0xFFDC2626) else LocalContentColor.current)
            }
            Box {
                IconButton(onClick = { insert = true }) { Icon(Icons.Filled.AddCircleOutline, "Insert") }
                DropdownMenu(insert, { insert = false }) {
                    DropdownMenuItem(text = { Text("Text box") }, onClick = { insert = false; val (p, x, y) = ink.visibleSpot(); ink.onPlaceText(p, x, y) })
                    DropdownMenuItem(text = { Text("Formula") }, onClick = { insert = false; val (p, x, y) = ink.visibleSpot(); editing = ItemEdit(p, jo("id" to newItemId(), "type" to "math", "x" to x.toDouble(), "y" to y.toDouble(), "w" to 0, "src" to "")) })
                    DropdownMenuItem(text = { Text("Table") }, onClick = { insert = false; addTable() })
                    DropdownMenuItem(text = { Text("Picture") }, onClick = { insert = false; pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                    DropdownMenuItem(text = { Text("Question from PDF (one page, crop)") }, onClick = { insert = false; startPdfQuestion() })
                    DropdownMenuItem(text = { Text("PDF pages to write on") }, onClick = { insert = false; pickPdfHere.launch(arrayOf("application/pdf")) })
                    DropdownMenuItem(text = { Text("Voice recording (synced to ink)") }, onClick = { insert = false; startRecording() })
                    DropdownMenuItem(text = { Text("Voice note (speech to text)") }, onClick = { insert = false; startVoiceNote() })
                    DropdownMenuItem(text = { Text("Timestamp") }, onClick = { insert = false; stampAt() })
                    DropdownMenuItem(text = { Text("Attach file (CSV, data, any file)") }, onClick = { insert = false; pickAttachment.launch(arrayOf("*/*")) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("New page after this one") }, onClick = { insert = false; op("addPage", jo("at" to pageNo + 1, "now" to System.currentTimeMillis())); ink.scrollToPage(pageNo + 1) })
                    DropdownMenuItem(text = { Text("New page at the end") }, onClick = { insert = false; op("addPage", jo("at" to 9999, "now" to System.currentTimeMillis())); ink.scrollToPage(pageCount - 1) })
                }
            }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("📖 Manual") }, onClick = { more = false; showManual = true })
                    DropdownMenuItem(text = { Text("Check for updates") }, onClick = { more = false; checkForUpdates(manual = true) })
                    DropdownMenuItem(text = { Text("Edit history…") }, onClick = { more = false; saveNow(); showHistory = true })
                    DropdownMenuItem(text = { Text("Move to folder…") }, onClick = { more = false; moving = true })
                    DropdownMenuItem(text = { Text(if (fieldsOpen) "Hide details" else "Show details (fields, tags)") }, onClick = { more = false; fieldsOpen = !fieldsOpen; store.set("fieldsOpen", fieldsOpen) })
                    DropdownMenuItem(text = { Text("Send to AI / share as Markdown") }, onClick = { more = false; sendToAi() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Tidy text & smooth handwriting") }, onClick = { more = false; tidyAllText() })
                    DropdownMenuItem(text = { Text("Select everything on this page") }, onClick = { more = false; tool = "lasso"; pushTool(); Core.call(h, "selectAll", jo("page" to pageNo)); ink.refreshSelection() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Share as PDF") }, onClick = { more = false; sharePdf() })
                    DropdownMenuItem(text = { Text("Save PDF to…") }, onClick = { more = false; savePdfAs() })
                    DropdownMenuItem(text = { Text("Share converted text") }, onClick = { more = false; shareText() })
                    HorizontalDivider()
                    for ((k, l) in listOf("lined" to "Lined paper", "grid" to "Grid paper", "dot" to "Dotted paper", "plain" to "Plain paper"))
                        DropdownMenuItem(text = { Text(l) }, onClick = { more = false; op("paper", jo("paper" to k)); store.set("paper", k); ink.sync(true) })
                    for ((k, l) in listOf("letter" to "Letter 8.5×11", "a4" to "A4"))
                        DropdownMenuItem(text = { Text(l) }, onClick = { more = false; op("size", jo("size" to k)); store.set("size", k); ink.sync(true) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Move page up") }, enabled = pageNo > 0, onClick = { more = false; op("movePage", jo("from" to pageNo, "to" to pageNo - 1)); ink.sync(true); ink.scrollToPage(pageNo - 1) })
                    DropdownMenuItem(text = { Text("Move page down") }, enabled = pageNo < pageCount - 1, onClick = { more = false; op("movePage", jo("from" to pageNo, "to" to pageNo + 1)); ink.sync(true); ink.scrollToPage(pageNo + 1) })
                    DropdownMenuItem(text = { Text("Delete this page", color = Color(0xFFB91C1C)) }, enabled = pageCount > 1, onClick = { more = false; op("removePage", jo("page" to pageNo)); ink.sync(true) })
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun ToolBar() {
        var sizePop by remember { mutableStateOf(false) }
        var eraserPop by remember { mutableStateOf(false) }
        var lassoPop by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            val tools = listOf("pen" to "✒️", "pencil" to "✏️", "hl" to "🖍️", "eraser" to "🧽", "lasso" to (if (lassoRect) "⬚" else "➰"), "text" to "🅣")
            for ((k, g) in tools.filter { it.first !in toolbarHidden || tool == it.first }) {
                Box {
                    ToolChip(g, tool == k) {
                        if (tool == k && k == "eraser") eraserPop = true
                        else if (tool == k && k == "lasso") lassoPop = true
                        else if (tool == k && k in listOf("pen", "pencil", "hl")) sizePop = true
                        else { tool = k; pushTool() }
                    }
                    if (k == "lasso") DropdownMenu(lassoPop, { lassoPop = false }) {
                        Text("Select with", Modifier.padding(horizontal = 12.dp), fontSize = 13.sp)
                        Row(Modifier.padding(8.dp)) {
                            FilterChip(!lassoRect, { lassoRect = false; pushTool(); lassoPop = false }, { Text("➰ Free-form") }, Modifier.padding(2.dp))
                            FilterChip(lassoRect, { lassoRect = true; pushTool(); lassoPop = false }, { Text("⬚ Rectangle") }, Modifier.padding(2.dp))
                        }
                    }
                    if (k == "eraser") DropdownMenu(eraserPop, { eraserPop = false }) {
                        Row(Modifier.padding(8.dp)) { for ((r, l) in ERASER_SIZES) FilterChip(eraserSize == r, { eraserSize = r; pushTool() }, { Text(l) }, Modifier.padding(2.dp)) }
                        Row(Modifier.padding(8.dp)) {
                            FilterChip(!eraserWhole, { eraserWhole = false; pushTool() }, { Text("Erase under pen") }, Modifier.padding(2.dp))
                            FilterChip(eraserWhole, { eraserWhole = true; pushTool() }, { Text("Whole strokes") }, Modifier.padding(2.dp))
                        }
                    }
                    if (k == tool && k in listOf("pen", "pencil", "hl")) DropdownMenu(sizePop, { sizePop = false }) {
                        Column(Modifier.width(400.dp).padding(12.dp)) {
                            Text("Thickness ${"%.1f".format(size)}")
                            Slider(size, { size = (Math.round(it * 4) / 4f) }, valueRange = 0.5f..12f, onValueChangeFinished = { pushTool() })
                            FlowRow { for (s in listOf(0.75f, 1f, 1.5f, 2.5f, 4f, 7f)) FilterChip(size == s, { size = s; pushTool() }, { Text("$s") }, Modifier.padding(2.dp)) }
                            Text("Line", Modifier.padding(top = 8.dp))
                            Row {
                                for ((d, l) in listOf("" to "Solid", "dash" to "Dashed", "dot" to "Dotted")) FilterChip(dash == d, { dash = d; pushTool() }, { Text(l) }, Modifier.padding(2.dp))
                            }
                        }
                    }
                }
            }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 6.dp))
            if ("colors" !in toolbarHidden) for (c in COLORS) {
                val col = Color(android.graphics.Color.parseColor(c))
                Box(Modifier.padding(3.dp).size(if (color == c) 30.dp else 24.dp).clip(CircleShape).background(col)
                    .border(if (color == c) 3.dp else 0.dp, Color.White, CircleShape).clickable {
                        color = c; if (tool !in listOf("pen", "pencil", "hl")) tool = "pen"; pushTool()
                        if (hasSel) op("recolorSel", jo("color" to c))
                    })
            }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 6.dp))
            if ("shapes" !in toolbarHidden) ToolChip("◇ Shapes", shapes) { shapes = !shapes; pushTool(); toast(if (shapes) "Lines and shapes straighten automatically (or pause at the end of a stroke)" else "Pause at the end of a stroke to straighten it") }
            if ("finger" !in toolbarHidden) ToolChip("☝ Finger draws", fingerDraws) { fingerDraws = !fingerDraws; ink.fingerDraws = fingerDraws; store.set("fingerDraws", fingerDraws) }
            if ("scroll" !in toolbarHidden) ToolChip(if (lock) "🔒 2-finger scroll" else "🔓 1-finger scroll", lock) { lock = !lock; ink.lock = lock; store.set("lock", lock) }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 6.dp))
            QuickActions()
            if (recordings.isNotEmpty()) {
                VerticalDivider(Modifier.height(28.dp).padding(horizontal = 6.dp))
                recordings.forEachIndexed { i, r ->
                    ToolChip("▶ ${i + 1} · ${fmt(r.second)}", playIdx == i) { if (playIdx == i) stopPlayback() else playRecording(i) }
                }
            }
        }
    }

    @Composable
    fun ToolChip(label: String, on: Boolean, onClick: () -> Unit) {
        Box(Modifier.padding(2.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color(0xFFDCCFEA) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp)) { Text(label, fontSize = 16.sp) }
    }

    @Composable
    fun SelectionBar(m: Modifier) {
        var conv by remember { mutableStateOf(false) }
        Surface(m, shape = RoundedCornerShape(14.dp), shadowElevation = 8.dp, tonalElevation = 2.dp) {
            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    TextButton(onClick = { conv = true }) { Text("⇄ Convert") }
                    DropdownMenu(conv, { conv = false }) {
                        DropdownMenuItem(text = { Text("Auto (text + formulas)") }, onClick = { conv = false; convert("auto") })
                        DropdownMenuItem(text = { Text("Text") }, onClick = { conv = false; convert("text") })
                        DropdownMenuItem(text = { Text("Formula") }, onClick = { conv = false; convert("math") })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { keepInk = !keepInk }.padding(horizontal = 4.dp)) {
                    Checkbox(keepInk, { keepInk = it }); Text("Keep ink", fontSize = 13.sp)
                }
                TextButton(onClick = { op("smoothSel"); ink.refreshSelection() }) { Text("Smooth") }
                val sel = (Core.call(h, "meta") as? JSONObject)?.optJSONObject("sel")
                val oneItem = sel?.optJSONArray("items")?.takeIf { it.length() == 1 && sel.optInt("strokes") == 0 }?.getString(0)
                if (oneItem != null) TextButton(onClick = { ink.onItemTap(sel.optInt("page"), oneItem) }) { Text("Edit") }
                if ((sel?.optJSONArray("items")?.length() ?: 0) > 0) TextButton(onClick = { styling = true }) { Text("Aa Text style") }
                TextButton(onClick = { op("deleteSel"); ink.refreshSelection() }) { Text("Delete", color = Color(0xFFB91C1C)) }
                IconButton(onClick = { ink.clearSelection() }) { Icon(Icons.Filled.Close, "Done") }
            }
        }
    }

    fun fmt(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    @Composable
    fun RecordBar() {
        Surface(shape = RoundedCornerShape(24.dp), color = Color(0xFFFEE2E2), shadowElevation = 4.dp) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFDC2626)))
                Text("  Recording ${fmt(recMs)} — what you write now is synced to the audio", fontSize = 14.sp)
                TextButton(onClick = { stopRecording() }) { Text("Stop") }
            }
        }
    }

    @Composable
    fun PlayBar() {
        Surface(shape = RoundedCornerShape(24.dp), shadowElevation = 4.dp) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp).widthIn(max = 560.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { voice.pause() }) { Icon(if (voice.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, "Pause") }
                Text(fmt(playPos), fontSize = 13.sp)
                Slider(playPos.toFloat().coerceIn(0f, playLen.toFloat()), { playPos = it.toLong(); voice.seek(it.toLong()); ink.playMs = it }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..playLen.toFloat())
                Text(fmt(playLen), fontSize = 13.sp)
                IconButton(onClick = { stopPlayback() }) { Icon(Icons.Filled.Close, "Stop") }
            }
        }
    }

    @Composable
    fun ItemEditor(e: ItemEdit) {
        val kind0 = e.item.optString("type")
        var kind by remember(e) { mutableStateOf(kind0) }
        var src by remember(e) { mutableStateOf(e.item.optString("src")) }
        var cells by remember(e) {
            val a = e.item.optJSONArray("cells")
            val init: List<List<String>> = if (a == null) emptyList() else List(a.length()) { r -> val row = a.getJSONArray(r); List(row.length()) { k -> row.optString(k) } }
            mutableStateOf(init)
        }
        var unknown by remember(e) { mutableStateOf(mapOf<String, List<String>>()) }
        var tstyle by remember(e) { mutableStateOf(e.item.optJSONObject("style") ?: JSONObject()) }
        val isNew = Core.call(h, "page", jo("page" to e.page)).let { p -> (p as? JSONObject)?.optJSONArray("items")?.let { a -> (0 until a.length()).none { a.getJSONObject(it).optString("id") == e.item.optString("id") } } ?: true }
        fun close() { editing = null }
        fun save() {
            val it = JSONObject(e.item.toString())
            it.put("type", kind)
            if (kind == "table") it.put("cells", JSONArray(cells.map { r -> JSONArray(r) })).put("cols", JSONArray(List(cells.firstOrNull()?.size ?: 0) { k -> e.item.optJSONArray("cols")?.optDouble(k, 140.0) ?: 140.0 }))
            else it.put("src", src)
            if (kind == "text") { if (tstyle.length() > 0) it.put("style", tstyle) else it.remove("style") }
            if (kind != "table" && kind != "image" && (src.isBlank() || (kind == "math" && srcToLatex(src).isBlank()))) { if (!isNew) op("removeItem", jo("id" to it.optString("id"))) }
            else { Core.call(h, "upsertItem", jo("page" to e.page, "item" to it)); ink.sync(); changed() }
            close()
        }
        Dialog(onDismissRequest = { save() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.widthIn(max = 720.dp).fillMaxWidth(0.92f), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                    if (kind == "text" || kind == "math") Row {
                        FilterChip(kind == "text", { if (kind == "math") src = src.removePrefix("\\[").removeSuffix("\\]"); kind = "text" }, { Text("Text") }, Modifier.padding(end = 6.dp))
                        FilterChip(kind == "math", { kind = "math" }, { Text("Formula") })
                    }
                    when (kind) {
                        "table" -> {
                            cells.forEachIndexed { r, row ->
                                Row {
                                    row.forEachIndexed { k, v ->
                                        OutlinedTextField(v, { nv -> cells = cells.mapIndexed { rr, rw -> if (rr == r) rw.mapIndexed { kk, x -> if (kk == k) nv else x } else rw } },
                                            Modifier.weight(1f).padding(2.dp), textStyle = TextStyle(fontFamily = Hand, fontSize = 20.sp))
                                    }
                                }
                            }
                            Row {
                                TextButton(onClick = { cells = cells + listOf(List(cells.firstOrNull()?.size ?: 1) { "" }) }) { Text("+ Row") }
                                TextButton(onClick = { cells = cells.map { it + "" } }) { Text("+ Column") }
                                TextButton(onClick = { if (cells.size > 1) cells = cells.dropLast(1) }) { Text("− Row") }
                                TextButton(onClick = { if ((cells.firstOrNull()?.size ?: 0) > 1) cells = cells.map { it.dropLast(1) } }) { Text("− Column") }
                            }
                        }
                        "image" -> Text("Picture — drag it with the lasso to move it.", Modifier.padding(8.dp))
                        else -> {
                            if (kind == "math") {
                                val start = remember(e, kind) { srcToLatex(src) }
                                MathField(start, Modifier.fillMaxWidth().height(430.dp)) { t -> src = latexToSrc(t) }
                            } else {
                                OutlinedTextField(src, { src = it; unknown = emptyMap() }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
                                    textStyle = TextStyle(fontFamily = Hand, fontSize = 24.sp),
                                    placeholder = { Text("Type here — formulas like x^2 + 1 = y render as math") })
                                if (src.isNotBlank()) MathPreview(src, false, tstyle)
                                TextStyleBar(tstyle) { tstyle = it }
                            }
                            if (kind == "text") Row {
                                TextButton(onClick = {
                                    val r = Core.util("clean", jo("text" to src, "words" to JSONArray(store.userWords.toList()), "autoMath" to autoMath)) as? JSONObject
                                    if (r != null) {
                                        src = r.optString("text")
                                        val u = r.optJSONObject("unknown")
                                        unknown = u?.keys()?.asSequence()?.associate { k -> k to (u.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } }) } ?: emptyMap()
                                        toast(if ((r.optJSONArray("changes")?.length() ?: 0) == 0) "Looks tidy" else "Tidied")
                                    }
                                }) { Text("Clean up") }
                            }
                            for ((w, sug) in unknown) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("“$w”: ", fontSize = 14.sp)
                                for (s in sug) TextButton(onClick = { src = src.replace(Regex("\\b${Regex.escape(w)}\\b"), s); unknown = unknown - w }) { Text(s) }
                                TextButton(onClick = { store.userWords = store.userWords + w.lowercase(); unknown = unknown - w; ink.relayoutItems() }) { Text("Add to dictionary") }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        if (!isNew) TextButton(onClick = { op("removeItem", jo("id" to e.item.optString("id"))); close() }) { Text("Delete", color = Color(0xFFB91C1C)) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { close() }) { Text("Cancel") }
                        Button(onClick = { save() }) { Text("Done") }
                    }
                }
            }
        }
    }

    @Composable
    fun MathPreview(src: String, math: Boolean, style: JSONObject? = null) {
        if (math) TexImage(src, 28f, Modifier.fillMaxWidth().padding(vertical = 8.dp).background(Paper))
        else {
            val bm = remember(src, style.toString()) {
                val l = render.layoutText(src, 900f, tstyle = style)
                val b = android.graphics.Bitmap.createBitmap(maxOf(1, l.w.toInt() + 8), maxOf(1, l.h.toInt() + 8), android.graphics.Bitmap.Config.ARGB_8888)
                l.draw(android.graphics.Canvas(b)); b.asImageBitmap()
            }
            androidx.compose.foundation.Image(bm, null, Modifier.fillMaxWidth().padding(vertical = 8.dp).background(Paper),
                contentScale = androidx.compose.ui.layout.ContentScale.Inside, alignment = Alignment.CenterStart)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun MathKeys(onKey: (String) -> Unit) {
        val keys = listOf("^" to "^", "_" to "_", "frac" to "()/()", "√" to "sqrt()", "∫" to "int_()^() ", "∑" to "sum_()^() ", "∞" to "oo", "π" to "pi",
            "θ" to "theta", "α" to "alpha", "β" to "beta", "λ" to "lambda", "μ" to "mu", "Δ" to "Delta", "∂" to "del", "±" to "+-", "×" to "xx", "÷" to "-:",
            "≤" to "<=", "≥" to ">=", "≠" to "!=", "≈" to "~~", "→" to "->", "°" to "deg")
        FlowRow { for ((l, v) in keys) OutlinedButton(onClick = { onKey(v) }, Modifier.padding(2.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(l) } }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Settings() {
        Dialog(onDismissRequest = { settings = false }) {
            Surface(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                    Text("Settings", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Handwriting font", Modifier.padding(top = 12.dp))
                    FlowRow {
                        for ((k, l, f) in listOf(Triple("caveat", "Caveat", R.font.caveat), Triple("kalam", "Kalam", R.font.kalam), Triple("patrick", "Patrick Hand", R.font.patrick_hand), Triple("shadows", "Shadows", R.font.shadows)))
                            FilterChip(font == k, { font = k; render.font = k; store.set("font", k); ink.relayoutItems() }, { Text(l, fontFamily = FontFamily(Font(f)), fontSize = 18.sp) }, Modifier.padding(2.dp))
                    }
                    Text("Text size ${(textScale * 100).toInt()}%", Modifier.padding(top = 12.dp))
                    Slider(textScale, { textScale = it }, valueRange = 0.5f..1.3f, onValueChangeFinished = { render.textScale = textScale; store.set("textScale", textScale); ink.relayoutItems() })
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(autoMath, { autoMath = it; render.autoMath = it; store.set("autoMath", it); ink.relayoutItems() }); Text("  Show formulas inside text as math") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(pdfAsPicture, { pdfAsPicture = it; store.set("pdfAsPicture", it) }); Text("  Import PDF asks for one page and adds it as a croppable picture") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(whitePaper, { whitePaper = it; ink.whitePaper = it; store.set("whitePaper", it); ink.invalidate() }); Text("  White paper") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(fingerDraws, { fingerDraws = it; ink.fingerDraws = it; store.set("fingerDraws", it) }); Text("  Finger writes (for phones)") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(lock, { lock = it; ink.lock = it; store.set("lock", it) }); Text("  Two fingers to move the page") }
                    CloudSettings()
                    ToolbarSettings()
                    Text("Handwriting model: " + when (Recognizer.state) { "ready" -> "ready (offline)"; "missing" -> "not downloaded"; "downloading" -> "downloading…"; "unavailable" -> "unavailable"; else -> "checking" }, Modifier.padding(top = 12.dp))
                    if (Recognizer.state == "missing") TextButton(onClick = { lifecycleScope.launch { toast(if (Recognizer.download()) "Model ready" else "Download failed") } }) { Text("Download now") }
                    Text("Personal dictionary: ${store.userWords.size} words", Modifier.padding(top = 8.dp), fontSize = 13.sp)
                    Text("InkNotes · Rust engine + native UI", Modifier.padding(top = 12.dp), fontSize = 12.sp, color = Color(0xFF8A8A8A))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Button(onClick = { settings = false }) { Text("Done") } }
                }
            }
        }
    }
}
