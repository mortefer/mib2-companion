package org.mib2companion.app

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * There while a task works in the car. It does nothing itself: with it Android
 * lets the app keep the car's Wi-Fi, its network and the processor when the
 * owner goes to another app or locks the phone.
 */
class TaskService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = shown
        if (n == null) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, GOING, n, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
            if (awake == null) awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mib2companion:task").apply { acquire(AWAKE_MS) }
        } catch (e: RuntimeException) { // left in the same moment: the task goes on as long as Android lets it
            log("Android does not let the task go on in the background: $e")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "tasks"
        private const val GOING = 1
        private const val DONE = 2
        /** Longer than any task; only for one that hangs. */
        private const val AWAKE_MS = 30 * 60_000L

        /** The notification of the task under way; only the main thread uses these. */
        private var shown: Notification? = null
        private var log: (String) -> Unit = {}

        fun start(c: Context, s: State, log: (String) -> Unit) {
            this.log = log
            NotificationManagerCompat.from(c).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName(c.getString(R.string.notes_channel)).build()
            )
            seen(c)
            shown = going(c, s)
            // Not startForegroundService: the app is on screen here, and a task that ends at once would crash it.
            try { c.startService(Intent(c, TaskService::class.java)) } catch (e: IllegalStateException) { log("The task runs without its service: $e") }
        }

        fun update(c: Context, s: State) { shown = going(c, s).also { post(c, GOING, it) } }

        /** [tell]: the owner is elsewhere, and hears how it ended. */
        fun end(c: Context, s: State, tell: Boolean) {
            shown = null
            c.stopService(Intent(c, TaskService::class.java))
            NotificationManagerCompat.from(c).cancel(GOING)
            if (tell) post(c, DONE, base(c, s).setAutoCancel(true).build())
        }

        /** The app is on screen again and says it itself. */
        fun seen(c: Context) = NotificationManagerCompat.from(c).cancel(DONE)

        private fun going(c: Context, s: State): Notification {
            val p = s.files
            return base(c, s).setOngoing(true).setSilent(true).setProgress(p?.second ?: 0, p?.first ?: 0, p == null)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
        }

        private fun base(c: Context, s: State): NotificationCompat.Builder {
            val text = s.runText(c)
            val open = Intent(c, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            return NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(c.getString(s.runTitle)).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }

        private fun post(c: Context, id: Int, n: Notification) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            NotificationManagerCompat.from(c).notify(id, n)
        }
    }
}
