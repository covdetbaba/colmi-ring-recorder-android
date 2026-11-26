package colmi.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps the app alive while a ring is held connected or recording, with the screen off too.
 * The CPU is kept awake (partial wake lock) only while recording.
 */
class RecordingService : Service() {
    companion object {
        private const val CHANNEL = "recording"
        private const val ID = 1
        @Volatile private var instance: RecordingService? = null
        @Volatile private var awake = false

        fun start(ctx: Context) {
            if (instance != null) return
            try { ctx.startForegroundService(Intent(ctx, RecordingService::class.java)) } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            awake = false
            try { ctx.stopService(Intent(ctx, RecordingService::class.java)) } catch (_: Exception) {}
        }

        /** Hold the CPU awake (recording) or let it sleep (only holding the link). */
        fun setAwake(on: Boolean) {
            awake = on
            instance?.applyAwake()
        }

        fun update(ctx: Context, text: String) {
            if (instance == null) return
            try { ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, text)) } catch (_: Exception) {}
        }

        private fun build(ctx: Context, text: String): Notification {
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ring)
                .setContentTitle(if (Core.recording) "Ring Recorder is recording" else "Ring Recorder: ring connected")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .build()
        }
    }

    private var wake: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
        val n = build(this, if (Core.recording) "Starting" else "Connecting")
        try {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: Exception) {
            try { startForeground(ID, n) } catch (_: Exception) {}
        }
        instance = this
        applyAwake()
    }

    private fun applyAwake() {
        try {
            if (awake) {
                if (wake == null) wake = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RingRecorder:recording")
                    .apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }
            } else {
                wake?.release()
                wake = null
            }
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        instance = null
        try { wake?.release() } catch (_: Exception) {}
        wake = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
