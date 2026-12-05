package com.grotto.sanctuary.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.grotto.sanctuary.MainActivity
import com.grotto.sanctuary.R
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.settings.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the soundscape playing with the screen off or the app in the background.
 * Runs only while sound is on; stops itself when sound is switched off, the sleep timer
 * finishes, or the notification's Stop action is pressed.
 */
class AudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SettingsStore.update { it.copy(soundOn = false) }
            shutDown()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Grotto:soundscape")
                .apply { acquire(10 * 60 * 60 * 1000L) }
            Soundscape.start(this)
            scope.launch {
                combine(SettingsStore.state, SleepTimer.asleep) { s, asleep -> s.soundOn && !asleep && s.backgroundAudio }
                    .collect { keep -> if (!keep) shutDown() }
            }
        }
        return START_NOT_STICKY
    }

    private fun shutDown() {
        val s = SettingsStore.state.value
        // If only the background toggle changed, the activity takes the audio back over.
        if (!s.soundOn || SleepTimer.asleep.value || !isRunning) Soundscape.stop()
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        isRunning = false
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away from recents ends the session.
        SettingsStore.update { it.copy(soundOn = false) }
        Soundscape.stop()
        stopForegroundCompat()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Soundscape", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while the grotto's ambience plays in the background"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, AudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lantern)
            .setContentTitle("Grotto")
            .setContentText("The soundscape is playing")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "soundscape"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "com.grotto.sanctuary.STOP_SOUND"

        @Volatile
        var isRunning = false
            private set

        /** Call only while the app is in the foreground (Android blocks background starts). */
        fun start(context: Context) {
            if (isRunning) return
            isRunning = true
            runCatching { ContextCompat.startForegroundService(context, Intent(context, AudioService::class.java)) }
                .onFailure { isRunning = false }
        }

        /** Stop the service but leave the audio to the caller. */
        fun stop(context: Context) {
            if (!isRunning) return
            isRunning = false
            context.stopService(Intent(context, AudioService::class.java))
        }
    }
}
