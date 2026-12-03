package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.ElevenLabsTts
import com.example.data.JarvisStore
import com.example.service.JarvisService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class ActiveOverlay { NONE, SETTINGS, DIAGNOSTICS }

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appCtx: Context = application.applicationContext

    val serviceRunning = JarvisStore.serviceRunning
    val orbState = JarvisStore.orbState
    val orbEmoji = JarvisStore.orbEmoji
    val audioLevel = JarvisStore.audioLevel
    val statusLine = JarvisStore.statusLine
    val liveTranscript = JarvisStore.liveTranscript
    val chatMessages = JarvisStore.chatMessages
    val uiConfig = JarvisStore.uiConfig
    val configVersion = JarvisStore.configVersion
    val activityLogs = JarvisStore.activityLogs
    val lastError = JarvisStore.lastError
    val crashLog = JarvisStore.crashLog
    val pendingApkUrl = JarvisStore.pendingApkUrl
    val voskStatus = JarvisStore.voskStatus

    private val _overlay = MutableStateFlow(ActiveOverlay.NONE)
    val overlay: StateFlow<ActiveOverlay> = _overlay.asStateFlow()

    private val _voiceTestStatus = MutableStateFlow("")
    val voiceTestStatus: StateFlow<String> = _voiceTestStatus.asStateFlow()

    private val _voiceTestFailedPendingKeep = MutableStateFlow<Pair<String, String>?>(null)
    val voiceTestFailedPendingKeep: StateFlow<Pair<String, String>?> = _voiceTestFailedPendingKeep.asStateFlow()

    init {
        JarvisStore.init(appCtx)
    }

    fun openOverlay(target: ActiveOverlay) {
        _overlay.value = target
    }

    fun closeOverlay() {
        _overlay.value = ActiveOverlay.NONE
    }

    fun toggleService() {
        if (serviceRunning.value) {
            JarvisService.stopService(appCtx)
        } else {
            JarvisService.startService(appCtx)
        }
    }

    fun onOrbTapped() {
        val svc = JarvisService.instance
        if (svc == null) {
            JarvisService.startService(appCtx)
            JarvisStore.setOrbEmoji("✨")
            JarvisStore.setStatusLine("Starting Jarvis...")
        } else {
            svc.onOrbTapped()
        }
    }

    fun sendTypedCommand(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val svc = JarvisService.instance
        if (svc == null) {
            JarvisService.startService(appCtx)
            JarvisStore.addChatMessage(true, clean)
            JarvisStore.addChatMessage(false, "Jarvis सर्विस चालू हो रही है — 2 सेकंड बाद फिर भेजना।")
        } else {
            svc.sendUserTextToBrain(clean)
        }
    }

    fun readClipboard(): String {
        return runCatching {
            val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(appCtx)?.toString().orEmpty().trim()
        }.getOrDefault("")
    }

    fun saveConfigAndValidateVoice(
        updatedConfig: JSONObject,
        voiceIdChanged: Boolean
    ) {
        val apiKey = updatedConfig.optJSONObject("keys")?.optString("elevenlabs").orEmpty().trim()
        val voiceId = updatedConfig.optString("elevenlabsVoiceId").orEmpty().trim()

        if (voiceIdChanged && voiceId.isNotBlank()) {
            _voiceTestStatus.value = "Testing ElevenLabs Voice ID..."
            viewModelScope.launch {
                val tts = JarvisService.instance?.getTts() ?: ElevenLabsTts(appCtx) {}
                val result = tts.testVoice(apiKey, voiceId)
                if (JarvisService.instance == null) tts.release()
                if (result.ok) {
                    _voiceTestStatus.value = "✅ ${result.messageHinglish}"
                    _voiceTestFailedPendingKeep.value = null
                    persistConfig(updatedConfig)
                } else {
                    _voiceTestStatus.value = "⚠️ ${result.messageHinglish}"
                    _voiceTestFailedPendingKeep.value = Pair(updatedConfig.toString(), result.messageHinglish)
                }
            }
        } else {
            persistConfig(updatedConfig)
            _voiceTestStatus.value = "✅ Settings saved"
        }
    }

    fun confirmKeepFailedVoiceId(keep: Boolean) {
        val pending = _voiceTestFailedPendingKeep.value
        _voiceTestFailedPendingKeep.value = null
        if (keep && pending != null) {
            runCatching { persistConfig(JSONObject(pending.first)) }
            _voiceTestStatus.value = "⚠️ Saved anyway (voice test had failed)"
        } else {
            _voiceTestStatus.value = "Voice ID save cancelled"
        }
    }

    fun testVoiceNow(apiKey: String, voiceId: String) {
        _voiceTestStatus.value = "Testing ElevenLabs voice..."
        viewModelScope.launch {
            val tts = JarvisService.instance?.getTts() ?: ElevenLabsTts(appCtx) {}
            val res = tts.testVoice(apiKey, voiceId)
            if (JarvisService.instance == null) tts.release()
            _voiceTestStatus.value = if (res.ok) "✅ ${res.messageHinglish}" else "⚠️ ${res.messageHinglish}"
        }
    }

    private fun persistConfig(obj: JSONObject) {
        JarvisStore.snapshot("settings_save")
        JarvisStore.saveConfigObject(obj)
        JarvisService.instance?.reloadBrainConfig()
    }

    fun updateUiSettings(hueDeg: Int, fontSizeSp: Int, showChat: Boolean) {
        JarvisStore.snapshot("ui_settings")
        val cur = JarvisStore.uiConfig.value
        val j = JSONObject().apply {
            put("title", cur.title)
            put("bg", cur.bg)
            put("accent", cur.accent)
            put("dim", cur.dim)
            put("card", cur.card)
            put("hueDeg", hueDeg)
            put("fontSizeSp", fontSizeSp)
            put("showChat", showChat)
        }
        JarvisStore.writeFile("ui.json", j.toString(2))
    }

    fun undoLastChange() {
        val ok = JarvisStore.undo()
        JarvisService.instance?.reloadBrainConfig()
        JarvisStore.addChatMessage(false, if (ok) "↩️ पिछला बदलाव वापस कर दिया।" else "Undo के लिए कोई बैकअप नहीं है।")
    }

    fun resetUi() {
        JarvisStore.resetUiToDefault()
        JarvisStore.addChatMessage(false, "🎨 UI डिफ़ॉल्ट ऑरेंज थीम पर रीसेट हो गया।")
    }

    fun triggerVoskDownload() {
        val svc = JarvisService.instance
        if (svc != null) {
            svc.triggerVoskDownload()
        } else {
            JarvisService.startService(appCtx)
        }
    }

    fun triggerModelRediscovery() {
        val svc = JarvisService.instance
        if (svc == null) {
            JarvisService.startService(appCtx)
            JarvisStore.addChatMessage(false, "Service start ho rahi hai — 2 second baad Re-discover dabao.")
        } else {
            svc.triggerModelDiscovery(true)
            JarvisStore.addChatMessage(false, "🔍 Sabhi AI providers ke models re-discover ho rahe hain...")
        }
    }

    fun startYouTubeLogin() {
        val svc = JarvisService.instance
        if (svc == null) {
            JarvisService.startService(appCtx)
            JarvisStore.addChatMessage(false, "Service start ho rahi hai, 2 second baad YouTube Login dabao.")
        } else {
            svc.startYouTubeLogin()
        }
    }

    fun runControlTest(): Boolean {
        return JarvisService.instance?.runControlTest() ?: false
    }

    fun installPendingApk() {
        val url = pendingApkUrl.value
        if (url.isNotBlank()) {
            JarvisService.instance?.installPendingApk(url)
        }
    }

    fun dismissCrashLog() = JarvisStore.clearCrashLog()

    fun getMemoryList(): List<String> {
        val arr = runCatching { JSONArray(JarvisStore.readFile("memory.json")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun addMemoryFact(fact: String) {
        val clean = fact.trim()
        if (clean.isEmpty()) return
        val list = getMemoryList() + clean
        val arr = JSONArray().apply { list.forEach { put(it) } }
        JarvisStore.writeFile("memory.json", arr.toString(2))
        JarvisService.instance?.reloadBrainConfig()
    }

    fun removeMemoryFact(index: Int) {
        val list = getMemoryList().toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            val arr = JSONArray().apply { list.forEach { put(it) } }
            JarvisStore.writeFile("memory.json", arr.toString(2))
            JarvisService.instance?.reloadBrainConfig()
        }
    }
}
