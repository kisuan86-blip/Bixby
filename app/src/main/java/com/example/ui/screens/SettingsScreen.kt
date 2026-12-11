package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.WakeWordModelStore
import com.example.data.local.BixbyLanguage
import com.example.ui.theme.BixbyAmber
import com.example.ui.theme.BixbyBlack
import com.example.ui.theme.BixbyCoral
import com.example.ui.theme.BixbyCyan
import com.example.ui.theme.BixbyEmerald
import com.example.ui.theme.BixbyMidnightNavy
import com.example.ui.theme.BixbyMutedSlate
import com.example.ui.theme.BixbyObsidian
import com.example.ui.theme.BixbyOutline
import com.example.ui.theme.BixbySoftIce
import com.example.ui.theme.BixbySurfaceElevated
import com.example.ui.theme.BixbySurfaceGlass
import com.example.ui.viewmodel.BixbyUiState
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    uiState: BixbyUiState,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onSelectLanguage: (BixbyLanguage) -> Unit,
    onVoiceSpeedChange: (Float) -> Unit,
    onSelectVoice: (String?) -> Unit,
    onToggleSpeakAloud: (Boolean) -> Unit,
    onWakeThresholdChange: (Float) -> Unit,
    onToggleVadGate: (Boolean) -> Unit,
    onImportWakeModels: () -> Unit,
    onClearWakeModels: () -> Unit,
    onTestVoice: () -> Unit,
    onStopListeningImmediately: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var voiceMenuExpanded by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(BixbyBlack, BixbyObsidian, BixbyMidnightNavy))
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = "BIXBY Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = BixbySoftIce
                )
            }

            // Immediate Privacy Kill-Switch
            item {
                Button(
                    onClick = onStopListeningImmediately,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BixbyCoral,
                        contentColor = BixbyBlack
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("stop_listening_immediately_button")
                ) {
                    Icon(Icons.Default.StopCircle, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Stop Listening Immediately",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Wake Word & Background Service Card
            item {
                SettingsSectionCard(title = "Wake Word & Background Service") {
                    SettingsToggleRow(
                        icon = Icons.Default.Hearing,
                        title = "\"Hey Bixby\" Wake Word",
                        subtitle = "Active engine: ${uiState.wakeEngineBackend.label}. Standby audio stays strictly on-device.",
                        checked = uiState.settings.wakeWordEnabled,
                        onCheckedChange = onToggleWakeWord,
                        tag = "wake_word_switch"
                    )

                    SettingsToggleRow(
                        icon = Icons.Default.NotificationsActive,
                        title = "Background Microphone Guard",
                        subtitle = "Runs a persistent foreground service notification while listening locally for \"Hey Bixby\".",
                        checked = uiState.settings.backgroundServiceEnabled,
                        onCheckedChange = onToggleBackgroundService,
                        tag = "background_service_switch"
                    )

                    SettingsToggleRow(
                        icon = Icons.Default.BatteryChargingFull,
                        title = "Battery-Saving VAD Power Gate",
                        subtitle = "Skips LiteRT neural inference during ambient silence (RMS < -44 dBFS) to minimize battery drain.",
                        checked = uiState.settings.vadGateEnabled,
                        onCheckedChange = onToggleVadGate,
                        tag = "vad_gate_switch"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "openWakeWord Sensitivity Threshold",
                                style = MaterialTheme.typography.titleMedium,
                                color = BixbySoftIce
                            )
                            Text(
                                text = String.format("%.2f", uiState.settings.wakeThreshold),
                                style = MaterialTheme.typography.labelSmall,
                                color = BixbyCyan
                            )
                        }
                        Slider(
                            value = uiState.settings.wakeThreshold,
                            onValueChange = onWakeThresholdChange,
                            valueRange = 0.30f..0.90f,
                            colors = SliderDefaults.colors(
                                thumbColor = BixbyCyan,
                                activeTrackColor = BixbyCyan,
                                inactiveTrackColor = BixbySurfaceGlass
                            ),
                            modifier = Modifier.testTag("wake_threshold_slider")
                        )
                    }
                }
            }

            // openWakeWord LiteRT Model Manager & Licensing Guide
            item {
                SettingsSectionCard(title = "openWakeWord (LiteRT) Model Files") {
                    Text(
                        text = "No proprietary \"Hey Bixby\" model is bundled. Import the 3 Apache-2.0 openWakeWord .tflite files below (or place them in app/src/main/assets/wakeword/) to switch from the Android On-Device SpeechRecognizer fallback to the 3-stage LiteRT neural pipeline:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = BixbyMutedSlate
                    )

                    ModelFileChecklistRow(
                        fileName = WakeWordModelStore.MEL_MODEL_NAME,
                        role = "Stage 1: Mel-spectrogram extractor (16kHz / 1280 samples)",
                        installed = uiState.modelInventory.hasMelModel
                    )
                    ModelFileChecklistRow(
                        fileName = WakeWordModelStore.EMBEDDING_MODEL_NAME,
                        role = "Stage 2: 96-dim speech embedding backbone",
                        installed = uiState.modelInventory.hasEmbeddingModel
                    )
                    ModelFileChecklistRow(
                        fileName = WakeWordModelStore.WAKE_WORD_MODEL_NAME,
                        role = "Stage 3: Custom trained \"Hey Bixby\" classifier",
                        installed = uiState.modelInventory.hasHeyBixbyModel
                    )

                    if (uiState.wakeTelemetry.isRunning) {
                        Surface(
                            color = BixbySurfaceGlass,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Telemetry • VAD: ${if (uiState.wakeTelemetry.vadSpeechActive) "ACTIVE" else "SLEEP"} • RMS: ${uiState.wakeTelemetry.rmsDb.roundToInt()} dBFS • Score: ${String.format("%.2f", uiState.wakeTelemetry.lastConfidence)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = BixbyCyan,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    uiState.modelImportNotice?.let { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodyMedium,
                            color = BixbyEmerald
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onImportWakeModels,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BixbyCyan,
                                contentColor = BixbyBlack
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("import_wake_models_button")
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Import .tflite", fontWeight = FontWeight.Bold)
                        }

                        if (uiState.modelInventory.sourceLabel == "Imported Storage") {
                            OutlinedButton(
                                onClick = onClearWakeModels,
                                border = BorderStroke(1.dp, BixbyCoral.copy(alpha = 0.7f)),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Clear", color = BixbyCoral)
                            }
                        }
                    }
                }
            }

            // Language & Speech Synthesis Card
            item {
                SettingsSectionCard(title = "Language & Voice Output") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = BixbyCyan)
                        Text(
                            text = "Assistant Language",
                            style = MaterialTheme.typography.titleMedium,
                            color = BixbySoftIce
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BixbyLanguage.entries.forEach { lang ->
                            val selected = uiState.settings.language == lang
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) BixbyCyan.copy(alpha = 0.2f) else BixbySurfaceGlass,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) BixbyCyan else BixbyOutline
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectLanguage(lang) }
                                    .testTag("settings_lang_${lang.code}")
                            ) {
                                Box(
                                    modifier = Modifier.padding(12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = lang.nativeLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) BixbyCyan else BixbySoftIce
                                    )
                                }
                            }
                        }
                    }

                    SettingsToggleRow(
                        icon = Icons.Default.RecordVoiceOver,
                        title = "Speak Responses Aloud",
                        subtitle = "Automatically read Gemini responses using Android Text-to-Speech.",
                        checked = uiState.settings.speakResponsesAloud,
                        onCheckedChange = onToggleSpeakAloud,
                        tag = "speak_aloud_switch"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Voice Speed",
                                style = MaterialTheme.typography.titleMedium,
                                color = BixbySoftIce
                            )
                            Text(
                                text = "${((uiState.settings.voiceSpeed * 10).roundToInt() / 10.0)}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = BixbyCyan
                            )
                        }
                        Slider(
                            value = uiState.settings.voiceSpeed,
                            onValueChange = onVoiceSpeedChange,
                            valueRange = 0.6f..1.8f,
                            colors = SliderDefaults.colors(
                                thumbColor = BixbyCyan,
                                activeTrackColor = BixbyCyan,
                                inactiveTrackColor = BixbySurfaceGlass
                            ),
                            modifier = Modifier.testTag("voice_speed_slider")
                        )
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { voiceMenuExpanded = true },
                            border = BorderStroke(1.dp, BixbyOutline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("voice_picker_button")
                        ) {
                            Text(
                                text = uiState.settings.selectedVoiceName
                                    ?: "Device Default Voice (${uiState.availableVoices.size} available)",
                                color = BixbySoftIce
                            )
                        }
                        DropdownMenu(
                            expanded = voiceMenuExpanded,
                            onDismissRequest = { voiceMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("System Default") },
                                onClick = {
                                    onSelectVoice(null)
                                    voiceMenuExpanded = false
                                }
                            )
                            uiState.availableVoices.forEach { voice ->
                                DropdownMenuItem(
                                    text = {
                                        Text("${voice.name} (${voice.languageTag})")
                                    },
                                    onClick = {
                                        onSelectVoice(voice.name)
                                        voiceMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onTestVoice,
                        border = BorderStroke(1.dp, BixbyCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = BixbyCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Preview Voice Output", color = BixbyCyan)
                    }
                }
            }

            // Permissions & Battery Optimization Card
            item {
                SettingsSectionCard(title = "Permissions & System Health") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = if (uiState.hasMicPermission) BixbyEmerald else BixbyCoral
                            )
                            Column {
                                Text(
                                    text = "Microphone Permission",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BixbySoftIce
                                )
                                Text(
                                    text = if (uiState.hasMicPermission) "Granted (Transparent indicator active)" else "Denied — voice features disabled",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (uiState.hasMicPermission) BixbyEmerald else BixbyCoral
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = if (uiState.hasMicPermission) onOpenAppSettings else onRequestMicPermission,
                            border = BorderStroke(1.dp, BixbyOutline),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (uiState.hasMicPermission) "Manage" else "Grant")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BatteryChargingFull,
                                contentDescription = null,
                                tint = if (uiState.isIgnoringBatteryOptimizations) BixbyEmerald else BixbyAmber
                            )
                            Column {
                                Text(
                                    text = "Battery Optimization",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BixbySoftIce
                                )
                                Text(
                                    text = if (uiState.isIgnoringBatteryOptimizations)
                                        "Unrestricted for reliable background listening"
                                    else
                                        "Optimized — OS may pause background wake listening",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BixbyMutedSlate
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenBatterySettings,
                            border = BorderStroke(1.dp, BixbyOutline),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Configure")
                        }
                    }
                }
            }

            // Security, Lock-Screen Limitations & Custom Model Licensing Guide
            item {
                SettingsSectionCard(title = "Privacy, Licensing & Limitations") {
                    InfoBullet(
                        icon = Icons.Default.Shield,
                        title = "Zero Secret Recording",
                        body = "Standby audio never leaves the device. Both openWakeWord (LiteRT) and the Android On-Device SpeechRecognizer fallback process audio locally and always display a transparent status indicator + persistent notification."
                    )
                    InfoBullet(
                        icon = Icons.Default.Memory,
                        title = "How to Create a Licensed \"Hey Bixby\" Model",
                        body = "Use the open-source Apache-2.0 openWakeWord training notebook (dscripka/openWakeWord) with Piper synthetic TTS to generate positive \"Hey Bixby\" clips and train `hey_bixby.tflite`. Pair with openWakeWord's Apache-2.0 `melspectrogram.tflite` and `embedding_model.tflite`."
                    )
                    InfoBullet(
                        icon = Icons.Default.Lock,
                        title = "Locked-Screen Activation Limitation",
                        body = "Third-party Android apps cannot cold-wake a locked screen from deep Doze via hardware DSP hotword without OEM system permissions or VoiceInteractionService privileges."
                    )
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ModelFileChecklistRow(
    fileName: String,
    role: String,
    installed: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (installed) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = if (installed) "$fileName installed" else "$fileName missing",
            tint = if (installed) BixbyEmerald else BixbyAmber
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = fileName,
                style = MaterialTheme.typography.labelLarge,
                color = BixbySoftIce
            )
            Text(
                text = role,
                style = MaterialTheme.typography.bodyMedium,
                color = BixbyMutedSlate
            )
        }
        Text(
            text = if (installed) "READY" else "MISSING",
            style = MaterialTheme.typography.labelSmall,
            color = if (installed) BixbyEmerald else BixbyAmber
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = BixbySurfaceElevated),
        border = BorderStroke(1.dp, BixbyOutline),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = BixbyCyan
            )
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, tint = BixbyCyan)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BixbySoftIce
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BixbyMutedSlate
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BixbyBlack,
                checkedTrackColor = BixbyCyan,
                uncheckedThumbColor = BixbyMutedSlate,
                uncheckedTrackColor = BixbySurfaceGlass
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun InfoBullet(
    icon: ImageVector,
    title: String,
    body: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = BixbyAmber,
            modifier = Modifier.padding(top = 2.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BixbySoftIce
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = BixbyMutedSlate
            )
        }
    }
}
