package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val timestamp: String
)

data class UiThemeConfig(
    val title: String = "J.A.R.V.I.S",
    val bg: String = "#05060A",
    val accent: String = "#FF8C1A",
    val dim: String = "#A06A2C",
    val card: String = "#0E1018",
    val hueDeg: Int = 0,
    val fontSizeSp: Int = 14,
    val showChat: Boolean = true
)

object JarvisStore {
    @Volatile
    private var appContext: Context? = null
    private var initialized = false

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _orbState = MutableStateFlow("idle")
    val orbState: StateFlow<String> = _orbState.asStateFlow()

    private val _orbEmoji = MutableStateFlow("")
    val orbEmoji: StateFlow<String> = _orbEmoji.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusLine = MutableStateFlow("IDLE — Tap START or Orb")
    val statusLine: StateFlow<String> = _statusLine.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _uiConfig = MutableStateFlow(UiThemeConfig())
    val uiConfig: StateFlow<UiThemeConfig> = _uiConfig.asStateFlow()

    private val _configVersion = MutableStateFlow(0)
    val configVersion: StateFlow<Int> = _configVersion.asStateFlow()

    private val _activityLogs = MutableStateFlow<List<String>>(emptyList())
    val activityLogs: StateFlow<List<String>> = _activityLogs.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private val _crashLog = MutableStateFlow("")
    val crashLog: StateFlow<String> = _crashLog.asStateFlow()

    private val _pendingApkUrl = MutableStateFlow("")
    val pendingApkUrl: StateFlow<String> = _pendingApkUrl.asStateFlow()

    private val _voskStatus = MutableStateFlow("Not downloaded")
    val voskStatus: StateFlow<String> = _voskStatus.asStateFlow()

    private var msgIdSeq = 1L

    fun init(context: Context) {
        appContext = context.applicationContext
        if (initialized) return
        initialized = true
        installCrashHandler(context.applicationContext)
        seedDefaultFiles(context.applicationContext)
        loadUiConfigFromDisk()
        loadActivityLogsFromDisk()
        val crashFile = File(context.filesDir, "crash.log")
        if (crashFile.exists()) {
            _crashLog.value = crashFile.readText().take(2000)
        }
        val voskDir = File(context.filesDir, "vosk")
        if (voskDir.exists() && File(voskDir, "conf").exists()) {
            _voskStatus.value = "Ready (offline)"
        }
    }

