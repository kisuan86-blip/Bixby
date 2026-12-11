package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.BixbyLanguage
import com.example.data.local.ConversationMessageEntity
import com.example.ui.components.BixbyErrorBanner
import com.example.ui.components.BixbyOrbWithWaveform
import com.example.ui.components.ConversationBubble
import com.example.ui.components.SensitiveActionConfirmationCard
import com.example.ui.theme.BixbyBlack
import com.example.ui.theme.BixbyCoral
import com.example.ui.theme.BixbyCyan
import com.example.ui.theme.BixbyElectricBlue
import com.example.ui.theme.BixbyEmerald
import com.example.ui.theme.BixbyMidnightNavy
import com.example.ui.theme.BixbyMutedSlate
import com.example.ui.theme.BixbyObsidian
import com.example.ui.theme.BixbyOutline
import com.example.ui.theme.BixbySoftIce
import com.example.ui.theme.BixbySurfaceElevated
import com.example.ui.theme.BixbySurfaceGlass
import com.example.ui.viewmodel.AssistantOrbPhase
import com.example.ui.viewmodel.BixbyUiState

@Composable
fun AssistantScreen(
    uiState: BixbyUiState,
    messages: List<ConversationMessageEntity>,
    onOrbOrMicClick: () -> Unit,
    onInterruptClick: () -> Unit,
    onToggleLiveMode: (Boolean) -> Unit,
    onToggleLanguage: (BixbyLanguage) -> Unit,
    onSubmitText: (String) -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    onDismissError: () -> Unit,
    onRequestMicPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    val recentMessages = messages.takeLast(12)
    LaunchedEffect(recentMessages.size, uiState.streamingReply) {
        if (recentMessages.isNotEmpty()) {
            listState.animateScrollToItem(recentMessages.lastIndex)
        }
    }

    val quickPrompts = if (uiState.settings.language == BixbyLanguage.HINDI) {
        listOf("समय क्या हुआ है?", "Open YouTube", "सुबह 7 बजे का अलार्म लगाओ", "AI कैसे काम करता है?")
    } else {
        listOf("What time is it?", "Open YouTube", "Set alarm for 7:00 AM", "Explain quantum computing briefly")
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(BixbyBlack, BixbyObsidian, BixbyMidnightNavy)
                )
            )
    ) {
        val isCompactHeight = maxHeight < 600.dp
        val orbSize = if (isCompactHeight) 118.dp else 196.dp
        val verticalGap = if (isCompactHeight) 6.dp else 12.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = if (isCompactHeight) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(verticalGap)
        ) {
            // Top Futuristic HUD Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "BIXBY",
                        style = MaterialTheme.typography.headlineMedium,
                        color = BixbySoftIce
                    )
                    WakeStatusPill(uiState = uiState)
                }

                // Quick Bilingual Language Toggle
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = BixbySurfaceElevated,
                    border = BorderStroke(1.dp, BixbyOutline)
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        BixbyLanguage.entries.forEach { lang ->
                            val selected = uiState.settings.language == lang
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) BixbyCyan else BixbySurfaceElevated,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clickable { onToggleLanguage(lang) }
                                    .testTag("lang_chip_${lang.code}")
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (lang == BixbyLanguage.ENGLISH) "EN" else "हिन्दी",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) BixbyBlack else BixbyMutedSlate,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !uiState.hasMicPermission) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = BixbyElectricBlue.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, BixbyCyan.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Microphone Access Needed",
                                style = MaterialTheme.typography.titleMedium,
                                color = BixbySoftIce
                            )
                            Text(
                                text = "Grant mic permission for \"Hey Bixby\" wake word and voice commands.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BixbyMutedSlate
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BixbyCyan,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onRequestMicPermission)
                                .testTag("grant_mic_button")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Allow",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = BixbyBlack,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            uiState.errorMessage?.let { err ->
                BixbyErrorBanner(
                    message = err,
                    onDismiss = onDismissError
                )
            }

            // Glowing Circular BIXBY Orb + Waveform
            BixbyOrbWithWaveform(
                phase = uiState.orbPhase,
                rmsLevel = uiState.rmsLevel,
                onOrbClick = onOrbOrMicClick,
                orbSize = orbSize
            )

            Text(
                text = uiState.statusCaption,
                style = MaterialTheme.typography.titleMedium,
                color = BixbySoftIce,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            val liveTranscriptPreview = when {
                uiState.partialTranscript.isNotBlank() -> uiState.partialTranscript
                uiState.liveUserTranscript.isNotBlank() -> "You: ${uiState.liveUserTranscript}"
                uiState.liveModelTranscript.isNotBlank() -> "BIXBY: ${uiState.liveModelTranscript}"
                else -> ""
            }
            if (liveTranscriptPreview.isNotBlank()) {
                Surface(
                    color = BixbySurfaceGlass.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, BixbyCyan.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = liveTranscriptPreview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = BixbyCyan,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            uiState.pendingAction?.let { pending ->
                SensitiveActionConfirmationCard(
                    pending = pending,
                    language = uiState.settings.language,
                    onConfirm = onConfirmPending,
                    onCancel = onCancelPending
                )
            }

            // Session Conversation Feed
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (recentMessages.isEmpty() && uiState.streamingReply.isBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Try asking or commanding BIXBY:",
                            style = MaterialTheme.typography.labelLarge,
                            color = BixbyMutedSlate
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            items(quickPrompts) { prompt ->
                                AssistChip(
                                    onClick = { onSubmitText(prompt) },
                                    label = { Text(prompt) },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = BixbySurfaceElevated,
                                        labelColor = BixbySoftIce
                                    ),
                                    border = BorderStroke(1.dp, BixbyOutline),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        items(recentMessages, key = { it.id }) { msg ->
                            ConversationBubble(message = msg)
                        }
                        if (uiState.streamingReply.isNotBlank()) {
                            item(key = "streaming") {
                                ConversationBubble(
                                    message = ConversationMessageEntity(
                                        id = -1L,
                                        role = "model",
                                        text = uiState.streamingReply
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Control Deck: Gemini Live Toggle + Large Mic Control + Text Input
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Standard Voice vs Gemini Live Mode Toggle
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = BixbySurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (uiState.settings.liveVoiceMode) BixbyCyan else BixbyOutline
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable { onToggleLiveMode(!uiState.settings.liveVoiceMode) }
                            .testTag("gemini_live_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = if (uiState.settings.liveVoiceMode) BixbyCyan else BixbyMutedSlate,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (uiState.settings.liveVoiceMode) "Gemini Live ON" else "Gemini Live",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (uiState.settings.liveVoiceMode) BixbyCyan else BixbySoftIce
                            )
                        }
                    }

                    // Large Primary Microphone Control
                    val isMicActive = uiState.orbPhase == AssistantOrbPhase.LISTENING ||
                        uiState.orbPhase == AssistantOrbPhase.LIVE_ACTIVE
                    val isInterruptible = uiState.orbPhase == AssistantOrbPhase.SPEAKING ||
                        uiState.orbPhase == AssistantOrbPhase.THINKING ||
                        isMicActive

                    FilledIconButton(
                        onClick = onOrbOrMicClick,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = when {
                                isMicActive -> BixbyCoral
                                uiState.settings.liveVoiceMode -> BixbyEmerald
                                else -> BixbyCyan
                            },
                            contentColor = BixbyBlack
                        ),
                        modifier = Modifier
                            .size(64.dp)
                            .testTag("primary_mic_button")
                    ) {
                        Icon(
                            imageVector = when {
                                isMicActive -> Icons.Default.Stop
                                !uiState.hasMicPermission -> Icons.Default.MicOff
                                else -> Icons.Default.Mic
                            },
                            contentDescription = stringResource(R.string.cd_mic_button),
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    // Interrupt / Stop Action
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isInterruptible) BixbyCoral.copy(alpha = 0.2f) else BixbySurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (isInterruptible) BixbyCoral else BixbyOutline
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable(enabled = isInterruptible, onClick = onInterruptClick)
                            .testTag("interrupt_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = stringResource(R.string.cd_interrupt_button),
                                tint = if (isInterruptible) BixbyCoral else BixbyMutedSlate,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Interrupt",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isInterruptible) BixbyCoral else BixbyMutedSlate
                            )
                        }
                    }
                }

                // Direct Text Command Bar (also helpful when typing in noisy places or emulator)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = if (uiState.settings.language == BixbyLanguage.HINDI)
                                    "BIXBY से पूछें या कमांड लिखें…"
                                else
                                    "Ask BIXBY or type a phone command…",
                                color = BixbyMutedSlate
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = BixbySurfaceElevated,
                            unfocusedContainerColor = BixbySurfaceElevated,
                            focusedBorderColor = BixbyCyan,
                            unfocusedBorderColor = BixbyOutline,
                            focusedTextColor = BixbySoftIce,
                            unfocusedTextColor = BixbySoftIce
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (inputText.isNotBlank()) {
                                    onSubmitText(inputText)
                                    inputText = ""
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("command_text_input")
                    )

                    FilledIconButton(
                        onClick = {
                            if (inputText.isNotBlank()) {
                                onSubmitText(inputText)
                                inputText = ""
                            }
                        },
                        enabled = inputText.isNotBlank(),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = BixbyCyan,
                            contentColor = BixbyBlack,
                            disabledContainerColor = BixbySurfaceGlass,
                            disabledContentColor = BixbyMutedSlate
                        ),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("send_command_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.cd_send_command)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WakeStatusPill(uiState: BixbyUiState) {
    val (label, dotColor) = when {
        uiState.orbPhase == AssistantOrbPhase.LIVE_ACTIVE ->
            "GEMINI LIVE • AUDIO" to BixbyEmerald
        uiState.isBackgroundServiceRunning ->
            "HEY BIXBY • BACKGROUND GUARD" to BixbyCyan
        uiState.orbPhase == AssistantOrbPhase.WAKE_STANDBY ->
            "HEY BIXBY • LOCAL STANDBY" to BixbyCyan
        uiState.settings.wakeWordEnabled && !uiState.hasMicPermission ->
            "MIC PERMISSION NEEDED" to BixbyCoral
        else ->
            "WAKE WORD OFF" to BixbyMutedSlate
    }

    Surface(
        color = BixbySurfaceElevated,
        border = BorderStroke(1.dp, BixbyOutline),
        shape = RoundedCornerShape(50),
        modifier = Modifier.testTag("wake_status_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = BixbySoftIce
            )
        }
    }
}
