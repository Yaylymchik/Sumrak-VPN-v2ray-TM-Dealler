package com.sumrax.app.redesign

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal val Night = Color(0xFF0B0D10)
internal val Panel = Color(0xFF171B21)
internal val Gold = Color(0xFFFFD600)
internal val Amber = Color(0xFFFFB62C)
internal val Ink = Color(0xFFF4F4F0)
internal val Muted = Color(0xFFB2B7C0)
internal val Line = Color(0xFF353B42)
internal val Danger = Color(0xFFFFA59D)

@Composable
fun SumrakTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold,
            onPrimary = Night,
            primaryContainer = Color(0xFF463B16),
            onPrimaryContainer = Gold,
            secondary = Amber,
            background = Night,
            onBackground = Ink,
            surface = Panel,
            onSurface = Ink,
            surfaceVariant = Color(0xFF232830),
            onSurfaceVariant = Muted,
            outline = Line,
            error = Danger,
        ),
        content = content,
    )
}

@Composable
internal fun GlassPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF242930), Color(0xFF14181D)),
                ),
            )
            .border(1.dp, Line, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun PowerButton(
    session: SessionUi,
    enabled: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    val active = session is SessionUi.Active
    val moving = session == SessionUi.Connecting ||
        session == SessionUi.Reconnecting
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = tween(120),
        label = "power press",
    )

    val angle = if (moving) {
        val transition = rememberInfiniteTransition(label = "connecting")
        val value by transition.animateFloat(
            initialValue = -90f,
            targetValue = 270f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
            ),
            label = "connection arc",
        )
        value
    } else {
        -90f
    }

    Box(
        Modifier
            .size(210.dp)
            .background(
                Brush.radialGradient(
                    listOf(
                        Amber.copy(alpha = if (active) 0.32f else 0.18f),
                        Color.Transparent,
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(154.dp)
                .scale(scale)
                .clip(CircleShape)
                .semantics { contentDescription = actionLabel }
                .clickable(
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = onClick,
                ),
        ) {
            val r = size.minDimension / 2f
            val rim = 4.dp.toPx()
            val inset = rim / 2f
            val accent = if (active) Gold else Amber
            drawCircle(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF41464D), Color(0xFF171B20), Night),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
            )
            drawCircle(Line, radius = r - inset, style = Stroke(rim))
            if (active || moving) {
                drawArc(
                    color = accent,
                    startAngle = angle,
                    sweepAngle = if (active) 360f else 94f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - rim, size.height - rim),
                    style = Stroke(rim, cap = StrokeCap.Round),
                )
            }

            val iconRadius = r * 0.29f
            val iconStroke = 4.dp.toPx()
            val iconColor = if (active || moving) accent else Ink
            drawArc(
                color = iconColor,
                startAngle = -55f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(center.x - iconRadius, center.y - iconRadius),
                size = Size(iconRadius * 2f, iconRadius * 2f),
                style = Stroke(iconStroke, cap = StrokeCap.Round),
            )
            drawLine(
                color = iconColor,
                start = Offset(center.x, center.y - iconRadius * 1.2f),
                end = Offset(center.x, center.y - iconRadius * 0.12f),
                strokeWidth = iconStroke,
                cap = StrokeCap.Round,
            )
        }
    }
}