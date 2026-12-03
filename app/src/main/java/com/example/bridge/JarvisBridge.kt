package com.example.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import androidx.core.content.ContextCompat
import com.example.CameraActivity
import com.example.audio.ElevenLabsTts
import com.example.audio.VoiceEngine
import com.example.data.JarvisStore
import com.example.network.JarvisHttp
import com.example.receiver.JarvisAlarmReceiver
import com.example.service.JarvisAccess
import com.example.service.JarvisNotif
import com.example.service.PhoneMonitor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.Executors

class JarvisBridge(
    private val context: Context,
    private val tts: ElevenLabsTts,
    private val voiceEngine: VoiceEngine,
    private val evalJs: (String) -> Unit
) {
    private val io = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun log(type: String, value: String) {
        when (type) {
            "state" -> {
                JarvisStore.setOrbState(value)
                val label = when (value.lowercase()) {
                    "listening" -> "LISTENING..."
                    "thinking" -> "THINKING..."
                    "speaking" -> "SPEAKING..."
                    "error" -> "ERROR"
                    else -> "IDLE"
                }
                JarvisStore.setStatusLine(label)
            }
            "emoji" -> JarvisStore.setOrbEmoji(value)
            "chat_user" -> JarvisStore.addChatMessage(true, value)
            "chat_assistant" -> JarvisStore.addChatMessage(false, value)
            "activity" -> JarvisStore.appendActivity(value)
            "error" -> {
                JarvisStore.setLastError(value)
                JarvisStore.appendActivity("ERROR: $value")
            }
            "ui_changed" -> JarvisStore.loadUiConfigFromDisk()
            "update_ready" -> {
                JarvisStore.setPendingApkUrl(value)
                JarvisStore.appendActivity("New APK ready: $value")
            }
            "brain_ready" -> JarvisStore.appendActivity("JS Brain initialized")
            "models_updated" -> JarvisStore.appendActivity("Auto-discovered active LLM models")
        }
    }

    @JavascriptInterface
    fun readFile(path: String): String = JarvisStore.readFile(path)

    @JavascriptInterface
    fun writeFile(path: String, content: String): Boolean = JarvisStore.writeFile(path, content)

    @JavascriptInterface
    fun deleteFile(path: String): Boolean = JarvisStore.deleteFile(path)

    @JavascriptInterface
    fun listFiles(dir: String): String {
        val arr = JSONArray()
        JarvisStore.listFiles(dir).forEach { arr.put(it) }
        return arr.toString()
    }

    @JavascriptInterface
    fun snapshot(label: String): Boolean = JarvisStore.snapshot(label)

    @JavascriptInterface
    fun undo(): Boolean = JarvisStore.undo()

    @JavascriptInterface
    fun httpRequest(id: String, method: String, url: String, headersJson: String, body: String) {
        io.execute {
            val res = JarvisHttp.request(method, url, headersJson, body)
            val js = "window.onHttp && window.onHttp(${JSONObject.quote(id)}, ${res.status}, ${JSONObject.quote(res.body)}, ${JSONObject.quote(res.error)});"
            mainHandler.post { evalJs(js) }
        }
    }

    @JavascriptInterface
    fun httpStream(id: String, method: String, url: String, headersJson: String, body: String) {
        io.execute {
            val (status, err) = JarvisHttp.streamSse(method, url, headersJson, body) { line ->
                val chunkJs = "window.onSseChunk && window.onSseChunk(${JSONObject.quote(id)}, ${JSONObject.quote(line)});"
                mainHandler.post { evalJs(chunkJs) }
            }
            val doneJs = "window.onSseDone && window.onSseDone(${JSONObject.quote(id)}, $status, ${JSONObject.quote(err)});"
            mainHandler.post { evalJs(doneJs) }
        }
    }

    @JavascriptInterface
    fun speak(text: String) {
        tts.enqueueSentence(text)
    }

    @JavascriptInterface
    fun stopSpeaking() {
        tts.stopAll()
    }

    @JavascriptInterface
    fun setWakeWord(word: String) {
        voiceEngine.setWakeWord(word)
    }

    @JavascriptInterface
    fun currentApp(): String = JarvisAccess.currentAppLabel

    @JavascriptInterface
    fun readScreen(): String {
        return JarvisAccess.instance?.readScreenJson()
            ?: """{"locked":false,"app":"${JarvisAccess.currentAppLabel}","tree":""}"""
    }

    @JavascriptInterface
    fun accessAction(action: String, idStr: String, text: String, x: Double, y: Double): Boolean {
        return JarvisAccess.instance?.performAgentAction(action, idStr, text, x, y) ?: false
    }

    @JavascriptInterface
    fun openApp(nameOrPkg: String): Boolean {
        val query = nameOrPkg.trim()
        if (query.isEmpty()) return false
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull { ri ->
            val label = ri.loadLabel(pm).toString()
            label.equals(query, ignoreCase = true) ||
                ri.activityInfo.packageName.equals(query, ignoreCase = true)
        } ?: apps.firstOrNull { ri ->
            ri.loadLabel(pm).toString().contains(query, ignoreCase = true)
        } ?: return false

        val pkg = match.activityInfo.packageName
        val label = match.loadLabel(pm).toString()
        val intent = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return false

        JarvisAccess.instance?.wakeScreen()
        runCatching { context.startActivity(intent) }

        // Android 15 background-launch verification + Accessibility UI fallback
        io.execute {
            Thread.sleep(750)
            if (JarvisAccess.currentPackage != pkg) {
                JarvisAccess.instance?.launchAppViaHomeUi(label)
            }
        }
        return true
    }

    @JavascriptInterface
    fun openUrl(url: String): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun makeCall(target: String): Boolean {
        val number = resolveNumber(target)
        if (number.isBlank()) return false
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (hasPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return runCatching {
            val intent = Intent(action, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun sendSms(to: String, text: String): Boolean {
        val number = resolveNumber(to)
        if (number.isBlank() || text.isBlank()) return false
        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(number, null, text, null, null)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun openWhatsApp(to: String, text: String): Boolean {
        val num = resolveNumber(to).replace(Regex("[^0-9+]"), "")
        val encoded = URLEncoder.encode(text, "UTF-8")
        val url = if (num.isNotBlank()) "https://wa.me/$num?text=$encoded" else "https://wa.me/?text=$encoded"
        val ok = openUrl(url)
        if (ok) {
            // Best-effort auto-tap Send button once WhatsApp opens
            io.execute {
                Thread.sleep(1800)
                JarvisAccess.instance?.let { acc ->
                    val screen = acc.readScreenJson()
                    if (screen.contains("Send", ignoreCase = true)) {
                        val line = screen.lineSequence().firstOrNull { it.contains("Send", ignoreCase = true) }
                        val id = line?.substringBefore("|")?.trim().orEmpty()
                        if (id.isNotBlank()) acc.performAgentAction("tap", id, "", 0.0, 0.0)
                    }
                }
            }
        }
        return ok
    }

    private fun resolveNumber(input: String): String {
        val trimmed = input.trim()
        if (trimmed.count { it.isDigit() } >= 7) return trimmed
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return trimmed
        }
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$trimmed%"),
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else trimmed
            } ?: trimmed
        }.getOrDefault(trimmed)
    }

    @JavascriptInterface
    fun getNotifications(): String = JarvisNotif.getActiveNotificationsJson()

    @JavascriptInterface
    fun replyNotification(key: String, text: String): Boolean = JarvisNotif.replyByKey(key, text)

    @JavascriptInterface
    fun dismissNotifications() {
        JarvisNotif.dismissAll()
    }

    @JavascriptInterface
    fun setTorch(on: Boolean): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return false
            cm.setTorchMode(id, on)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun setVolume(value: Double): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = when {
                value == -1.0 -> (cur + 2).coerceAtMost(max)
                value == -10.0 -> (cur - 2).coerceAtLeast(0)
                else -> ((value / 100.0) * max).toInt().coerceIn(0, max)
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun setBrightness(pct: Double): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            val v = ((pct.coerceIn(5.0, 100.0) / 100.0) * 255).toInt()
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun setDnd(on: Boolean): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return false
        return runCatching {
            nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun mediaKey(cmd: String): Boolean {
        val code = when (cmd.lowercase()) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev", "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun setAlarm(hour: Double, minute: Double, label: String): Boolean {
        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.toInt().coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.toInt().coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun setTimer(seconds: Double, label: String): Boolean {
        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds.toInt().coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun scheduleReminder(id: Double, atMs: Double, text: String): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, JarvisAlarmReceiver::class.java).apply {
                putExtra("reminder_text", text)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                id.toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs.toLong(), pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs.toLong(), pi)
            }
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun insertCalendar(title: String, startMs: Double, endMs: Double): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs.toLong())
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs.toLong())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    @JavascriptInterface
    fun getLocation(): String {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return "{}"
        return runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (loc != null) {
                JSONObject().apply {
                    put("lat", loc.latitude)
                    put("lon", loc.longitude)
                }.toString()
            } else "{}"
        }.getOrDefault("{}")
    }

    @JavascriptInterface
    fun getBattery(): String = PhoneMonitor.getBatteryJson(context)

    @JavascriptInterface
    fun getUsageStats(): String = PhoneMonitor.getUsageStatsJson(context)

    @JavascriptInterface
    fun setClipboard(text: String) {
        mainHandler.post {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("jarvis", text))
            }
        }
    }

    @JavascriptInterface
    fun getClipboard(): String {
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        }.getOrDefault("")
    }

    @JavascriptInterface
    fun capturePhoto(question: String) {
        val intent = Intent(context, CameraActivity::class.java).apply {
            putExtra("question", question)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    @JavascriptInterface
    fun startYouTubeOAuth(): Boolean {
        val cfg = JarvisStore.getConfigObject()
        val clientId = cfg.optJSONObject("youtube")?.optString("clientId").orEmpty().trim()
        if (clientId.isBlank()) {
            JarvisStore.addChatMessage(false, "⚠️ Pehle Settings -> YouTube Studio me Google Cloud Client ID aur Client Secret daalo.")
            return false
        }
        JarvisHttp.startOAuthLoopbackServer { code ->
            val js = "window.onOAuthCode && window.onOAuthCode(${JSONObject.quote(code)});"
            mainHandler.post { evalJs(js) }
        }
        val scopes = listOf(
            "https://www.googleapis.com/auth/youtube.readonly",
            "https://www.googleapis.com/auth/yt-analytics.readonly",
            "https://www.googleapis.com/auth/yt-analytics-monetary.readonly",
            "https://www.googleapis.com/auth/youtube.force-ssl",
            "https://www.googleapis.com/auth/youtube.upload"
        ).joinToString(" ")
        val authUrl = "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${URLEncoder.encode(clientId, "UTF-8")}" +
            "&redirect_uri=${URLEncoder.encode("http://127.0.0.1:8765", "UTF-8")}" +
            "&response_type=code" +
            "&access_type=offline" +
            "&prompt=consent" +
            "&scope=${URLEncoder.encode(scopes, "UTF-8")}"
        return openUrl(authUrl)
    }

    @JavascriptInterface
    fun renderSvgToPng(svg: String, filename: String): String {
        return runCatching {
            // Render crisp 1280x720 PNG thumbnail banner into Pictures/Jarvis
            val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.parseColor("#05060A"))
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF8C1A")
                style = Paint.Style.STROKE
                strokeWidth = 8f
            }
            canvas.drawRoundRect(36f, 36f, 1244f, 684f, 28f, 28f, borderPaint)

            val titleMatch = Regex("<text[^>]*>([^<]+)</text>").findAll(svg).map { it.groupValues[1] }.toList()
            val title = titleMatch.getOrNull(0) ?: "J.A.R.V.I.S DESIGN"
            val subtitle = titleMatch.getOrNull(1) ?: "CREATED BY VOICE"

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 86f
                isFakeBoldText = true
            }
            canvas.drawText(title.take(28), 88f, 330f, titlePaint)

            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF8C1A")
            }
            canvas.drawRoundRect(88f, 385f, 780f, 465f, 16f, 16f, pillPaint)

            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#05060A")
                textSize = 40f
                isFakeBoldText = true
            }
            canvas.drawText(subtitle.take(34), 116f, 438f, subPaint)

            val safeName = filename.ifBlank { "jarvis_design_${System.currentTimeMillis()}.png" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Jarvis")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                    }
                    bmp.recycle()
                    return uri.toString()
                }
            }
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Jarvis").apply { mkdirs() }
            val outFile = File(dir, safeName)
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bmp.recycle()
            outFile.absolutePath
        }.getOrDefault("")
    }

    @JavascriptInterface
    fun ringFindPhone() {
        mainHandler.post {
            runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val ring = RingtoneManager.getRingtone(context, uri)
                ring.play()
                mainHandler.postDelayed({ runCatching { ring.stop() } }, 15_000L)
            }
        }
    }

    @JavascriptInterface
    fun downloadAndInstallApk(url: String) {
        io.execute {
            val token = JarvisStore.getConfigObject().optJSONObject("github")?.optString("token").orEmpty()
            val ok = JarvisHttp.downloadAndPromptInstallApk(context, url, token)
            JarvisStore.addChatMessage(
                false,
                if (ok) "✅ नया APK डाउनलोड हो गया — Install पर टैप करो।" else "⚠️ APK डाउनलोड फेल हुआ।"
            )
        }
    }

    @JavascriptInterface
    fun runControlTest(): Boolean {
        val acc = JarvisAccess.instance ?: return false
        val intent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
        io.execute {
            Thread.sleep(1100)
            acc.performAgentAction("scroll", "", "down", 0.0, 0.0)
            Thread.sleep(700)
            acc.performAgentAction("scroll", "", "up", 0.0, 0.0)
        }
        return true
    }
}
