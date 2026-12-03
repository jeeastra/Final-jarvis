package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.ElevenLabsTts
import com.example.audio.VoiceEngine
import com.example.bridge.JarvisBridge
import com.example.data.JarvisStore
import org.json.JSONObject

class JarvisService : Service() {

    companion object {
        const val ACTION_START = "com.example.jarvis.START"
        const val ACTION_STOP = "com.example.jarvis.STOP"
        const val ACTION_WAKE = "com.example.jarvis.WAKE"
        private const val CHANNEL_ID = "jarvis_fg_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var instance: JarvisService? = null
            private set

        fun startService(context: Context) {
            val intent = Intent(context, JarvisService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, JarvisService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var brainWebView: WebView? = null
    private lateinit var tts: ElevenLabsTts
    private lateinit var voiceEngine: VoiceEngine
    private lateinit var phoneMonitor: PhoneMonitor
    private lateinit var bridge: JarvisBridge
    private var invisibleOverlayView: View? = null

    override fun onCreate() {
        super.onCreate()
        JarvisStore.init(this)
        instance = this
        createNotificationChannel()

        tts = ElevenLabsTts(this) { speaking ->
            voiceEngine.setPausedForAssistantSpeech(speaking)
        }
        tts.prewarm()

        voiceEngine = VoiceEngine(this) { spokenText ->
            sendUserTextToBrain(spokenText)
        }

        bridge = JarvisBridge(this, tts, voiceEngine) { js ->
            evaluateBrainJs(js)
        }

        phoneMonitor = PhoneMonitor(
            context = this,
            onEvent = { type, json -> dispatchEventToBrain(type, json) },
            onMonitorTick = { snap -> dispatchMonitorTick(snap) }
        )

        initHeadlessBrainWebView()
        attachAndroid15BackgroundLaunchOverlay()
        phoneMonitor.start()
        JarvisStore.setServiceRunning(true)
        JarvisStore.appendActivity("Jarvis foreground service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_WAKE -> {
                startForegroundCompat()
                onOrbTapped()
                return START_STICKY
            }
            else -> {
                startForegroundCompat()
                voiceEngine.start()
                return START_STICKY
            }
        }
    }

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initHeadlessBrainWebView() {
        mainHandler.post {
            val wv = WebView(this)
            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = true
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = true
            }
            wv.addJavascriptInterface(bridge, "Android")
            wv.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (cm?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        JarvisStore.setLastError("JS: ${cm.message()}")
                    }
                    return true
                }
            }
            wv.webViewClient = object : WebViewClient() {}
            wv.loadUrl("file:///android_asset/index.html")
            brainWebView = wv
        }
    }

    // 1x1 px invisible overlay window so Android 15 allows background startActivity launches
    private fun attachAndroid15BackgroundLaunchOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        mainHandler.post {
            runCatching {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                val params = WindowManager.LayoutParams(
                    1,
                    1,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                }
                val v = View(this)
                wm.addView(v, params)
                invisibleOverlayView = v
            }
        }
    }

    private fun detachOverlay() {
        val v = invisibleOverlayView ?: return
        invisibleOverlayView = null
        mainHandler.post {
            runCatching {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeView(v)
            }
        }
    }

    fun evaluateBrainJs(js: String) {
        mainHandler.post {
            brainWebView?.evaluateJavascript(js, null)
        }
    }

    fun sendUserTextToBrain(text: String) {
        if (text.isBlank()) return
        evaluateBrainJs("window.onSpeech && window.onSpeech(${JSONObject.quote(text)});")
    }

    fun dispatchEventToBrain(type: String, payloadJson: String) {
        evaluateBrainJs("window.onDeviceEvent && window.onDeviceEvent(${JSONObject.quote(type)}, ${JSONObject.quote(payloadJson)});")
    }

    fun dispatchMonitorTick(snapshotJson: String) {
        evaluateBrainJs("window.onMonitorTick && window.onMonitorTick(${JSONObject.quote(snapshotJson)});")
    }

    fun dispatchPhotoResult(base64Img: String, question: String) {
        evaluateBrainJs("window.onPhotoResult && window.onPhotoResult(${JSONObject.quote(base64Img)}, ${JSONObject.quote(question)});")
    }

    fun reloadBrainConfig() {
        val wake = JarvisStore.getConfigObject().optString("wakeWord", "jarvis")
        voiceEngine.setWakeWord(wake)
        evaluateBrainJs("window.onConfigReload && window.onConfigReload();")
    }

    fun triggerModelDiscovery(force: Boolean) {
        evaluateBrainJs("window.onDiscoverModels && window.onDiscoverModels($force);")
    }

    fun triggerVoskDownload() {
        voiceEngine.downloadVoskModelNow()
    }

    fun speakDirect(text: String) {
        tts.enqueueSentence(text)
    }

    fun getTts(): ElevenLabsTts = tts

    fun runControlTest(): Boolean = bridge.runControlTest()

    fun startYouTubeLogin(): Boolean = bridge.startYouTubeOAuth()

    fun installPendingApk(url: String) = bridge.downloadAndInstallApk(url)

    fun onOrbTapped() {
        if (tts.isSpeaking()) {
            tts.stopAll()
            JarvisStore.setOrbState("idle")
            JarvisStore.setStatusLine("STOPPED SPEAKING")
        } else {
            voiceEngine.wakeNowByTap()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, JarvisService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        val wakeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, JarvisService::class.java).apply { action = ACTION_WAKE },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("J.A.R.V.I.S Active")
            .setContentText("Offline wake word & phone monitor running")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_wake), wakeIntent)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        phoneMonitor.stop()
        voiceEngine.release()
        tts.release()
        detachOverlay()
        mainHandler.post {
            brainWebView?.destroy()
            brainWebView = null
        }
        JarvisStore.setServiceRunning(false)
        JarvisStore.setOrbState("idle")
        JarvisStore.setOrbEmoji("")
        JarvisStore.setStatusLine("IDLE — Tap START or Orb")
        JarvisStore.appendActivity("Jarvis service stopped")
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
