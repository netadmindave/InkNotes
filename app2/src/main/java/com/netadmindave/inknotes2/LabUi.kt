package com.netadmindave.inknotes2

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** A typed field: key, value, editor type ("", "multiline", "date", "choice:a|b|c"). */
data class FieldV(val k: String, val v: String, val t: String)

private val Muted = Color(0xFF7A7263)
private val Side = Color(0xFFF3EEE2)
private val Picked = Color(0xFFE6DCC6)

fun kindLabel(kind: String) = when (kind) { "day" -> "Lab day"; "experiment" -> "Experiment"; "homework" -> "Homework"; "paper" -> "Paper"; else -> "" }
fun typeLabel(type: String) = when (type) { "lab" -> "Lab journal"; "homework" -> "Homework"; "papers" -> "Papers"; "templates" -> "Templates"; else -> "Notes" }
fun typeIcon(type: String) = when (type) { "lab" -> "🧪"; "homework" -> "📐"; "papers" -> "📄"; "templates" -> "📋"; else -> "📓" }

/* =============================================================== sidebar */

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MainActivity.Sidebar() {
    var menuFor by remember { mutableStateOf<String?>(null) }
    var folderMenu by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    // full search (text, fields, handwriting read while charging, paper details), debounced
    LaunchedEffect(search) {
        val q = search.trim()
        if (q.isEmpty()) { hits = null; return@LaunchedEffect }
        delay(250)
        hits = withContext(Dispatchers.IO) { store.vault.search(q) }
    }
    Column(Modifier.width(300.dp).fillMaxHeight().background(Side).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("InkNotes", fontFamily = Hand, fontSize = 32.sp, color = Accent)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { syncNow() }) {
                if (syncing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(if (store.cloud.ok) Icons.Filled.CloudSync else Icons.Filled.CloudOff, "Sync with Nextcloud", tint = if (syncMsg.startsWith("Offline") || syncMsg.contains("refused")) Color(0xFFB45309) else LocalContentColor.current)
            }
            IconButton(onClick = { showNew = true }) { Icon(Icons.Filled.Add, "New page") }
        }
        if (store.cloud.ok && syncMsg.isNotBlank()) Text(syncMsg, fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(onClick = { openToday() }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("🧪 Today's lab page", fontSize = 13.sp) }
            OutlinedButton(onClick = { showCalendar = true }, contentPadding = PaddingValues(horizontal = 10.dp)) { Icon(Icons.Filled.CalendarMonth, "Lab calendar", Modifier.size(18.dp)) }
        }
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search everything") }, singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Filled.Close, "Clear") } })
        Spacer(Modifier.height(6.dp))
        val h0 = hits
        if (h0 != null) {
            Text(if (h0.isEmpty()) "Nothing found" else "${h0.size} found", fontSize = 12.sp, color = Muted)
            LazyColumn(Modifier.weight(1f)) {
                items(h0, key = { it.entry.path }) { hit ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hit.entry.path == notePath) Picked else Color.Transparent)
                        .clickable { openNote(hit.entry.path) }.padding(8.dp)) {
                        Text(hit.entry.title.ifBlank { hit.entry.path.substringAfterLast('/') }, fontFamily = Hand, fontSize = 20.sp, color = InkC, maxLines = 1)
                        Text(hit.entry.path.substringBeforeLast('/'), fontSize = 11.sp, color = Muted, maxLines = 1)
                        Text(hit.snippet, fontSize = 12.sp, color = Color(0xFF4A4438), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            // folders
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                FolderRow("🕘", "Recent", folder == ".recent", 0) { folder = ".recent"; store.set("folder", folder) }
                for (f in folders) {
                    Box {
                        FolderRow(if (f.depth == 0) typeIcon(f.type) else "📁", f.name, folder == f.path, f.depth,
                            onLong = { folderMenu = f.path }) { folder = f.path; store.set("folder", folder) }
                        DropdownMenu(folderMenu == f.path, { folderMenu = null }) {
                            DropdownMenuItem(text = { Text("New page here") }, onClick = { folderMenu = null; newNote(f.path) })
                            DropdownMenuItem(text = { Text("New folder inside") }, onClick = { folderMenu = null; newFolder = f.path + "/" })
                            if (f.depth == 0) {
                                HorizontalDivider()
                                Text("Notebook type", Modifier.padding(horizontal = 12.dp), fontSize = 12.sp, color = Muted)
                                for (t in listOf("general", "homework", "lab", "papers", "templates"))
                                    DropdownMenuItem(text = { Text((if (f.type == t) "✓ " else "   ") + typeLabel(t)) }, onClick = { folderMenu = null; store.vault.setNotebookType(f.path, t); refreshList(); requestSync() })
                            }
                            if (notes.none { it.path.startsWith(f.path + "/") }) {
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Delete empty folder", color = Color(0xFFB91C1C)) }, onClick = { folderMenu = null; store.vault.dir(f.path).deleteRecursively(); if (folder == f.path) folder = ".recent"; refreshList(); requestSync() })
                            }
                        }
                    }
                }
                TextButton(onClick = { newFolder = "" }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+ Notebook or folder", fontSize = 13.sp) }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            val list = if (folder == ".recent") notes.sortedByDescending { it.updated }.take(60)
                       else notes.filter { it.folder == folder }.sortedWith(compareByDescending<NoteEntry> { it.pinned }.thenByDescending { it.updated })
            LazyColumn(Modifier.weight(1f)) {
                if (list.isEmpty()) item { Text("No pages here yet — tap + to make one", Modifier.padding(10.dp), fontSize = 13.sp, color = Muted) }
                items(list, key = { it.path }) { n ->
                    Box {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (n.path == notePath) Picked else Color.Transparent)
                            .combinedClickable(onClick = { openNote(n.path) }, onLongClick = { menuFor = n.path }).padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (n.pinned) Text("📌 ", fontSize = 12.sp)
                                Text(n.title.ifBlank { n.path.substringAfterLast('/') }, fontFamily = Hand, fontSize = 21.sp, color = InkC, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val sub = when (n.kind) {
                                "experiment" -> listOf(n.fields["Status"] ?: "", n.fields["Project"] ?: "")
                                "paper" -> listOf(n.paperAuthors.substringBefore(';').substringBefore(','), n.paperYear, n.fields["Status"] ?: "")
                                "homework" -> listOf(n.fields["Course"] ?: "", n.fields["Due"]?.let { if (it.isBlank()) "" else "due $it" } ?: "")
                                else -> emptyList()
                            }.filter { it.isNotBlank() }
                            Text((listOf(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(n.updated))) + sub + (if (folder == ".recent") listOf(n.folder) else emptyList()) + listOf(n.preview))
                                .filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = menuFor == n.path, onDismissRequest = { menuFor = null }) {
                            DropdownMenuItem(text = { Text(if (n.pinned) "Unpin" else "Pin to top") }, onClick = { menuFor = null; saveNow(); val open = n.path == notePath; if (open) closeNote(); store.setPinned(n.path, !n.pinned); if (open) openNote(n.path); refreshList() })
                            DropdownMenuItem(text = { Text("Move to folder…") }, onClick = { menuFor = null; if (n.path != notePath) openNote(n.path); moving = true })
                            if (n.folder.startsWith("Templates").not()) DropdownMenuItem(text = { Text("Save as template") }, onClick = {
                                menuFor = null; saveNow(); store.vault.createFromTemplate(n.path, "Templates", n.title.ifBlank { "Template" }); refreshList(); toast("Saved in Templates")
                            })
                            DropdownMenuItem(text = { Text("Delete", color = Color(0xFFB91C1C)) }, onClick = { menuFor = null; deleteNote(n.path) })
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            SmallLink("Experiments") { showViews = "experiment" }
            SmallLink("Papers") { showViews = "paper" }
            SmallLink("Import PDF") { if (pdfAsPicture) startPdfQuestion() else pickPdfNewPublic() }
            SmallLink("Train") { training = true }
            SmallLink("Backup") { backup() }
            SmallLink("Restore") { restorePublic() }
            SmallLink("Settings") { settings = true }
            SmallLink("📖 Manual") { showManual = true }
        }
    }
    newFolder?.let { parent ->
        var name by remember { mutableStateOf("") }
        var type by remember { mutableStateOf("general") }
        AlertDialog(onDismissRequest = { newFolder = null },
            title = { Text(if (parent.isEmpty()) "New notebook" else "New folder in ${parent.trimEnd('/')}") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                    if (parent.isEmpty()) FlowRow { for (t in listOf("general", "homework", "lab", "papers")) FilterChip(type == t, { type = t }, { Text(typeIcon(t) + " " + typeLabel(t)) }, Modifier.padding(2.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = {
                val n = (Core.util("safeName", name) as? String ?: "").trim()
                if (n.isNotEmpty()) { val p = parent + n; store.vault.createFolder(p, if (parent.isEmpty()) type else ""); folder = p; store.set("folder", p); refreshList() }
                newFolder = null
            }) { Text("Make") } },
            dismissButton = { TextButton(onClick = { newFolder = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(icon: String, name: String, on: Boolean, depth: Int, onLong: () -> Unit = {}, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) Picked else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLong).padding(start = (8 + depth * 16).dp, top = 5.dp, bottom = 5.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(icon, fontSize = 15.sp); Spacer(Modifier.width(8.dp))
        Text(name, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SmallLink(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(label, fontSize = 13.sp) }
}

/* ============================================================ new page */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.NewPageDialog() {
    val target = defaultFolder()
    val type = store.vault.notebookType(target)
    val templates = notes.filter { it.notebook == "Templates" }
    var title by remember { mutableStateOf("") }
    Dialog(onDismissRequest = { showNew = false }) {
        Surface(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                Text("New page", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("in $target", fontSize = 13.sp, color = Muted)
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, label = { Text("Title (optional)") })
                Text("Kind", fontSize = 13.sp, color = Muted)
                FlowRow {
                    val kinds = listOf("" to "📓 Blank", "experiment" to "🧪 Experiment", "homework" to "📐 Homework", "paper" to "📄 Paper notes")
                    for ((k, l) in kinds) AssistChip(onClick = {
                        showNew = false
                        val folderFor = when (k) { "experiment" -> if (type == "lab") target else "Lab/Experiments"; "paper" -> if (type == "papers") target else "Papers"; "homework" -> if (type == "homework") target else "Homework"; else -> target }
                        newNote(folderFor, kind = k, title = title)
                    }, label = { Text(l) }, modifier = Modifier.padding(3.dp))
                    AssistChip(onClick = { showNew = false; openToday() }, label = { Text("📅 Today's lab day") }, modifier = Modifier.padding(3.dp))
                    AssistChip(onClick = { showNew = false; pickPaper.launch(arrayOf("application/pdf")) }, label = { Text("📄 Paper from PDF…") }, modifier = Modifier.padding(3.dp))
                }
                if (templates.isNotEmpty()) {
                    Text("From a template", Modifier.padding(top = 10.dp), fontSize = 13.sp, color = Muted)
                    FlowRow { for (t in templates) AssistChip(onClick = { showNew = false; newNote(target, template = t.path, title = title) }, label = { Text("📋 " + t.title.ifBlank { t.path.substringAfterLast('/') }) }, modifier = Modifier.padding(3.dp)) }
                } else Text("Tip: long-press a page → Save as template to reuse its fields and layout.", Modifier.padding(top = 10.dp), fontSize = 12.sp, color = Muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { showNew = false }) { Text("Cancel") } }
            }
        }
    }
}

@Composable
fun MainActivity.MoveDialog() {
    Dialog(onDismissRequest = { moving = false }) {
        Surface(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("Move to…", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(folders, key = { it.path }) { f ->
                        FolderRow(if (f.depth == 0) typeIcon(f.type) else "📁", f.name, notePath?.substringBeforeLast('/') == f.path, f.depth) {
                            moving = false; notePath?.let { moveNote(it, f.path) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { moving = false }) { Text("Cancel") } }
            }
        }
    }
}

/* ======================================================== fields panel */

/** Typed fields, tags and (for papers) the DOI and details, above the page. Collapses to one line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.FieldsPanel() {
    val path = notePath ?: return
    val isPaper = noteKind == "paper"
    val isDay = noteKind == "day"
    if (fields.isEmpty() && tags.isEmpty() && !isPaper && !isDay && !fieldsOpen) return
    Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), shape = RoundedCornerShape(12.dp), color = Color(0xFFF7F2E7), tonalElevation = 1.dp) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().clickable { fieldsOpen = !fieldsOpen; store.set("fieldsOpen", fieldsOpen) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(if (fieldsOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(18.dp), tint = Muted)
                Spacer(Modifier.width(4.dp))
                val summary = buildList {
                    kindLabel(noteKind).takeIf { it.isNotEmpty() }?.let { add(it) }
                    fields.filter { it.v.isNotBlank() && it.t != "multiline" }.take(4).forEach { add("${it.k}: ${it.v}") }
                    if (tags.isNotEmpty()) add(tags.joinToString(" ") { "#$it" })
                    paperMeta?.optString("key")?.takeIf { it.isNotBlank() }?.let { add("[$it]") }
                }.joinToString("  ·  ").ifEmpty { "Details: fields and tags" }
                Text(summary, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (!fieldsOpen) return@Column
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                if (isPaper) PaperBlock()
                if (isDay) DayBlock(path)
                // the fields
                fields.forEachIndexed { i, f ->
                    FieldEditor(f, onChange = { nv -> updateFields(fields.mapIndexed { j, x -> if (j == i) x.copy(v = nv) else x }) },
                        onRemove = { updateFields(fields.filterIndexed { j, _ -> j != i }) })
                }
                // tags + add field
                var newTag by remember(path) { mutableStateOf("") }
                var addField by remember(path) { mutableStateOf(false) }
                FlowRow(verticalArrangement = Arrangement.Center) {
                    for (t in tags) InputChip(true, { updateTags(tags - t) }, { Text("#$t") }, Modifier.padding(2.dp), trailingIcon = { Icon(Icons.Filled.Close, "Remove tag", Modifier.size(14.dp)) })
                    OutlinedTextField(newTag, { v ->
                        if (v.endsWith(" ") || v.endsWith(",")) { val t = v.trim(' ', ',', '#'); if (t.isNotEmpty() && t !in tags) updateTags(tags + t); newTag = "" } else newTag = v
                    }, Modifier.width(150.dp).padding(2.dp), singleLine = true, placeholder = { Text("+ tag", fontSize = 13.sp) }, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                        keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { val t = newTag.trim(' ', ',', '#'); if (t.isNotEmpty() && t !in tags) updateTags(tags + t); newTag = "" }))
                    TextButton(onClick = { addField = true }) { Text("+ field", fontSize = 13.sp) }
                    if (fields.isEmpty() && noteKind.isNotEmpty()) TextButton(onClick = {
                        val d = Core.util("defaultFields", noteKind) as? JSONArray ?: JSONArray()
                        updateFields((0 until d.length()).map { d.getJSONObject(it).let { o -> FieldV(o.optString("k"), o.optString("v"), o.optString("t")) } })
                    }) { Text("Standard ${kindLabel(noteKind).lowercase()} fields", fontSize = 13.sp) }
                }
                if (addField) {
                    var k by remember { mutableStateOf("") }
                    var kind by remember { mutableStateOf("") }
                    AlertDialog(onDismissRequest = { addField = false }, title = { Text("New field") },
                        text = { Column {
                            OutlinedTextField(k, { k = it }, singleLine = true, label = { Text("Name, e.g. Wavelength") })
                            Row { for ((t, l) in listOf("" to "Short", "multiline" to "Long", "date" to "Date")) FilterChip(kind == t, { kind = t }, { Text(l) }, Modifier.padding(2.dp)) }
                        } },
                        confirmButton = { TextButton(onClick = { if (k.isNotBlank() && fields.none { it.k == k.trim() }) updateFields(fields + FieldV(k.trim(), "", kind)); addField = false }) { Text("Add") } },
                        dismissButton = { TextButton(onClick = { addField = false }) { Text("Cancel") } })
                }
            }
        }
    }
}

@Composable
fun MainActivity.FieldEditor(f: FieldV, onChange: (String) -> Unit, onRemove: () -> Unit) {
    var v by remember(notePath, f.k) { mutableStateOf(f.v) }
    LaunchedEffect(f.v) { if (f.v != v) v = f.v }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(f.k, Modifier.width(110.dp).clickable { menu = true }, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5A5040))
        DropdownMenu(menu, { menu = false }) { DropdownMenuItem(text = { Text("Remove field “${f.k}”") }, onClick = { menu = false; onRemove() }) }
        when {
            f.t.startsWith("choice:") -> {
                val opts = f.t.removePrefix("choice:").split('|')
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    for (o in opts) FilterChip(v == o, { v = if (v == o) "" else o; onChange(v) }, { Text(o, fontSize = 12.sp) }, Modifier.padding(end = 4.dp))
                }
            }
            f.t == "date" -> {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(v, { v = it; onChange(it) }, Modifier.weight(1f), singleLine = true, placeholder = { Text("YYYY-MM-DD", fontSize = 13.sp) }, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp))
                    TextButton(onClick = { val d = Core.util("fmtDay", jo("ms" to System.currentTimeMillis(), "tz" to store.vault.tz())) as? String ?: ""; v = d; onChange(d) }) { Text("Today", fontSize = 12.sp) }
                }
            }
            else -> {
                OutlinedTextField(v, { v = it; onChange(it) }, Modifier.weight(1f), singleLine = f.t != "multiline", maxLines = if (f.t == "multiline") 6 else 1,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                    trailingIcon = {
                        val key = "field:" + f.k
                        IconButton(onClick = { val before = v; dictateInto(key) { t -> v = (if (before.isBlank()) "" else "$before ") + t; onChange(v) } }) {
                            Icon(if (dictating == key) Icons.Filled.Stop else Icons.Filled.Mic, "Dictate", tint = if (dictating == key) Color(0xFFDC2626) else Muted)
                        }
                    })
            }
        }
    }
}

@Composable
fun MainActivity.PaperBlock() {
    val m = paperMeta ?: JSONObject()
    var doi by remember(notePath) { mutableStateOf(m.optString("doi")) }
    LaunchedEffect(m.optString("doi")) { if (m.optString("doi").isNotBlank()) doi = m.optString("doi") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("DOI", Modifier.width(110.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5A5040))
        OutlinedTextField(doi, { doi = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("10.1364/OE.…", fontSize = 13.sp) }, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp))
        TextButton(onClick = { if (doi.isNotBlank()) lookupDoi(doi) }) { Text("Look up") }
    }
    if (m.optString("title").isNotBlank()) {
        val authors = m.optJSONArray("authors")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        Text(m.optString("title"), fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Text(listOf(authors.take(4).joinToString("; ") + if (authors.size > 4) " et al." else "", m.optString("journal"), m.optString("year")).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Muted)
        Row {
            Text("Cite key: ${m.optString("key")}", fontSize = 12.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                val bib = Core.util("bibtex", m) as? String ?: ""
                (getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("BibTeX", bib))
                toast("BibTeX copied")
            }) { Text("Copy BibTeX", fontSize = 13.sp) }
            TextButton(onClick = { exportBibtex(listOfNotNull(notePath)) }) { Text("Save .bib", fontSize = 13.sp) }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
}

@Composable
fun MainActivity.DayBlock(path: String) {
    val day = path.substringAfterLast('/')
    val worked = remember(path, notes) { LabSessions(store.vault).pagesOn(day) }
    val editedToday = remember(path, notes) {
        notes.filter { it.path.startsWith("Lab/") && !it.path.startsWith("Lab/Days/") && (Core.util("fmtDay", jo("ms" to it.updated, "tz" to store.vault.tz())) as? String) == day }
    }
    val all = (worked.map { it.first to it.second } + editedToday.map { it.path to it.title }).distinctBy { it.first }
    Text("Worked on this day", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5A5040))
    if (all.isEmpty()) Text("Nothing yet — experiment pages you open and edit today are listed here and logged to the calendar.", fontSize = 12.sp, color = Muted)
    for ((p, t) in all) Text("🧪 " + t.ifBlank { p.substringAfterLast('/') }, Modifier.fillMaxWidth().clickable { if (store.vault.exists(p)) openNote(p) }.padding(vertical = 3.dp), fontSize = 14.sp, color = Accent)
    Row {
        TextButton(onClick = { newNote("Lab/Experiments", kind = "experiment") }) { Text("+ New experiment", fontSize = 13.sp) }
        TextButton(onClick = { stampAt() }) { Text("⏱ Stamp time", fontSize = 13.sp) }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
}

/* ======================================================= toolbar extras */

@Composable
fun MainActivity.QuickActions() {
    val all = quickActions()
    for ((k, label, act) in all) if (k !in toolbarHidden) ToolChip(label, (k == "voice" && voiceText != null)) { act() }
    // everything hidden lives in one overflow menu
    val hidden = all.filter { it.first in toolbarHidden }
    if (hidden.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        Box {
            ToolChip("⋯", false) { open = true }
            DropdownMenu(open, { open = false }) { for ((_, label, act) in hidden) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; act() }) }
        }
    }
}

fun MainActivity.quickActions(): List<Triple<String, String, () -> Unit>> = listOf(
    Triple("stamp", "⏱ Stamp") { stampAt() },
    Triple("voice", if (voiceText != null) "■ Stop voice note" else "🎙 Voice note") { if (voiceText != null) stopVoiceNote() else startVoiceNote() },
    Triple("attach", "📎 Attach") { pickAttachment.launch(arrayOf("*/*")) },
    Triple("today", "📅 Today") { openToday() },
)

val TOOLBAR_ITEMS = listOf("pen" to "Pen", "pencil" to "Pencil", "hl" to "Highlighter", "eraser" to "Eraser", "lasso" to "Lasso", "text" to "Text",
    "colors" to "Colors", "shapes" to "Shapes", "finger" to "Finger draws", "scroll" to "Scroll lock",
    "stamp" to "Timestamp", "voice" to "Voice note", "attach" to "Attach file", "today" to "Today's lab page")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.ToolbarSettings() {
    Text("Toolbar — tap to show or hide (hidden ones go in the ⋯ menu)", Modifier.padding(top = 12.dp))
    FlowRow {
        for ((k, l) in TOOLBAR_ITEMS) FilterChip(k !in toolbarHidden, {
            toolbarHidden = if (k in toolbarHidden) toolbarHidden - k else toolbarHidden + k
            store.set("toolbarHidden", toolbarHidden.joinToString(","))
        }, { Text(l, fontSize = 13.sp) }, Modifier.padding(2.dp))
    }
}

@Composable
fun MainActivity.VoiceBar(text: String) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFFEDE7F6), shadowElevation = 4.dp, modifier = Modifier.widthIn(max = 640.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF7B2CBF)))
            Text("  " + text.ifEmpty { "Listening… speak your note" }, Modifier.weight(1f), fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { dictation.stop(silent = true); voiceText = null }) { Text("Cancel") }
            Button(onClick = { stopVoiceNote() }) { Text("Add to page") }
        }
    }
}

/* ============================================================== views */

/** Experiments or papers as a filterable table; filters can be saved (synced in .views.json). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.ViewsDialog(kind: String) {
    val rows0 = remember(notes, kind) { notes.filter { it.kind == kind } }
    val viewsFile = File(store.vault.root, ".views.json")
    var saved by remember { mutableStateOf(try { JSONObject(viewsFile.readText()) } catch (e: Exception) { JSONObject() }) }
    var q by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    var sortBy by remember { mutableStateOf("updated") }
    val projectKey = if (kind == "paper") "" else "Project"
    val projects = rows0.mapNotNull { it.fields[projectKey]?.takeIf { v -> v.isNotBlank() } }.distinct().sorted()
    val statuses = rows0.mapNotNull { it.fields["Status"]?.takeIf { v -> v.isNotBlank() } }.distinct().sorted()
    val allTags = rows0.flatMap { it.tags }.distinct().sorted()
    val rows = rows0.filter { r ->
        (project.isEmpty() || r.fields[projectKey] == project) && (status.isEmpty() || r.fields["Status"] == status) && (tag.isEmpty() || tag in r.tags) &&
            (q.isBlank() || (r.title + " " + r.fields.values.joinToString(" ") + " " + r.paperAuthors).contains(q, true))
    }.let { l -> when (sortBy) { "title" -> l.sortedBy { it.title.lowercase() }; "status" -> l.sortedBy { it.fields["Status"] ?: "" }; "year" -> l.sortedByDescending { it.paperYear }; else -> l.sortedByDescending { it.updated } } }
    val mine = saved.optJSONObject(kind) ?: JSONObject()
    Dialog(onDismissRequest = { showViews = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (kind == "paper") "📄 Papers" else "🧪 Experiments", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text("  ${rows.size} of ${rows0.size}", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    if (kind == "paper") TextButton(onClick = { exportBibtex(rows.map { it.path }) }) { Text("Export BibTeX") }
                    TextButton(onClick = { showViews = null; showNew = false; newNote(if (kind == "paper") "Papers" else "Lab/Experiments", kind = kind) }) { Text("+ New") }
                    IconButton(onClick = { showViews = null }) { Icon(Icons.Filled.Close, "Close") }
                }
                if (mine.length() > 0) FlowRow {
                    Text("Saved views: ", fontSize = 13.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
                    for (name in mine.keys().asSequence().toList()) {
                        val v = mine.getJSONObject(name)
                        InputChip(false, { q = v.optString("q"); project = v.optString("project"); status = v.optString("status"); tag = v.optString("tag"); sortBy = v.optString("sort", "updated") },
                            { Text(name) }, Modifier.padding(2.dp), trailingIcon = { Icon(Icons.Filled.Close, "Remove", Modifier.size(14.dp).clickable {
                                mine.remove(name); saved = JSONObject(saved.put(kind, mine).toString()); Vault.atomicWrite(viewsFile, saved.toString().toByteArray()); requestSync()
                            }) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Filter") }, leadingIcon = { Icon(Icons.Filled.FilterList, null) })
                    var saveAs by remember { mutableStateOf(false) }
                    TextButton(onClick = { saveAs = true }) { Text("Save view") }
                    if (saveAs) {
                        var name by remember { mutableStateOf("") }
                        AlertDialog(onDismissRequest = { saveAs = false }, title = { Text("Save this view") }, text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
                            confirmButton = { TextButton(onClick = {
                                if (name.isNotBlank()) {
                                    mine.put(name.trim(), JSONObject().put("q", q).put("project", project).put("status", status).put("tag", tag).put("sort", sortBy))
                                    saved = JSONObject(saved.put(kind, mine).toString()); Vault.atomicWrite(viewsFile, saved.toString().toByteArray()); requestSync()
                                }
                                saveAs = false
                            }) { Text("Save") } }, dismissButton = { TextButton(onClick = { saveAs = false }) { Text("Cancel") } })
                    }
                }
                FlowRow {
                    if (projects.isNotEmpty()) { Text("Project:", fontSize = 12.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically)); for (p in projects) FilterChip(project == p, { project = if (project == p) "" else p }, { Text(p, fontSize = 12.sp) }, Modifier.padding(2.dp)) }
                }
                FlowRow {
                    if (statuses.isNotEmpty()) { Text("Status:", fontSize = 12.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically)); for (p in statuses) FilterChip(status == p, { status = if (status == p) "" else p }, { Text(p, fontSize = 12.sp) }, Modifier.padding(2.dp)) }
                    if (allTags.isNotEmpty()) { Text("  Tag:", fontSize = 12.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically)); for (p in allTags) FilterChip(tag == p, { tag = if (tag == p) "" else p }, { Text("#$p", fontSize = 12.sp) }, Modifier.padding(2.dp)) }
                }
                // header
                val cols = if (kind == "paper") listOf("title" to "Title", "authors" to "Authors", "year" to "Year", "status" to "Status")
                           else listOf("title" to "Title", "project" to "Project", "status" to "Status", "updated" to "Updated")
                Row(Modifier.fillMaxWidth().background(Color(0xFFEFE8DA)).padding(6.dp)) {
                    cols.forEachIndexed { i, (k, l) -> Text(l + if (sortBy == k) " ▾" else "", Modifier.weight(if (i == 0) 2.2f else 1f).clickable { if (k != "authors" && k != "project") sortBy = k }, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(rows, key = { it.path }) { r ->
                        Row(Modifier.fillMaxWidth().clickable { showViews = null; openNote(r.path) }.padding(horizontal = 6.dp, vertical = 8.dp)) {
                            Text(r.title.ifBlank { r.path.substringAfterLast('/') }, Modifier.weight(2.2f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (kind == "paper") {
                                Text(r.paperAuthors.substringBefore(';'), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.paperYear, Modifier.weight(1f), fontSize = 13.sp)
                            } else {
                                Text(r.fields["Project"] ?: "", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(r.fields["Status"] ?: "", Modifier.weight(1f), fontSize = 13.sp)
                            if (kind != "paper") Text(DateFormat.getDateInstance(DateFormat.SHORT).format(Date(r.updated)), Modifier.weight(1f), fontSize = 13.sp, color = Muted)
                        }
                        HorizontalDivider(color = Color(0xFFEDE6D8))
                    }
                    if (rows.isEmpty()) item { Text(if (rows0.isEmpty()) "No ${if (kind == "paper") "papers" else "experiments"} yet." else "Nothing matches these filters.", Modifier.padding(16.dp), color = Muted) }
                }
            }
        }
    }
}

/* =========================================================== calendar */

@Composable
fun MainActivity.CalendarDialog() {
    var month by remember { mutableStateOf(Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis) }
    val days = remember(notes) { notes.filter { it.path.startsWith("Lab/Days/") }.map { it.path.substringAfterLast('/') }.toSet() }
    val logged = remember { LabSessions(store.vault).days().toSet() }
    Dialog(onDismissRequest = { showCalendar = false }) {
        Surface(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).width(380.dp)) {
                val cal = Calendar.getInstance().apply { timeInMillis = month }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = Calendar.getInstance().apply { timeInMillis = month; add(Calendar.MONTH, -1) }.timeInMillis }) { Icon(Icons.Filled.ChevronLeft, "Previous month") }
                    Text(java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.US).format(Date(month)), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton(onClick = { month = Calendar.getInstance().apply { timeInMillis = month; add(Calendar.MONTH, 1) }.timeInMillis }) { Icon(Icons.Filled.ChevronRight, "Next month") }
                }
                Row { for (d in listOf("S", "M", "T", "W", "T", "F", "S")) Text(d, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 12.sp, color = Muted) }
                val first = cal.get(Calendar.DAY_OF_WEEK) - 1
                val n = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                val y = cal.get(Calendar.YEAR); val m = cal.get(Calendar.MONTH) + 1
                val today = Core.util("fmtDay", jo("ms" to System.currentTimeMillis(), "tz" to store.vault.tz())) as? String ?: ""
                for (week in 0 until 6) {
                    if (week * 7 - first >= n) break
                    Row {
                        for (dow in 0 until 7) {
                            val d = week * 7 + dow - first + 1
                            Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                                if (d in 1..n) {
                                    val key = "%04d-%02d-%02d".format(y, m, d)
                                    val has = key in days
                                    Box(Modifier.fillMaxSize().clip(CircleShape).background(when { has -> Color(0xFFDCCFEA); key == today -> Color(0xFFF1EADB); else -> Color.Transparent })
                                        .border(if (key == today) 1.5.dp else 0.dp, Accent, CircleShape)
                                        .clickable {
                                            showCalendar = false
                                            val p = "Lab/Days/$key"
                                            if (store.vault.exists(p)) openNote(p) else {
                                                val c = Calendar.getInstance().apply { set(y, m - 1, d, 12, 0) }
                                                saveNow(); val np = store.vault.dayPage(c.timeInMillis); refreshList(); openNote(np)
                                            }
                                        }, contentAlignment = Alignment.Center) {
                                        Text("$d", fontSize = 14.sp, fontWeight = if (has) FontWeight.Bold else FontWeight.Normal)
                                        if (key in logged) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).clip(CircleShape).background(Accent))
                                    }
                                }
                            }
                        }
                    }
                }
                Text("Purple days have a lab page. A dot means the session was logged" + if (store.cloud.calendar.isNotBlank()) " to your Nextcloud calendar." else " (pick a calendar in Settings to send them to Nextcloud).", fontSize = 12.sp, color = Muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { showCalendar = false }) { Text("Close") } }
            }
        }
    }
}

