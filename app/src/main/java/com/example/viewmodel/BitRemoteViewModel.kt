package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BitPreferencesRepository
import com.example.model.BitPreferences
import com.example.model.CommandResult
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import com.example.model.TvProtocol
import com.example.network.TvControlClient
import com.example.network.TvDiscoveryEngine
import com.example.network.WifiNetworkMonitor
import com.example.network.WifiStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FeedbackBanner(
    val message: String,
    val isWarning: Boolean = false,
    val isError: Boolean = false
)

data class PinPairingPrompt(
    val device: TvDevice,
    val instruction: String,
    val isSubmitting: Boolean = false,
    val error: String? = null
)

data class BitUiState(
    val wifiStatus: WifiStatus = WifiStatus(),
    val savedTvs: List<TvDevice> = emptyList(),
    val discoveredTvs: List<TvDevice> = emptyList(),
    val activeTv: TvDevice? = null,
    val isScanning: Boolean = false,
    val hasScannedOnce: Boolean = false,
    val isProbingManualIp: Boolean = false,
    val isTouchpadMode: Boolean = false,
    val lastActionLabel: String? = null,
    val feedback: FeedbackBanner? = null,
    val pinPairingPrompt: PinPairingPrompt? = null,
    val preferences: BitPreferences = BitPreferences()
)

class BitRemoteViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = BitPreferencesRepository(application)
    private val wifiMonitor = WifiNetworkMonitor(application)
    private val discoveryEngine = TvDiscoveryEngine(application)
    private val controlClient = TvControlClient(application) { deviceId, token ->
        viewModelScope.launch {
            repository.updateAuthToken(deviceId, token)
        }
    }

    private val _discoveredTvs = MutableStateFlow<List<TvDevice>>(emptyList())
    private val _isScanning = MutableStateFlow(false)
    private val _hasScannedOnce = MutableStateFlow(false)
    private val _isProbingManualIp = MutableStateFlow(false)
    private val _isTouchpadMode = MutableStateFlow(false)
    private val _lastActionLabel = MutableStateFlow<String?>(null)
    private val _feedback = MutableStateFlow<FeedbackBanner?>(null)
    private val _pinPrompt = MutableStateFlow<PinPairingPrompt?>(null)

    private var actionClearJob: Job? = null
    private var feedbackClearJob: Job? = null
    private var scanJob: Job? = null

    private data class ScanOverlayState(
        val discoveredTvs: List<TvDevice>,
        val isScanning: Boolean,
        val hasScannedOnce: Boolean,
        val isProbingManualIp: Boolean,
        val isTouchpadMode: Boolean,
        val lastActionLabel: String?,
        val feedback: FeedbackBanner?,
        val pinPrompt: PinPairingPrompt?
    )

    private val overlayFlow = combine(
        _discoveredTvs,
        _isScanning,
        _hasScannedOnce,
        _isProbingManualIp,
        _isTouchpadMode
    ) { discovered, scanning, scannedOnce, probing, touchpad ->
        ScanOverlayState(
            discoveredTvs = discovered,
            isScanning = scanning,
            hasScannedOnce = scannedOnce,
            isProbingManualIp = probing,
            isTouchpadMode = touchpad,
            lastActionLabel = null,
            feedback = null,
            pinPrompt = null
        )
    }.combine(_lastActionLabel) { state, action ->
        state.copy(lastActionLabel = action)
    }.combine(_feedback) { state, fb ->
        state.copy(feedback = fb)
    }.combine(_pinPrompt) { state, pin ->
        state.copy(pinPrompt = pin)
    }

    val uiState: StateFlow<BitUiState> = combine(
        wifiMonitor.wifiStatus,
        repository.savedTvsFlow,
        repository.preferencesFlow,
        overlayFlow
    ) { wifi, saved, prefs, overlay ->
        val active = saved.firstOrNull { it.id == prefs.lastSelectedTvId } ?: saved.firstOrNull()
        BitUiState(
            wifiStatus = wifi,
            savedTvs = saved,
            discoveredTvs = overlay.discoveredTvs,
            activeTv = active,
            isScanning = overlay.isScanning,
            hasScannedOnce = overlay.hasScannedOnce,
            isProbingManualIp = overlay.isProbingManualIp,
            isTouchpadMode = overlay.isTouchpadMode,
            lastActionLabel = overlay.lastActionLabel,
            feedback = overlay.feedback,
            pinPairingPrompt = overlay.pinPrompt,
            preferences = prefs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = BitUiState()
    )

    init {
        viewModelScope.launch {
            wifiMonitor.refresh()
            if (wifiMonitor.wifiStatus.value.isWifiConnected) {
                scanNetwork()
            }
        }
    }

    fun scanNetwork() {
        wifiMonitor.refresh()
        if (!wifiMonitor.wifiStatus.value.isWifiConnected) {
            showFeedback(
                FeedbackBanner(
                    message = "Conéctate a la misma red Wi-Fi de tu televisor para buscar dispositivos.",
                    isWarning = true
                )
            )
            return
        }

        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _isScanning.value = true
            val found = runCatching { discoveryEngine.discoverTvs() }.getOrDefault(emptyList())
            _discoveredTvs.value = found
            _isScanning.value = false
            _hasScannedOnce.value = true
        }
    }

    fun selectTv(device: TvDevice) {
        viewModelScope.launch {
            repository.saveOrUpdateTv(device)
            handleCommandResult(controlClient.connect(device))
        }
    }

    fun removeSavedTv(deviceId: String) {
        viewModelScope.launch {
            repository.removeSavedTv(deviceId)
        }
    }

    fun updateTvDetails(device: TvDevice, newName: String, newProtocol: TvProtocol, newPort: Int, authToken: String?) {
        viewModelScope.launch {
            val cleanName = newName.trim().ifEmpty { device.name }
            val updated = device.copy(
                name = cleanName,
                protocol = newProtocol,
                port = if (newPort > 0) newPort else newProtocol.defaultPort,
                authToken = authToken?.trim()?.takeIf { it.isNotEmpty() }
            )
            repository.saveOrUpdateTv(updated)
            handleCommandResult(controlClient.connect(updated))
        }
    }

    fun addManualTv(
        ipAddress: String,
        customName: String,
        selectedProtocol: TvProtocol?,
        pskOrToken: String?
    ) {
        val cleanIp = ipAddress.trim()
        if (!isValidIpv4(cleanIp)) {
            showFeedback(
                FeedbackBanner(
                    message = "Ingresa una dirección IP válida (ej. 192.168.1.45).",
                    isError = true
                )
            )
            return
        }

        viewModelScope.launch {
            _isProbingManualIp.value = true
            val device = if (selectedProtocol == null) {
                discoveryEngine.probeTvAtIp(cleanIp)?.let { probed ->
                    if (customName.isNotBlank()) probed.copy(name = customName.trim()) else probed
                }
            } else {
                val label = customName.trim().ifBlank { "${selectedProtocol.displayName} ($cleanIp)" }
                TvDevice(
                    id = "${selectedProtocol.name}_$cleanIp",
                    name = label,
                    ipAddress = cleanIp,
                    port = selectedProtocol.defaultPort,
                    protocol = selectedProtocol,
                    authToken = pskOrToken?.trim()?.takeIf { it.isNotEmpty() }
                )
            }
            _isProbingManualIp.value = false

            if (device == null) {
                showFeedback(
                    FeedbackBanner(
                        message = "No se detectó un televisor compatible en $cleanIp. Puedes elegir la marca manualmente.",
                        isWarning = true
                    )
                )
            } else {
                val withToken = if (!pskOrToken.isNullOrBlank()) {
                    device.copy(authToken = pskOrToken.trim())
                } else {
                    device
                }
                repository.saveOrUpdateTv(withToken)
                handleCommandResult(controlClient.connect(withToken))
            }
        }
    }

    fun sendCommand(command: RemoteCommand, actionLabel: String) {
        val tv = uiState.value.activeTv
        if (tv == null) {
            showFeedback(
                FeedbackBanner(
                    message = "Selecciona o busca un televisor en tu red Wi-Fi primero.",
                    isWarning = true
                )
            )
            return
        }

        showActionBadge(actionLabel)

        viewModelScope.launch {
            handleCommandResult(controlClient.sendCommand(tv, command))
        }
    }

    fun submitPinPairing(pin: String) {
        val prompt = _pinPrompt.value ?: return
        viewModelScope.launch {
            _pinPrompt.value = prompt.copy(isSubmitting = true, error = null)
            when (val res = controlClient.submitAndroidTvPin(prompt.device, pin)) {
                is CommandResult.Success -> {
                    _pinPrompt.value = null
                    showFeedback(FeedbackBanner(message = res.message ?: "Televisor vinculado con éxito."))
                }
                is CommandResult.Error -> {
                    _pinPrompt.value = prompt.copy(isSubmitting = false, error = res.reason)
                }
                is CommandResult.NeedsPairing -> {
                    _pinPrompt.value = prompt.copy(isSubmitting = false, error = res.instruction)
                }
                is CommandResult.NeedsPinPairing -> {
                    _pinPrompt.value = prompt.copy(isSubmitting = false, instruction = res.instruction)
                }
            }
        }
    }

    fun cancelPinPairing() {
        _pinPrompt.value = null
    }

    fun sendChannelDigits(digits: String) {
        val tv = uiState.value.activeTv
        if (tv == null) {
            showFeedback(
                FeedbackBanner(
                    message = "Selecciona un televisor para cambiar de canal.",
                    isWarning = true
                )
            )
            return
        }
        val clean = digits.trim()
        if (clean.isEmpty()) return

        showActionBadge("CH $clean")

        viewModelScope.launch {
            for (ch in clean) {
                val cmd = when (ch) {
                    '0' -> RemoteCommand.NUM_0
                    '1' -> RemoteCommand.NUM_1
                    '2' -> RemoteCommand.NUM_2
                    '3' -> RemoteCommand.NUM_3
                    '4' -> RemoteCommand.NUM_4
                    '5' -> RemoteCommand.NUM_5
                    '6' -> RemoteCommand.NUM_6
                    '7' -> RemoteCommand.NUM_7
                    '8' -> RemoteCommand.NUM_8
                    '9' -> RemoteCommand.NUM_9
                    '-' -> RemoteCommand.NUM_DASH
                    else -> null
                }
                if (cmd != null) {
                    val res = controlClient.sendCommand(tv, cmd)
                    if (res !is CommandResult.Success) {
                        handleCommandResult(res)
                        return@launch
                    }
                    delay(120L)
                }
            }
            handleCommandResult(controlClient.sendCommand(tv, RemoteCommand.NUM_ENTER))
        }
    }

    fun launchShortcut(shortcut: TvAppShortcut) {
        val tv = uiState.value.activeTv
        if (tv == null) {
            showFeedback(
                FeedbackBanner(
                    message = "Conecta un televisor en tu Wi-Fi para abrir ${shortcut.label}.",
                    isWarning = true
                )
            )
            return
        }

        showActionBadge(shortcut.label.uppercase())

        viewModelScope.launch {
            handleCommandResult(controlClient.launchShortcut(tv, shortcut))
        }
    }

    private fun handleCommandResult(result: CommandResult) {
        when (result) {
            is CommandResult.Success -> {
                if (!result.message.isNullOrBlank()) {
                    showFeedback(FeedbackBanner(message = result.message))
                }
            }
            is CommandResult.NeedsPairing -> {
                showFeedback(FeedbackBanner(message = result.instruction, isWarning = true))
            }
            is CommandResult.NeedsPinPairing -> {
                _pinPrompt.value = PinPairingPrompt(
                    device = result.device,
                    instruction = result.instruction
                )
            }
            is CommandResult.Error -> {
                showFeedback(FeedbackBanner(message = result.reason, isError = true))
            }
        }
    }

    fun toggleTouchpadMode() {
        _isTouchpadMode.value = !_isTouchpadMode.value
    }

    fun dismissFeedback() {
        _feedback.value = null
    }

    fun setHapticEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.updatePreferences(hapticEnabled = enabled) }
    }

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch { repository.updatePreferences(darkMode = enabled) }
    }

    fun setAmoledBlack(enabled: Boolean) {
        viewModelScope.launch { repository.updatePreferences(amoledBlack = enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { repository.updatePreferences(keepScreenOn = enabled) }
    }

    private fun showActionBadge(label: String) {
        _lastActionLabel.value = label
        actionClearJob?.cancel()
        actionClearJob = viewModelScope.launch {
            delay(1300L)
            _lastActionLabel.value = null
        }
    }

    private fun showFeedback(banner: FeedbackBanner) {
        _feedback.value = banner
        feedbackClearJob?.cancel()
        feedbackClearJob = viewModelScope.launch {
            delay(if (banner.isWarning || banner.isError) 5200L else 2400L)
            _feedback.value = null
        }
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            val num = part.toIntOrNull() ?: return@all false
            num in 0..255
        }
    }

    override fun onCleared() {
        super.onCleared()
        wifiMonitor.release()
        controlClient.closeAllConnections()
    }
}
