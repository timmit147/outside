package nl.timmit147.outside

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.graphics.Color
import android.graphics.Typeface
import android.content.Context

class MainActivity : Activity() {
    private lateinit var screen: TextView
    private var accumulated = 0L
    private var startedAt = 0L
    private var running = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("outside", Context.MODE_PRIVATE) }

    private val ticker = object : Runnable {
        override fun run() {
            render()
            if (running) handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accumulated = prefs.getLong("elapsed", 0L)
        running = false
        screen = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 42f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(24, 24, 24, 24)
            setOnClickListener { toggle() }
            contentDescription = "Tap to start or pause the outside timer"
        }
        setContentView(screen)
        render()
    }

    private fun toggle() {
        if (running) {
            accumulated += SystemClock.elapsedRealtime() - startedAt
            running = false
            save()
        } else {
            startedAt = SystemClock.elapsedRealtime()
            running = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
        render()
    }

    private fun render() {
        val elapsed = accumulated + if (running) SystemClock.elapsedRealtime() - startedAt else 0L
        val totalSeconds = elapsed / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        screen.text = String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
        screen.setBackgroundColor(if (running) Color.rgb(38, 166, 91) else Color.rgb(238, 240, 238))
        screen.setTextColor(if (running) Color.WHITE else Color.rgb(48, 56, 50))
        if (!running) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun save() {
        prefs.edit().putLong("elapsed", accumulated).apply()
    }

    override fun onStop() {
        if (running) {
            accumulated += SystemClock.elapsedRealtime() - startedAt
            running = false
            save()
            render()
        }
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }
}
