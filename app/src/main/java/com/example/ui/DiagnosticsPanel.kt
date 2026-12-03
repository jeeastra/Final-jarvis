package com.example.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.JarvisStore
import com.example.service.JarvisAccess
import com.example.service.JarvisNotif
import com.example.ui.theme.JarvisGreen
import com.example.ui.theme.JarvisRed
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun DiagnosticsPanel(
    viewModel: MainViewModel,
    onClose: () -> Unit
) {
    BackHandler { onClose() }
    val context = LocalContext.current
    val serviceRunning by viewModel.serviceRunning.collectAsStateWithLifecycle()
    val voskStatus by viewModel.voskStatus.collectAsStateWithLifecycle()
    val lastError by viewModel.lastError.collectAsStateWithLifecycle()
    val crashLog by viewModel.crashLog.collectAsStateWithLifecycle()
    val activityLogs by viewModel.activityLogs.collectAsStateWithLifecycle()
    val configVersion by viewModel.configVersion.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var controlTestFeedback by remember { mutableStateOf("") }
    var memRefresh by remember { mutableIntStateOf(0) }
    var newMemoryText by remember { mutableStateOf("") }

    val cfg = remember(configVersion) { JarvisStore.getConfigObject() }
    val discoveredRoles = cfg.optJSONObject("discoveredModels")?.optJSONObject("roles") ?: JSONObject()
    val permissions = remember { PermissionsHelper.checkAll(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("DIAGNOSTICS & LOGS", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            IconButton(onClick = onClose, modifier = Modifier.testTag("close_diagnostics_button")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close), tint = MaterialTheme.colorScheme.primary)
            }
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary
        ) {
            listOf("CHECK", "MEMORY", "SKILLS", "LOGS").forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    // Services & Quick Tests
                    DiagCard("LIVE SERVICES & TESTS") {
                        StatusRow("Jarvis Foreground Service", serviceRunning)
                        StatusRow("Accessibility (Phone Control)", JarvisAccess.instance != null)
                        StatusRow("Notification Listener", JarvisNotif.instance != null)
                        StatusRow("Offline Wake Word (Vosk): $voskStatus", voskStatus.startsWith("Ready"))
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val ok = viewModel.runControlTest()
                                    controlTestFeedback = if (ok) {
                                        "✅ Settings khol ke scroll test chalaya!"
                                    } else {
                                        "⚠️ Pehle Accessibility permission on karo aur Jarvis START karo."
                                    }
                                },
                                modifier = Modifier.weight(1f).testTag("control_test_button")
                            ) {
                                Text("CONTROL TEST")
                            }
                            OutlinedButton(
                                onClick = { viewModel.triggerModelRediscovery() },
                                modifier = Modifier.weight(1f).testTag("rediscover_models_button"),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            ) {
                                Text("REDISCOVER AI")
                            }
                        }
                        if (controlTestFeedback.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(controlTestFeedback, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }

                    // Active Models per Role
                    DiagCard("ACTIVE AUTO-DISCOVERED MODELS") {
                        listOf("chat_fast", "code_strong", "vision", "agent", "summary").forEach { role ->
                            val arr = discoveredRoles.optJSONArray(role)
                            val primary = arr?.optJSONObject(0)
                            val txt = if (primary != null) {
                                "${primary.optString("provider")}/${primary.optString("model")} (${primary.optInt("latencyMs")}ms)"
                            } else {
                                "Not discovered yet — enter key & tap REDISCOVER AI"
                            }
                            Text("$role: $txt", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                        }
                    }

                    // Permissions Snapshot
                    DiagCard("PERMISSIONS CHECK") {
                        permissions.forEach { StatusRow(it.label, it.granted) }
                    }

                    // Errors & Crash Log
                    DiagCard("LAST ERROR & CRASH LOG") {
                        Text(
                            if (lastError.isBlank()) "No recent runtime error." else lastError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (lastError.isBlank()) JarvisGreen else JarvisRed
                        )
                        if (crashLog.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(crashLog, style = MaterialTheme.typography.labelSmall, color = JarvisRed)
                        }
                    }
                }

                1 -> {
                    val memories = remember(memRefresh) { viewModel.getMemoryList() }
                    DiagCard("REMEMBERED FACTS (${memories.size})") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = newMemoryText,
                                onValueChange = { newMemoryText = it },
                                label = { Text("Add a fact") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    viewModel.addMemoryFact(newMemoryText)
                                    newMemoryText = ""
                                    memRefresh += 1
                                }
                            ) {
                                Text("ADD")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        if (memories.isEmpty()) {
                            Text("Abhi koi memory fact saved nahi hai.", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            memories.forEachIndexed { idx, fact ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("• $fact", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    IconButton(onClick = {
                                        viewModel.removeMemoryFact(idx)
                                        memRefresh += 1
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete fact", tint = JarvisRed)
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val triggers = remember {
                        runCatching { JSONArray(JarvisStore.readFile("triggers.json")) }.getOrElse { JSONArray() }
                    }
                    val skills = remember { JarvisStore.listFiles("skills") }
                    DiagCard("ACTIVE TRIGGERS (${triggers.length()})") {
                        for (i in 0 until triggers.length()) {
                            val t = triggers.optJSONObject(i) ?: continue
                            Text(
                                "• [${t.optString("on")}] match='${t.optString("match")}' -> ${t.optString("say")}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                    DiagCard("RUNTIME CUSTOM SKILLS (${skills.size})") {
                        if (skills.isEmpty()) {
                            Text("Voice se bolo \"ek naya skill banao...\" — instant bina rebuild chalega.", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            skills.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }

                3 -> {
                    DiagCard("ACTIVITY LOG (${activityLogs.size})") {
                        if (activityLogs.isEmpty()) {
                            Text("No activity logged yet.", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            activityLogs.asReversed().forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.height(3.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Error,
            contentDescription = if (ok) "OK" else "Missing",
            tint = if (ok) JarvisGreen else JarvisRed
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
