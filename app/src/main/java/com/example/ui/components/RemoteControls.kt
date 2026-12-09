package com.example.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import kotlin.math.abs

@Composable
fun rememberHapticTrigger(enabled: Boolean): () -> Unit {
    val view = LocalView.current
    return remember(enabled, view) {
        {
            if (enabled) {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
    }
}

@Composable
fun PowerRemoteButton(
    hapticEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val triggerHaptic = rememberHapticTrigger(hapticEnabled)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(stiffness = 600f),
        label = "powerScale"
    )

    val powerColor = MaterialTheme.colorScheme.tertiary
    val containerColor = MaterialTheme.colorScheme.tertiaryContainer

    Surface(
        onClick = {
            triggerHaptic()
            onClick()
        },
        interactionSource = interactionSource,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.5.dp, powerColor.copy(alpha = 0.65f)),
        shadowElevation = 6.dp,
        modifier = modifier
            .size(56.dp)
            .scale(scale)
            .minimumInteractiveComponentSize()
            .testTag("power_button")
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = stringResource(R.string.power_desc),
                tint = powerColor,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
fun TactileIconButton(
    icon: ImageVector,
    contentDescription: String,
    label: String? = null,
    hapticEnabled: Boolean,
    isAccent: Boolean = false,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val triggerHaptic = rememberHapticTrigger(hapticEnabled)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(stiffness = 650f),
        label = "iconBtnScale"
    )

    val bgColor = if (isAccent) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val tint = if (isAccent) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        onClick = {
            triggerHaptic()
            onClick()
        },
        interactionSource = interactionSource,
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        border = BorderStroke(
            1.dp,
            if (isAccent) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        modifier = modifier
            .scale(scale)
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
            if (!label.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isAccent) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun SculptedRockerControl(
    title: String,
    upDescription: String,
    downDescription: String,
    hapticEnabled: Boolean,
    accentColor: Color,
    onUp: () -> Unit,
    onDown: () -> Unit,
    upTestTag: String,
    downTestTag: String,
    modifier: Modifier = Modifier
) {
    val triggerHaptic = rememberHapticTrigger(hapticEnabled)

    Surface(
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        tonalElevation = 4.dp,
        modifier = modifier.height(216.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxSize()
        ) {
            // Top (+) button
            val upInteraction = remember { MutableInteractionSource() }
            val upPressed by upInteraction.collectIsPressedAsState()
            val upBg by animateColorAsState(
                targetValue = if (upPressed) accentColor.copy(alpha = 0.22f) else Color.Transparent,
                label = "rockerUpBg"
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(upBg)
                    .clickable(
                        interactionSource = upInteraction,
                        indication = androidx.compose.material3.ripple(color = accentColor)
                    ) {
                        triggerHaptic()
                        onUp()
                    }
                    .semantics {
                        contentDescription = upDescription
                    }
                    .testTag(upTestTag)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = upDescription,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(26.dp)
                )
            }

            // Center label pill
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }

            // Bottom (-) button
            val downInteraction = remember { MutableInteractionSource() }
            val downPressed by downInteraction.collectIsPressedAsState()
            val downBg by animateColorAsState(
                targetValue = if (downPressed) accentColor.copy(alpha = 0.22f) else Color.Transparent,
                label = "rockerDownBg"
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
                    .background(downBg)
                    .clickable(
                        interactionSource = downInteraction,
                        indication = androidx.compose.material3.ripple(color = accentColor)
                    ) {
                        triggerHaptic()
                        onDown()
                    }
                    .semantics {
                        contentDescription = downDescription
                    }
                    .testTag(downTestTag)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = downDescription,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}

@Composable
fun TactileDPadRing(
    hapticEnabled: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    modifier: Modifier = Modifier
) {
    val triggerHaptic = rememberHapticTrigger(hapticEnabled)
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val surfaceBase = MaterialTheme.colorScheme.surfaceContainer
    val primary = MaterialTheme.colorScheme.primary
    val borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(216.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(surfaceHigh, surfaceBase)
                )
            )
            .border(1.5.dp, borderColor, CircleShape)
    ) {
        // Subtle radial crosshair lines
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            val innerR = r * 0.42f
            val c = Offset(size.width / 2f, size.height / 2f)
            val diag = 0.7071f
            val lineColor = borderColor.copy(alpha = 0.4f)

            drawLine(
                color = lineColor,
                start = Offset(c.x + innerR * diag, c.y + innerR * diag),
                end = Offset(c.x + r * diag, c.y + r * diag),
                strokeWidth = 2f
            )
            drawLine(
                color = lineColor,
                start = Offset(c.x - innerR * diag, c.y + innerR * diag),
                end = Offset(c.x - r * diag, c.y + r * diag),
                strokeWidth = 2f
            )
            drawLine(
                color = lineColor,
                start = Offset(c.x + innerR * diag, c.y - innerR * diag),
                end = Offset(c.x + r * diag, c.y - r * diag),
                strokeWidth = 2f
            )
            drawLine(
                color = lineColor,
                start = Offset(c.x - innerR * diag, c.y - innerR * diag),
                end = Offset(c.x - r * diag, c.y - r * diag),
                strokeWidth = 2f
            )
        }

        // UP
        DPadDirectionZone(
            icon = Icons.Rounded.KeyboardArrowUp,
            description = stringResource(R.string.nav_up),
            testTag = "dpad_up",
            onClick = {
                triggerHaptic()
                onUp()
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(width = 88.dp, height = 58.dp)
        )

        // DOWN
        DPadDirectionZone(
            icon = Icons.Rounded.KeyboardArrowDown,
            description = stringResource(R.string.nav_down),
            testTag = "dpad_down",
            onClick = {
                triggerHaptic()
                onDown()
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .size(width = 88.dp, height = 58.dp)
        )

        // LEFT
        DPadDirectionZone(
            icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            description = stringResource(R.string.nav_left),
            testTag = "dpad_left",
            onClick = {
                triggerHaptic()
                onLeft()
            },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 6.dp)
                .size(width = 58.dp, height = 88.dp)
        )

        // RIGHT
        DPadDirectionZone(
            icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            description = stringResource(R.string.nav_right),
            testTag = "dpad_right",
            onClick = {
                triggerHaptic()
                onRight()
            },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
                .size(width = 58.dp, height = 88.dp)
        )

        // CENTER OK BUTTON
        val okInteraction = remember { MutableInteractionSource() }
        val okPressed by okInteraction.collectIsPressedAsState()
        val okScale by animateFloatAsState(
            targetValue = if (okPressed) 0.91f else 1f,
            animationSpec = spring(stiffness = 650f),
            label = "okScale"
        )

        Surface(
            onClick = {
                triggerHaptic()
                onOk()
            },
            interactionSource = okInteraction,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(2.dp, primary.copy(alpha = 0.75f)),
            shadowElevation = 8.dp,
            modifier = Modifier
                .size(84.dp)
                .scale(okScale)
                .testTag("dpad_ok")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "OK",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = primary
                )
            }
        }
    }
}

