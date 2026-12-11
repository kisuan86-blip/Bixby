package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.BixbyCoral
import com.example.ui.theme.BixbyCyan
import com.example.ui.theme.BixbyDeepIndigo
import com.example.ui.theme.BixbyElectricBlue
import com.example.ui.theme.BixbyEmerald
import com.example.ui.theme.BixbyMidnightNavy
import com.example.ui.theme.BixbyOutline
import com.example.ui.theme.BixbySoftIce
import com.example.ui.theme.BixbySurfaceElevated
import com.example.ui.viewmodel.AssistantOrbPhase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun BixbyOrbWithWaveform(
    phase: AssistantOrbPhase,
    rmsLevel: Float,
    onOrbClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: androidx.compose.ui.unit.Dp = 196.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "bixby_orb")

    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantOrbPhase.THINKING -> 1900
                    AssistantOrbPhase.LISTENING, AssistantOrbPhase.LIVE_ACTIVE -> 3400
                    AssistantOrbPhase.SPEAKING -> 2800
                    else -> 9000
                },
                easing = LinearEasing
            )
        ),
        label = "orbit"
    )

    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantOrbPhase.SPEAKING -> 620
                    AssistantOrbPhase.THINKING -> 820
                    AssistantOrbPhase.LISTENING, AssistantOrbPhase.LIVE_ACTIVE -> 720
                    else -> 2400
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing)
        ),
        label = "wave_phase"
    )

    val smoothRms by animateFloatAsState(
        targetValue = rmsLevel.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 450f, dampingRatio = 0.7f),
        label = "rms_smooth"
    )

    // Activated glowing electric blue BIXBY orb palette
    val primaryGlow = when (phase) {
        AssistantOrbPhase.LISTENING -> Color(0xFF00D4FF) // Brilliant glowing Bixby blue on activation
        AssistantOrbPhase.LIVE_ACTIVE -> BixbyCyan
        AssistantOrbPhase.SPEAKING -> BixbyEmerald
        AssistantOrbPhase.THINKING -> BixbyDeepIndigo
        AssistantOrbPhase.ERROR -> BixbyCoral
        AssistantOrbPhase.WAKE_STANDBY -> BixbyElectricBlue
        AssistantOrbPhase.IDLE -> BixbyElectricBlue.copy(alpha = 0.65f)
    }

    val secondaryGlow = when (phase) {
        AssistantOrbPhase.LISTENING -> BixbyElectricBlue
        AssistantOrbPhase.SPEAKING -> BixbyCyan
        AssistantOrbPhase.THINKING -> BixbyCyan
        AssistantOrbPhase.LIVE_ACTIVE -> BixbyEmerald
        AssistantOrbPhase.ERROR -> Color(0xFFFB7185)
        else -> BixbyDeepIndigo
    }

    val orbDescription = stringResource(R.string.cd_bixby_orb)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (orbSize < 160.dp) 8.dp else 12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(orbSize)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true, color = BixbyCyan),
                    role = Role.Button,
                    onClick = onOrbClick
                )
                .semantics { contentDescription = orbDescription }
                .testTag("bixby_orb_button"),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxRadius = size.minDimension / 2f
                val isActivated = phase == AssistantOrbPhase.LISTENING ||
                    phase == AssistantOrbPhase.THINKING ||
                    phase == AssistantOrbPhase.SPEAKING ||
                    phase == AssistantOrbPhase.LIVE_ACTIVE
                val reactiveBoost = if (phase == AssistantOrbPhase.LISTENING || phase == AssistantOrbPhase.LIVE_ACTIVE) {
                    0.06f + smoothRms * 0.16f
                } else if (isActivated) {
                    0.04f
                } else {
                    0f
                }
                val coreRadius = maxRadius * 0.43f * (pulse * 0.35f + 0.65f + reactiveBoost)

                // Outer atmospheric radial bloom (bright glowing blue on activation)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryGlow.copy(alpha = if (isActivated) 0.56f + smoothRms * 0.25f else 0.32f),
                            secondaryGlow.copy(alpha = if (isActivated) 0.24f else 0.12f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxRadius * 0.98f
                    ),
                    radius = maxRadius * 0.98f,
                    center = center
                )

                // Standby radar ring or active halo
                drawCircle(
                    color = primaryGlow.copy(alpha = if (phase == AssistantOrbPhase.IDLE) 0.18f else 0.52f),
                    radius = maxRadius * (0.72f + reactiveBoost * 0.5f),
                    center = center,
                    style = Stroke(width = if (isActivated) 2.2.dp.toPx() else 1.5.dp.toPx())
                )

                // Rotating orbital arc 1
                rotate(degrees = orbitAngle, pivot = center) {
                    val arcRadius = maxRadius * (0.62f + reactiveBoost * 0.3f)
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                primaryGlow.copy(alpha = 0.95f),
                                BixbySoftIce.copy(alpha = 0.9f),
                                Color.Transparent
                            ),
                            center = center
                        ),
                        startAngle = 15f,
                        sweepAngle = if (phase == AssistantOrbPhase.THINKING) 155f else 115f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Counter-rotating orbital arc 2
                rotate(degrees = -orbitAngle * 1.4f, pivot = center) {
                    val arcRadius = maxRadius * 0.54f
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                secondaryGlow.copy(alpha = 0.9f),
                                primaryGlow.copy(alpha = 0.55f),
                                Color.Transparent
                            ),
                            center = center
                        ),
                        startAngle = 190f,
                        sweepAngle = 125f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Inner core sphere
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            BixbySoftIce.copy(alpha = 0.96f),
                            primaryGlow,
                            BixbyMidnightNavy
                        ),
                        center = Offset(center.x - coreRadius * 0.2f, center.y - coreRadius * 0.25f),
                        radius = coreRadius * 1.35f
                    ),
                    radius = coreRadius,
                    center = center
                )

                // Specular crescent highlight
                drawCircle(
                    color = Color.White.copy(alpha = 0.38f),
                    radius = coreRadius * 0.24f,
                    center = Offset(center.x - coreRadius * 0.32f, center.y - coreRadius * 0.32f)
                )
            }
        }

        // State phase indicator pill (Standby / Activated Listening / Processing / Speaking)
        Surface(
            color = BixbySurfaceElevated,
            border = BorderStroke(1.dp, primaryGlow.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(50),
            modifier = Modifier.testTag("orb_phase_pill")
        ) {
            Text(
                text = phase.badgeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = primaryGlow,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        // Animated Listening / Processing / Speaking Waveform
        BixbyWaveform(
            phase = phase,
            rmsLevel = smoothRms,
            wavePhase = wavePhase,
            accentColor = primaryGlow,
            secondaryColor = secondaryGlow,
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .height(34.dp)
                .testTag("bixby_waveform")
        )
    }
}

@Composable
private fun BixbyWaveform(
    phase: AssistantOrbPhase,
    rmsLevel: Float,
    wavePhase: Float,
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barCount = 29
        val spacing = size.width / barCount
        val barWidth = (spacing * 0.46f).coerceAtLeast(3.dp.toPx())
        val midY = size.height / 2f
        val maxBarHeight = size.height * 0.92f
        val centerIdx = (barCount - 1) / 2f

        for (i in 0 until barCount) {
            val distanceFromCenter = abs(i - centerIdx) / centerIdx
            val envelope = (1f - distanceFromCenter * distanceFromCenter).coerceAtLeast(0.12f)

            val amplitude = when (phase) {
                AssistantOrbPhase.LISTENING, AssistantOrbPhase.LIVE_ACTIVE -> {
                    val harmonic = 0.45f + 0.55f * abs(sin(wavePhase * 1.6f + i * 0.42f))
                    val energy = (0.20f + rmsLevel * 0.80f)
                    (envelope * harmonic * energy).coerceIn(0.10f, 1f)
                }
                AssistantOrbPhase.SPEAKING -> {
                    val speechWave = 0.35f + 0.65f * abs(sin(wavePhase * 2.1f - i * 0.38f))
                    (envelope * speechWave * 0.88f).coerceIn(0.12f, 1f)
                }
                AssistantOrbPhase.THINKING -> {
                    val shimmer = 0.3f + 0.7f * abs(sin(wavePhase + i * 0.55f))
                    (envelope * shimmer * 0.55f).coerceIn(0.10f, 0.72f)
                }
                AssistantOrbPhase.WAKE_STANDBY -> {
                    val breath = 0.25f + 0.25f * abs(sin(wavePhase * 0.5f + i * 0.25f))
                    (envelope * breath * 0.36f).coerceIn(0.08f, 0.35f)
                }
                else -> 0.08f
            }

            val barHeight = (maxBarHeight * amplitude).coerceAtLeast(3.dp.toPx())
            val x = i * spacing + (spacing - barWidth) / 2f
            val color = if (i % 2 == 0) accentColor else secondaryColor

            drawRoundRect(
                color = color.copy(alpha = if (phase == AssistantOrbPhase.IDLE) 0.28f else 0.92f),
                topLeft = Offset(x, midY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
