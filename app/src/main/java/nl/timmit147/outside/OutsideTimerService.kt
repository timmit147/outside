package nl.timmit147.outside

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class OutsideTimerService : Service() {
    private val prefs by lazy { getSharedPreferences("outside_local", Context.MODE_PRIVATE) }
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAndSave()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (!prefs.getBoolean(KEY_RUNNING, false)) {
                    prefs.edit()
                        .putBoolean(KEY_RUNNING, true)
                        .putLong(KEY_START_WALL, System.currentTimeMillis())
                        .apply()
                }
            }
        }
        if (prefs.getBoolean(KEY_RUNNING, false)) {
            startForeground(NOTIFICATION_ID, buildNotification())
            return START_STICKY
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun stopAndSave() {
        if (!prefs.getBoolean(KEY_RUNNING, false)) return
        val start = prefs.getLong(KEY_START_WALL, System.currentTimeMillis())
        val duration = (System.currentTimeMillis() - start).coerceAtLeast(0L)
        val raw = prefs.getString("daily_totals", "{}") ?: "{}"
        val totals = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        var cursor = start
        val end = start + duration
        while (cursor < end) {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = cursor
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            val segmentEnd = minOf(end, calendar.timeInMillis)
            val key = dateFormat.format(Date(cursor))
            totals.put(key, totals.optLong(key, 0L) + (segmentEnd - cursor))
            cursor = segmentEnd
        }
        prefs.edit()
            .putString("daily_totals", totals.toString())
            .putBoolean(KEY_RUNNING, false)
            .remove(KEY_START_WALL)
            .apply()
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_outside)
            .setContentTitle("outside is actief")
            .setContentText("Je buitentijd wordt bijgehouden.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Buitentijd", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "nl.timmit147.outside.START"
        const val ACTION_STOP = "nl.timmit147.outside.STOP"
        const val KEY_RUNNING = "timer_running"
        const val KEY_START_WALL = "timer_start_wall"
        private const val CHANNEL_ID = "outside_timer"
        private const val NOTIFICATION_ID = 147
    }
}
