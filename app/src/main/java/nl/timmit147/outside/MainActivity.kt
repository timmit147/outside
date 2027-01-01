package nl.timmit147.outside

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.Color
import android.graphics.Typeface
import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var timerView: TextView
    private lateinit var history: LinearLayout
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
        loadDailyTotals()
        buildLayout()
        render()
    }

    private fun buildLayout() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(20, 24, 20, 12)
            setBackgroundColor(Color.rgb(245, 246, 244))
            setOnClickListener { toggleTimer() }
        }
        setContentView(root)

        val title = TextView(this).apply {
            text = "outside"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(48, 56, 50))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, 4, 0, 18)
            isClickable = false
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))

        timerView = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 42f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(12, 35, 12, 35)
            setOnClickListener { toggleTimer() }
            contentDescription = "Tik om de buitentijd te starten of pauzeren"
        }
        root.addView(timerView, LinearLayout.LayoutParams(-1, 190))

        val historyTitle = TextView(this).apply {
            text = "PER DAG"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(115, 122, 116))
            setPadding(4, 25, 4, 12)
            isClickable = false
        }
        root.addView(historyTitle)

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            setOnClickListener { toggleTimer() }
        }
        history = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = false
        }
        scroll.addView(history)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun toggleTimer() {
        if (running) {
            commitRunningSession()
            running = false
            handler.removeCallbacks(ticker)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            startedAtElapsed = SystemClock.elapsedRealtime()
            startedAtWall = System.currentTimeMillis()
            running = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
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
            val duration = (SystemClock.elapsedRealtime() - startedAtElapsed).coerceAtLeast(0L)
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
        timerView.setBackgroundColor(if (running) Color.rgb(38, 166, 91) else Color.rgb(226, 230, 225))
        timerView.setTextColor(if (running) Color.WHITE else Color.rgb(48, 56, 50))

        history.removeAllViews()
        val sorted = totals.entries.filter { it.value > 0L }.sortedByDescending { it.key }
        if (sorted.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Je buitentijd verschijnt hier."
                textSize = 14f
                setTextColor(Color.rgb(135, 141, 135))
                setPadding(4, 8, 4, 8)
                isClickable = false
            }
            history.addView(empty)
        } else {
            sorted.forEach { (key, millis) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(4, 13, 4, 13)
                    isClickable = false
                }
                val date = try {
                    if (key == today) "Vandaag" else dateLabelFormat.format(dateKeyFormat.parse(key) ?: Date())
                } catch (_: Exception) { key }
                val dateText = TextView(this).apply {
                    text = date.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("nl", "NL")) else it.toString() }
                    textSize = 15f
                    setTextColor(Color.rgb(65, 73, 66))
                    isClickable = false
                }
                val timeText = TextView(this).apply {
                    text = formatDuration(millis)
                    textSize = 15f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(Color.rgb(48, 56, 50))
                    gravity = Gravity.END
                    isClickable = false
                }
                row.addView(dateText, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(timeText)
                history.addView(row)
                val divider = View(this).apply { setBackgroundColor(Color.rgb(226, 229, 225)) }
                history.addView(divider, LinearLayout.LayoutParams(-1, 1))
            }
        }
    }

    private fun formatDuration(millis: Long): String {
        val seconds = millis / 1000L
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600L, (seconds % 3600L) / 60L, seconds % 60L)
    }

    override fun onStop() {
        if (running) {
            commitRunningSession()
            running = false
            handler.removeCallbacks(ticker)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            render()
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }
}