/* ============================================================ history */

@Composable
fun MainActivity.HistoryDialog() {
    val path = notePath ?: run { showHistory = false; return }
    val versions = remember(path) { store.vault.versions(path) }
    var pick by remember { mutableStateOf<Version?>(null) }
    var summary by remember { mutableStateOf("") }
    LaunchedEffect(pick) {
        val v = pick ?: return@LaunchedEffect
        summary = withContext(Dispatchers.IO) {
            try {
                val j = store.vault.readVersion(v)
                val o = JSONObject(j)
                val pages = o.optJSONArray("pages")
                var strokes = 0; var items = 0
                if (pages != null) for (i in 0 until pages.length()) { strokes += pages.getJSONObject(i).optJSONArray("strokes")?.length() ?: 0; items += pages.getJSONObject(i).optJSONArray("items")?.length() ?: 0 }
                val text = (Core.utilRaw("searchText", j) as? String ?: "").lines().filter { it.isNotBlank() }.take(8).joinToString("\n")
                "“${o.optString("title")}” · ${pages?.length() ?: 0} pages · $strokes ink strokes · $items text/items\n\n$text"
            } catch (e: Exception) { "Couldn't read this version" }
        }
    }
    Dialog(onDismissRequest = { showHistory = false }) {
        Surface(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).widthIn(max = 560.dp)) {
                Text("Edit history", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("A version is kept each time you leave the page and every 10 minutes while writing. Restoring keeps the current version too.", fontSize = 12.sp, color = Muted)
                if (versions.isEmpty()) Text("No earlier versions yet.", Modifier.padding(vertical = 16.dp))
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(versions, key = { it.file.name }) { v ->
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(v.time)),
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (pick == v) Picked else Color.Transparent).clickable { pick = v }.padding(10.dp))
                    }
                }
                if (pick != null) Text(summary, Modifier.padding(vertical = 8.dp).heightIn(max = 160.dp).verticalScroll(rememberScrollState()), fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { showHistory = false }) { Text("Close") }
                    Button(onClick = { pick?.let { showHistory = false; restoreVersion(it) } }, enabled = pick != null) { Text("Restore this version") }
                }
            }
        }
    }
}

