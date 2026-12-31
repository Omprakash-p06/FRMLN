@file:Suppress("MagicNumber", "TooGenericExceptionCaught")

package com.frmln.camera.queue

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.AtomicFile
import androidx.core.content.ContextCompat
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

enum class DevelopScheduleMode(val ms: Long) { INSTANT(0), SMART_4S(4000), BATCH_15S(15000) }

fun enoughSpace(bytes: Long) = bytes >= 500L * 1024 * 1024

class Cadence {
    private var active = 0
    private var deadline = 0L
    private var urgent: String? = null

    @Synchronized fun started() {
        active++
    }

    @Synchronized fun flushed(
        now: Long,
        mode: DevelopScheduleMode,
    ) {
        active = (active - 1).coerceAtLeast(0)
        deadline = now + mode.ms
    }

    @Synchronized fun promote(id: String) {
        urgent = id
    }

    @Suppress("ReturnCount")
    @Synchronized
    fun next(
        ids: List<String>,
        now: Long,
    ): String? {
        if (active > 0)return null
        val first = urgent
        if (first != null) {
            urgent = null
            if (first in ids)return first
        }
        return if (now >= deadline)ids.firstOrNull() else null
    }
}

class DevelopJobStore(val root: File) {
    fun save(
        dir: File,
        data: JSONObject,
    ) {
        val target = AtomicFile(File(dir, "job.json"))
        val out = target.startWrite()
        try {
            out.write(data.toString().toByteArray())
            target.finishWrite(out)
        } catch (
            e: Exception,
        ) {
            target.failWrite(out)
            throw e
        }
    }

    fun load(dir: File) = JSONObject(AtomicFile(File(dir, "job.json")).readFully().decodeToString())

    fun recoverInterrupted(dir: File) {
        val data = load(dir)
        if (data.getString("status") == "DEVELOPING") save(dir, data.put("status", "PENDING"))
    }

    fun jobs() = root.listFiles().orEmpty().filter { File(it, "job.json").exists() }.sortedBy { it.name }
}

data class QueueEntry(val dir: File, val status: String)

object DevelopQueueCoordinator {
    private var shared: com.frmln.imaging.ImagingSession? = null

    @Synchronized fun session(ctx: Context): com.frmln.imaging.ImagingSession =
        shared ?: com.frmln.imaging.ImagingSession(ctx.applicationContext).also { shared = it }

    @Volatile var backgrounded = false
    val entries = MutableStateFlow<List<QueueEntry>>(emptyList())
    private val _published = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val published = _published.asSharedFlow()
    val cadence = Cadence()
    private val mutex = Mutex()

    fun mode(ctx: Context) =
        DevelopScheduleMode.entries.getOrNull(
            ctx.getSharedPreferences("develop", 0).getInt("mode", 1),
        ) ?: DevelopScheduleMode.SMART_4S

    fun store(ctx: Context) = DevelopJobStore(File(ctx.noBackupFilesDir, "develop"))

    @Synchronized fun refresh(ctx: Context) {
        val store = store(ctx)
        entries.value =
            store.jobs().mapNotNull {
                    dir ->
                runCatching { QueueEntry(dir, store.load(dir).getString("status")) }.getOrNull()
            }
    }

    fun start(ctx: Context) {
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DeferredDevelopService::class.java))
        } catch (
            _: IllegalStateException,
        ) {
            recover(ctx)
        }
    }

    fun recover(ctx: Context) {
        WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<DevelopRecoveryWorker>().build())
    }

    fun promoteJob(
        ctx: Context,
        entry: QueueEntry,
    ) {
        val s = store(ctx)
        if (entry.status == "FAILED")s.save(entry.dir, s.load(entry.dir).put("status", "PENDING"))
        cadence.promote(entry.dir.name)
        refresh(ctx)
        start(ctx)
    }

    suspend fun drain(
        ctx: Context,
        progress: (Int, Int) -> Unit,
    ) = mutex.withLock {
        val s = store(ctx)
        refresh(ctx)
        android.util.Log.i("FRMLN", "Queue refresh jobs=" + entries.value.joinToString { it.status })
        entries.value.filter { it.status == "DEVELOPING" }.forEach {
            runCatching { s.recoverInterrupted(it.dir) }
        }
        refresh(ctx)
        var done = 0
        var session: com.frmln.imaging.ImagingSession? = null
        try {
            while (entries.value.any { it.status != "FAILED" }) {
                val ready = entries.value.filter { it.status != "FAILED" }

                if (backgrounded)cadence.promote(ready.first().dir.name)
                val id = cadence.next(ready.map { it.dir.name }, SystemClock.elapsedRealtime())
                if (id == null) {
                    delay(150)
                    continue
                }
                val dir = ready.first { it.dir.name == id }.dir
                val job = s.load(dir)
                s.save(dir, job.put("status", "DEVELOPING"))
                refresh(ctx)
                android.util.Log.i("FRMLN", "Develop start " + id)
                progress(done + 1, ready.size + done)
                try {
                    val gpu = session ?: DevelopQueueCoordinator.session(ctx).also { session = it }
                    developJob(ctx, dir, job, gpu)
                    File(ctx.cacheDir, "queue_thumbs/$id.jpg").delete()
                    dir.deleteRecursively()
                    done++
                    android.util.Log.i("FRMLN", "Develop published " + id)
                    _published.tryEmit(id)
                } catch (
                    cancel: kotlinx.coroutines.CancellationException,
                ) {
                    android.util.Log.i("FRMLN", "Develop cancelled " + id)
                    s.save(dir, job.put("status", "PENDING"))
                    throw cancel
                } catch (
                    error: Exception,
                ) {
                    android.util.Log.e("FRMLN", "Develop failed " + id, error)
                    s.save(dir, job.put("status", "FAILED"))
                }
                refresh(ctx)
            }
        } finally {
            if (backgrounded)session?.manager?.onBackground()
        }
    }
}
