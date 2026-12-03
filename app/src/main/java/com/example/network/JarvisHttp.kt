package com.example.network

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object JarvisHttp {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    data class HttpResult(val status: Int, val body: String, val error: String = "")

    fun request(method: String, url: String, headersJson: String, body: String): HttpResult {
        return try {
            val builder = Request.Builder().url(url)
            val headersObj = runCatching { JSONObject(headersJson) }.getOrNull()
            var contentType = "application/json; charset=utf-8"
            headersObj?.keys()?.forEach { k ->
                val v = headersObj.optString(k)
                builder.addHeader(k, v)
                if (k.equals("Content-Type", ignoreCase = true)) contentType = v
            }
            val upper = method.uppercase()
            val reqBody = if (upper == "GET" || upper == "HEAD") {
                null
            } else {
                body.toRequestBody(contentType.toMediaType())
            }
            builder.method(upper, reqBody)
            client.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                HttpResult(resp.code, text, if (resp.isSuccessful) "" else "HTTP ${resp.code}")
            }
        } catch (e: Exception) {
            HttpResult(0, "", e.message ?: e.toString())
        }
    }

    fun streamSse(
        method: String,
        url: String,
        headersJson: String,
        body: String,
        onLine: (String) -> Unit
    ): Pair<Int, String> {
        return try {
            val builder = Request.Builder().url(url)
            val headersObj = runCatching { JSONObject(headersJson) }.getOrNull()
            var contentType = "application/json; charset=utf-8"
            headersObj?.keys()?.forEach { k ->
                val v = headersObj.optString(k)
                builder.addHeader(k, v)
                if (k.equals("Content-Type", ignoreCase = true)) contentType = v
            }
            builder.method(method.uppercase(), body.toRequestBody(contentType.toMediaType()))
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty().take(300)
                    return Pair(resp.code, "HTTP ${resp.code}: $errBody")
                }
                val source = resp.body?.byteStream() ?: return Pair(resp.code, "Empty stream")
                BufferedReader(InputStreamReader(source, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line ?: continue
                        if (l.isNotEmpty()) onLine(l)
                    }
                }
                Pair(resp.code, "")
            }
        } catch (e: Exception) {
            Pair(0, e.message ?: e.toString())
        }
    }

    fun downloadAndUnzipVosk(
        destDir: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val url = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        return try {
            val req = Request.Builder().url(url).build()
            val tmpZip = File(destDir.parentFile, "vosk_tmp.zip")
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val total = resp.body?.contentLength() ?: -1L
                val input = resp.body?.byteStream() ?: return false
                FileOutputStream(tmpZip).use { out ->
                    val buf = ByteArray(16384)
                    var read: Int
                    var downloaded = 0L
                    var lastPct = -1
                    while (input.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 99)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()
            ZipInputStream(BufferedInputStream(tmpZip.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val rawName = entry.name
                    val stripped = rawName.substringAfter('/', rawName)
                    if (stripped.isNotBlank() && !stripped.contains("..")) {
                        val outFile = File(destDir, stripped)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                                zis.copyTo(bos)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            tmpZip.delete()
            onProgress(100)
            File(destDir, "conf").exists()
        } catch (_: Exception) {
            false
        }
    }

    fun downloadAndPromptInstallApk(context: Context, url: String, githubToken: String): Boolean {
        return try {
            val builder = Request.Builder().url(url)
            if (githubToken.isNotBlank()) {
                builder.addHeader("Authorization", "Bearer $githubToken")
                builder.addHeader("Accept", "application/octet-stream")
            }
            val apkFile = File(context.cacheDir, "jarvis-update.apk")
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return false
                resp.body?.byteStream()?.use { input ->
                    FileOutputStream(apkFile).use { out -> input.copyTo(out) }
                } ?: return false
            }
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    // Tiny loopback HTTP server on 127.0.0.1:8765 for Google/YouTube OAuth redirect
    @Volatile
    private var oauthServer: ServerSocket? = null

    fun startOAuthLoopbackServer(onCode: (String) -> Unit) {
        stopOAuthLoopbackServer()
        Thread {
            try {
                val ss = ServerSocket(8765, 2, InetAddress.getByName("127.0.0.1"))
                oauthServer = ss
                ss.soTimeout = 180_000
                val socket = ss.accept()
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    val firstLine = reader.readLine().orEmpty()
                    val codeRegex = Regex("[?&]code=([^&\\s]+)")
                    val match = codeRegex.find(firstLine)
                    val code = match?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
                    val html = if (code.isNotBlank()) {
                        "<html><body style='background:#05060A;color:#FF8C1A;font-family:monospace;padding:32px'><h2>J.A.R.V.I.S YouTube Login Success!</h2><p>You can return to Jarvis now.</p></body></html>"
                    } else {
                        "<html><body style='background:#05060A;color:#FF8C1A;font-family:monospace;padding:32px'><h2>Login cancelled or missing code.</h2></body></html>"
                    }
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html"
                    s.getOutputStream().write(resp.toByteArray())
                    s.getOutputStream().flush()
                    if (code.isNotBlank()) onCode(code)
                }
            } catch (_: Exception) {
            } finally {
                stopOAuthLoopbackServer()
            }
        }.start()
    }

    fun stopOAuthLoopbackServer() {
        runCatching { oauthServer?.close() }
        oauthServer = null
    }
}
