package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Input
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.ui.components.GestureTouchpadSurface
import com.example.ui.components.PowerRemoteButton
import com.example.ui.components.SculptedRockerControl
import com.example.ui.components.TactileDPadRing
import com.example.ui.components.TactileIconButton
import com.example.ui.components.rememberHapticTrigger
import com.example.viewmodel.BitUiState

@Composable
fun BitRemoteScreen(
    state: BitUiState,
    onSendCommand: (RemoteCommand, String) -> Unit,
    onLaunchShortcut: (TvAppShortcut) -> Unit,
    onToggleTouchpad: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenNumpad: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissFeedback: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val bgColor = MaterialTheme.colorScheme.background
    val haptic = state.preferences.hapticEnabled

    Scaffold(
        containerColor = bgColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(color = bgColor)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                primaryColor.copy(alpha = 0.14f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, 0f),
                            radius = size.width * 0.85f
                        ),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.85f
                    )
                }
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top Brand & Connection Header
                TopRemoteHeader(
                    state = state,
                    onOpenDevices = onOpenDevices,
                    onOpenSettings = onOpenSettings
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Feedback Banner OR Quick Connect Prompt when no TV selected
                AnimatedVisibility(
                    visible = state.feedback != null,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 }
                ) {
                    state.feedback?.let { fb ->
                        val container = when {
                            fb.isError -> MaterialTheme.colorScheme.tertiaryContainer
                            fb.isWarning -> MaterialTheme.colorScheme.surfaceContainerHigh
                            else -> MaterialTheme.colorScheme.primaryContainer
                        }
                        val content = when {
                            fb.isError -> MaterialTheme.colorScheme.tertiary
                            fb.isWarning -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = container,
                            border = BorderStroke(1.dp, content.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = fb.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = content,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissFeedback,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Cerrar aviso",
                                        tint = content,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.activeTv == null) {
                    NoTvSelectedCard(
                        isWifiConnected = state.wifiStatus.isWifiConnected,
                        isScanning = state.isScanning,
                        onOpenDevices = onOpenDevices
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Top Hardware Bar: Power | Status Telemetry | Mute | Input | Touchpad Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PowerRemoteButton(
                        hapticEnabled = haptic,
                        onClick = { onSendCommand(RemoteCommand.POWER, "ENCENDIDO") }
                    )

                    // Live telemetry badge showing last pressed key
                    AnimatedContent(
                        targetState = state.lastActionLabel,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "telemetryLabel"
                    ) { label ->
                        if (label != null) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TactileIconButton(
                            icon = Icons.Rounded.Input,
                            contentDescription = stringResource(R.string.input_desc),
                            hapticEnabled = haptic,
                            testTag = "input_button",
                            onClick = { onSendCommand(RemoteCommand.INPUT, "ENTRADA") }
                        )
                        TactileIconButton(
                            icon = if (state.isTouchpadMode) Icons.Rounded.Gamepad else Icons.Rounded.TouchApp,
                            contentDescription = if (state.isTouchpadMode) "Cambiar a cruceta" else "Cambiar a panel táctil",
                            hapticEnabled = haptic,
                            isAccent = state.isTouchpadMode,
                            testTag = "touchpad_toggle_button",
                            onClick = onToggleTouchpad
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Adaptive Ergonomic Hero Control Deck (D-Pad/Touchpad + VOL + CH)
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val wideDeck = maxWidth >= 410.dp

                    if (wideDeck) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SculptedRockerControl(
                                title = "VOL",
                                upDescription = stringResource(R.string.vol_up),
                                downDescription = stringResource(R.string.vol_down),
                                hapticEnabled = haptic,
                                accentColor = MaterialTheme.colorScheme.primary,
                                onUp = { onSendCommand(RemoteCommand.VOLUME_UP, "VOL +") },
                                onDown = { onSendCommand(RemoteCommand.VOLUME_DOWN, "VOL -") },
                                upTestTag = "volume_up_button",
                                downTestTag = "volume_down_button",
                                modifier = Modifier.width(68.dp)
                            )

                            CenterNavigationPad(
                                isTouchpadMode = state.isTouchpadMode,
                                hapticEnabled = haptic,
                                onSendCommand = onSendCommand
                            )

                            SculptedRockerControl(
                                title = "CH",
                                upDescription = stringResource(R.string.ch_up),
                                downDescription = stringResource(R.string.ch_down),
                                hapticEnabled = haptic,
                                accentColor = MaterialTheme.colorScheme.secondary,
                                onUp = { onSendCommand(RemoteCommand.CHANNEL_UP, "CANAL +") },
                                onDown = { onSendCommand(RemoteCommand.CHANNEL_DOWN, "CANAL -") },
                                upTestTag = "channel_up_button",
                                downTestTag = "channel_down_button",
                                modifier = Modifier.width(68.dp)
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CenterNavigationPad(
                                isTouchpadMode = state.isTouchpadMode,
                                hapticEnabled = haptic,
                                onSendCommand = onSendCommand
                            )

                            Spacer(modifier = Modifier.height(18.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SculptedRockerControl(
                                    title = "VOL",
                                    upDescription = stringResource(R.string.vol_up),
                                    downDescription = stringResource(R.string.vol_down),
                                    hapticEnabled = haptic,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                    onUp = { onSendCommand(RemoteCommand.VOLUME_UP, "VOL +") },
                                    onDown = { onSendCommand(RemoteCommand.VOLUME_DOWN, "VOL -") },
                                    upTestTag = "volume_up_button",
                                    downTestTag = "volume_down_button",
                                    modifier = Modifier.weight(1f)
                                )

                                // Center utility stack between VOL and CH
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.width(82.dp)
                                ) {
                                    TactileIconButton(
                                        icon = Icons.AutoMirrored.Rounded.VolumeOff,
                                        contentDescription = stringResource(R.string.mute_desc),
                                        label = "Mute",
                                        hapticEnabled = haptic,
                                        testTag = "mute_button",
                                        onClick = { onSendCommand(RemoteCommand.MUTE, "SILENCIO") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    TactileIconButton(
                                        icon = Icons.Rounded.Dialpad,
                                        contentDescription = stringResource(R.string.numpad_desc),
                                        label = "123",
                                        hapticEnabled = haptic,
                                        isAccent = true,
                                        testTag = "numpad_button",
                                        onClick = onOpenNumpad,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                SculptedRockerControl(
                                    title = "CH",
                                    upDescription = stringResource(R.string.ch_up),
                                    downDescription = stringResource(R.string.ch_down),
                                    hapticEnabled = haptic,
                                    accentColor = MaterialTheme.colorScheme.secondary,
                                    onUp = { onSendCommand(RemoteCommand.CHANNEL_UP, "CANAL +") },
                                    onDown = { onSendCommand(RemoteCommand.CHANNEL_DOWN, "CANAL -") },
                                    upTestTag = "channel_up_button",
                                    downTestTag = "channel_down_button",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // In wide mode, show Mute + 123 Numpad buttons cleanly in the action row below
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    if (maxWidth >= 410.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TactileIconButton(
                                icon = Icons.AutoMirrored.Rounded.VolumeOff,
                                contentDescription = stringResource(R.string.mute_desc),
                                label = "Silencio",
                                hapticEnabled = haptic,
                                testTag = "mute_button",
                                onClick = { onSendCommand(RemoteCommand.MUTE, "SILENCIO") },
                                modifier = Modifier.weight(1f)
                            )
                            TactileIconButton(
                                icon = Icons.Rounded.Dialpad,
                                contentDescription = stringResource(R.string.numpad_desc),
                                label = "Canales 123",
                                hapticEnabled = haptic,
                                isAccent = true,
                                testTag = "numpad_button",
                                onClick = onOpenNumpad,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Navigation Row: Back | Home | Menu
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TactileIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.nav_back),
                        label = "Atrás",
                        hapticEnabled = haptic,
                        testTag = "back_button",
                        onClick = { onSendCommand(RemoteCommand.BACK, "ATRÁS") },
                        modifier = Modifier.weight(1f)
                    )
                    TactileIconButton(
                        icon = Icons.Rounded.Home,
                        contentDescription = stringResource(R.string.nav_home),
                        label = "Inicio",
                        hapticEnabled = haptic,
                        testTag = "home_button",
                        onClick = { onSendCommand(RemoteCommand.HOME, "INICIO") },
                        modifier = Modifier.weight(1f)
                    )
                    TactileIconButton(
                        icon = Icons.Rounded.Menu,
                        contentDescription = stringResource(R.string.nav_menu),
                        label = "Menú",
                        hapticEnabled = haptic,
                        testTag = "menu_button",
                        onClick = { onSendCommand(RemoteCommand.MENU, "MENÚ") },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Media Playback Strip
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val triggerHaptic = rememberHapticTrigger(haptic)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                triggerHaptic()
                                onSendCommand(RemoteCommand.REWIND, "RETROCEDER")
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("rewind_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FastRewind,
                                contentDescription = stringResource(R.string.media_prev),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Surface(
                            onClick = {
                                triggerHaptic()
                                onSendCommand(RemoteCommand.PLAY_PAUSE, "PLAY / PAUSA")
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("play_pause_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.media_play_pause),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                triggerHaptic()
                                onSendCommand(RemoteCommand.FAST_FORWARD, "AVANZAR")
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("fast_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FastForward,
                                contentDescription = stringResource(R.string.media_next),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Quick Streaming & HDMI Shortcuts
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(TvAppShortcut.entries) { shortcut ->
                        val triggerHaptic = rememberHapticTrigger(haptic)
                        Surface(
                            onClick = {
                                triggerHaptic()
                                onLaunchShortcut(shortcut)
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("shortcut_${shortcut.name.lowercase()}")
                        ) {
                            Text(
                                text = shortcut.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (shortcut.isInputSource) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun CenterNavigationPad(
    isTouchpadMode: Boolean,
    hapticEnabled: Boolean,
    onSendCommand: (RemoteCommand, String) -> Unit
) {
    AnimatedContent(
        targetState = isTouchpadMode,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "navPadMode"
    ) { touchpad ->
        if (touchpad) {
            GestureTouchpadSurface(
                hapticEnabled = hapticEnabled,
                onUp = { onSendCommand(RemoteCommand.DPAD_UP, "ARRIBA") },
                onDown = { onSendCommand(RemoteCommand.DPAD_DOWN, "ABAJO") },
                onLeft = { onSendCommand(RemoteCommand.DPAD_LEFT, "IZQUIERDA") },
                onRight = { onSendCommand(RemoteCommand.DPAD_RIGHT, "DERECHA") },
                onOk = { onSendCommand(RemoteCommand.DPAD_OK, "OK") }
            )
        } else {
            TactileDPadRing(
                hapticEnabled = hapticEnabled,
                onUp = { onSendCommand(RemoteCommand.DPAD_UP, "ARRIBA") },
                onDown = { onSendCommand(RemoteCommand.DPAD_DOWN, "ABAJO") },
                onLeft = { onSendCommand(RemoteCommand.DPAD_LEFT, "IZQUIERDA") },
                onRight = { onSendCommand(RemoteCommand.DPAD_RIGHT, "DERECHA") },
                onOk = { onSendCommand(RemoteCommand.DPAD_OK, "OK") }
            )
        }
    }
}

@Composable
private fun TopRemoteHeader(
    state: BitUiState,
    onOpenDevices: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Brand Identity "Bit" + Wi-Fi dot
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(
                        color = if (state.wifiStatus.isWifiConnected) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                        shape = CircleShape
                    )
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Bit",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        // Active TV Selector Pill + Settings
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onOpenDevices,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (state.activeTv != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("tv_selector_chip")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (state.wifiStatus.isWifiConnected) Icons.Rounded.Tv else Icons.Rounded.WifiOff,
                        contentDescription = stringResource(R.string.devices_desc),
                        tint = if (state.activeTv != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.activeTv?.name ?: stringResource(R.string.no_tv_selected),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp)
                    )
                }
            }

            Surface(
                onClick = onOpenSettings,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("settings_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.settings_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun NoTvSelectedCard(
    isWifiConnected: Boolean,
    isScanning: Boolean,
    onOpenDevices: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isWifiConnected) Icons.Rounded.Radar else Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isWifiConnected) "Conecta tu televisor" else "Activa el Wi-Fi",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isWifiConnected) {
                        "Busca TVs en la misma red o ingresa la IP."
                    } else {
                        "Tu teléfono y TV deben estar en el mismo Wi-Fi."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onOpenDevices,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.testTag("open_scanner_cta")
            ) {
                Text(
                    text = if (isScanning) "Buscando…" else "Buscar",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
