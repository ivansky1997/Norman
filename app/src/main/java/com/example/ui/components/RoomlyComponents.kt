package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.model.NetworkQuality
import com.example.data.model.VoiceConnectionStatus
import java.util.Locale

@Composable
fun MemberAvatar(
    displayName: String,
    photoUrl: String,
    size: Dp = 40.dp,
    isSpeaking: Boolean = false,
    ringColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "speaker_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 0.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        if (isSpeaking) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .scale(pulseScale)
                    .background(ringColor.copy(alpha = pulseAlpha), CircleShape)
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(
                    width = if (isSpeaking) 2.5.dp else 1.5.dp,
                    color = if (isSpeaking) ringColor else MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                )
        ) {
            if (photoUrl.isNotBlank()) {
                AsyncImage(
                    model = photoUrl,
                    contentDescription = "$displayName avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = displayName.trim().take(2).uppercase().ifEmpty { "OP" },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun NetworkQualityBars(
    quality: NetworkQuality,
    modifier: Modifier = Modifier
) {
    val activeColor = when (quality) {
        NetworkQuality.EXCELLENT, NetworkQuality.GOOD -> MaterialTheme.colorScheme.primary
        NetworkQuality.FAIR -> MaterialTheme.colorScheme.tertiary
        NetworkQuality.POOR -> MaterialTheme.colorScheme.error
        NetworkQuality.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }

    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
    ) {
        val heights = listOf(5.dp, 8.dp, 11.dp, 14.dp)
        heights.forEachIndexed { index, barHeight ->
            val filled = index < quality.bars
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(barHeight)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(
                        if (filled) activeColor else MaterialTheme.colorScheme.outlineVariant
                    )
            )
        }
    }
}

@Composable
fun SpeakingWaveformIndicator(
    color: Color = MaterialTheme.colorScheme.primary,
    level: Float? = null,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave_phase"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
    ) {
        val factors = listOf(0.45f, 0.95f, 0.65f, 1f, 0.5f)
        factors.forEachIndexed { idx, base ->
            val dynamic = if (level != null) {
                (level.coerceIn(0.1f, 1f) * base).coerceIn(0.18f, 1f)
            } else {
                val offset = if (idx % 2 == 0) phase else 1f - phase
                (0.25f + offset * 0.75f * base).coerceIn(0.2f, 1f)
            }
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((16 * dynamic).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
    }
}

@Composable
fun voiceStatusColor(status: VoiceConnectionStatus): Color = when (status) {
    VoiceConnectionStatus.CONNECTED -> MaterialTheme.colorScheme.primary
    VoiceConnectionStatus.CONNECTING, VoiceConnectionStatus.RECONNECTING -> MaterialTheme.colorScheme.tertiary
    VoiceConnectionStatus.FAILED -> MaterialTheme.colorScheme.error
    VoiceConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
}

fun formatCoordinatePair(lat: Double, lon: Double): String {
    val latHem = if (lat >= 0) "N" else "S"
    val lonHem = if (lon >= 0) "E" else "W"
    return String.format(
        Locale.US,
        "%.5f°%s  %.5f°%s",
        kotlin.math.abs(lat),
        latHem,
        kotlin.math.abs(lon),
        lonHem
    )
}
