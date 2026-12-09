package com.example

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.BitRemoteScreen
import com.example.ui.sheets.DeviceScannerSheet
import com.example.ui.sheets.NumpadBottomSheet
import com.example.ui.sheets.PinPairingDialog
import com.example.ui.sheets.SettingsBottomSheet
import com.example.ui.theme.BitTheme
import com.example.viewmodel.BitRemoteViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            val viewModel: BitRemoteViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            var showDevicesSheet by rememberSaveable { mutableStateOf(false) }
            var showNumpadSheet by rememberSaveable { mutableStateOf(false) }
            var showSettingsSheet by rememberSaveable { mutableStateOf(false) }

            DisposableEffect(uiState.preferences.keepScreenOn) {
                if (uiState.preferences.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            DisposableEffect(uiState.preferences.darkMode) {
                if (uiState.preferences.darkMode) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        ),
                        navigationBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    )
                }
                onDispose {}
            }

            BitTheme(
                darkTheme = uiState.preferences.darkMode,
                amoledBlack = uiState.preferences.amoledBlack
            ) {
                BitRemoteScreen(
                    state = uiState,
                    onSendCommand = viewModel::sendCommand,
                    onLaunchShortcut = viewModel::launchShortcut,
                    onToggleTouchpad = viewModel::toggleTouchpadMode,
                    onOpenDevices = {
                        showDevicesSheet = true
                        if (!uiState.hasScannedOnce && !uiState.isScanning) {
                            viewModel.scanNetwork()
                        }
                    },
                    onOpenNumpad = { showNumpadSheet = true },
                    onOpenSettings = { showSettingsSheet = true },
                    onDismissFeedback = viewModel::dismissFeedback
                )

                if (showDevicesSheet) {
                    BackHandler { showDevicesSheet = false }
                    DeviceScannerSheet(
                        state = uiState,
                        onDismiss = { showDevicesSheet = false },
                        onScan = viewModel::scanNetwork,
                        onSelectTv = viewModel::selectTv,
                        onRemoveTv = viewModel::removeSavedTv,
                        onAddManualTv = viewModel::addManualTv,
                        onUpdateTv = viewModel::updateTvDetails
                    )
                }

                if (showNumpadSheet) {
                    BackHandler { showNumpadSheet = false }
                    NumpadBottomSheet(
                        hapticEnabled = uiState.preferences.hapticEnabled,
                        onDismiss = { showNumpadSheet = false },
                        onSendChannel = viewModel::sendChannelDigits
                    )
                }

                if (showSettingsSheet) {
                    BackHandler { showSettingsSheet = false }
                    SettingsBottomSheet(
                        preferences = uiState.preferences,
                        onDismiss = { showSettingsSheet = false },
                        onToggleHaptic = viewModel::setHapticEnabled,
                        onToggleDarkMode = viewModel::setDarkMode,
                        onToggleAmoledBlack = viewModel::setAmoledBlack,
                        onToggleKeepScreenOn = viewModel::setKeepScreenOn
                    )
                }

                uiState.pinPairingPrompt?.let { prompt ->
                    PinPairingDialog(
                        tvName = prompt.device.name,
                        instruction = prompt.instruction,
                        isSubmitting = prompt.isSubmitting,
                        error = prompt.error,
                        onDismiss = viewModel::cancelPinPairing,
                        onSubmitPin = viewModel::submitPinPairing
                    )
                }
            }
        }
    }
}
