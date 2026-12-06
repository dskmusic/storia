package com.dskmusic.storia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Servicio en primer plano mínimo: mientras la IA trabaja mantiene vivo el proceso y muestra el progreso. */
class BusyService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    // CPU despierta aunque se apague la pantalla (límite 30 min por seguridad).
    private var lock: android.os.PowerManager.WakeLock? = null
    override fun onDestroy() { runCatching { lock?.release() }; lock = null; super.onDestroy() }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (lock == null) lock = getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "storia:busy").apply { acquire(30 * 60_000L) }
        val n = progressNotif(this, i?.getIntExtra("label", 0) ?: 0, 0f)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 1
        private const val DONE_ID = 2

        private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)
        private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun progressNotif(c: Context, label: Int, p: Float): Notification {
            nm(c).createNotificationChannel(NotificationChannel("busy", c.getString(R.string.notif_ch_busy), NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(c, "busy").apply {
                setSmallIcon(R.drawable.ic_stat); setContentTitle(c.getString(R.string.app_name))
                if (label != 0) setContentText(c.getString(label))
                setOngoing(true); setOnlyAlertOnce(true); setContentIntent(open(c))
                setProgress(100, (p * 100).toInt().coerceIn(0, 100), p <= 0f)
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) // sin el retraso de ~10 s
            }.build()
        }

        // ponytail: si el sistema no deja arrancarlo (app ya en segundo plano) se sigue sin servicio.
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private var stopTask: Runnable? = null

        fun start(c: Context, label: Int) {
            stopTask?.let { handler.removeCallbacks(it); stopTask = null }   // trabajos encadenados: el servicio no llega a pararse
            runCatching { c.startForegroundService(Intent(c, BusyService::class.java).putExtra("label", label)) }
                .onFailure { android.util.Log.e("Storia", "foreground service failed", it) }
        }

        fun update(c: Context, label: Int, p: Float) { runCatching { nm(c).notify(ID, progressNotif(c, label, p)) } }
        /** Se para con un pequeño retraso: si otro trabajo empieza enseguida (p. ej. el turno y luego su imagen con la app en segundo plano) sigue el mismo servicio. */
        fun stop(c: Context) {
            val app = c.applicationContext
            stopTask?.let { handler.removeCallbacks(it) }
            stopTask = Runnable { stopTask = null; runCatching { app.stopService(Intent(app, BusyService::class.java)) } }.also { handler.postDelayed(it, 4000) }
        }

        /** Aviso final: prioridad alta, suena como alarma (no lo calla el modo silencio) y pide saltarse No molestar. */
        fun done(c: Context, label: Int) {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            // Sonido y vibración van a mano (uso ALARMA): el canal solo no los fuerza con silencio/ahorro de batería.
            nm(c).createNotificationChannel(NotificationChannel("done2", c.getString(R.string.notif_ch_done), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false)
                setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            runCatching {
                // Sonido normal de notificación (respeta silencio/volumen); solo la vibración va como alarma.
                val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply { audioAttributes = sound }?.play()
            }
            runCatching {
                val v = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") (c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1), attrs)
            }
            val n = Notification.Builder(c, "done2").setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(c.getString(R.string.app_name)).setContentText(c.getString(R.string.notif_done))
                .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setContentIntent(open(c)).build()
            runCatching { nm(c).notify(DONE_ID, n) }
        }
    }
}
