package com.netadmindave.inknotes2

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Two devices syncing through a WebDAV server laid out like Nextcloud (CI runs `rclone serve webdav`). */
class SyncTest {
    private val server = System.getenv("WEBDAV_SERVER") ?: ""
    private fun cfg(folder: String) = CloudConfig(server, "test", "pw", folder)
    private fun vault() = Vault(Files.createTempDirectory("vault").toFile())

    private fun edit(v: Vault, path: String, f: (JSONObject) -> Unit) {
        val j = JSONObject(v.load(path)!!); if (!j.has("fields")) println("no fields in ${v.root}: $j"); f(j); j.put("updated", System.currentTimeMillis()); v.save(path, j.toString())
        // file times have 1 s resolution on some systems: make the change visible to the sync
        File(v.dir(path), Vault.INK).setLastModified(System.currentTimeMillis() + 2000)
    }

    @Test
    fun twoDevices() {
        assumeTrue("set WEBDAV_SERVER to run", server.isNotEmpty())
        val folder = "t" + System.currentTimeMillis()
        val a = vault(); val b = vault()
        a.ensureDefaults()
        val p = a.create("Lab/Experiments", "Warm-up", "experiment")
        val ra = Sync(a, cfg(folder), "A").run(); assertNull(ra.error, ra.error)
        val rb = Sync(b, cfg(folder), "B").run(); assertNull(rb.error, rb.error)
        println("A sync: $ra; B sync: $rb (down ${rb.downloaded})")
        println("A files: " + a.root.walkTopDown().filter { it.isFile }.map { it.relativeTo(a.root).path }.toList())
        println("B files: " + b.root.walkTopDown().filter { it.isFile }.map { it.relativeTo(b.root).path }.toList())
        println("A ink: " + File(a.dir(p), Vault.INK).readText().take(400))
        assertTrue("B received the note", b.exists(p))
        assertTrue("B has ink.json", File(b.dir(p), Vault.INK).exists())
        assertTrue(File(b.dir(p), Vault.MD).readText().contains("kind: experiment"))

        // both edit the same note offline: A writes text, B sets a field
        edit(a, p) { j -> j.getJSONArray("pages").getJSONObject(0).getJSONArray("items").put(JSONObject().put("id", "t1").put("type", "text").put("x", 96).put("y", 96).put("w", 0).put("src", "Power stable")) }
        edit(b, p) { j -> val f = j.getJSONArray("fields"); for (i in 0 until f.length()) if (f.getJSONObject(i).getString("k") == "Status") f.getJSONObject(i).put("v", "Done") }
        assertNull(Sync(a, cfg(folder), "A").run().error)
        val m = Sync(b, cfg(folder), "B").run()
        assertNull(m.error); assertEquals(1, m.merged)
        assertNull(Sync(a, cfg(folder), "A").run().error)
        for (v in listOf(a, b)) {
            val j = JSONObject(v.load(p)!!)
            assertEquals("Power stable", j.getJSONArray("pages").getJSONObject(0).getJSONArray("items").getJSONObject(0).getString("src"))
            val f = j.getJSONArray("fields"); assertTrue((0 until f.length()).any { f.getJSONObject(it).getString("v") == "Done" })
        }

        // attachment changed on both → both copies kept
        File(a.dir(p), "data.csv").writeText("t,v\n0,1\n"); assertNull(Sync(a, cfg(folder), "A").run().error); assertNull(Sync(b, cfg(folder), "B").run().error)
        File(a.dir(p), "data.csv").apply { writeText("t,v\n0,2\n"); setLastModified(System.currentTimeMillis() + 3000) }
        File(b.dir(p), "data.csv").apply { writeText("t,v\n0,3\n"); setLastModified(System.currentTimeMillis() + 3000) }
        assertNull(Sync(a, cfg(folder), "A").run().error)
        val c = Sync(b, cfg(folder), "B").run(); assertEquals(1, c.conflicts)
        assertTrue(b.attachments(p).any { it.name.startsWith("data (conflict") })

        // deleted on B → gone from A
        b.delete(p); assertNull(Sync(b, cfg(folder), "B").run().error)
        assertNull(Sync(a, cfg(folder), "A").run().error)
        assertFalse("A no longer has the note", File(a.dir(p), Vault.INK).exists())

        // a Markdown file written straight into the folder (e.g. by an AI assistant) becomes a page
        val s = b.dir("Notes/Summary"); s.mkdirs(); File(s, Vault.MD).writeText("# Weekly summary\n\nAll good.\n")
        assertNull(Sync(b, cfg(folder), "B").run().error)
        assertNull(Sync(a, cfg(folder), "A").run().error)
        assertTrue(a.scan().any { it.title == "Weekly summary" })
    }

    @Test
    fun historyAndSearch() {
        val v = vault(); v.ensureDefaults()
        val p = v.create("Notes", "Alpha")
        edit(v, p) { it.put("title", "Beta") }
        v.snapshot(p, force = true)
        assertTrue(v.versions(p).size >= 1)
        assertTrue(v.search("beta").any { it.entry.path == p })
        val day = v.dayPage()
        assertTrue(day.startsWith("Lab/Days/"))
        assertEquals("day", JSONObject(v.load(day)!!).getString("kind"))
    }
}
