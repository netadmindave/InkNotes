package com.netadmindave.inknotes2

import android.content.Context
import androidx.work.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The note open on screen (background work leaves it alone; the activity saves and merges it). */
object OpenNote { @Volatile var path: String? = null }

/** Sync with Nextcloud: every 15 minutes when online, and right away when asked. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        val cfg = store.cloud
        if (!cfg.ok) return Result.success()
        val r = Sync(store.vault, cfg, android.os.Build.MODEL).run()
        store.set("lastSyncMsg", r.toString()); store.set("lastSyncAt", System.currentTimeMillis())
        LabSessions(store.vault).push(cfg)
        val err = r.error
        return if (err != null && err.startsWith("Offline")) Result.retry() else Result.success()
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build())
        }
        fun now(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork("sync-now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
        }
    }
}

/** Reads handwriting for search while the tablet charges. Ink is never changed; the words go into the
 *  note's search text (and the Markdown file). */
class InkIndexWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Recognizer.init()
        if (Recognizer.state != "ready") return Result.success()
        val store = Store(applicationContext)
        val vault = store.vault
        var done = 0
        for (e in vault.scan()) {
            if (isStopped) return Result.retry()
            if (e.path == OpenNote.path) continue
            val json = vault.load(e.path) ?: continue
            val stale = Core.utilRaw("inkStaleOf", json) as? JSONArray ?: continue
            if (stale.length() == 0) continue
            val texts = JSONObject()
            for (k in 0 until stale.length()) {
                val pi = stale.getInt(k)
                val strokes = Core.util("pageStrokesOf", JSONObject().put("note", json).put("page", pi)) as? JSONArray ?: continue
                val words = try { Recognizer.convert(strokes, "text").joinToString(" ") { it.src } } catch (_: Exception) { "" }
                texts.put(pi.toString(), words)
            }
            val updated = Core.util("setInkTextOf", JSONObject().put("note", json).put("texts", texts)) as? String ?: continue
            if (e.path == OpenNote.path) continue
            vault.save(e.path, updated, history = false)
            done++
        }
        store.set("inkIndexedAt", System.currentTimeMillis())
        if (done > 0 && store.cloud.ok) SyncWorker.now(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val c = Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("ink-index", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<InkIndexWorker>(1, TimeUnit.HOURS).setConstraints(c).build())
        }
    }
}