/* ======================================================= file preview */

@Composable
fun MainActivity.FilePreview(f: File) {
    val ext = f.extension.lowercase()
    Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📎 " + f.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (f.exists()) TextButton(onClick = { openExternally(f) }) { Text("Open in another app") }
                    IconButton(onClick = { preview = null }) { Icon(Icons.Filled.Close, "Close") }
                }
                when {
                    !f.exists() -> Text("This file isn't on this device yet — it will arrive with the next sync.", Modifier.padding(20.dp))
                    ext in listOf("csv", "tsv", "dat", "txt") && f.length() < 40_000_000 -> CsvView(f)
                    ext in listOf("png", "jpg", "jpeg", "gif", "webp", "bmp") -> {
                        val bm = remember(f) { render.image(f, 2600) }
                        if (bm != null) androidx.compose.foundation.Image(bm.asImageBitmap(), f.name, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    }
                    ext == "pdf" -> {
                        var page by remember { mutableStateOf(0) }
                        val count = remember(f) { render.pdfInfo(f).size }
                        val bm = remember(f, page) { render.pdfPage(f, page, 1600) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { if (page > 0) page-- }) { Text("‹ Prev") }
                            Text("Page ${page + 1} of $count")
                            TextButton(onClick = { if (page < count - 1) page++ }) { Text("Next ›") }
                        }
                        if (bm != null) androidx.compose.foundation.Image(bm.asImageBitmap(), null, Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                    }
                    ext in listOf("md", "json", "py", "m", "log", "xml", "ini", "cfg", "yaml", "yml") && f.length() < 2_000_000 ->
                        Text(remember(f) { f.readText().take(200_000) }, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp)
                    else -> Text("No preview for .$ext files — use “Open in another app”.", Modifier.padding(20.dp))
                }
            }
        }
    }
}