    private fun installCrashHandler(ctx: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val f = File(ctx.filesDir, "crash.log")
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                f.writeText("[$stamp] Thread ${thread.name}: ${throwable.stackTraceToString().take(3000)}")
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun clearCrashLog() {
        _crashLog.value = ""
        appContext?.let { File(it.filesDir, "crash.log").delete() }
    }

    private fun seedDefaultFiles(ctx: Context) {
        File(ctx.filesDir, "skills").mkdirs()
        File(ctx.filesDir, "backup").mkdirs()

        val orbFile = File(ctx.filesDir, "orb.html")
        if (!orbFile.exists()) {
            runCatching {
                ctx.assets.open("orb.html").use { input ->
                    orbFile.writeBytes(input.readBytes())
                }
            }
        }
        if (!File(ctx.filesDir, "config.json").exists()) {
            writeFile("config.json", defaultConfigJson())
        }
        if (!File(ctx.filesDir, "ui.json").exists()) {
            writeFile("ui.json", defaultUiJson())
        }
        if (!File(ctx.filesDir, "memory.json").exists()) {
            writeFile("memory.json", "[]")
        }
        if (!File(ctx.filesDir, "triggers.json").exists()) {
            writeFile(
                "triggers.json",
                """[
  {"id":"def_sms","on":"sms","match":"","say":"नया SMS आया है {sender} से: {body}","cooldown_s":15,"emoji":"💬","enabled":true},
  {"id":"def_call","on":"call_ringing","match":"","say":"{caller} का कॉल आ रहा है।","cooldown_s":10,"emoji":"📞","enabled":true},
  {"id":"def_wa","on":"notification","match":"whatsapp","say":"WhatsApp पर {title} का मैसेज आया: {text}","cooldown_s":15,"emoji":"💬","enabled":true}
]"""
            )
        }
        if (!File(ctx.filesDir, "reminders.json").exists()) {
            writeFile("reminders.json", "[]")
        }
        if (!File(ctx.filesDir, "activity.json").exists()) {
            writeFile("activity.json", "[]")
        }
    }

    fun defaultConfigJson(): String = JSONObject().apply {
        put("wakeWord", "jarvis")
        put("keys", JSONObject().apply {
            put("gemini", "")
            put("groq", "")
            put("openrouter", "")
            put("elevenlabs", "")
        })
        put("elevenlabsVoiceId", "")
        put("youtube", JSONObject().apply {
            put("clientId", "")
            put("clientSecret", "")
            put("apiKey", "")
            put("refreshToken", "")
            put("accessToken", "")
            put("expiresAt", 0L)
        })
        put("meta", JSONObject().apply {
            put("token", "")
            put("accountId", "")
        })
        put("github", JSONObject().apply {
            put("token", "")
            put("repo", "")
            put("branch", "main")
            put("commitToMain", false)
        })
        put("safety", JSONObject().apply {
            put("confirmRisky", true)
            put("pin", "")
        })
        put("monitor", JSONObject().apply {
            put("quietStartHour", 23)
            put("quietEndHour", 7)
            put("dailyLimitMin", 240)
            put("breakEveryMin", 45)
            put("lateNightHour", 23)
            put("appLimits", JSONObject().apply {
                put("Instagram", 45)
                put("YouTube", 90)
            })
            put("speakAlerts", true)
            put("batteryLowPct", 18)
            put("overheatTempC", 42)
        })
        put("curiosity", JSONObject().apply {
            put("enabled", true)
            put("maxPerDay", 3)
            put("idleMinutes", 30)
        })
        put("sos", JSONObject().apply {
            put("keyword", "help me jarvis")
            put("contacts", JSONArray())
        })
        put("findPhone", JSONObject().apply {
            put("trustedNumber", "")
        })
        put("agent", JSONObject().apply {
            put("maxSteps", 14)
            put("maxSeconds", 150)
        })
        put("customPersona", "")
        put("discoveredModels", JSONObject().apply {
            put("updatedAt", 0L)
            put("roles", JSONObject())
        })
    }.toString(2)

    fun defaultUiJson(): String = JSONObject().apply {
        put("title", "J.A.R.V.I.S")
        put("bg", "#05060A")
        put("accent", "#FF8C1A")
        put("dim", "#A06A2C")
        put("card", "#0E1018")
        put("hueDeg", 0)
        put("fontSizeSp", 14)
        put("showChat", true)
    }.toString(2)

    private fun safeFile(relativePath: String): File? {
        val ctx = appContext ?: return null
        val clean = relativePath.replace("\\", "/").trimStart('/')
        if (clean.contains("..")) return null
        val f = File(ctx.filesDir, clean)
        if (!f.canonicalPath.startsWith(ctx.filesDir.canonicalPath)) return null
        return f
    }

    fun readFile(relativePath: String): String {
        val f = safeFile(relativePath) ?: return ""
        return if (f.exists() && f.isFile) runCatching { f.readText() }.getOrDefault("") else ""
    }

    fun writeFile(relativePath: String, content: String): Boolean {
        val f = safeFile(relativePath) ?: return false
        return runCatching {
            f.parentFile?.mkdirs()
            f.writeText(content)
            if (relativePath == "config.json") _configVersion.value += 1
            if (relativePath == "ui.json") loadUiConfigFromDisk()
            true
        }.getOrDefault(false)
    }

    fun deleteFile(relativePath: String): Boolean {
        val f = safeFile(relativePath) ?: return false
        return runCatching { f.delete() }.getOrDefault(false)
    }

    fun listFiles(relativeDir: String): List<String> {
        val d = safeFile(relativeDir) ?: return emptyList()
        if (!d.exists() || !d.isDirectory) return emptyList()
        return d.listFiles()?.map { it.name }?.sorted() ?: emptyList()
    }

    fun getConfigObject(): JSONObject {
        val raw = readFile("config.json")
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject(defaultConfigJson()) }
    }