@Composable
private fun DPadDirectionZone(
    icon: ImageVector,
    description: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(32.dp)
        )
    }
}

@Composable
fun GestureTouchpadSurface(
    hapticEnabled: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    modifier: Modifier = Modifier
) {
    val triggerHaptic = rememberHapticTrigger(hapticEnabled)
    var dragAccumX by remember { mutableFloatStateOf(0f) }
    var dragAccumY by remember { mutableFloatStateOf(0f) }
    var lastSwipeHint by remember { mutableStateOf("Desliza para navegar · Toca = OK") }
    val primary = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)

    Surface(
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.5.dp, primary.copy(alpha = 0.45f)),
        modifier = modifier
            .size(216.dp)
            .testTag("gesture_touchpad")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            triggerHaptic()
                            lastSwipeHint = "OK"
                            onOk()
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            dragAccumX = 0f
                            dragAccumY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragAccumX += dragAmount.x
                            dragAccumY += dragAmount.y
                            val threshold = 64f
                            if (abs(dragAccumX) > threshold || abs(dragAccumY) > threshold) {
                                if (abs(dragAccumX) > abs(dragAccumY)) {
                                    if (dragAccumX > 0) {
                                        lastSwipeHint = "Derecha"
                                        triggerHaptic()
                                        onRight()
                                    } else {
                                        lastSwipeHint = "Izquierda"
                                        triggerHaptic()
                                        onLeft()
                                    }
                                } else {
                                    if (dragAccumY > 0) {
                                        lastSwipeHint = "Abajo"
                                        triggerHaptic()
                                        onDown()
                                    } else {
                                        lastSwipeHint = "Arriba"
                                        triggerHaptic()
                                        onUp()
                                    }
                                }
                                dragAccumX = 0f
                                dragAccumY = 0f
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cols = 6
                val rows = 6
                val stepX = size.width / (cols + 1)
                val stepY = size.height / (rows + 1)
                for (c in 1..cols) {
                    for (r in 1..rows) {
                        drawCircle(
                            color = dotColor,
                            radius = 2.2.dp.toPx(),
                            center = Offset(stepX * c, stepY * r)
                        )
                    }
                }
            }

            Text(
                text = lastSwipeHint,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            )
        }
    }
}
