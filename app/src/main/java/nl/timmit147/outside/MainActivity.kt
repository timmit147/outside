package nl.timmit147.outside

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.graphics.Typeface
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var timerView: TextView
    private var running = false
    private var startedAtElapsed = 0L
    private var startedAtWall = 0L
    private val dailyTotals = linkedMapOf<String, Long>()
    private val prefs by lazy { getSharedPreferences("outside_local", Context.MODE_PRIVATE) }
    private val dateKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    private val dateLabelFormat = SimpleDateFormat("EEE d MMM", Locale("nl", "NL"))

    private val ticker = object : Runnable {
        override fun run() {
            render()
            if (running) handler.postDelayed(this, 250)
        }
    }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        loadDailyTotals()
        running = prefs.getBoolean(OutsideTimerService.KEY_RUNNING, false)
        startedAtWall = prefs.getLong(OutsideTimerService.KEY_START_WALL, 0L)
        buildLayout()
        render()
        if (running) {
            handler.post(ticker)
        }
    }

    private fun buildLayout() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(226, 230, 225))
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleTimer() }
        }
        setContentView(root)

        timerView = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 46f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.rgb(48, 56, 50))
            isClickable = false
            isFocusable = false
            contentDescription = "Tik om de buitentijd te starten of pauzeren"
        }
        root.addView(timerView, LinearLayout.LayoutParams(-1, -2))
    }

    private fun toggleTimer() {
        if (running) {
            android.app.AlertDialog.Builder(this)
                .setMessage("Timer stoppen?")
                .setNegativeButton("Doorgaan", null)
                .setPositiveButton("Stoppen") { _, _ -> stopTimerConfirmed() }
                .show()
        } else {
            android.app.AlertDialog.Builder(this)
                .setMessage("Timer starten?")
                .setNegativeButton("Annuleren", null)
                .setPositiveButton("Starten") { _, _ -> startTimerConfirmed() }
                .show()
        }
    }

    private fun startTimerConfirmed() {
        val intent = Intent(this, OutsideTimerService::class.java).apply {
            action = OutsideTimerService.ACTION_START
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        running = true
        startedAtWall = System.currentTimeMillis()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        render()
    }

    private fun stopTimerConfirmed() {
        val intent = Intent(this, OutsideTimerService::class.java).apply {
            action = OutsideTimerService.ACTION_STOP
        }
        startService(intent)
        running = false
        handler.removeCallbacks(ticker)
        render()
    }

    private fun commitRunningSession() {
        if (!running) return
        val duration = (SystemClock.elapsedRealtime() - startedAtElapsed).coerceAtLeast(0L)
        addSessionToTotals(startedAtWall, duration)
        saveDailyTotals()
    }

    private fun addSessionToTotals(startWall: Long, duration: Long) {
        if (duration <= 0L) return
        var cursor = startWall
        val end = startWall + duration
        while (cursor < end) {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = cursor
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            val midnight = calendar.timeInMillis
            val segmentEnd = minOf(end, midnight)
            val key = dateKeyFormat.format(Date(cursor))
            dailyTotals[key] = (dailyTotals[key] ?: 0L) + (segmentEnd - cursor)
            cursor = segmentEnd
        }
    }

    private fun loadDailyTotals() {
        dailyTotals.clear()
        val raw = prefs.getString("daily_totals", "{}") ?: "{}"
        try {
            val json = JSONObject(raw)
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                dailyTotals[key] = json.optLong(key, 0L).coerceAtLeast(0L)
            }
        } catch (_: Exception) {
            dailyTotals.clear()
        }
    }

    private fun saveDailyTotals() {
        val json = JSONObject()
        dailyTotals.forEach { (date, millis) -> json.put(date, millis) }
        prefs.edit().putString("daily_totals", json.toString()).apply()
    }

    private fun previewTotals(): Map<String, Long> {
        val result = dailyTotals.toMutableMap()
        if (running) {
            val duration = (System.currentTimeMillis() - startedAtWall).coerceAtLeast(0L)
            var cursor = startedAtWall
            val end = startedAtWall + duration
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
                val key = dateKeyFormat.format(Date(cursor))
                result[key] = (result[key] ?: 0L) + (segmentEnd - cursor)
                cursor = segmentEnd
            }
        }
        return result
    }

    private fun render() {
        if (!::timerView.isInitialized) return
        val totals = previewTotals()
        val today = dateKeyFormat.format(Date())
        timerView.text = formatDuration(totals[today] ?: 0L)
        val background = if (running) Color.rgb(38, 166, 91) else Color.rgb(226, 230, 225)
        root.setBackgroundColor(background)
        timerView.setTextColor(if (running) Color.WHITE else Color.rgb(48, 56, 50))
    }

    private fun formatDuration(millis: Long): String {
        val seconds = millis / 1000L
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600L, (seconds % 3600L) / 60L, seconds % 60L)
    }

    override fun onResume() {
        super.onResume()
        running = prefs.getBoolean(OutsideTimerService.KEY_RUNNING, false)
        startedAtWall = prefs.getLong(OutsideTimerService.KEY_START_WALL, 0L)
        render()
        handler.removeCallbacks(ticker)
        if (running) handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }
}
