package com.example.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.data.JarvisStore
import com.example.network.JarvisHttp
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.File
import java.util.concurrent.Executors

class VoiceEngine(
    private val context: Context,
    private val onCommandRecognized: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var voskModel: Model? = null
    private var voskService: SpeechService? = null
    private var speechRecognizer: SpeechRecognizer? = null

    @Volatile
    private var active = false
    @Volatile
    private var pausedForSpeech = false
    @Volatile
    private var inFollowUpWindow = false

    private var wakeWord: String = "jarvis"
    private var lastPartialText: String = ""
    private var partialCommitRunnable: Runnable? = null
    private var followUpExpiryRunnable: Runnable? = null

    // Saved stream volumes for zero-ding suppression (guaranteed restore)
    private var streamsMuted = false
    private var savedNotifVol = -1
    private var savedSysVol = -1
    private var savedMusicVol = -1

    fun setWakeWord(word: String) {
        val clean = word.trim().lowercase().ifBlank { "jarvis" }
        wakeWord = clean
        if (active && !pausedForSpeech && !inFollowUpWindow) {
            stopAllMicEngines()
            startWakeListening()
        }
    }

    fun start() {
        if (!hasMicPermission()) {
            JarvisStore.setOrbState("error")
            JarvisStore.setStatusLine("MIC ERROR: Microphone permission missing")
            JarvisStore.setLastError("Microphone permission not granted")
            return
        }
        active = true
        wakeWord = JarvisStore.getConfigObject().optString("wakeWord", "jarvis").ifBlank { "jarvis" }
        ensureVoskAndStartWake()
    }

    fun stop() {
        active = false
        inFollowUpWindow = false
        cancelPendingTimers()
        stopAllMicEngines()
        unmuteDingStreams()
        JarvisStore.setOrbState("idle")
        JarvisStore.setOrbEmoji("")
        JarvisStore.setLiveTranscript("")
        JarvisStore.setStatusLine("IDLE")
    }

    fun wakeNowByTap() {
        if (!hasMicPermission()) {
            JarvisStore.setStatusLine("MIC ERROR: Grant Microphone permission in Settings")
            return
        }
        active = true
        vibrateWake()
        JarvisStore.setOrbEmoji("✨")
        mainHandler.postDelayed({ startCommandCapture() }, 120)
    }

    fun setPausedForAssistantSpeech(speaking: Boolean) {
        pausedForSpeech = speaking
        if (speaking) {
            cancelPendingTimers()
            stopAllMicEngines()
            unmuteDingStreams()
        } else if (active) {
            // 28s follow-up listening window so no wake word is needed
            inFollowUpWindow = true
            followUpExpiryRunnable?.let { mainHandler.removeCallbacks(it) }
            followUpExpiryRunnable = Runnable {
                inFollowUpWindow = false
                if (active && !pausedForSpeech) {
                    stopAllMicEngines()
                    startWakeListening()
                }
            }
            mainHandler.postDelayed(followUpExpiryRunnable!!, 28_000L)
            mainHandler.postDelayed({
                if (active && !pausedForSpeech) startCommandCapture()
            }, 220)
        }
    }

    fun downloadVoskModelNow() {
        ioExecutor.execute {
            val voskDir = File(context.filesDir, "vosk")
            JarvisStore.setVoskStatus("Downloading 0%...")
            JarvisStore.setStatusLine("Downloading offline wake model (0%)...")
            val ok = JarvisHttp.downloadAndUnzipVosk(voskDir) { pct ->
                JarvisStore.setVoskStatus("Downloading $pct%...")
                JarvisStore.setStatusLine("Downloading offline wake model ($pct%)...")
            }
            if (ok) {
                JarvisStore.setVoskStatus("Ready (offline)")
                JarvisStore.setStatusLine("Offline wake model ready")
                if (active && !pausedForSpeech && !inFollowUpWindow) {
                    loadVoskAndListen()
                }
            } else {
                JarvisStore.setVoskStatus("Download failed")
                JarvisStore.setStatusLine("Vosk download failed — using tap/Google mode")
            }
        }
    }

    private fun ensureVoskAndStartWake() {
        if (isDevanagariOnly(wakeWord)) {
            JarvisStore.setStatusLine("LISTENING (Google continuous mode for Hindi wake word)")
            startCommandCapture()
            return
        }
        val voskDir = File(context.filesDir, "vosk")
        if (File(voskDir, "conf").exists()) {
            loadVoskAndListen()
        } else {
            downloadVoskModelNow()
        }
    }

    private fun loadVoskAndListen() {
        ioExecutor.execute {
            try {
                if (voskModel == null) {
                    val voskDir = File(context.filesDir, "vosk")
                    if (!File(voskDir, "conf").exists()) return@execute
                    voskModel = Model(voskDir.absolutePath)
                }
                mainHandler.post { startWakeListening() }
            } catch (e: Exception) {
                JarvisStore.setLastError("Vosk load error: ${e.message}")
                JarvisStore.setStatusLine("Wake model error — tap orb to speak")
            }
        }
    }

    private fun startWakeListening() {
        if (!active || pausedForSpeech) return
        stopAllMicEngines()
        unmuteDingStreams()

        if (isDevanagariOnly(wakeWord)) {
            startCommandCapture()
            return
        }

        val model = voskModel
        if (model == null) {
            JarvisStore.setOrbState("idle")
            JarvisStore.setStatusLine("IDLE — Tap orb to speak (downloading wake word)")
            return
        }

        try {
            val grammar = "[\"$wakeWord\", \"[unk]\"]"
            val rec = Recognizer(model, 16000.0f, grammar)
            val service = SpeechService(rec, 16000.0f)
            voskService = service
            JarvisStore.setOrbState("idle")
            JarvisStore.setOrbEmoji("")
            JarvisStore.setStatusLine("IDLE — Say \"$wakeWord\"")

            service.startListening(object : org.vosk.android.RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {
                    checkVoskWake(hypothesis)
                }

                override fun onResult(hypothesis: String?) {
                    checkVoskWake(hypothesis)
                }

                override fun onFinalResult(hypothesis: String?) {
                    checkVoskWake(hypothesis)
                }

                override fun onError(e: Exception?) {
                    JarvisStore.setStatusLine("MIC ERROR: ${e?.message ?: "Vosk error"}")
                }

                override fun onTimeout() {}
            })
        } catch (e: Exception) {
            JarvisStore.setLastError("Vosk mic start error: ${e.message}")
            JarvisStore.setStatusLine("MIC ERROR: ${e.message}")
        }
    }

    private fun checkVoskWake(jsonStr: String?) {
        if (jsonStr.isNullOrBlank()) return
        val text = runCatching {
            val j = JSONObject(jsonStr)
            j.optString("partial", j.optString("text", "")).lowercase()
        }.getOrDefault("")
        if (text.contains(wakeWord)) {
            mainHandler.post {
                if (!active || pausedForSpeech) return@post
                vibrateWake()
                JarvisStore.setOrbEmoji("✨")
                stopAllMicEngines()
                mainHandler.postDelayed({ startCommandCapture() }, 90)
            }
        }
    }

    private fun startCommandCapture() {
        if (!active || pausedForSpeech) return
        mainHandler.post {
            stopAllMicEngines()
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                JarvisStore.setOrbState("error")
                JarvisStore.setStatusLine("MIC ERROR: SpeechRecognizer unavailable")
                return@post
            }

            muteDingStreams()
            lastPartialText = ""
            JarvisStore.setOrbState("listening")
            JarvisStore.setOrbEmoji("👂")
            JarvisStore.setStatusLine("LISTENING...")

            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    JarvisStore.setStatusLine("LISTENING...")
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    JarvisStore.setAudioLevel(norm)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    JarvisStore.setAudioLevel(0f)
                }

                override fun onError(error: Int) {
                    cancelPartialCommit()
                    unmuteDingStreams()
                    JarvisStore.setAudioLevel(0f)
                    if (lastPartialText.isNotBlank()) {
                        val committed = lastPartialText
                        lastPartialText = ""
                        dispatchFinalSpeech(committed)
                        return
                    }
                    if (!active || pausedForSpeech) return
                    if (inFollowUpWindow && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        inFollowUpWindow = false
                        startWakeListening()
                    } else if (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        JarvisStore.setOrbState("error")
                        JarvisStore.setStatusLine("MIC ERROR ($error)")
                    } else {
                        mainHandler.postDelayed({
                            if (active && !pausedForSpeech) startWakeListening()
                        }, 350)
                    }
                }

                override fun onResults(results: Bundle?) {
                    cancelPartialCommit()
                    unmuteDingStreams()
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = list?.firstOrNull().orEmpty().trim()
                    lastPartialText = ""
                    if (best.isNotEmpty()) {
                        dispatchFinalSpeech(best)
                    } else if (active && !pausedForSpeech) {
                        startWakeListening()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = list?.firstOrNull().orEmpty().trim()
                    if (text.isEmpty() || text == lastPartialText) return
                    lastPartialText = text
                    JarvisStore.setLiveTranscript(text)
                    // Partial stability commit: unchanged for 900ms -> commit immediately!
                    cancelPartialCommit()
                    partialCommitRunnable = Runnable {
                        val stable = lastPartialText.trim()
                        if (stable.isNotEmpty() && active && !pausedForSpeech) {
                            lastPartialText = ""
                            stopSpeechRecognizerOnly()
                            unmuteDingStreams()
                            dispatchFinalSpeech(stable)
                        }
                    }
                    mainHandler.postDelayed(partialCommitRunnable!!, 900L)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            }
            runCatching { sr.startListening(intent) }.onFailure { e ->
                unmuteDingStreams()
                JarvisStore.setStatusLine("MIC ERROR: ${e.message}")
            }
        }
    }

    private fun dispatchFinalSpeech(text: String) {
        JarvisStore.setLiveTranscript(text)
        JarvisStore.setOrbState("thinking")
        JarvisStore.setStatusLine("THINKING...")
        onCommandRecognized(text)
    }

    private fun stopAllMicEngines() {
        runCatching {
            voskService?.stop()
            voskService?.shutdown()
        }
        voskService = null
        stopSpeechRecognizerOnly()
    }

    private fun stopSpeechRecognizerOnly() {
        runCatching {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    private fun cancelPartialCommit() {
        partialCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        partialCommitRunnable = null
    }

    private fun cancelPendingTimers() {
        cancelPartialCommit()
        followUpExpiryRunnable?.let { mainHandler.removeCallbacks(it) }
        followUpExpiryRunnable = null
    }

    private fun muteDingStreams() {
        if (streamsMuted) return
        try {
            savedNotifVol = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
            savedSysVol = audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM)
            savedMusicVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
            audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            streamsMuted = true
        } catch (_: SecurityException) {
            // DND restriction — ignore safely
        } catch (_: Exception) {
        }
    }

    private fun unmuteDingStreams() {
        if (!streamsMuted) return
        try {
            if (savedNotifVol >= 0) audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotifVol, 0)
            if (savedSysVol >= 0) audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, savedSysVol, 0)
            if (savedMusicVol >= 0) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, 0)
        } catch (_: Exception) {
        } finally {
            streamsMuted = false
        }
    }

    private fun vibrateWake() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(40)
                }
            }
        }
    }

    private fun isDevanagariOnly(w: String): Boolean {
        return w.any { it in '\u0900'..'\u097F' } && w.none { it in 'a'..'z' }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun release() {
        stop()
        runCatching { voskModel?.close() }
        voskModel = null
        ioExecutor.shutdownNow()
    }
}