private val SERIES = listOf(Color(0xFF2563EB), Color(0xFFC2410C), Color(0xFF2F7D32), Color(0xFF7B2CBF), Color(0xFFDB2777), Color(0xFF0E7490))

/** Quick plot of a CSV: pick the x column and up to six y columns; a table preview below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.CsvView(f: File) {
    val text = remember(f) { f.readText() }
    var x by remember(f) { mutableStateOf(0) }
    var ys by remember(f) { mutableStateOf(listOf<Int>()) }
    var showTable by remember(f) { mutableStateOf(false) }
    val data = remember(f, x, ys) { Core.util("csvPlot", jo("text" to text, "x" to x, "ys" to JSONArray(ys), "max" to 1600)) as? JSONObject ?: JSONObject() }
    val headers = data.optJSONArray("headers")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
    val numeric = data.optJSONArray("numeric")?.let { a -> (0 until a.length()).map { a.getInt(it) } }?.toSet() ?: emptySet()
    val series = data.optJSONArray("series") ?: JSONArray()
    LaunchedEffect(series.length()) { if (ys.isEmpty() && series.length() > 0) ys = (0 until series.length()).map { series.getJSONObject(it).getInt("col") } }
    Column(Modifier.fillMaxSize()) {
        Text("${data.optInt("rows")} rows · ${headers.size} columns", fontSize = 12.sp, color = Muted)
        FlowRow {
            Text("x: ", fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterVertically))
            FilterChip(x < 0, { x = -1 }, { Text("Row #", fontSize = 12.sp) }, Modifier.padding(2.dp))
            for (i in headers.indices) if (i in numeric) FilterChip(x == i, { x = i }, { Text(headers[i], fontSize = 12.sp) }, Modifier.padding(2.dp))
        }
        FlowRow {
            Text("y: ", fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterVertically))
            for (i in headers.indices) if (i in numeric && i != x) {
                val on = i in ys
                FilterChip(on, { ys = if (on) ys - i else (ys + i).take(6) }, { Text(headers[i], fontSize = 12.sp) }, Modifier.padding(2.dp),
                    leadingIcon = if (on) { { Box(Modifier.size(10.dp).clip(CircleShape).background(SERIES[ys.indexOf(i) % SERIES.size])) } } else null)
            }
            TextButton(onClick = { showTable = !showTable }) { Text(if (showTable) "Show plot" else "Show table") }
        }
        if (showTable) {
            val prev = data.optJSONArray("preview") ?: JSONArray()
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                for (r in 0 until prev.length()) {
                    val row = prev.getJSONArray(r)
                    Row { for (k in 0 until row.length()) Text(row.optString(k), Modifier.width(110.dp).border(0.5.dp, Color(0xFFDDD5C5)).padding(4.dp), fontSize = 12.sp, maxLines = 1,
                        fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal) }
                }
            }
        } else Plot(series, data.optString("xName"))
    }
}

@Composable
private fun Plot(series: JSONArray, xName: String) {
    var xmin = Double.MAX_VALUE; var xmax = -Double.MAX_VALUE; var ymin = Double.MAX_VALUE; var ymax = -Double.MAX_VALUE
    val all = (0 until series.length()).map { s -> series.getJSONObject(s).getJSONArray("pts").let { a -> DoubleArray(a.length()) { a.getDouble(it) } } }
    for (p in all) { var i = 0; while (i + 1 < p.size) { xmin = minOf(xmin, p[i]); xmax = maxOf(xmax, p[i]); ymin = minOf(ymin, p[i + 1]); ymax = maxOf(ymax, p[i + 1]); i += 2 } }
    if (xmin > xmax) { Text("No numeric data to plot", Modifier.padding(20.dp)); return }
    if (xmax == xmin) { xmax += 1; xmin -= 1 }
    if (ymax == ymin) { ymax += 1; ymin -= 1 }
    val pad = (ymax - ymin) * 0.05; ymin -= pad; ymax += pad
    val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = 0xFF6B6455.toInt() }
    fun fmtN(v: Double) = if (kotlin.math.abs(v) >= 1e5 || (kotlin.math.abs(v) < 1e-3 && v != 0.0)) "%.2e".format(v) else "%.4g".format(v)
    Canvas(Modifier.fillMaxSize().padding(top = 6.dp).background(Color.White)) {
        val l = 110f; val b = 60f; val t = 16f; val r = 20f
        val w = size.width - l - r; val hh = size.height - t - b
        fun px(v: Double) = l + ((v - xmin) / (xmax - xmin) * w).toFloat()
        fun py(v: Double) = t + hh - ((v - ymin) / (ymax - ymin) * hh).toFloat()
        for (k in 0..5) {
            val gx = l + w * k / 5; val gy = t + hh * k / 5
            drawLine(Color(0xFFEDE8DE), Offset(gx, t), Offset(gx, t + hh)); drawLine(Color(0xFFEDE8DE), Offset(l, gy), Offset(l + w, gy))
            drawContext.canvas.nativeCanvas.drawText(fmtN(xmin + (xmax - xmin) * k / 5), gx - 30f, t + hh + 34f, label)
            drawContext.canvas.nativeCanvas.drawText(fmtN(ymax - (ymax - ymin) * k / 5), 4f, gy + 9f, label)
        }
        drawContext.canvas.nativeCanvas.drawText(xName, l + w / 2 - 40f, size.height - 4f, label)
        all.forEachIndexed { s, p ->
            val path = Path()
            var i = 0
            while (i + 1 < p.size) { val X = px(p[i]); val Y = py(p[i + 1]); if (i == 0) path.moveTo(X, Y) else path.lineTo(X, Y); i += 2 }
            drawPath(path, SERIES[s % SERIES.size], style = Stroke(width = 2.5f))
        }
    }
}

/* ========================================================= cloud settings */

