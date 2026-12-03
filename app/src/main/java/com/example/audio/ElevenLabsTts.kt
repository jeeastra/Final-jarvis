package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.data.JarvisStore
import com.example.network.JarvisHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

class ElevenLabsTts(
    private val context: Context,
    private val onSpeakingStateChanged: (Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playQueue = Channel<CompletableDeferred<SynthClip>>(Channel.UNLIMITED)
    private var mediaPlayer: MediaPlayer? = null
    private var androidTts: TextToSpeech? = null
    private var androidTtsReady = false
    @Volatile
    private var isPlayingNow = false
    private var clipIndex = 0

    data class SynthClip(
        val text: String,
        val file: File?,
        val fallbackReason: String? = null
    )

    data class VoiceTestResult(val ok: Boolean, val messageHinglish: String)

    init {
        androidTts = TextToSpeech(context.applicationContext) { status ->
            androidTtsReady = (status == TextToSpeech.SUCCESS)
            if (androidTtsReady) {
                androidTts?.language = Locale("hi", "IN")
                androidTts?.setSpeechRate(1.08f)
            }
        }
        startPlaybackConsumer()
    }

    fun prewarm() {
        scope.launch {
            runCatching {
                val req = Request.Builder()
                    .url("https://api.elevenlabs.io/v1/models")
                    .head()
                    .build()
                JarvisHttp.client.newCall(req).execute().close()
            }
        }
    }

    // Parallel synthesis, sequential playback
    fun enqueueSentence(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val deferred = CompletableDeferred<SynthClip>()
        playQueue.trySend(deferred)

        scope.launch {
            val cfg = JarvisStore.getConfigObject()
            val apiKey = cfg.optJSONObject("keys")?.optString("elevenlabs").orEmpty().trim()
            val voiceId = cfg.optString("elevenlabsVoiceId").orEmpty().trim()

            if (apiKey.isBlank() || voiceId.isBlank()) {
                deferred.complete(
                    SynthClip(
                        text = clean,
                        file = null,
                        fallbackReason = "ElevenLabs API key ya Voice ID set nahi hai — fallback Android voice chal rahi hai."
                    )
                )
                return@launch
            }

            val result = synthesizeElevenLabs(apiKey, voiceId, clean)
            deferred.complete(result)
        }
    }

    private fun synthesizeElevenLabs(apiKey: String, voiceId: String, text: String): SynthClip {
        return try {
            val payload = JSONObject().apply {
                put("text", text)
                put("model_id", "eleven_flash_v2_5")
                put("language_code", "hi")
                put("voice_settings", JSONObject().apply {
                    put("stability", 0.4)
                    put("similarity_boost", 0.75)
                    put("style", 0.3)
                    put("use_speaker_boost", true)
                    put("speed", 1.1)
                })
            }
            val url = "https://api.elevenlabs.io/v1/text-to-speech/$voiceId?output_format=mp3_22050_32"
            val req = Request.Builder()
                .url(url)
                .addHeader("xi-api-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "audio/mpeg")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            JarvisHttp.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val reason = diagnoseElevenLabsError(resp.code, errBody)
                    return SynthClip(text, null, reason)
                }
                val bytes = resp.body?.bytes()
                if (bytes == null || bytes.isEmpty()) {
                    return SynthClip(text, null, "ElevenLabs se khali audio aaya.")
                }
                val f = File(context.cacheDir, "el_${System.currentTimeMillis()}_${clipIndex++}.mp3")
                FileOutputStream(f).use { it.write(bytes) }
                SynthClip(text, f, null)
            }
        } catch (e: Exception) {
            SynthClip(text, null, "ElevenLabs unreachable (${e.message ?: "network error"}) — Android fallback voice use hui.")
        }
    }

    fun diagnoseElevenLabsError(code: Int, body: String): String {
        val lower = body.lowercase()
        return when {
            lower.contains("voice_not_found") || code == 404 ->
                "ye ID tumhare account me nahi mili, pehle My Voices me add karo"
            lower.contains("paid_plan_required") || lower.contains("library") || code == 402 ->
                "free plan me library voices API se nahi chalti"
            code == 401 || lower.contains("invalid_api_key") ->
                "ElevenLabs API key galat hai (401)"
            lower.contains("quota_exceeded") || code == 429 ->
                "ElevenLabs quota khatam ho gaya hai (429)"
            else ->
                "ElevenLabs error ($code): ${body.take(120)}"
        }
    }

    suspend fun testVoice(apiKey: String, voiceId: String): VoiceTestResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext VoiceTestResult(false, "Pehle ElevenLabs API key daalo.")
        if (voiceId.isBlank()) return@withContext VoiceTestResult(false, "ElevenLabs Voice ID khali hai.")
        val clip = synthesizeElevenLabs(apiKey.trim(), voiceId.trim(), "नमस्ते यार, आवाज़ बिल्कुल साफ़ है।")
        if (clip.file != null) {
            playMp3Sync(clip.file)
            clip.file.delete()
            VoiceTestResult(true, "OK — ElevenLabs voice chal rahi hai!")
        } else {
            VoiceTestResult(false, clip.fallbackReason ?: "Voice test fail hua.")
        }
    }

    private fun startPlaybackConsumer() {
        scope.launch {
            for (deferred in playQueue) {
                val clip = runCatching { deferred.await() }.getOrNull() ?: continue
                if (clip.file != null && clip.file.exists()) {
                    setSpeaking(true)
                    playMp3Sync(clip.file)
                    clip.file.delete()
                    if (playQueue.isEmpty) setSpeaking(false)
                } else {
                    // Last-resort Android TTS ONLY when ElevenLabs fails, ALWAYS posting a visible warning
                    if (!clip.fallbackReason.isNullOrBlank()) {
                        JarvisStore.setLastError(clip.fallbackReason)
                        JarvisStore.addChatMessage(false, "⚠️ Voice warning: ${clip.fallbackReason}")
                    }
                    setSpeaking(true)
                    speakAndroidFallbackSync(clip.text)
                    if (playQueue.isEmpty) setSpeaking(false)
                }
            }
        }
    }

    private suspend fun playMp3Sync(file: File) {
        val done = CompletableDeferred<Unit>()
        val mp = MediaPlayer()
        mediaPlayer = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                if (!done.isCompleted) done.complete(Unit)
            }
            mp.setOnErrorListener { _, _, _ ->
                if (!done.isCompleted) done.complete(Unit)
                true
            }
            mp.prepare()
            mp.start()

            // Pulse orb audioLevel while playing
            val pulseJob = scope.launch {
                var phase = 0.0
                while (!done.isCompleted && runCatching { mp.isPlaying }.getOrDefault(false)) {
                    phase += 0.45
                    val level = (0.35 + 0.45 * kotlin.math.abs(kotlin.math.sin(phase))).toFloat()
                    JarvisStore.setAudioLevel(level)
                    delay(45)
                }
                JarvisStore.setAudioLevel(0f)
            }
            done.await()
            pulseJob.cancel()
        } catch (_: Exception) {
        } finally {
            runCatching { mp.stop() }
            runCatching { mp.release() }
            if (mediaPlayer === mp) mediaPlayer = null
            JarvisStore.setAudioLevel(0f)
        }
    }

    private suspend fun speakAndroidFallbackSync(text: String) {
        val tts = androidTts
        if (!androidTtsReady || tts == null) return
        val done = CompletableDeferred<Unit>()
        val uttId = UUID.randomUUID().toString()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId && !done.isCompleted) done.complete(Unit)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId && !done.isCompleted) done.complete(Unit)
            }
        })
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        val pulseJob = scope.launch {
            var p = 0.0
            while (!done.isCompleted) {
                p += 0.4
                JarvisStore.setAudioLevel((0.3 + 0.4 * kotlin.math.abs(kotlin.math.sin(p))).toFloat())
                delay(50)
            }
            JarvisStore.setAudioLevel(0f)
        }
        done.await()
        pulseJob.cancel()
    }

    private fun setSpeaking(active: Boolean) {
        if (isPlayingNow == active) return
        isPlayingNow = active
        if (active) {
            JarvisStore.setOrbState("speaking")
            JarvisStore.setStatusLine("SPEAKING")
        } else {
            JarvisStore.setAudioLevel(0f)
        }
        onSpeakingStateChanged(active)
    }

    fun isSpeaking(): Boolean = isPlayingNow

    fun stopAll() {
        while (playQueue.tryReceive().isSuccess) { /* drain */ }
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        runCatching { androidTts?.stop() }
        setSpeaking(false)
    }

    fun release() {
        stopAll()
        runCatching { androidTts?.shutdown() }
        androidTts = null
        scope.cancel()
    }
}
