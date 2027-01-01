package nl.timmit147.outside

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.graphics.Typeface
import android.content.Context
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
import android.net.Uri
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var screen: TextView
    private lateinit var status: TextView
    private var accumulated = 0L
    private var startedAt = 0L
    private var running = false
    private var accessToken: String? = null
    private var username: String? = null
    private var fileSha: String? = null
    @Volatile private var deviceLoginInProgress = false
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("outside", Context.MODE_PRIVATE) }
    private val securePrefs by lazy {
        val key = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            this, "outside_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val ticker = object : Runnable {
        override fun run() {
            renderTimer()
            if (running) handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accumulated = prefs.getLong("elapsed", 0L)
        accessToken = securePrefs.getString("token", null)
        username = securePrefs.getString("username", null)
        buildLayout()
        if (accessToken != null) {
            showTimer()
        } else if (prefs.getString("device_code", null) != null) {
            val userCode = prefs.getString("user_code", "") ?: ""
            val verifyUrl = prefs.getString("verify_url", "https://github.com/login/device") ?: "https://github.com/login/device"
            showDeviceCode(verifyUrl, userCode, false)
            resumeDeviceLogin()
        } else {
            showLogin()
        }
    }

    private fun buildLayout() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
        }
        setContentView(root)
    }

    private fun showLogin() {
        root.removeAllViews()
        root.setBackgroundColor(Color.rgb(238, 240, 238))
        val title = TextView(this).apply {
            text = "outside"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(48, 56, 50))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        status = TextView(this).apply {
            text = "Log in met GitHub om je tijd te synchroniseren."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(70, 78, 72))
            setPadding(8, 24, 8, 24)
        }
        val login = Button(this).apply {
            text = "Inloggen met GitHub"
            setOnClickListener { startDeviceLogin() }
        }
        root.addView(title)
        root.addView(status)
        root.addView(login)
    }

    private fun startDeviceLogin() {
        if (deviceLoginInProgress) return
        status.text = "Verbinding maken met GitHub…"
        worker.execute {
            try {
                val response = postForm(
                    "https://github.com/login/device/code",
                    mapOf("client_id" to CLIENT_ID, "scope" to "public_repo"),
                    null
                )
                val data = parseForm(response)
                val deviceCode = data["device_code"] ?: error("GitHub gaf geen apparaatcode terug: $response")
                val userCode = data["user_code"] ?: error("GitHub gaf geen gebruikerscode terug: $response")
                val verifyUrl = data["verification_uri"] ?: "https://github.com/login/device"
                val interval = (data["interval"]?.toLongOrNull() ?: 5L) * 1000L
                val expiresAt = System.currentTimeMillis() + (data["expires_in"]?.toLongOrNull() ?: 900L) * 1000L
                prefs.edit()
                    .putString("device_code", deviceCode)
                    .putString("user_code", userCode)
                    .putString("verify_url", verifyUrl)
                    .putLong("device_interval", interval)
                    .putLong("device_expires_at", expiresAt)
                    .apply()
                handler.post { showDeviceCode(verifyUrl, userCode, true) }
                pollForDeviceToken(deviceCode, interval, expiresAt)
            } catch (e: Exception) {
                deviceLoginInProgress = false
                handler.post { status.text = e.message ?: "Inloggen mislukt. Probeer opnieuw." }
            }
        }
    }

    private fun resumeDeviceLogin() {
        if (deviceLoginInProgress) return
        val deviceCode = prefs.getString("device_code", null) ?: return
        val interval = prefs.getLong("device_interval", 5000L)
        val expiresAt = prefs.getLong("device_expires_at", 0L)
        worker.execute { pollForDeviceToken(deviceCode, interval, expiresAt) }
    }

    private fun pollForDeviceToken(deviceCode: String, initialInterval: Long, expiresAt: Long) {
        if (deviceLoginInProgress) return
        deviceLoginInProgress = true
        try {
            var interval = initialInterval.coerceAtLeast(5000L)
            while (System.currentTimeMillis() < expiresAt) {
                Thread.sleep(interval)
                val tokenResponse = postForm(
                    "https://github.com/login/oauth/access_token",
                    mapOf(
                        "client_id" to CLIENT_ID,
                        "device_code" to deviceCode,
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
                    ),
                    null
                )
                val tokenData = parseForm(tokenResponse)
                val token = tokenData["access_token"]
                if (!token.isNullOrBlank()) {
                    val user = apiGet("/user", token).getString("login")
                    securePrefs.edit().putString("token", token).putString("username", user).apply()
                    prefs.edit()
                        .remove("device_code")
                        .remove("user_code")
                        .remove("verify_url")
                        .remove("device_interval")
                        .remove("device_expires_at")
                        .apply()
                    accessToken = token
                    username = user
                    try { syncFromGitHub() } catch (_: Exception) { }
                    deviceLoginInProgress = false
                    handler.post { showTimer() }
                    return
                }
                when (tokenData["error"]) {
                    "authorization_pending" -> Unit
                    "slow_down" -> interval += 5000L
                    "access_denied" -> error("De GitHub-toestemming is geweigerd. Tik opnieuw op verbinden.")
                    "expired_token" -> error("De GitHub-code is verlopen. Tik opnieuw op verbinden.")
                    else -> error(tokenData["error_description"] ?: tokenData["error"] ?: "GitHub-login mislukt")
                }
                prefs.edit().putLong("device_interval", interval).apply()
            }
            error("De GitHub-code is verlopen. Tik opnieuw op verbinden.")
        } catch (e: Exception) {
            handler.post {
                if (accessToken == null && ::status.isInitialized) {
                    status.text = e.message ?: "Verbinding mislukt. Probeer opnieuw."
                }
            }
            if (e.message?.contains("verlopen") == true || e.message?.contains("geweigerd") == true) {
                prefs.edit().remove("device_code").remove("user_code").remove("verify_url")
                    .remove("device_interval").remove("device_expires_at").apply()
            }
        } finally {
            deviceLoginInProgress = false
        }
    }

    private fun showDeviceCode(verifyUrl: String, userCode: String, openBrowser: Boolean = true) {
        root.removeAllViews()
        root.setBackgroundColor(Color.rgb(238, 240, 238))

        val title = TextView(this).apply {
            text = "Bijna verbonden"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(48, 56, 50))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val instruction = TextView(this).apply {
            text = "GitHub wordt geopend. De code is alvast gekopieerd. Plak hem daar om toestemming te geven."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(70, 78, 72))
            setPadding(12, 22, 12, 22)
        }
        val code = TextView(this).apply {
            text = userCode
            textSize = 34f
            gravity = Gravity.CENTER
            typeface = Typeface.create("monospace", Typeface.BOLD)
            setTextColor(Color.rgb(38, 120, 75))
            setPadding(12, 18, 12, 18)
        }
        val copy = Button(this).apply {
            text = "Code opnieuw kopiëren"
            setOnClickListener {
                copyDeviceCode(userCode)
                Toast.makeText(this@MainActivity, "Code gekopieerd", Toast.LENGTH_SHORT).show()
            }
        }
        val open = Button(this).apply {
            text = "GitHub opnieuw openen"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verifyUrl)))
            }
        }
        root.addView(title)
        root.addView(instruction)
        root.addView(code)
        root.addView(copy)
        root.addView(open)

        copyDeviceCode(userCode)
        if (openBrowser) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verifyUrl)))
    }

    private fun copyDeviceCode(code: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("GitHub inlogcode", code))
    }

    private fun showTimer() {
        root.removeAllViews()
        root.setBackgroundColor(Color.rgb(238, 240, 238))
        screen = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 42f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(24, 24, 24, 24)
            setOnClickListener { toggle() }
            contentDescription = "Tik om de buitentijd te starten of pauzeren"
        }
        root.addView(screen, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = TextView(this).apply {
            text = "GitHub: @$username  ·  Uitloggen"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.GRAY)
            setPadding(8, 14, 8, 14)
            setOnClickListener {
                securePrefs.edit().remove("token").remove("username").apply()
                accessToken = null
                username = null
                showLogin()
            }
        }
        root.addView(footer)
        renderTimer()
        syncFromGitHubAsync()
    }

    private fun toggle() {
        if (running) {
            accumulated += SystemClock.elapsedRealtime() - startedAt
            running = false
            saveLocal()
            syncToGitHubAsync()
        } else {
            startedAt = SystemClock.elapsedRealtime()
            running = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
        renderTimer()
    }

    private fun renderTimer() {
        if (!::screen.isInitialized) return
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

    private fun saveLocal() {
        prefs.edit().putLong("elapsed", accumulated).apply()
    }

    private fun syncFromGitHubAsync() {
        worker.execute { try { syncFromGitHub() } catch (_: Exception) { } }
    }

    private fun syncFromGitHub() {
        val token = accessToken ?: return
        val user = username ?: return
        val path = "/repos/$REPO/contents/data/$user.json"
        try {
            val remote = apiGet(path, token)
            fileSha = remote.optString("sha").takeIf { it.isNotEmpty() }
            val encoded = remote.optString("content").replace("\n", "")
            if (encoded.isNotEmpty()) {
                val json = JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
                val remoteElapsed = json.optLong("elapsed_ms", 0L)
                if (!running && remoteElapsed > accumulated) {
                    accumulated = remoteElapsed
                    saveLocal()
                    handler.post { if (::screen.isInitialized) renderTimer() }
                }
            }
        } catch (_: Exception) {
            fileSha = null
        }
    }

    private fun syncToGitHubAsync() {
        worker.execute { try { syncToGitHub() } catch (_: Exception) { } }
    }

    private fun syncToGitHub() {
        val token = accessToken ?: return
        val user = username ?: return
        val path = "/repos/$REPO/contents/data/$user.json"
        var sha: String? = null
        try { sha = apiGet(path, token).optString("sha").takeIf { it.isNotEmpty() } } catch (_: Exception) { }
        val json = JSONObject().put("username", user).put("elapsed_ms", accumulated).put("updated_at_ms", System.currentTimeMillis())
        val content = Base64.encodeToString(json.toString(2).toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = JSONObject().put("message", "Update outside time for $user").put("content", content)
        if (sha != null) body.put("sha", sha)
        apiPut(path, token, body)
    }

    private fun apiGet(path: String, token: String): JSONObject {
        val connection = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connectTimeout = 15000
            readTimeout = 15000
        }
        return readJson(connection)
    }

    private fun apiPut(path: String, token: String, body: JSONObject): JSONObject {
        val connection = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 15000
            readTimeout = 15000
        }
        OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
        return readJson(connection)
    }

    private fun postForm(url: String, fields: Map<String, String>, token: String?): String {
        val body = fields.entries.joinToString("&") {
            java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connectTimeout = 15000
            readTimeout = 15000
        }
        OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val content = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IllegalStateException("GitHub-loginfout ($code): $content")
        return content
    }

    private fun parseForm(value: String): Map<String, String> {
        val trimmed = value.trim()
        if (trimmed.startsWith("{")) {
            val json = JSONObject(trimmed)
            return json.keys().asSequence().associateWith { key -> json.optString(key) }
        }
        return trimmed.split("&").mapNotNull {
            val parts = it.split("=", limit = 2)
            if (parts.size == 2) java.net.URLDecoder.decode(parts[0], "UTF-8") to java.net.URLDecoder.decode(parts[1], "UTF-8") else null
        }.toMap()
    }

    private fun readJson(connection: HttpURLConnection): JSONObject {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val content = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        if (code !in 200..299) throw IllegalStateException("GitHub-fout ($code): $content")
        return JSONObject(content)
    }

    override fun onStop() {
        if (running) {
            accumulated += SystemClock.elapsedRealtime() - startedAt
            running = false
            saveLocal()
            renderTimer()
            syncToGitHubAsync()
        }
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val CLIENT_ID = "Ov23li8etttPD0qDg09u"
        private const val REPO = "timmit147/outside"
    }
}