@Composable
fun MainActivity.CloudSettings() {
    var server by remember { mutableStateOf(store.pref("ncServer", "")) }
    var user by remember { mutableStateOf(store.pref("ncUser", "")) }
    var pass by remember { mutableStateOf(store.pref("ncPassword", "")) }
    var dir by remember { mutableStateOf(store.pref("ncFolder", "InkNotes")) }
    var cal by remember { mutableStateOf(store.pref("ncCalendar", "")) }
    var calendars by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var status by remember { mutableStateOf("") }
    fun saveCfg() { store.set("ncServer", server.trim()); store.set("ncUser", user.trim()); store.set("ncPassword", pass.trim()); store.set("ncFolder", dir.trim().ifBlank { "InkNotes" }); store.set("ncCalendar", cal) }
    Text("InkNotes ${appVersion()}", Modifier.padding(top = 14.dp), fontSize = 12.sp, color = Muted)
    Row {
        TextButton(onClick = { showManual = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("📖 Open the manual") }
        Spacer(Modifier.width(16.dp))
        TextButton(onClick = { checkForUpdates(manual = true) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("⬆ Check for updates") }
    }
    Text("Nextcloud sync", Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold)
    Text("Everything stays on this device and works offline; it syncs with this Nextcloud folder when online. Use an app password (Nextcloud → Settings → Security).", fontSize = 12.sp, color = Muted)
    OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server, e.g. https://cloud.example.com") })
    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("User name") })
    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("App password") }, visualTransformation = PasswordVisualTransformation())
    OutlinedTextField(dir, { dir = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Folder in Nextcloud Files") })
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = {
            saveCfg(); status = "Checking…"
            lifecycleScope.launch {
                val cfg = store.cloud
                status = withContext(Dispatchers.IO) { Sync(store.vault, cfg, android.os.Build.MODEL).test() }
                calendars = withContext(Dispatchers.IO) { try { CalDav(cfg).calendars() } catch (e: Exception) { emptyList() } }
            }
        }) { Text("Save & test") }
        TextButton(onClick = { saveCfg(); syncNow() }, enabled = server.isNotBlank()) { Text("Sync now") }
        Text(status, fontSize = 12.sp, color = Muted)
    }
    val last = store.pref("lastSyncAt", 0L)
    if (last > 0) Text("Last sync " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last)) + " — " + store.pref("lastSyncMsg", ""), fontSize = 12.sp, color = Muted)
    Text("Lab calendar", Modifier.padding(top = 6.dp), fontSize = 13.sp)
    if (calendars.isEmpty()) Text(if (cal.isBlank()) "Tap “Save & test” to list your calendars." else "Logging lab sessions to: " + cal.trimEnd('/').substringAfterLast('/'), fontSize = 12.sp, color = Muted)
    Column {
        if (calendars.isNotEmpty()) FilterChip(cal.isBlank(), { cal = ""; store.set("ncCalendar", "") }, { Text("Don't log lab sessions") }, Modifier.padding(2.dp))
        for ((name, url) in calendars) FilterChip(cal == url, { cal = url; store.set("ncCalendar", url) }, { Text("📅 $name") }, Modifier.padding(2.dp))
    }
}


