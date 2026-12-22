package com.docunest.dock.home.fi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import com.docunest.dock.home.fi.data.DlState
import com.docunest.dock.home.fi.domain.Logic
import com.docunest.dock.home.HomeActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps downloads going while the app is closed or the screen is off; ends with the queue. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val app by lazy { Fi.of(this) }
    private var lock: PowerManager.WakeLock? = null
    private var worker: Thread? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("films", "Film downloads", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 29) startForeground(71, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(71, note())
        if (worker?.isAlive != true) {
            lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fi:downloads").apply { setReferenceCounted(false); acquire(12 * 3_600_000L) }
            worker = Thread({
                while (app.downloads.step()) Unit
                app.scope.launch { worker = null; if (app.downloads.waiting()) onStartCommand(null, 0, 0) else stopSelf() }
            }, "downloads").apply { start() }
            scope.launch { while (true) { delay(1500); getSystemService(NotificationManager::class.java).notify(71, note()) } }
        }
        return START_NOT_STICKY
    }

    private fun note(): Notification {
        val l = app.downloads.items.value; val i = l.firstOrNull { it.state == DlState.RUNNING }; val left = l.count { it.state == DlState.QUEUED }
        return Notification.Builder(this, "films").setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(i?.let { it.title.name + if (it.s != null) ", ${Logic.code(it.s, it.e ?: 0)}" else "" } ?: "Downloads")
            .setContentText(i?.let { it.note.ifEmpty { "${Logic.sizeName(it.got)} of ${Logic.sizeName(it.size)}" } + if (left > 0) " · $left more" else "" } ?: "Starting…")
            .setProgress(1000, i?.let { if (it.size > 0) (it.got * 1000 / it.size).toInt() else 0 } ?: 0, i == null)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    }

    override fun onDestroy() { scope.cancel(); lock?.release(); super.onDestroy() }
}
