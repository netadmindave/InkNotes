package com.netadmindave.inknotes2

import com.netadmindave.inknotes2.Net.child
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.net.URLDecoder

/** Nextcloud calendar (CalDAV): one event per lab day, covering the time pages were worked on. */
class CalDav(private val cfg: CloudConfig) {
    private val auth = Credentials.basic(cfg.user, cfg.password)

    /** (display name, calendar URL) for each calendar that accepts events. */
    fun calendars(): List<Pair<String, String>> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><d:displayname/><d:resourcetype/><c:supported-calendar-component-set/></d:prop></d:propfind>"""
        val r = Request.Builder().url(cfg.calendarsRoot).header("Authorization", auth).header("Depth", "1").method("PROPFIND", body.toRequestBody(Net.xml)).build()
        Net.client.newCall(r).execute().use { resp ->
            if (resp.code == 401) throw IOException("Nextcloud refused the user name or app password")
            if (resp.code != 207) throw IOException("Calendar list failed (${resp.code})")
            val root = Net.parseXml(resp.body!!.string())
            val out = mutableListOf<Pair<String, String>>()
            val list = root.getElementsByTagNameNS("DAV:", "response")
            for (i in 0 until list.length) {
                val e = list.item(i) as Element
                if (e.getElementsByTagNameNS("urn:ietf:params:xml:ns:caldav", "calendar").length == 0) continue
                val comps = e.getElementsByTagNameNS("urn:ietf:params:xml:ns:caldav", "comp")
                val events = comps.length == 0 || (0 until comps.length).any { (comps.item(it) as Element).getAttribute("name") == "VEVENT" }
                if (!events) continue
                val href = e.child("DAV:", "href")?.textContent ?: continue
                val name = e.child("DAV:", "displayname")?.textContent?.ifBlank { null } ?: URLDecoder.decode(href.trimEnd('/').substringAfterLast('/'), "UTF-8")
                out += name to (cfg.base + href)
            }
            return out
        }
    }

    fun putEvent(calendarUrl: String, uid: String, ics: String) {
        val url = calendarUrl.trimEnd('/') + "/" + CloudConfig.enc(uid) + ".ics"
        val r = Request.Builder().url(url).header("Authorization", auth).put(ics.toRequestBody("text/calendar; charset=utf-8".toMediaType())).build()
        Net.client.newCall(r).execute().use { if (!it.isSuccessful) throw IOException("Calendar update failed (${it.code})") }
    }
}

/**
 * Lab sessions: each day's first and last edit of a lab page, and the pages worked on. Kept locally and
 * sent to the calendar as one event per day ("Lab: Laser warm-up, Alignment").
 */
class LabSessions(private val vault: Vault) {
    private val f = File(vault.local, "sessions.json")
    private fun all(): JSONObject = try { JSONObject(f.readText()) } catch (e: Exception) { JSONObject() }

    fun touch(path: String, title: String, now: Long = System.currentTimeMillis()) {
        val day = Core.util("fmtDay", JSONObject().put("ms", now).put("tz", vault.tz())) as? String ?: return
        val o = all()
        val d = o.optJSONObject(day) ?: JSONObject().put("start", now).put("pages", JSONObject())
        d.put("end", now).put("sent", false)
        if (!path.startsWith("Lab/Days/")) d.getJSONObject("pages").put(path, title.ifBlank { path.substringAfterLast('/') })
        o.put(day, d)
        // keep 60 days
        o.keys().asSequence().toList().sorted().dropLast(60).forEach { o.remove(it) }
        Vault.atomicWrite(f, o.toString().toByteArray())
    }

    /** Pages worked on during a day (for the day page's list). */
    fun pagesOn(day: String): List<Pair<String, String>> = all().optJSONObject(day)?.optJSONObject("pages")?.let { p ->
        p.keys().asSequence().map { it to p.getString(it) }.toList()
    } ?: emptyList()

    fun days(): List<String> = all().keys().asSequence().toList().sortedDescending()

    /** Send unsent days to the calendar. Returns an error message or null. */
    fun push(cfg: CloudConfig): String? {
        if (!cfg.ok || cfg.calendar.isBlank()) return null
        val o = all()
        val cal = CalDav(cfg)
        var err: String? = null
        for (day in o.keys().asSequence().toList()) {
            val d = o.getJSONObject(day)
            if (d.optBoolean("sent")) continue
            val pages = d.optJSONObject("pages")
            val names = pages?.keys()?.asSequence()?.map { pages.getString(it) }?.toList() ?: emptyList()
            val summary = "Lab: " + names.ifEmpty { listOf("journal") }.joinToString(", ")
            val desc = buildString {
                append("Lab journal: Lab/Days/$day\n")
                pages?.keys()?.forEach { append("• ${pages.getString(it)} — $it\n") }
                append("\nLogged by InkNotes")
            }
            val ics = Core.util("ics", JSONObject().put("uid", "inknotes-lab-$day").put("start", d.getLong("start")).put("end", d.getLong("end"))
                .put("summary", summary).put("description", desc).put("url", "").put("now", System.currentTimeMillis())) as? String ?: continue
            try { cal.putEvent(cfg.calendar, "inknotes-lab-$day", ics); d.put("sent", true) } catch (e: Exception) { err = e.message }
        }
        Vault.atomicWrite(f, o.toString().toByteArray())
        return err
    }
}

/** Paper details from a DOI: Crossref for the fields, doi.org for the publisher's BibTeX. */
object Papers {
    fun lookup(doi: String): JSONObject? {
        val d = doi.trim().removePrefix("https://doi.org/").removePrefix("http://dx.doi.org/").removePrefix("doi:").trim()
        if (d.isEmpty()) return null
        val r = Request.Builder().url("https://api.crossref.org/works/" + CloudConfig.encPath(d))
            .header("User-Agent", "InkNotes/2 (personal notes app; mailto:inknotes@example.invalid)").build()
        val meta = Net.client.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) return null
            Core.utilRaw("crossref", resp.body!!.string()) as? JSONObject
        } ?: return null
        try {
            val b = Request.Builder().url("https://doi.org/" + CloudConfig.encPath(d)).header("Accept", "application/x-bibtex; charset=utf-8").build()
            Net.client.newCall(b).execute().use { resp -> if (resp.isSuccessful) resp.body?.string()?.takeIf { it.trim().startsWith("@") }?.let { meta.put("bibtex", it.trim()) } }
        } catch (_: Exception) {}
        return meta
    }

    /** A DOI from the first part of a PDF (many carry it in their metadata or first page). */
    fun doiInPdf(f: File): String? = try {
        val bytes = f.inputStream().use { i -> val b = ByteArray(minOf(f.length(), 3_000_000L).toInt()); var n = 0; while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }; b }
        Core.utilRaw("findDoi", String(bytes, Charsets.ISO_8859_1)) as? String
    } catch (e: Exception) { null }
}
