package com.docunest.restart

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The pull-down's button: opens the question. Works with every launcher broken, the pull-down belongs to Android itself. */
class RestartTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE)) else startActivityAndCollapse(i)
    }
}

/** A quiet line in the pull-down that stays: put there at every start, after an update and when Dock installed the app. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = show(context)

    companion object {
        fun show(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("restart", "Restart button", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            nm.notify(1, Notification.Builder(c, "restart").setSmallIcon(R.drawable.ic_restart).setContentTitle("Restart the head unit").setContentText("Tap, then confirm")
                .setOngoing(true).setShowWhen(false).setColor(0xFFC93A3A.toInt())
                .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)).build())
        }
    }
}
