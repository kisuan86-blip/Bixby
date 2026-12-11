package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.commands.PendingDeviceAction
import com.example.data.local.BixbyLanguage
import com.example.data.local.ConversationMessageEntity
import com.example.ui.theme.BixbyAmber
import com.example.ui.theme.BixbyBlack
import com.example.ui.theme.BixbyCoral
import com.example.ui.theme.BixbyCyan
import com.example.ui.theme.BixbyElectricBlue
import com.example.ui.theme.BixbyEmerald
import com.example.ui.theme.BixbyMidnightNavy
import com.example.ui.theme.BixbyMutedSlate
import com.example.ui.theme.BixbyOutline
import com.example.ui.theme.BixbySoftIce
import com.example.ui.theme.BixbySurfaceElevated
import com.example.ui.theme.BixbySurfaceGlass

@Composable
fun ConversationBubble(
    message: ConversationMessageEntity,
    modifier: Modifier = Modifier
) {
    val isUser = message.role == "user"
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) BixbyElectricBlue.copy(alpha = 0.28f) else BixbySurfaceElevated,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            border = BorderStroke(
                width = 1.dp,
                color = if (isUser) BixbyCyan.copy(alpha = 0.45f) else BixbyOutline
            ),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isUser) "YOU" else "BIXBY",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isUser) BixbyCyan else BixbyEmerald
                    )
                    if (!message.commandBadge.isNullOrBlank()) {
                        Surface(
                            color = BixbySurfaceGlass,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = BixbyCyan,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = message.commandBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BixbySoftIce
                                )
                            }
                        }
                    }
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = BixbySoftIce
                )
            }
        }
    }
}

@Composable
fun SensitiveActionConfirmationCard(
    pending: PendingDeviceAction,
    language: BixbyLanguage,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sensitive_action_card"),
        colors = CardDefaults.cardColors(containerColor = BixbyMidnightNavy),
        border = BorderStroke(1.5.dp, BixbyAmber.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = "Sensitive action confirmation",
                    tint = BixbyAmber
                )
                Column {
                    Text(
                        text = "CONFIRM DEVICE ACTION",
                        style = MaterialTheme.typography.labelSmall,
                        color = BixbyAmber
                    )
                    Text(
                        text = pending.command.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = BixbySoftIce
                    )
                }
            }

            Text(
                text = pending.promptFor(language),
                style = MaterialTheme.typography.bodyMedium,
                color = BixbyMutedSlate
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    border = BorderStroke(1.dp, BixbyOutline),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("cancel_action_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (language == BixbyLanguage.HINDI) "रद्द करें" else "Cancel")
                }

                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BixbyCyan,
                        contentColor = BixbyBlack
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("confirm_action_button")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (language == BixbyLanguage.HINDI) "पुष्टि करें" else "Confirm",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun BixbyErrorBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = BixbyCoral.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, BixbyCoral.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = "Error",
                tint = BixbyCoral
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = BixbySoftIce,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss error",
                    tint = BixbySoftIce
                )
            }
        }
    }
}
