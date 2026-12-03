package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ChatMessage
import com.example.data.JarvisStore
import com.example.ui.theme.JarvisRed
import org.json.JSONObject

@Composable
fun JarvisRootScreen(viewModel: MainViewModel) {
    val overlay by viewModel.overlay.collectAsStateWithLifecycle()
    val serviceRunning by viewModel.serviceRunning.collectAsStateWithLifecycle()
    val orbState by viewModel.orbState.collectAsStateWithLifecycle()
    val orbEmoji by viewModel.orbEmoji.collectAsStateWithLifecycle()
    val audioLevel by viewModel.audioLevel.collectAsStateWithLifecycle()
    val statusLine by viewModel.statusLine.collectAsStateWithLifecycle()
    val liveTranscript by viewModel.liveTranscript.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val uiConfig by viewModel.uiConfig.collectAsStateWithLifecycle()
    val crashLog by viewModel.crashLog.collectAsStateWithLifecycle()
    val pendingApkUrl by viewModel.pendingApkUrl.collectAsStateWithLifecycle()

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.toggleService()
    }

    var typedInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(chatMessages.size) {
        if (chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(chatMessages.lastIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: title "J.A.R.V.I.S" left, Diagnostics + Gear right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = uiConfig.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("jarvis_title")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { viewModel.openOverlay(ActiveOverlay.DIAGNOSTICS) },
                        modifier = Modifier.size(48.dp).testTag("diagnostics_button")
                    ) {
                        Icon(
                            Icons.Default.Build,
                            contentDescription = stringResource(R.string.cd_diagnostics),
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                    IconButton(
                        onClick = { viewModel.openOverlay(ActiveOverlay.SETTINGS) },
                        modifier = Modifier.size(48.dp).testTag("settings_button")
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Previous Crash Banner (shown on next launch if crash occurred)
            if (crashLog.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, JarvisRed)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "⚠️ Last crash: ${crashLog.take(120)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisRed,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissCrashLog() }) {
                            Text("OK", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // One-tap GitHub Self-Update APK Banner
            if (pendingApkUrl.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("New Jarvis APK Ready!", style = MaterialTheme.typography.bodyMedium)
                        }
                        Button(
                            onClick = { viewModel.installPendingApk() },
                            modifier = Modifier.testTag("install_apk_button")
                        ) {
                            Text("UPDATE")
                        }
                    }
                }
            }

            // BIG Glowing Holographic Canvas 2D Orb filling the middle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(if (uiConfig.showChat) 1.15f else 2.2f),
                contentAlignment = Alignment.Center
            ) {
                HolographicOrbWebView(
                    orbState = orbState,
                    orbEmoji = orbEmoji,
                    audioLevel = audioLevel,
                    hueDeg = uiConfig.hueDeg,
                    onOrbTap = { viewModel.onOrbTapped() },
                    modifier = Modifier.fillMaxSize().testTag("jarvis_orb")
                )
            }

            // Status Line (IDLE / LISTENING / THINKING / SPEAKING / MIC errors)
            Text(
                text = statusLine.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("status_line")
            )

            // Live Transcript Line
            if (liveTranscript.isNotBlank()) {
                Text(
                    text = "\"$liveTranscript\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("live_transcript")
                )
            }

            // Chat Bubbles (user dim-bordered, assistant accent-bordered, newest at bottom)
            if (uiConfig.showChat) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.95f)
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (chatMessages.isEmpty()) {
                        item {
                            ChatBubble(
                                msg = ChatMessage(
                                    id = 0,
                                    isUser = false,
                                    text = "अरे यार, मैं तैयार हूँ! START दबाओ या Orb पे टैप करके बोलो — या नीचे टाइप कर दो।",
                                    timestamp = ""
                                )
                            )
                        }
                    }
                    items(chatMessages, key = { it.id }) { msg ->
                        ChatBubble(msg)
                    }
                }
            }

            // Quick typed command bar (works great alongside voice & in emulator)
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = typedInput,
                    onValueChange = { typedInput = it },
                    placeholder = { Text("Bolo ya type karo (e.g. kitne baje hain)...", style = MaterialTheme.typography.labelSmall) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (typedInput.isNotBlank()) {
                            viewModel.sendTypedCommand(typedInput)
                            typedInput = ""
                        }
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.weight(1f).testTag("chat_input")
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        if (typedInput.isNotBlank()) {
                            viewModel.sendTypedCommand(typedInput)
                            typedInput = ""
                        }
                    },
                    modifier = Modifier.size(48.dp).testTag("send_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.cd_send),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // One BIG START / STOP button
            Button(
                onClick = {
                    if (!serviceRunning) {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        viewModel.toggleService()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (serviceRunning) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primary,
                    contentColor = if (serviceRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimary
                ),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("start_stop_button")
            ) {
                Text(
                    text = if (serviceRunning) stringResource(R.string.btn_stop) else stringResource(R.string.btn_start),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }

        // In-place full-screen overlays (never a second Activity)
        AnimatedVisibility(
            visible = overlay == ActiveOverlay.SETTINGS,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            SettingsPanel(viewModel = viewModel, onClose = { viewModel.closeOverlay() })
        }

        AnimatedVisibility(
            visible = overlay == ActiveOverlay.DIAGNOSTICS,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            DiagnosticsPanel(viewModel = viewModel, onClose = { viewModel.closeOverlay() })
        }
    }
}

@Composable
private fun ChatBubble(msg: ChatMessage) {
    val borderColor = if (msg.isUser) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val align = if (msg.isUser) Alignment.End else Alignment.Start
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth(0.92f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (msg.timestamp.isNotBlank()) {
                    Text(
                        text = if (msg.isUser) "YOU • ${msg.timestamp}" else "JARVIS • ${msg.timestamp}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HolographicOrbWebView(
    orbState: String,
    orbEmoji: String,
    audioLevel: Float,
    hueDeg: Int,
    onOrbTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(orbState) {
        webViewRef.value?.evaluateJavascript("window.setOrbState && window.setOrbState(${JSONObject.quote(orbState)});", null)
    }
    LaunchedEffect(orbEmoji) {
        webViewRef.value?.evaluateJavascript("window.setOrbEmoji && window.setOrbEmoji(${JSONObject.quote(orbEmoji)});", null)
    }
    LaunchedEffect(audioLevel) {
        webViewRef.value?.evaluateJavascript("window.setOrbAudio && window.setOrbAudio($audioLevel);", null)
    }
    LaunchedEffect(hueDeg) {
        webViewRef.value?.evaluateJavascript("window.setOrbHue && window.setOrbHue($hueDeg);", null)
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.parseColor("#05060A"))
                settings.javaScriptEnabled = true
                settings.allowFileAccess = true
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onOrbTap() {
                            post { onOrbTap.invoke() }
                        }
                    },
                    "OrbBridge"
                )
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.evaluateJavascript(
                            "window.setOrbState && window.setOrbState(${JSONObject.quote(orbState)});" +
                                "window.setOrbEmoji && window.setOrbEmoji(${JSONObject.quote(orbEmoji)});" +
                                "window.setOrbHue && window.setOrbHue($hueDeg);",
                            null
                        )
                    }
                }
                val customOrb = JarvisStore.getOrbFile()
                if (customOrb != null && customOrb.exists()) {
                    loadUrl("file://${customOrb.absolutePath}")
                } else {
                    loadUrl("file:///android_asset/orb.html")
                }
                webViewRef.value = this
            }
        }
    )
}
