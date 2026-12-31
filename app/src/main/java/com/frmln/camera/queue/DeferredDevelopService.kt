@file:Suppress("MagicNumber")

package com.frmln.camera.queue

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

private val background =
    Executors.newSingleThreadExecutor { task ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "photo-writer")
    }.asCoroutineDispatcher()

class DevelopRecoveryWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        withContext(background) {
            DevelopQueueCoordinator.drain(applicationContext) { _, _ -> }
            Result.success()
        }
}

class DeferredDevelopService : Service() {
    private val scope = CoroutineScope(background + SupervisorJob())
    private val notices by lazy { getSystemService(NotificationManager::class.java) }

    private fun notice(msg: String) =
        Notification.Builder(
            this,
            "develop",
        ).setSmallIcon(
            android.R.drawable.ic_menu_camera,
        ).setContentTitle("FRMLN").setContentText(msg).setOnlyAlertOnce(true).setOngoing(true).build()

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        notices.createNotificationChannel(
            NotificationChannel("develop", "Photo processing", NotificationManager.IMPORTANCE_LOW),
        )
        val n = notice("Photos queued")
        android.util.Log.i("FRMLN", "Service start id=$startId")
        when {
            Build.VERSION.SDK_INT >= 35 -> startForeground(41, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 34 -> startForeground(41, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else -> startForeground(41, n)
        }
        scope.launch {
            try {
                android.util.Log.i("FRMLN", "Drain begin id=$startId")
                DevelopQueueCoordinator.drain(
                    applicationContext,
                ) { index, count -> notices.notify(41, notice("Developing $index of $count RAW photos…")) }
                android.util.Log.i("FRMLN", "Drain done id=$startId")
            } catch (
                cancel: kotlinx.coroutines.CancellationException,
            ) {
                android.util.Log.i("FRMLN", "Drain cancelled id=$startId")
                throw cancel
            } catch (
                error: java.io.IOException,
            ) {
                android.util.Log.e("FRMLN", "Drain crashed id=$startId", error)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(startId)
            }
        }
        return START_REDELIVER_INTENT
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) = onTimeout(startId)

    override fun onTimeout(startId: Int) {
        android.util.Log.w("FRMLN", "Service timeout id=$startId")
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        DevelopQueueCoordinator.recover(this)
    }

    override fun onDestroy() {
        android.util.Log.i("FRMLN", "Service destroy")
        scope.cancel()
        super.onDestroy()
    }
}
