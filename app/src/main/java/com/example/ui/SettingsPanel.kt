package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.JarvisStore
import com.example.ui.theme.JarvisGreen
import com.example.ui.theme.JarvisRed
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SettingsPanel(
    viewModel: MainViewModel,
    onClose: () -> Unit
) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val configVersion by viewModel.configVersion.collectAsStateWithLifecycle()
    val uiConfig by viewModel.uiConfig.collectAsStateWithLifecycle()
    val voiceStatus by viewModel.voiceTestStatus.collectAsStateWithLifecycle()
    val pendingVoiceKeep by viewModel.voiceTestFailedPendingKeep.collectAsStateWithLifecycle()
    val voskStatus by viewModel.voskStatus.collectAsStateWithLifecycle()

    val initialCfg = remember(configVersion) { JarvisStore.getConfigObject() }
    val keysObj = initialCfg.optJSONObject("keys") ?: JSONObject()
    val ytObj = initialCfg.optJSONObject("youtube") ?: JSONObject()
    val metaObj = initialCfg.optJSONObject("meta") ?: JSONObject()
    val ghObj = initialCfg.optJSONObject("github") ?: JSONObject()
    val safetyObj = initialCfg.optJSONObject("safety") ?: JSONObject()
    val monObj = initialCfg.optJSONObject("monitor") ?: JSONObject()
    val curObj = initialCfg.optJSONObject("curiosity") ?: JSONObject()
    val sosObj = initialCfg.optJSONObject("sos") ?: JSONObject()
    val findObj = initialCfg.optJSONObject("findPhone") ?: JSONObject()

    // Live editable state synced with configVersion
    var wakeWord by remember(configVersion) { mutableStateOf(initialCfg.optString("wakeWord", "jarvis")) }
    var geminiKey by remember(configVersion) { mutableStateOf(keysObj.optString("gemini", "")) }
    var groqKey by remember(configVersion) { mutableStateOf(keysObj.optString("groq", "")) }
    var openRouterKey by remember(configVersion) { mutableStateOf(keysObj.optString("openrouter", "")) }
    var elevenKey by remember(configVersion) { mutableStateOf(keysObj.optString("elevenlabs", "")) }
    // EXACTLY ONE VOICE FIELD: ElevenLabs Voice ID
    val originalVoiceId = remember(configVersion) { initialCfg.optString("elevenlabsVoiceId", "") }
    var elevenVoiceId by remember(configVersion) { mutableStateOf(originalVoiceId) }

    var ytClientId by remember(configVersion) { mutableStateOf(ytObj.optString("clientId", "")) }
    var ytClientSecret by remember(configVersion) { mutableStateOf(ytObj.optString("clientSecret", "")) }
    var ytApiKey by remember(configVersion) { mutableStateOf(ytObj.optString("apiKey", "")) }
    var metaToken by remember(configVersion) { mutableStateOf(metaObj.optString("token", "")) }
    var metaAccountId by remember(configVersion) { mutableStateOf(metaObj.optString("accountId", "")) }

    var ghToken by remember(configVersion) { mutableStateOf(ghObj.optString("token", "")) }
    var ghRepo by remember(configVersion) { mutableStateOf(ghObj.optString("repo", "")) }
    var ghBranch by remember(configVersion) { mutableStateOf(ghObj.optString("branch", "main")) }
    var ghCommitMain by remember(configVersion) { mutableStateOf(ghObj.optBoolean("commitToMain", false)) }

    var confirmRisky by remember(configVersion) { mutableStateOf(safetyObj.optBoolean("confirmRisky", true)) }
    var safetyPin by remember(configVersion) { mutableStateOf(safetyObj.optString("pin", "")) }
    var quietStart by remember(configVersion) { mutableStateOf(monObj.optInt("quietStartHour", 23).toString()) }
    var quietEnd by remember(configVersion) { mutableStateOf(monObj.optInt("quietEndHour", 7).toString()) }
    var instaLimit by remember(configVersion) { mutableStateOf((monObj.optJSONObject("appLimits")?.optInt("Instagram", 45) ?: 45).toString()) }
    var speakAlerts by remember(configVersion) { mutableStateOf(monObj.optBoolean("speakAlerts", true)) }
    var curiosityEnabled by remember(configVersion) { mutableStateOf(curObj.optBoolean("enabled", true)) }
    var sosContacts by remember(configVersion) {
        val arr = sosObj.optJSONArray("contacts") ?: JSONArray()
        mutableStateOf((0 until arr.length()).map { arr.optString(it) }.joinToString(", "))
    }
    var findPhoneNumber by remember(configVersion) { mutableStateOf(findObj.optString("trustedNumber", "")) }

    var hueSlider by remember(uiConfig.hueDeg) { mutableFloatStateOf(uiConfig.hueDeg.toFloat()) }
    var fontSlider by remember(uiConfig.fontSizeSp) { mutableFloatStateOf(uiConfig.fontSizeSp.toFloat()) }
    var showChat by remember(uiConfig.showChat) { mutableStateOf(uiConfig.showChat) }

    var permRefreshTick by remember { mutableIntStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permRefreshTick += 1
    }
    val permissions = remember(permRefreshTick) { PermissionsHelper.checkAll(context) }

    if (pendingVoiceKeep != null) {
        AlertDialog(
            onDismissRequest = { viewModel.confirmKeepFailedVoiceId(false) },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("ElevenLabs Voice Test Failed", color = MaterialTheme.colorScheme.primary) },
            text = {
                Text(
                    "${pendingVoiceKeep!!.second}\n\nKya tum phir bhi ye Voice ID save rakhna chahte ho? (Jarvis kabhi silently voice change nahi karega.)",
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.confirmKeepFailedVoiceId(true) }) {
                    Text("Keep Anyway")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { viewModel.confirmKeepFailedVoiceId(false) }) {
                    Text("Cancel")
                }
            }
        )
    }

    fun buildUpdatedConfig(): JSONObject {
        val base = JarvisStore.getConfigObject()
        base.put("wakeWord", wakeWord.trim().lowercase().ifBlank { "jarvis" })
        base.put("keys", JSONObject().apply {
            put("gemini", geminiKey.trim())
            put("groq", groqKey.trim())
            put("openrouter", openRouterKey.trim())
            put("elevenlabs", elevenKey.trim())
        })
        base.put("elevenlabsVoiceId", elevenVoiceId.trim())
        val yt = base.optJSONObject("youtube") ?: JSONObject()
        yt.put("clientId", ytClientId.trim())
        yt.put("clientSecret", ytClientSecret.trim())
        yt.put("apiKey", ytApiKey.trim())
        base.put("youtube", yt)
        base.put("meta", JSONObject().apply {
            put("token", metaToken.trim())
            put("accountId", metaAccountId.trim())
        })
        base.put("github", JSONObject().apply {
            put("token", ghToken.trim())
            put("repo", ghRepo.trim())
            put("branch", ghBranch.trim().ifBlank { "main" })
            put("commitToMain", ghCommitMain)
        })
        base.put("safety", JSONObject().apply {
            put("confirmRisky", confirmRisky)
            put("pin", safetyPin.trim())
        })
        val mon = base.optJSONObject("monitor") ?: JSONObject()
        mon.put("quietStartHour", quietStart.toIntOrNull()?.coerceIn(0, 23) ?: 23)
        mon.put("quietEndHour", quietEnd.toIntOrNull()?.coerceIn(0, 23) ?: 7)
        mon.put("speakAlerts", speakAlerts)
        val limits = mon.optJSONObject("appLimits") ?: JSONObject()
        limits.put("Instagram", instaLimit.toIntOrNull()?.coerceAtLeast(5) ?: 45)
        mon.put("appLimits", limits)
        base.put("monitor", mon)
        val cur = base.optJSONObject("curiosity") ?: JSONObject()
        cur.put("enabled", curiosityEnabled)
        base.put("curiosity", cur)
        val sos = base.optJSONObject("sos") ?: JSONObject()
        val arr = JSONArray()
        sosContacts.split(",").map { it.trim() }.filter { it.isNotBlank() }.forEach { arr.put(it) }
        sos.put("contacts", arr)
        base.put("sos", sos)
        base.put("findPhone", JSONObject().put("trustedNumber", findPhoneNumber.trim()))
        return base
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "SETTINGS",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        viewModel.saveConfigAndValidateVoice(
                            buildUpdatedConfig(),
                            voiceIdChanged = elevenVoiceId.trim() != originalVoiceId.trim()
                        )
                    },
                    modifier = Modifier.testTag("save_settings_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("SAVE")
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("close_settings_button")
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. AI API Keys (NO model name fields — fully automatic)
            SettingsCard("AI API KEYS (AUTO MODEL SELECTION)") {
                Text(
                    "Sirf free API keys daalo — Jarvis models khud discover, benchmark & failover karega.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                JarvisField("Gemini API Key (Free)", geminiKey, { geminiKey = it }, masked = true, tag = "gemini_key_input")
                JarvisField("Groq API Key (Free)", groqKey, { groqKey = it }, masked = true, tag = "groq_key_input")
                JarvisField("OpenRouter API Key (Free :free models)", openRouterKey, { openRouterKey = it }, masked = true, tag = "openrouter_key_input")
            }

            // 2. ElevenLabs Voice (EXACTLY ONE VOICE FIELD)
            SettingsCard("VOICE (ELEVENLABS ONLY)") {
                JarvisField("ElevenLabs API Key", elevenKey, { elevenKey = it }, masked = true, tag = "elevenlabs_key_input")
                Spacer(Modifier.height(8.dp))
                JarvisField("ElevenLabs Voice ID", elevenVoiceId, { elevenVoiceId = it }, masked = false, tag = "elevenlabs_voice_id_input")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val clip = viewModel.readClipboard()
                            if (clip.isNotBlank()) elevenVoiceId = clip
                        },
                        modifier = Modifier.weight(1f).testTag("paste_voice_id_button"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = stringResource(R.string.cd_paste))
                        Spacer(Modifier.width(6.dp))
                        Text("PASTE")
                    }
                    Button(
                        onClick = { viewModel.testVoiceNow(elevenKey, elevenVoiceId) },
                        modifier = Modifier.weight(1f).testTag("test_voice_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.cd_voice_test))
                        Spacer(Modifier.width(6.dp))
                        Text("TEST VOICE")
                    }
                }
                if (voiceStatus.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        voiceStatus,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (voiceStatus.startsWith("✅")) JarvisGreen else MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 3. Offline Wake Word (Vosk)
            SettingsCard("OFFLINE WAKE WORD (VOSK)") {
                JarvisField("Wake Word (Latin letters for offline)", wakeWord, { wakeWord = it }, tag = "wake_word_input")
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Vosk Model: $voskStatus", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(
                        onClick = { viewModel.triggerVoskDownload() },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("download_vosk_button")
                    ) {
                        Text("DOWNLOAD")
                    }
                }
            }

            // 4. YouTube Channel Management (Highest Priority)
            SettingsCard("YOUTUBE CHANNEL STUDIO (PRIORITY)") {
                Text(
                    "Setup: 1) Google Cloud me YouTube Data API v3 + YouTube Analytics API enable karo. " +
                        "2) OAuth Consent Screen -> Production. " +
                        "3) Desktop-app OAuth Client banao aur neeche Client ID/Secret daalo. " +
                        "4) 'YOUTUBE LOGIN' dabao ya bolo \"YouTube login karo\".",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                JarvisField("Google OAuth Client ID", ytClientId, { ytClientId = it }, tag = "yt_client_id_input")
                JarvisField("Google OAuth Client Secret", ytClientSecret, { ytClientSecret = it }, masked = true, tag = "yt_client_secret_input")
                JarvisField("YouTube Data API Key", ytApiKey, { ytApiKey = it }, masked = true, tag = "yt_api_key_input")
                Spacer(Modifier.height(8.dp))
                val ytQuotaUsed = initialCfg.optJSONObject("ytQuota")?.optInt("used", 0) ?: 0
                val ytLoggedIn = ytObj.optString("refreshToken", "").isNotBlank()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        if (ytLoggedIn) "✅ Connected | Quota: $ytQuotaUsed/10000" else "Not logged in | Quota: $ytQuotaUsed/10000",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ytLoggedIn) JarvisGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            viewModel.saveConfigAndValidateVoice(buildUpdatedConfig(), false)
                            viewModel.startYouTubeLogin()
                        },
                        modifier = Modifier.testTag("youtube_login_button")
                    ) {
                        Text("YOUTUBE LOGIN")
                    }
                }
                Spacer(Modifier.height(10.dp))
                JarvisField("Meta Graph Token (IG/FB optional)", metaToken, { metaToken = it }, masked = true)
                JarvisField("Meta Business Account ID", metaAccountId, { metaAccountId = it })
            }

            // 5. GitHub Self-Modification
            SettingsCard("GITHUB SELF-MODIFICATION") {
                JarvisField("GitHub PAT (contents:rw, actions:r)", ghToken, { ghToken = it }, masked = true, tag = "github_token_input")
                JarvisField("Repository (owner/repo)", ghRepo, { ghRepo = it }, tag = "github_repo_input")
                JarvisField("Default Branch", ghBranch, { ghBranch = it })
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Commit straight to main (off = branch)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = ghCommitMain,
                        onCheckedChange = { ghCommitMain = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.primary)
                    )
                }
            }

            // 6. Safety, Monitoring & SOS
            SettingsCard("SAFETY, MONITORING & SOS") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Confirm risky actions (send/pay/post)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = confirmRisky, onCheckedChange = { confirmRisky = it })
                }
                JarvisField("Optional Voice Safety PIN (digits)", safetyPin, { safetyPin = it }, masked = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoxField(Modifier.weight(1f), "Quiet Start Hr", quietStart) { quietStart = it }
                    BoxField(Modifier.weight(1f), "Quiet End Hr", quietEnd) { quietEnd = it }
                    BoxField(Modifier.weight(1f), "IG Limit (m)", instaLimit) { instaLimit = it }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speak monitoring alerts", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = speakAlerts, onCheckedChange = { speakAlerts = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Free-time curiosity (max 3/day)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = curiosityEnabled, onCheckedChange = { curiosityEnabled = it })
                }
                JarvisField("SOS Contacts (comma-separated)", sosContacts, { sosContacts = it })
                JarvisField("Find-My-Phone Trusted Number", findPhoneNumber, { findPhoneNumber = it })
            }

            // 7. Appearance & Voice UI Customization
            SettingsCard("ORB & UI APPEARANCE") {
                Text("Orb Hue Rotate: ${hueSlider.toInt()}°", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = hueSlider,
                    onValueChange = {
                        hueSlider = it
                        viewModel.updateUiSettings(it.toInt(), fontSlider.toInt(), showChat)
                    },
                    valueRange = 0f..360f,
                    colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary)
                )
                Text("Font Size: ${fontSlider.toInt()}sp", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = fontSlider,
                    onValueChange = {
                        fontSlider = it
                        viewModel.updateUiSettings(hueSlider.toInt(), it.toInt(), showChat)
                    },
                    valueRange = 11f..20f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Show Chat Bubbles", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = showChat,
                        onCheckedChange = {
                            showChat = it
                            viewModel.updateUiSettings(hueSlider.toInt(), fontSlider.toInt(), it)
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.undoLastChange() },
                        modifier = Modifier.weight(1f).testTag("undo_ui_button"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    ) {
                        Text("UNDO")
                    }
                    OutlinedButton(
                        onClick = { viewModel.resetUi() },
                        modifier = Modifier.weight(1f).testTag("reset_ui_button"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    ) {
                        Text("RESET UI")
                    }
                }
            }

            // 8. Guided Permissions Checklist (top to bottom)
            SettingsCard("PERMISSIONS (TOP TO BOTTOM)") {
                Text(
                    "Sideloaded APK pe Accessibility/Notification 'Restricted Setting' dikhe to: neeche 'APP INFO' kholo -> top-right 3 dots -> 'Allow restricted settings'.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { PermissionsHelper.openAppDetailsForRestrictedSettings(context) },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text("OPEN APP INFO (ALLOW RESTRICTED SETTINGS)")
                }
                Spacer(Modifier.height(8.dp))
                permissions.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (item.granted) Icons.Default.CheckCircle else Icons.Default.Error,
                                contentDescription = if (item.granted) "Granted" else "Missing",
                                tint = if (item.granted) JarvisGreen else JarvisRed
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(item.label, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!item.granted) {
                            TextButton(
                                onClick = {
                                    when {
                                        item.runtimePermission != null -> permLauncher.launch(item.runtimePermission)
                                        item.openSettingsAction != null -> item.openSettingsAction.invoke(context)
                                    }
                                }
                            ) {
                                Text("GRANT", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun JarvisField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    masked: Boolean = false,
    tag: String = ""
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            cursorColor = MaterialTheme.colorScheme.primary
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .let { if (tag.isNotBlank()) it.testTag(tag) else it }
    )
}

@Composable
private fun BoxField(
    modifier: Modifier,
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.padding(vertical = 4.dp)
    )
}