/* ============================================================== manual */

fun MainActivity.appVersion(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

/** The built-in manual (shared/src/main/resources/inknotes/manual.md), with a section list to jump to. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainActivity.ManualDialog() {
    val md = remember { Manual.text() }
    val blocks = remember(md) { Manual.blocks(md) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sections = blocks.withIndex().filter { it.value.first == "h2" }
    Dialog(onDismissRequest = { showManual = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(if (narrow) 1f else 0.9f).fillMaxHeight(if (narrow) 1f else 0.92f), shape = RoundedCornerShape(if (narrow) 0.dp else 16.dp), color = Color(0xFFFBF8F1)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📖 Manual", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                    Text(appVersion(), fontSize = 12.sp, color = Muted)
                    IconButton(onClick = { showManual = false }) { Icon(Icons.Filled.Close, "Close") }
                }
                FlowRow(Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState())) {
                    for ((i, b) in sections) AssistChip(onClick = { scope.launch { list.animateScrollToItem(i) } }, label = { Text(b.second, fontSize = 12.sp) }, modifier = Modifier.padding(2.dp))
                }
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f), state = list) {
                    items(blocks.size) { i ->
                        val (kind, text) = blocks[i]
                        when (kind) {
                            "h1" -> Text(text, fontFamily = Hand, fontSize = 34.sp, color = Accent, modifier = Modifier.padding(top = 8.dp))
                            "h2" -> Text(text, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = InkC, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                            "li" -> Row(Modifier.padding(start = 6.dp, top = 2.dp)) { Text("•  ", fontSize = 15.sp); Text(Manual.styled(text), fontSize = 15.sp) }
                            "li2" -> Row(Modifier.padding(start = 26.dp, top = 2.dp)) { Text("◦  ", fontSize = 15.sp); Text(Manual.styled(text), fontSize = 15.sp) }
                            "ol" -> Row(Modifier.padding(start = 6.dp, top = 2.dp)) { Text(text.substringBefore(' ') + "  ", fontSize = 15.sp, fontWeight = FontWeight.Bold); Text(Manual.styled(text.substringAfter(' ')), fontSize = 15.sp) }
                            else -> Text(Manual.styled(text), fontSize = 15.sp, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}

/** Tiny Markdown reader for the manual: headings, bullets, numbered steps, **bold** and `code`. */
object Manual {
    fun text(): String = Manual::class.java.getResourceAsStream("/inknotes/manual.md")?.bufferedReader()?.readText() ?: "# InkNotes manual\n\nThe manual is missing from this build."

    fun blocks(md: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (raw in md.lines()) {
            val l = raw.trimEnd()
            when {
                l.isBlank() -> {}
                l.startsWith("## ") -> out += "h2" to l.removePrefix("## ")
                l.startsWith("# ") -> out += "h1" to l.removePrefix("# ")
                l.startsWith("  - ") || l.startsWith("    - ") -> out += "li2" to l.trim().removePrefix("- ")
                l.startsWith("- ") -> out += "li" to l.removePrefix("- ")
                Regex("^\\d+\\. ").containsMatchIn(l) -> out += "ol" to l
                else -> out += "p" to l
            }
        }
        return out
    }

    fun styled(s: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
        var i = 0
        val t = s.replace("\\\\", "\\").replace(Regex("\\$([^$]+)\\$")) { it.groupValues[1] }
        while (i < t.length) {
            when {
                t.startsWith("**", i) -> { val e = t.indexOf("**", i + 2); if (e < 0) { append(t.substring(i)); i = t.length } else { pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append(t.substring(i + 2, e)); pop(); i = e + 2 } }
                t[i] == '`' -> { val e = t.indexOf('`', i + 1); if (e < 0) { append(t.substring(i)); i = t.length } else { pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, background = Color(0xFFEFE8DA))); append(t.substring(i + 1, e)); pop(); i = e + 1 } }
                t[i] == '*' -> { val e = t.indexOf('*', i + 1); if (e < 0) { append(t.substring(i)); i = t.length } else { pushStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)); append(t.substring(i + 1, e)); pop(); i = e + 1 } }
                else -> { append(t[i]); i++ }
            }
        }
    }
}


