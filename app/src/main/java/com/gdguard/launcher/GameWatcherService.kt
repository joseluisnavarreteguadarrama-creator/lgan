package com.gdguard.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guardián: detecta cuándo Geometry Dash pasa a segundo plano y entonces respalda los .dat.
 *
 * IMPORTANTE: ActivityLifecycleCallbacks y ProcessLifecycleOwner solo ven las Activities de la
 * PROPIA app; no pueden observar a otra app. La única vía sin root es UsageStatsManager
 * (permiso "Acceso de uso", que el usuario concede en Ajustes), que publica eventos de
 * primer/segundo plano de cualquier app.
 *
 * Nota: si el usuario desliza el juego desde "recientes", el sistema ya emitió antes el evento de
 * "pausa" (al abrir recientes), así que el respaldo se dispara igualmente.
 */
class GameWatcherService : Service() {

    companion object {
        @Volatile
        var running = false

        private const val CHANNEL_ID = "gd_guard"
        private const val NOTIF_ID = 42

        // Valores de UsageEvents.Event (ACTIVITY_RESUMED=1, ACTIVITY_PAUSED=2, ACTIVITY_STOPPED=23).
        // En Android < 10 equivalen a MOVE_TO_FOREGROUND=1 y MOVE_TO_BACKGROUND=2.
        private const val EV_RESUMED = 1
        private const val EV_PAUSED = 2
        private const val EV_STOPPED = 23
    }

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var prefs: Prefs
    private lateinit var manager: BackupManager
    private var lastEventTs = 0L
    private var warnedNoUsage = false

    private val poll = object : Runnable {
        override fun run() {
            try {
                checkEvents()
            } catch (e: Exception) {
                report("Error leyendo eventos de uso: ${e.message}", false)
            }
            handler.postDelayed(this, Config.POLL_MS)
        }
    }

    private val doBackup = Runnable {
        val r = try {
            manager.backupNow("auto")
        } catch (e: Exception) {
            OpResult(false, "Error inesperado al respaldar: ${e.message}")
        }
        report(r.message, r.ok)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        manager = BackupManager(this, prefs)
        thread = HandlerThread("gd-watch").also { it.start() }
        handler = Handler(thread.looper)

        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIF_ID, buildNotification(getString(R.string.notif_watching)))
        } catch (e: Exception) {
            prefs.lastMessage = "✘ No se pudo iniciar el guardián: ${e.message}"
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            lastEventTs = System.currentTimeMillis()
            handler.post(poll)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        super.onDestroy()
    }

    private fun checkEvents() {
        if (!Perms.hasUsageAccess(this)) {
            if (!warnedNoUsage) {
                warnedNoUsage = true
                report("Falta el «Acceso de uso»: sin él no puedo detectar cuándo cierras el juego.", false)
            }
            return
        }
        warnedNoUsage = false

        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val from = maxOf(lastEventTs + 1, now - 60_000L)
        val events = usm.queryEvents(from, now) ?: return
        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            if (ev.timeStamp > lastEventTs) lastEventTs = ev.timeStamp
            if (ev.packageName != Config.GAME_PKG) continue
            when (ev.eventType) {
                EV_RESUMED -> handler.removeCallbacks(doBackup)
                EV_PAUSED, EV_STOPPED -> {
                    handler.removeCallbacks(doBackup)
                    handler.postDelayed(doBackup, Config.DEBOUNCE_MS)
                }
            }
        }
    }

    private fun report(msg: String, ok: Boolean) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        prefs.lastMessage = (if (ok) "✔ " else "✘ ") + time + " · " + msg
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(msg))
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_gd)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}