    fun saveConfigObject(obj: JSONObject) {
        writeFile("config.json", obj.toString(2))
    }

    fun snapshot(label: String): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            val backupRoot = File(ctx.filesDir, "backup")
            backupRoot.mkdirs()
            val slot = File(backupRoot, "${System.currentTimeMillis()}_${label.take(20)}")
            slot.mkdirs()
            listOf("config.json", "ui.json", "orb.html", "triggers.json", "memory.json").forEach { name ->
                val src = File(ctx.filesDir, name)
                if (src.exists()) src.copyTo(File(slot, name), overwrite = true)
            }
            // Keep max 10 backup slots
            val slots = backupRoot.listFiles()?.sortedBy { it.name } ?: emptyList()
            if (slots.size > 10) {
                slots.take(slots.size - 10).forEach { it.deleteRecursively() }
            }
            true
        }.getOrDefault(false)
    }

    fun undo(): Boolean {
        val ctx = appContext ?: return false
        val backupRoot = File(ctx.filesDir, "backup")
        val slots = backupRoot.listFiles()?.sortedBy { it.name } ?: return false
        val latest = slots.lastOrNull() ?: return false
        return runCatching {
            latest.listFiles()?.forEach { f ->
                f.copyTo(File(ctx.filesDir, f.name), overwrite = true)
            }
            latest.deleteRecursively()
            loadUiConfigFromDisk()
            _configVersion.value += 1
            true
        }.getOrDefault(false)
    }

    fun resetUiToDefault() {
        val ctx = appContext ?: return
        snapshot("reset_ui")
        writeFile("ui.json", defaultUiJson())
        runCatching {
            ctx.assets.open("orb.html").use { input ->
                File(ctx.filesDir, "orb.html").writeBytes(input.readBytes())
            }
        }
        loadUiConfigFromDisk()
    }

    fun loadUiConfigFromDisk() {
        val raw = readFile("ui.json")
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return
        _uiConfig.value = UiThemeConfig(
            title = j.optString("title", "J.A.R.V.I.S"),
            bg = j.optString("bg", "#05060A"),
            accent = j.optString("accent", "#FF8C1A"),
            dim = j.optString("dim", "#A06A2C"),
            card = j.optString("card", "#0E1018"),
            hueDeg = j.optInt("hueDeg", 0),
            fontSizeSp = j.optInt("fontSizeSp", 14),
            showChat = j.optBoolean("showChat", true)
        )
    }

    private fun loadActivityLogsFromDisk() {
        val raw = readFile("activity.json")
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) list.add(arr.optString(i))
        _activityLogs.value = list
    }

    fun appendActivity(entry: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$stamp] $entry"
        val updated = (_activityLogs.value + line).takeLast(150)
        _activityLogs.value = updated
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        writeFile("activity.json", arr.toString())
    }

    fun addChatMessage(isUser: Boolean, text: String) {
        if (text.isBlank()) return
        val stamp = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        val msg = ChatMessage(id = msgIdSeq++, isUser = isUser, text = text, timestamp = stamp)
        _chatMessages.value = (_chatMessages.value + msg).takeLast(80)
    }

    fun setServiceRunning(running: Boolean) { _serviceRunning.value = running }
    fun setOrbState(state: String) { _orbState.value = state }
    fun setOrbEmoji(emoji: String) { _orbEmoji.value = emoji }
    fun setAudioLevel(level: Float) { _audioLevel.value = level.coerceIn(0f, 1f) }
    fun setStatusLine(line: String) { _statusLine.value = line }
    fun setLiveTranscript(text: String) { _liveTranscript.value = text }
    fun setLastError(err: String) { _lastError.value = err }
    fun setPendingApkUrl(url: String) { _pendingApkUrl.value = url }
    fun setVoskStatus(status: String) { _voskStatus.value = status }
    fun getOrbFile(): File? = appContext?.let { File(it.filesDir, "orb.html") }
}