/* ============================================================== updates */

fun MainActivity.versionCode(): Long = try {
    val pi = packageManager.getPackageInfo(packageName, 0)
    if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
} catch (e: Exception) { 0L }

/** Ask GitHub for a newer InkNotes build. Quiet (no messages) when run at start-up. */
fun MainActivity.checkForUpdates(manual: Boolean) {
    if (manual) toast("Checking for updates…")
    lifecycleScope.launch {
        val r = withContext(Dispatchers.IO) { try { Result.success(Updates.latest("v3.0.", ".apk")) } catch (e: Exception) { Result.failure(e) } }
        store.set("updateCheckedAt", System.currentTimeMillis())
        val rel = r.getOrNull()
        when {
            r.isFailure -> if (manual) toast("Couldn't check for updates: " + (r.exceptionOrNull()?.message ?: "no connection"))
            rel == null || rel.number <= versionCode() -> if (manual) toast("InkNotes ${appVersion()} is the newest version")
            !manual && store.pref("updateSkip", "") == rel.tag -> {}
            else -> update = rel
        }
    }
}

@Composable
fun MainActivity.UpdateDialog(r: Updates.Release) {
    val p = updateProgress
    AlertDialog(onDismissRequest = { if (p == null) update = null },
        title = { Text("InkNotes 3.0.${r.number} is available") },
        text = {
            Column {
                Text("You have ${appVersion()}. Download size %.0f MB.".format(r.size / 1_048_576f), fontSize = 14.sp)
                if (r.notes.isNotBlank()) Text(r.notes.take(1200), Modifier.padding(top = 8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState()), fontSize = 13.sp, color = Muted)
                if (p != null) {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                    Text(if (p >= 1f) "Opening the installer…" else "Downloading… ${(p * 100).toInt()}%", fontSize = 12.sp, color = Muted)
                } else Text("Your notes stay as they are; the new version installs over this one.", Modifier.padding(top = 8.dp), fontSize = 12.sp, color = Muted)
            }
        },
        confirmButton = { Button(onClick = { installUpdate(r) }, enabled = p == null) { Text("Update") } },
        dismissButton = {
            if (p == null) Row {
                TextButton(onClick = { store.set("updateSkip", r.tag); update = null }) { Text("Skip this one") }
                TextButton(onClick = { update = null }) { Text("Later") }
            }
        })
}

fun MainActivity.installUpdate(r: Updates.Release) {
    if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
        toast("Allow InkNotes to install updates, then tap Update again")
        try { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName"))) } catch (_: Exception) {}
        return
    }
    saveNow()
    updateProgress = 0f
    lifecycleScope.launch {
        val f = File(cacheDir, "updates/InkNotes-update.apk")
        val err = withContext(Dispatchers.IO) { try { Updates.download(r, f) { v -> lifecycleScope.launch { updateProgress = v } }; null } catch (e: Exception) { e.message ?: "Download failed" } }
        if (err != null) { updateProgress = null; toast(err); return@launch }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this@installUpdate, "com.netadmindave.inknotes2.files", f)
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { toast("Couldn't open the installer: ${e.message}") }
        updateProgress = null; update = null
    }
}
