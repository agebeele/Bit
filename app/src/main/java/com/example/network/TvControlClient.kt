package com.example.network

import android.content.Context
import android.util.Base64
import com.example.model.CommandResult
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import com.example.model.TvProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class TvControlClient(
    context: Context,
    private val onTokenUpdated: (deviceId: String, token: String) -> Unit
) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(3000, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    // Dedicated client for local LAN WSS connections (Samsung 8002 / LG 3001 self-signed certs)
    private val lanWssHttpClient: OkHttpClient by lazy {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
        OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(3000, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }

    private val androidTvClient = AndroidTvRemoteV2Client(context) { deviceId ->
        onTokenUpdated(deviceId, "paired_v2")
    }

    private class ManagedSocket(
        val webSocket: WebSocket,
        val readyDeferred: CompletableDeferred<CommandResult>
    )

    private val activeSockets = ConcurrentHashMap<String, ManagedSocket>()
    private val lgPointerSockets = ConcurrentHashMap<String, WebSocket>()
    private val requestSeq = AtomicInteger(1)
    private val muteState = ConcurrentHashMap<String, Boolean>()

    suspend fun sendCommand(device: TvDevice, command: RemoteCommand): CommandResult =
        withContext(Dispatchers.IO) {
            when (device.protocol) {
                TvProtocol.ANDROID_TV -> androidTvClient.sendCommand(device, command)
                TvProtocol.ROKU_ECP -> sendRokuCommand(device, command)
                TvProtocol.SAMSUNG_TIZEN -> sendSamsungCommand(device, command)
                TvProtocol.SAMSUNG_LEGACY -> sendSamsungLegacyCommand(device, command)
                TvProtocol.LG_WEBOS -> sendLgCommand(device, command)
                TvProtocol.SONY_BRAVIA -> sendSonyCommand(device, command)
                TvProtocol.PHILIPS_JOINTSPACE -> sendPhilipsCommand(device, command)
                TvProtocol.UPNP_DLNA -> sendUpnpCommand(device, command)
            }
        }

    suspend fun connect(device: TvDevice): CommandResult =
        withContext(Dispatchers.IO) {
            when (device.protocol) {
                TvProtocol.ANDROID_TV -> androidTvClient.connect(device)
                TvProtocol.SAMSUNG_TIZEN -> sendSamsungKey(device, "KEY_INFO")
                TvProtocol.LG_WEBOS -> {
                    val (_, err) = ensureLgSocket(device)
                    err ?: CommandResult.Success("Conectado y listo: ${device.name}")
                }
                else -> CommandResult.Success("Conectado a ${device.name}")
            }
        }

    suspend fun submitAndroidTvPin(device: TvDevice, pin: String): CommandResult =
        androidTvClient.submitPairingPin(device, pin)

    suspend fun launchShortcut(device: TvDevice, shortcut: TvAppShortcut): CommandResult =
        withContext(Dispatchers.IO) {
            when (device.protocol) {
                TvProtocol.ANDROID_TV -> {
                    if (shortcut.isInputSource) {
                        androidTvClient.sendCommand(device, RemoteCommand.INPUT)
                    } else {
                        val res = androidTvClient.launchAppLink(device, shortcut)
                        if (res is CommandResult.Error && shortcut.dialAppName != null) {
                            postEmpty("http://${device.ipAddress}:8008/apps/${shortcut.dialAppName}")
                        } else {
                            res
                        }
                    }
                }
                TvProtocol.ROKU_ECP -> {
                    val target = shortcut.rokuKeyOrId
                        ?: return@withContext CommandResult.Error("Acceso no disponible para Roku.")
                    val url = if (shortcut.isInputSource) {
                        "http://${device.ipAddress}:${device.port}/keypress/$target"
                    } else {
                        "http://${device.ipAddress}:${device.port}/launch/$target"
                    }
                    postEmpty(url)
                }
                TvProtocol.LG_WEBOS -> {
                    val appId = shortcut.webOsAppId
                        ?: return@withContext CommandResult.Error("App no disponible en webOS.")
                    sendLgUri(device, "ssap://system.launcher/launch", JSONObject().put("id", appId))
                }
                TvProtocol.SAMSUNG_TIZEN -> {
                    if (shortcut.isInputSource) {
                        sendSamsungKey(device, "KEY_SOURCE")
                    } else {
                        CommandResult.Error("Abre ${shortcut.label} desde el menú Inicio en Samsung.")
                    }
                }
                TvProtocol.SAMSUNG_LEGACY -> {
                    if (shortcut.isInputSource) {
                        sendSamsungLegacyKey(device, "KEY_SOURCE")
                    } else {
                        CommandResult.Error("Usa el menú Smart Hub en Samsung clásico.")
                    }
                }
                TvProtocol.SONY_BRAVIA -> {
                    when (shortcut) {
                        TvAppShortcut.HDMI_1 -> sendSonyIrccCode(device, "AAAAAgAAABoAAABaAw==")
                        TvAppShortcut.HDMI_2 -> sendSonyIrccCode(device, "AAAAAgAAABoAAABbAw==")
                        else -> sendSonyIrccCode(device, "AAAAAQAAAAEAAABgAw==")
                    }
                }
                TvProtocol.PHILIPS_JOINTSPACE -> {
                    sendPhilipsKey(device, if (shortcut.isInputSource) "Source" else "Home")
                }
                TvProtocol.UPNP_DLNA -> {
                    CommandResult.Error("El protocolo DLNA no permite abrir aplicaciones.")
                }
            }
        }

    fun closeAllConnections() {
        androidTvClient.closeAll()
        activeSockets.values.forEach { runCatching { it.webSocket.close(1000, "Closed") } }
        activeSockets.clear()
        lgPointerSockets.values.forEach { runCatching { it.close(1000, "Closed") } }
        lgPointerSockets.clear()
    }

    // --- ROKU ECP ---
    private fun sendRokuCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        val key = when (command) {
            RemoteCommand.POWER -> "Power"
            RemoteCommand.VOLUME_UP -> "VolumeUp"
            RemoteCommand.VOLUME_DOWN -> "VolumeDown"
            RemoteCommand.MUTE -> "VolumeMute"
            RemoteCommand.CHANNEL_UP -> "ChannelUp"
            RemoteCommand.CHANNEL_DOWN -> "ChannelDown"
            RemoteCommand.DPAD_UP -> "Up"
            RemoteCommand.DPAD_DOWN -> "Down"
            RemoteCommand.DPAD_LEFT -> "Left"
            RemoteCommand.DPAD_RIGHT -> "Right"
            RemoteCommand.DPAD_OK -> "Select"
            RemoteCommand.BACK -> "Back"
            RemoteCommand.HOME -> "Home"
            RemoteCommand.MENU -> "Info"
            RemoteCommand.INPUT -> "InputTuner"
            RemoteCommand.PLAY_PAUSE -> "Play"
            RemoteCommand.REWIND -> "Rev"
            RemoteCommand.FAST_FORWARD -> "Fwd"
            RemoteCommand.STOP -> "Pause"
            RemoteCommand.NUM_0 -> "Lit_0"
            RemoteCommand.NUM_1 -> "Lit_1"
            RemoteCommand.NUM_2 -> "Lit_2"
            RemoteCommand.NUM_3 -> "Lit_3"
            RemoteCommand.NUM_4 -> "Lit_4"
            RemoteCommand.NUM_5 -> "Lit_5"
            RemoteCommand.NUM_6 -> "Lit_6"
            RemoteCommand.NUM_7 -> "Lit_7"
            RemoteCommand.NUM_8 -> "Lit_8"
            RemoteCommand.NUM_9 -> "Lit_9"
            RemoteCommand.NUM_DASH -> "Lit_-"
            RemoteCommand.NUM_ENTER -> "Enter"
        }
        return postEmpty("http://${device.ipAddress}:${device.port}/keypress/$key")
    }

    private fun postEmpty(url: String): CommandResult {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .post("".toRequestBody("text/plain".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    CommandResult.Success()
                } else {
                    CommandResult.Error("El televisor respondió código ${resp.code}")
                }
            }
        }.getOrElse { ex ->
            CommandResult.Error("No se pudo conectar al televisor (${ex.localizedMessage ?: "sin respuesta"})")
        }
    }

    // --- SAMSUNG TIZEN WEBSOCKET (WS 8001 + WSS 8002 fallback) ---
    private suspend fun sendSamsungCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        return sendSamsungKey(device, mapSamsungKeyName(command))
    }

    private fun mapSamsungKeyName(command: RemoteCommand): String = when (command) {
        RemoteCommand.POWER -> "KEY_POWER"
        RemoteCommand.VOLUME_UP -> "KEY_VOLUP"
        RemoteCommand.VOLUME_DOWN -> "KEY_VOLDOWN"
        RemoteCommand.MUTE -> "KEY_MUTE"
        RemoteCommand.CHANNEL_UP -> "KEY_CHUP"
        RemoteCommand.CHANNEL_DOWN -> "KEY_CHDOWN"
        RemoteCommand.DPAD_UP -> "KEY_UP"
        RemoteCommand.DPAD_DOWN -> "KEY_DOWN"
        RemoteCommand.DPAD_LEFT -> "KEY_LEFT"
        RemoteCommand.DPAD_RIGHT -> "KEY_RIGHT"
        RemoteCommand.DPAD_OK -> "KEY_ENTER"
        RemoteCommand.BACK -> "KEY_RETURN"
        RemoteCommand.HOME -> "KEY_HOME"
        RemoteCommand.MENU -> "KEY_MENU"
        RemoteCommand.INPUT -> "KEY_SOURCE"
        RemoteCommand.PLAY_PAUSE -> "KEY_PLAY_PAUSE"
        RemoteCommand.REWIND -> "KEY_REWIND"
        RemoteCommand.FAST_FORWARD -> "KEY_FF"
        RemoteCommand.STOP -> "KEY_STOP"
        RemoteCommand.NUM_0 -> "KEY_0"
        RemoteCommand.NUM_1 -> "KEY_1"
        RemoteCommand.NUM_2 -> "KEY_2"
        RemoteCommand.NUM_3 -> "KEY_3"
        RemoteCommand.NUM_4 -> "KEY_4"
        RemoteCommand.NUM_5 -> "KEY_5"
        RemoteCommand.NUM_6 -> "KEY_6"
        RemoteCommand.NUM_7 -> "KEY_7"
        RemoteCommand.NUM_8 -> "KEY_8"
        RemoteCommand.NUM_9 -> "KEY_9"
        RemoteCommand.NUM_DASH -> "KEY_MINUS"
        RemoteCommand.NUM_ENTER -> "KEY_ENTER"
    }

    private suspend fun sendSamsungKey(device: TvDevice, samsungKey: String): CommandResult {
        val socketKey = "samsung_${device.id}"
        val existing = activeSockets[socketKey]
        val managed: ManagedSocket = if (existing != null && !existing.readyDeferred.isCancelled) {
            existing
        } else {
            val encodedName = Base64.encodeToString("Bit Remote".toByteArray(), Base64.NO_WRAP)
            val tokenSuffix = device.authToken?.takeIf { it.isNotBlank() }?.let { "&token=$it" } ?: ""
            val primaryPort = if (device.port > 0) device.port else 8001

            // Try primary WS (8001), fallback to WSS (8002) for newer Tizen models
            val useWssDirectly = primaryPort == 8002
            val firstSocket = openSamsungSocket(device, socketKey, encodedName, tokenSuffix, primaryPort, useWssDirectly)
            var status = withTimeoutOrNull(2500L) { firstSocket.readyDeferred.await() }
            val chosenSocket = if (status !is CommandResult.Success && !useWssDirectly) {
                activeSockets.remove(socketKey)
                val wssSocket = openSamsungSocket(device, socketKey, encodedName, tokenSuffix, 8002, true)
                status = withTimeoutOrNull(2800L) { wssSocket.readyDeferred.await() }
                wssSocket
            } else {
                firstSocket
            }

            if (status == null) {
                activeSockets.remove(socketKey)
                return CommandResult.NeedsPairing("Revisa la pantalla de tu Samsung TV para aceptar la conexión de Bit.")
            }
            if (status !is CommandResult.Success) {
                return status
            }
            chosenSocket
        }

        val payload = JSONObject()
            .put("method", "ms.remote.control")
            .put(
                "params",
                JSONObject()
                    .put("Cmd", "Click")
                    .put("DataOfCmd", samsungKey)
                    .put("Option", "false")
                    .put("TypeOfRemote", "SendRemoteKey")
            )
            .toString()

        val sent = managed.webSocket.send(payload)
        return if (sent) {
            CommandResult.Success()
        } else {
            activeSockets.remove(socketKey)
            CommandResult.Error("Se perdió la conexión con Samsung TV. Intenta de nuevo.")
        }
    }

    private fun openSamsungSocket(
        device: TvDevice,
        socketKey: String,
        encodedName: String,
        tokenSuffix: String,
        port: Int,
        useWss: Boolean
    ): ManagedSocket {
        val scheme = if (useWss) "wss" else "ws"
        val url = "$scheme://${device.ipAddress}:$port/api/v2/channels/samsung.remote.control?name=$encodedName$tokenSuffix"
        val ready = CompletableDeferred<CommandResult>()
        val client = if (useWss) lanWssHttpClient else httpClient
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("event")) {
                    "ms.channel.connect" -> {
                        val token = json.optJSONObject("data")?.optString("token").orEmpty()
                        if (token.isNotEmpty()) {
                            onTokenUpdated(device.id, token)
                        }
                        if (!ready.isCompleted) ready.complete(CommandResult.Success())
                    }
                    "ms.channel.unauthorized" -> {
                        if (!ready.isCompleted) {
                            ready.complete(
                                CommandResult.NeedsPairing("Acepta el permiso de \"Bit Remote\" en la pantalla de tu TV Samsung.")
                            )
                        }
                        activeSockets.remove(socketKey)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                activeSockets.remove(socketKey)
                if (!ready.isCompleted) {
                    ready.complete(
                        CommandResult.Error("No se pudo conectar a Samsung TV (${t.localizedMessage ?: "error de red"})")
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                activeSockets.remove(socketKey)
            }
        })
        return ManagedSocket(ws, ready).also { activeSockets[socketKey] = it }
    }

    // --- SAMSUNG LEGACY TCP (PORT 55000) ---
    private fun sendSamsungLegacyCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        return sendSamsungLegacyKey(device, mapSamsungKeyName(command))
    }

    private fun sendSamsungLegacyKey(device: TvDevice, samsungKey: String): CommandResult {
        return runCatching {
            val port = if (device.port > 0) device.port else 55000
            Socket().use { socket ->
                socket.connect(InetSocketAddress(device.ipAddress, port), 2200)
                val out = socket.getOutputStream()
                val appString = "iphone..iapp.samsung"

                // Handshake packet (0x64)
                val ipB64 = Base64.encode("127.0.0.1".toByteArray(), Base64.NO_WRAP)
                val macB64 = Base64.encode("00-00-00-00-00-00".toByteArray(), Base64.NO_WRAP)
                val nameB64 = Base64.encode("Bit Remote".toByteArray(), Base64.NO_WRAP)
                val authPayload = ByteArrayOutputStream().apply {
                    write(byteArrayOf(0x64, 0x00))
                    writeLeString(ipB64)
                    writeLeString(macB64)
                    writeLeString(nameB64)
                }.toByteArray()
                val authPacket = ByteArrayOutputStream().apply {
                    write(0x00)
                    writeLeString(appString.toByteArray(Charsets.US_ASCII))
                    writeLeString(authPayload)
                }.toByteArray()
                out.write(authPacket)

                // Key packet (0x00)
                val keyB64 = Base64.encode(samsungKey.toByteArray(Charsets.US_ASCII), Base64.NO_WRAP)
                val keyPayload = ByteArrayOutputStream().apply {
                    write(byteArrayOf(0x00, 0x00, 0x00))
                    writeLeString(keyB64)
                }.toByteArray()
                val keyPacket = ByteArrayOutputStream().apply {
                    write(0x00)
                    writeLeString(appString.toByteArray(Charsets.US_ASCII))
                    writeLeString(keyPayload)
                }.toByteArray()
                out.write(keyPacket)
                out.flush()
            }
            CommandResult.Success()
        }.getOrElse { ex ->
            CommandResult.Error("No se pudo enviar al Samsung clásico (${ex.localizedMessage ?: "sin respuesta"})")
        }
    }

    private fun ByteArrayOutputStream.writeLeString(bytes: ByteArray) {
        write(bytes.size and 0xFF)
        write((bytes.size shr 8) and 0xFF)
        write(bytes)
    }

    // --- LG WEBOS SSAP ---
    private suspend fun sendLgCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        return when (command) {
            RemoteCommand.POWER -> sendLgUri(device, "ssap://system/turnOff")
            RemoteCommand.VOLUME_UP -> sendLgUri(device, "ssap://audio/volumeUp")
            RemoteCommand.VOLUME_DOWN -> sendLgUri(device, "ssap://audio/volumeDown")
            RemoteCommand.MUTE -> {
                val nextMute = !(muteState[device.id] ?: false)
                muteState[device.id] = nextMute
                sendLgUri(device, "ssap://audio/setMute", JSONObject().put("mute", nextMute))
            }
            RemoteCommand.CHANNEL_UP -> sendLgUri(device, "ssap://tv/channelUp")
            RemoteCommand.CHANNEL_DOWN -> sendLgUri(device, "ssap://tv/channelDown")
            RemoteCommand.PLAY_PAUSE -> sendLgUri(device, "ssap://media.controls/play")
            RemoteCommand.STOP -> sendLgUri(device, "ssap://media.controls/stop")
            RemoteCommand.REWIND -> sendLgUri(device, "ssap://media.controls/rewind")
            RemoteCommand.FAST_FORWARD -> sendLgUri(device, "ssap://media.controls/fastForward")
            RemoteCommand.HOME -> sendLgPointerKey(device, "HOME")
            RemoteCommand.BACK -> sendLgPointerKey(device, "BACK")
            RemoteCommand.MENU -> sendLgPointerKey(device, "MENU")
            RemoteCommand.DPAD_UP -> sendLgPointerKey(device, "UP")
            RemoteCommand.DPAD_DOWN -> sendLgPointerKey(device, "DOWN")
            RemoteCommand.DPAD_LEFT -> sendLgPointerKey(device, "LEFT")
            RemoteCommand.DPAD_RIGHT -> sendLgPointerKey(device, "RIGHT")
            RemoteCommand.DPAD_OK, RemoteCommand.NUM_ENTER -> sendLgPointerKey(device, "ENTER")
            RemoteCommand.INPUT -> sendLgUri(device, "ssap://tv/getExternalInputList")
            RemoteCommand.NUM_0 -> sendLgPointerKey(device, "0")
            RemoteCommand.NUM_1 -> sendLgPointerKey(device, "1")
            RemoteCommand.NUM_2 -> sendLgPointerKey(device, "2")
            RemoteCommand.NUM_3 -> sendLgPointerKey(device, "3")
            RemoteCommand.NUM_4 -> sendLgPointerKey(device, "4")
            RemoteCommand.NUM_5 -> sendLgPointerKey(device, "5")
            RemoteCommand.NUM_6 -> sendLgPointerKey(device, "6")
            RemoteCommand.NUM_7 -> sendLgPointerKey(device, "7")
            RemoteCommand.NUM_8 -> sendLgPointerKey(device, "8")
            RemoteCommand.NUM_9 -> sendLgPointerKey(device, "9")
            RemoteCommand.NUM_DASH -> sendLgPointerKey(device, "DASH")
        }
    }

    private suspend fun ensureLgSocket(device: TvDevice): Pair<ManagedSocket?, CommandResult?> {
        val socketKey = "lg_${device.id}"
        val existing = activeSockets[socketKey]
        if (existing != null && !existing.readyDeferred.isCancelled) {
            val status = withTimeoutOrNull(2500L) { existing.readyDeferred.await() }
            if (status is CommandResult.Success) return existing to null
        }

        val primaryPort = if (device.port > 0) device.port else 3000
        val useWssDirectly = primaryPort == 3001
        val firstAttempt = openLgWebSocket(device, socketKey, primaryPort, useWssDirectly)
        var status = withTimeoutOrNull(3000L) { firstAttempt.readyDeferred.await() }
        val chosen = if (status !is CommandResult.Success && status !is CommandResult.NeedsPairing && !useWssDirectly) {
            activeSockets.remove(socketKey)
            val wssAttempt = openLgWebSocket(device, socketKey, 3001, true)
            status = withTimeoutOrNull(3000L) { wssAttempt.readyDeferred.await() }
            wssAttempt
        } else {
            firstAttempt
        }

        val finalStatus = status
            ?: return null to CommandResult.NeedsPairing("Confirma la conexión en la pantalla de tu TV LG.")

        return if (finalStatus is CommandResult.Success) {
            chosen to null
        } else {
            null to finalStatus
        }
    }

    private fun openLgWebSocket(
        device: TvDevice,
        socketKey: String,
        port: Int,
        useWss: Boolean
    ): ManagedSocket {
        val ready = CompletableDeferred<CommandResult>()
        val scheme = if (useWss) "wss" else "ws"
        val req = Request.Builder().url("$scheme://${device.ipAddress}:$port").build()
        val client = if (useWss) lanWssHttpClient else httpClient

        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val payload = JSONObject()
                    .put("forcePairing", false)
                    .put("pairingType", "PROMPT")
                    .put(
                        "manifest",
                        JSONObject()
                            .put("manifestVersion", 1)
                            .put(
                                "permissions",
                                org.json.JSONArray(
                                    listOf(
                                        "LAUNCH",
                                        "CONTROL_AUDIO",
                                        "CONTROL_POWER",
                                        "CONTROL_INPUT_MEDIA_PLAYBACK",
                                        "CONTROL_INPUT_TV",
                                        "READ_INPUT_DEVICE_LIST",
                                        "CONTROL_MOUSE_AND_KEYBOARD"
                                    )
                                )
                            )
                    )
                device.authToken?.takeIf { it.isNotBlank() }?.let {
                    payload.put("client-key", it)
                }
                val registerMsg = JSONObject()
                    .put("type", "register")
                    .put("id", "reg_${requestSeq.getAndIncrement()}")
                    .put("payload", payload)
                webSocket.send(registerMsg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "registered" -> {
                        val clientKey = json.optJSONObject("payload")?.optString("client-key").orEmpty()
                        if (clientKey.isNotEmpty()) {
                            onTokenUpdated(device.id, clientKey)
                        }
                        if (!ready.isCompleted) ready.complete(CommandResult.Success())
                    }
                    "response" -> {
                        val pairingType = json.optJSONObject("payload")?.optString("pairingType").orEmpty()
                        if (pairingType == "PROMPT" && !ready.isCompleted) {
                            ready.complete(
                                CommandResult.NeedsPairing("Acepta la solicitud de vinculación en la pantalla de tu TV LG webOS.")
                            )
                        }
                        val socketPath = json.optJSONObject("payload")?.optString("socketPath").orEmpty()
                        if (socketPath.isNotEmpty()) {
                            val ptrReq = Request.Builder().url(socketPath).build()
                            val ptrClient = if (socketPath.startsWith("wss")) lanWssHttpClient else httpClient
                            lgPointerSockets[socketKey] = ptrClient.newWebSocket(ptrReq, object : WebSocketListener() {})
                        }
                    }
                    "error" -> {
                        if (!ready.isCompleted) {
                            ready.complete(CommandResult.Error(json.optString("error", "Error en LG webOS")))
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                activeSockets.remove(socketKey)
                lgPointerSockets.remove(socketKey)
                if (!ready.isCompleted) {
                    ready.complete(
                        CommandResult.Error("No se pudo conectar a LG webOS (${t.localizedMessage ?: "sin respuesta"})")
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                activeSockets.remove(socketKey)
                lgPointerSockets.remove(socketKey)
            }
        })

        return ManagedSocket(ws, ready).also { activeSockets[socketKey] = it }
    }

    private suspend fun sendLgUri(
        device: TvDevice,
        uri: String,
        payload: JSONObject? = null
    ): CommandResult {
        val (managed, err) = ensureLgSocket(device)
        if (managed == null) return err ?: CommandResult.Error("No conectado a LG webOS")

        val msg = JSONObject()
            .put("id", "cmd_${requestSeq.getAndIncrement()}")
            .put("type", "request")
            .put("uri", uri)
        if (payload != null) {
            msg.put("payload", payload)
        }
        return if (managed.webSocket.send(msg.toString())) {
            CommandResult.Success()
        } else {
            activeSockets.remove("lg_${device.id}")
            CommandResult.Error("No se pudo enviar el comando a LG webOS.")
        }
    }

    private suspend fun sendLgPointerKey(device: TvDevice, keyName: String): CommandResult {
        val socketKey = "lg_${device.id}"
        var ptr = lgPointerSockets[socketKey]
        if (ptr == null) {
            val res = sendLgUri(device, "ssap://com.webos.service.networkinput/getPointerInputSocket")
            if (res !is CommandResult.Success) return res
            kotlinx.coroutines.delay(250L)
            ptr = lgPointerSockets[socketKey]
        }
        val sent = ptr?.send("type:button\nname:$keyName\n\n") ?: false
        return if (sent) {
            CommandResult.Success()
        } else {
            CommandResult.Error("Botón de navegación pendiente de socket LG webOS.")
        }
    }

    // --- PHILIPS JOINTSPACE ---
    private fun sendPhilipsCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        val key = when (command) {
            RemoteCommand.POWER -> "Standby"
            RemoteCommand.VOLUME_UP -> "VolumeUp"
            RemoteCommand.VOLUME_DOWN -> "VolumeDown"
            RemoteCommand.MUTE -> "Mute"
            RemoteCommand.CHANNEL_UP -> "ChannelStepUp"
            RemoteCommand.CHANNEL_DOWN -> "ChannelStepDown"
            RemoteCommand.DPAD_UP -> "CursorUp"
            RemoteCommand.DPAD_DOWN -> "CursorDown"
            RemoteCommand.DPAD_LEFT -> "CursorLeft"
            RemoteCommand.DPAD_RIGHT -> "CursorRight"
            RemoteCommand.DPAD_OK, RemoteCommand.NUM_ENTER -> "Confirm"
            RemoteCommand.BACK -> "Back"
            RemoteCommand.HOME -> "Home"
            RemoteCommand.MENU -> "Options"
            RemoteCommand.INPUT -> "Source"
            RemoteCommand.PLAY_PAUSE -> "PlayPause"
            RemoteCommand.REWIND -> "Rewind"
            RemoteCommand.FAST_FORWARD -> "FastForward"
            RemoteCommand.STOP -> "Stop"
            RemoteCommand.NUM_0 -> "Digit0"
            RemoteCommand.NUM_1 -> "Digit1"
            RemoteCommand.NUM_2 -> "Digit2"
            RemoteCommand.NUM_3 -> "Digit3"
            RemoteCommand.NUM_4 -> "Digit4"
            RemoteCommand.NUM_5 -> "Digit5"
            RemoteCommand.NUM_6 -> "Digit6"
            RemoteCommand.NUM_7 -> "Digit7"
            RemoteCommand.NUM_8 -> "Digit8"
            RemoteCommand.NUM_9 -> "Digit9"
            RemoteCommand.NUM_DASH -> "Dot"
        }
        return sendPhilipsKey(device, key)
    }

    private fun sendPhilipsKey(device: TvDevice, keyName: String): CommandResult {
        val port = if (device.port > 0) device.port else 1925
        val jsonBody = JSONObject().put("key", keyName).toString()
            .toRequestBody("application/json".toMediaType())

        for (apiVersion in listOf("6", "1")) {
            val res = runCatching {
                val req = Request.Builder()
                    .url("http://${device.ipAddress}:$port/$apiVersion/input/key")
                    .post(jsonBody)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) CommandResult.Success()
                    else null
                }
            }.getOrNull()
            if (res != null) return res
        }
        return CommandResult.Error("No se pudo enviar el comando a Philips TV.")
    }

    // --- SONY BRAVIA IRCC-IP ---
    private fun sendSonyCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        val irccCode = when (command) {
            RemoteCommand.POWER -> "AAAAAQAAAAEAAAAVAw=="
            RemoteCommand.VOLUME_UP -> "AAAAAQAAAAEAAAASAw=="
            RemoteCommand.VOLUME_DOWN -> "AAAAAQAAAAEAAAATAw=="
            RemoteCommand.MUTE -> "AAAAAQAAAAEAAAAUAw=="
            RemoteCommand.CHANNEL_UP -> "AAAAAQAAAAEAAAAQAw=="
            RemoteCommand.CHANNEL_DOWN -> "AAAAAQAAAAEAAAARAw=="
            RemoteCommand.DPAD_UP -> "AAAAAQAAAAEAAAB0Aw=="
            RemoteCommand.DPAD_DOWN -> "AAAAAQAAAAEAAAB1Aw=="
            RemoteCommand.DPAD_LEFT -> "AAAAAQAAAAEAAAA0Aw=="
            RemoteCommand.DPAD_RIGHT -> "AAAAAQAAAAEAAAAzAw=="
            RemoteCommand.DPAD_OK -> "AAAAAQAAAAEAAABlAw=="
            RemoteCommand.BACK -> "AAAAAgAAAJcAAAAjAw=="
            RemoteCommand.HOME -> "AAAAAQAAAAEAAABgAw=="
            RemoteCommand.MENU -> "AAAAAgAAAJcAAAAoAw=="
            RemoteCommand.INPUT -> "AAAAAQAAAAEAAAAlAw=="
            RemoteCommand.PLAY_PAUSE -> "AAAAAgAAAJcAAAAaAw=="
            RemoteCommand.REWIND -> "AAAAAgAAAJcAAAAbAw=="
            RemoteCommand.FAST_FORWARD -> "AAAAAgAAAJcAAAAcAw=="
            RemoteCommand.STOP -> "AAAAAgAAAJcAAAAYAw=="
            RemoteCommand.NUM_0 -> "AAAAAQAAAAEAAAAJAw=="
            RemoteCommand.NUM_1 -> "AAAAAQAAAAEAAAAAAw=="
            RemoteCommand.NUM_2 -> "AAAAAQAAAAEAAAABAw=="
            RemoteCommand.NUM_3 -> "AAAAAQAAAAEAAAACAw=="
            RemoteCommand.NUM_4 -> "AAAAAQAAAAEAAAADAw=="
            RemoteCommand.NUM_5 -> "AAAAAQAAAAEAAAAEAw=="
            RemoteCommand.NUM_6 -> "AAAAAQAAAAEAAAAFAw=="
            RemoteCommand.NUM_7 -> "AAAAAQAAAAEAAAAGAw=="
            RemoteCommand.NUM_8 -> "AAAAAQAAAAEAAAAHAw=="
            RemoteCommand.NUM_9 -> "AAAAAQAAAAEAAAAIAw=="
            RemoteCommand.NUM_DASH -> "AAAAAgAAAJcAAAAdAw=="
            RemoteCommand.NUM_ENTER -> "AAAAAQAAAAEAAABlAw=="
        }
        return sendSonyIrccCode(device, irccCode)
    }

    private fun sendSonyIrccCode(device: TvDevice, irccCode: String): CommandResult {
        val soap = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1">
                  <IRCCCode>$irccCode</IRCCCode>
                </u:X_SendIRCC>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val portPart = if (device.port > 0 && device.port != 80) ":${device.port}" else ""
        val builder = Request.Builder()
            .url("http://${device.ipAddress}$portPart/sony/IRCC")
            .addHeader("SOAPACTION", "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")
            .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))

        device.authToken?.takeIf { it.isNotBlank() }?.let { psk ->
            builder.addHeader("X-Auth-PSK", psk)
        }

        return runCatching {
            httpClient.newCall(builder.build()).execute().use { resp ->
                when {
                    resp.isSuccessful -> CommandResult.Success()
                    resp.code == 401 || resp.code == 403 -> CommandResult.NeedsPairing(
                        "Sony Bravia requiere tu clave PSK (Pre-Shared Key). Edita el dispositivo para agregarla."
                    )
                    else -> CommandResult.Error("Sony Bravia respondió código ${resp.code}")
                }
            }
        }.getOrElse { ex ->
            CommandResult.Error("No se pudo contactar a Sony Bravia (${ex.localizedMessage ?: "sin respuesta"})")
        }
    }

    // --- UPNP / DLNA UNIVERSAL ---
    private fun sendUpnpCommand(device: TvDevice, command: RemoteCommand): CommandResult {
        val renderingUrl = device.controlUrl
        val avUrl = device.avTransportUrl

        return when (command) {
            RemoteCommand.VOLUME_UP, RemoteCommand.VOLUME_DOWN -> {
                if (renderingUrl == null) {
                    return CommandResult.Error("Este dispositivo DLNA no expone control de volumen.")
                }
                val current = getUpnpVolume(renderingUrl) ?: 20
                val delta = if (command == RemoteCommand.VOLUME_UP) 5 else -5
                val target = (current + delta).coerceIn(0, 100)
                setUpnpVolume(renderingUrl, target)
            }
            RemoteCommand.MUTE -> {
                if (renderingUrl == null) {
                    return CommandResult.Error("Este dispositivo DLNA no expone silencio.")
                }
                val nextMute = !(muteState[device.id] ?: false)
                muteState[device.id] = nextMute
                setUpnpMute(renderingUrl, nextMute)
            }
            RemoteCommand.PLAY_PAUSE -> {
                if (avUrl == null) CommandResult.Error("Sin soporte AVTransport en este TV.")
                else postUpnpSoap(
                    avUrl,
                    "urn:schemas-upnp-org:service:AVTransport:1",
                    "Play",
                    "<InstanceID>0</InstanceID><Speed>1</Speed>"
                )
            }
            RemoteCommand.STOP -> {
                if (avUrl == null) CommandResult.Error("Sin soporte AVTransport en este TV.")
                else postUpnpSoap(
                    avUrl,
                    "urn:schemas-upnp-org:service:AVTransport:1",
                    "Stop",
                    "<InstanceID>0</InstanceID>"
                )
            }
            RemoteCommand.FAST_FORWARD -> {
                if (avUrl == null) CommandResult.Error("Sin soporte AVTransport.")
                else postUpnpSoap(
                    avUrl,
                    "urn:schemas-upnp-org:service:AVTransport:1",
                    "Next",
                    "<InstanceID>0</InstanceID>"
                )
            }
            RemoteCommand.REWIND -> {
                if (avUrl == null) CommandResult.Error("Sin soporte AVTransport.")
                else postUpnpSoap(
                    avUrl,
                    "urn:schemas-upnp-org:service:AVTransport:1",
                    "Previous",
                    "<InstanceID>0</InstanceID>"
                )
            }
            else -> CommandResult.Error(
                "UPnP/DLNA controla volumen y reproducción. Para canales y navegación en pantallas VIOS/Smart TV, selecciona \"Android TV / VIOS\" en Dispositivos."
            )
        }
    }

    private fun getUpnpVolume(url: String): Int? {
        val soap = buildUpnpEnvelope(
            "urn:schemas-upnp-org:service:RenderingControl:1",
            "GetVolume",
            "<InstanceID>0</InstanceID><Channel>Master</Channel>"
        )
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .addHeader("SOAPACTION", "\"urn:schemas-upnp-org:service:RenderingControl:1#GetVolume\"")
                .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                Regex("<CurrentVolume>(\\d+)</CurrentVolume>").find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
        }.getOrNull()
    }

    private fun setUpnpVolume(url: String, volume: Int): CommandResult {
        return postUpnpSoap(
            url,
            "urn:schemas-upnp-org:service:RenderingControl:1",
            "SetVolume",
            "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$volume</DesiredVolume>"
        )
    }

    private fun setUpnpMute(url: String, mute: Boolean): CommandResult {
        val desired = if (mute) 1 else 0
        return postUpnpSoap(
            url,
            "urn:schemas-upnp-org:service:RenderingControl:1",
            "SetMute",
            "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>$desired</DesiredMute>"
        )
    }

    private fun postUpnpSoap(url: String, service: String, action: String, innerBody: String): CommandResult {
        val soap = buildUpnpEnvelope(service, action, innerBody)
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .addHeader("SOAPACTION", "\"$service#$action\"")
                .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success()
                else CommandResult.Error("DLNA respondió ${resp.code}")
            }
        }.getOrElse { ex ->
            CommandResult.Error("Error DLNA: ${ex.localizedMessage ?: "sin respuesta"}")
        }
    }

    private fun buildUpnpEnvelope(service: String, action: String, innerBody: String): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:$action xmlns:u="$service">
              $innerBody
            </u:$action>
          </s:Body>
        </s:Envelope>
    """.trimIndent()
}
