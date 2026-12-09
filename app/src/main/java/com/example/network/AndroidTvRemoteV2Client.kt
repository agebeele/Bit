package com.example.network

import android.content.Context
import android.os.Build
import android.util.Base64
import com.example.model.CommandResult
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Pure-Kotlin implementation of Android TV Remote Protocol v2 (ports 6467 pairing & 6466 remote).
 * Compatible with VIOS, Android TV, Google TV, TCL/Hisense/Sony/Philips/Xiaomi Android TVs.
 */
class AndroidTvRemoteV2Client(
    private val context: Context,
    private val onPaired: (deviceId: String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class PairingSession(
        val socket: SSLSocket,
        val serverCert: X509Certificate
    )

    private data class ControlSession(
        val socket: SSLSocket,
        val output: OutputStream,
        val readerJob: Job
    )

    private val pairingSessions = ConcurrentHashMap<String, PairingSession>()
    private val controlSessions = ConcurrentHashMap<String, ControlSession>()

    private val clientIdentity: Pair<PrivateKey, X509Certificate> by lazy {
        loadOrCreateClientIdentity()
    }

    suspend fun startPairing(device: TvDevice): CommandResult = withContext(Dispatchers.IO) {
        closePairingSession(device.id)
        runCatching {
            val capturedServerCert = arrayOfNulls<X509Certificate>(1)
            val sslContext = createSslContext(capturedServerCert)
            val sslSocket = (sslContext.socketFactory.createSocket() as SSLSocket).apply {
                soTimeout = 6000
                connect(InetSocketAddress(device.ipAddress, 6467), 3000)
                startHandshake()
            }

            val serverCert = capturedServerCert[0]
                ?: (sslSocket.session.peerCertificates.firstOrNull() as? X509Certificate)
                ?: throw IllegalStateException("No se recibió certificado del televisor.")

            val input = sslSocket.inputStream
            val output = sslSocket.outputStream

            // 1. PairingRequest
            val reqInner = proto {
                writeString(1, "androidtvremote2")
                writeString(2, "Bit Remote")
            }
            val pairingReq = proto {
                writeVarintField(1, 2)
                writeVarintField(2, 200)
                writeBytesField(10, reqInner)
            }
            writeFramedMessage(output, pairingReq)
            val ack1 = readFramedMessage(input)
            if (readStatus(ack1) != 200) {
                sslSocket.close()
                return@withContext CommandResult.Error("El televisor rechazó la solicitud de vinculación.")
            }

            // 2. PairingOption
            val encodingHex = proto {
                writeVarintField(1, 3) // ENCODING_TYPE_HEXADECIMAL
                writeVarintField(2, 6) // 6 characters
            }
            val optionInner = proto {
                writeBytesField(1, encodingHex)
                writeVarintField(3, 1) // ROLE_TYPE_INPUT
            }
            val pairingOption = proto {
                writeVarintField(1, 2)
                writeVarintField(2, 200)
                writeBytesField(20, optionInner)
            }
            writeFramedMessage(output, pairingOption)
            readFramedMessage(input) // option from server

            // 3. PairingConfiguration (triggers PIN popup on TV screen)
            val configInner = proto {
                writeBytesField(1, encodingHex)
                writeVarintField(2, 1) // ROLE_TYPE_INPUT
            }
            val pairingConfig = proto {
                writeVarintField(1, 2)
                writeVarintField(2, 200)
                writeBytesField(30, configInner)
            }
            writeFramedMessage(output, pairingConfig)
            val ack3 = readFramedMessage(input)
            if (readStatus(ack3) != 200) {
                sslSocket.close()
                return@withContext CommandResult.Error("No se pudo iniciar la pantalla del código PIN en el TV.")
            }

            pairingSessions[device.id] = PairingSession(sslSocket, serverCert)
            CommandResult.NeedsPinPairing(
                device = device,
                instruction = "Ingresa el código de 6 caracteres que aparece en tu pantalla ${device.name}."
            )
        }.getOrElse { ex ->
            CommandResult.Error(
                "No se pudo abrir emparejamiento en ${device.ipAddress}:6467 (${ex.localizedMessage ?: "sin respuesta"})"
            )
        }
    }

    suspend fun submitPairingPin(device: TvDevice, rawPin: String): CommandResult = withContext(Dispatchers.IO) {
        val pin = rawPin.trim().uppercase()
        if (pin.length < 4) {
            return@withContext CommandResult.Error("El código debe tener al menos 4 caracteres hexadecimales.")
        }

        val session = pairingSessions[device.id]
            ?: return@withContext CommandResult.Error("La sesión de emparejamiento expiró. Intenta nuevamente.")

        return@withContext runCatching {
            val codeBytes = hexToBytes(pin)
            if (codeBytes.size < 2) {
                return@withContext CommandResult.Error("Código inválido. Usa solo letras A-F y números 0-9.")
            }

            val clientPub = clientIdentity.second.publicKey as RSAPublicKey
            val serverPub = session.serverCert.publicKey as RSAPublicKey

            val digest = MessageDigest.getInstance("SHA-256").apply {
                update(unsignedBigIntBytes(clientPub.modulus))
                update(unsignedBigIntBytes(clientPub.publicExponent))
                update(unsignedBigIntBytes(serverPub.modulus))
                update(unsignedBigIntBytes(serverPub.publicExponent))
                update(codeBytes.copyOfRange(1, codeBytes.size))
            }.digest()

            if (digest[0] != codeBytes[0]) {
                return@withContext CommandResult.Error("El código no coincide. Verifica los 6 caracteres en tu pantalla.")
            }

            val secretInner = proto {
                writeBytesField(1, digest)
            }
            val pairingSecret = proto {
                writeVarintField(1, 2)
                writeVarintField(2, 200)
                writeBytesField(40, secretInner)
            }
            writeFramedMessage(session.socket.outputStream, pairingSecret)
            val ack = readFramedMessage(session.socket.inputStream)
            closePairingSession(device.id)

            if (readStatus(ack) == 200) {
                onPaired(device.id)
                // Give TV a brief moment to persist the newly paired certificate before opening 6466
                kotlinx.coroutines.delay(350L)
                val sessionRes = ensureControlSession(device, triggerPairingOnFail = false)
                if (sessionRes.first != null) {
                    CommandResult.Success("Vinculado y listo con ${device.name}")
                } else {
                    sessionRes.second ?: CommandResult.Success("Vinculado con ${device.name}")
                }
            } else {
                CommandResult.Error("El televisor rechazó el código PIN.")
            }
        }.getOrElse { ex ->
            closePairingSession(device.id)
            CommandResult.Error("Error al validar el código: ${ex.localizedMessage ?: "código inválido"}")
        }
    }

    suspend fun connect(device: TvDevice): CommandResult = withContext(Dispatchers.IO) {
        val sessionRes = ensureControlSession(device, triggerPairingOnFail = true)
        if (sessionRes.first != null) {
            CommandResult.Success("Conectado y listo: ${device.name}")
        } else {
            sessionRes.second ?: CommandResult.Error("No se pudo conectar a ${device.name}")
        }
    }

    suspend fun sendCommand(device: TvDevice, command: RemoteCommand): CommandResult = withContext(Dispatchers.IO) {
        val keyCode = mapToAndroidKeyCode(command)
            ?: return@withContext CommandResult.Error("Botón no soportado en Android TV.")

        val sessionResult = ensureControlSession(device, triggerPairingOnFail = true)
        if (sessionResult.second != null) {
            return@withContext sessionResult.second!!
        }
        val session = sessionResult.first!!

        val keyInject = proto {
            writeVarintField(1, keyCode)
            writeVarintField(2, 3) // SHORT press
        }
        val remoteMsg = proto {
            writeBytesField(10, keyInject)
        }
        return@withContext writeMessageSafe(device.id, session, remoteMsg)
    }

    suspend fun launchAppLink(device: TvDevice, shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val link = shortcut.androidDeepLink
            ?: return@withContext CommandResult.Error("Usa el botón Entrada del control para cambiar HDMI.")

        val sessionResult = ensureControlSession(device, triggerPairingOnFail = true)
        if (sessionResult.second != null) {
            return@withContext sessionResult.second!!
        }
        val session = sessionResult.first!!

        val appLaunch = proto {
            writeString(1, link)
        }
        val remoteMsg = proto {
            writeBytesField(90, appLaunch) // remote_app_link_launch_request = 90
        }
        return@withContext writeMessageSafe(device.id, session, remoteMsg)
    }

    fun closeAll() {
        pairingSessions.keys.toList().forEach { closePairingSession(it) }
        controlSessions.keys.toList().forEach { closeControlSession(it) }
    }

    private suspend fun ensureControlSession(
        device: TvDevice,
        triggerPairingOnFail: Boolean = true
    ): Pair<ControlSession?, CommandResult?> {
        val existing = controlSessions[device.id]
        if (existing != null && !existing.socket.isClosed && existing.socket.isConnected) {
            return existing to null
        }
        closeControlSession(device.id)

        val port = if (device.port > 0) device.port else 6466
        val connectAttempt = runCatching {
            val sslContext = createSslContext(null)
            val sslSocket = (sslContext.socketFactory.createSocket() as SSLSocket).apply {
                soTimeout = 4500
                connect(InetSocketAddress(device.ipAddress, port), 2800)
                startHandshake()
            }

            val input = sslSocket.inputStream
            val output = sslSocket.outputStream

            // 1. Read server RemoteConfigure (field 1)
            val serverCfgMsg = readFramedMessage(input)
            val serverCode1 = extractVarintSubField(serverCfgMsg, targetField = 1, subField = 1) ?: 622
            val negotiatedCode = (serverCode1 and 622).let { if (it == 0) 622 else it }

            val deviceInfo = proto {
                writeString(1, Build.MODEL ?: "Android")
                writeString(2, Build.MANUFACTURER ?: "Bit")
                writeVarintField(3, 1)
                writeString(4, "1")
                writeString(5, "com.aistudio.bitremote")
                writeString(6, "1.0")
            }
            val remoteConfigure = proto {
                writeVarintField(1, negotiatedCode)
                writeBytesField(2, deviceInfo) // RemoteConfigure.device_info = field 2!
            }
            writeFramedMessage(output, proto { writeBytesField(1, remoteConfigure) })

            // 2. Read handshake frames until RemoteStart (field 40), replying to RemoteSetActive (2) & Ping (8)
            var sentActive = false
            var handshakeSteps = 0
            while (handshakeSteps < 12) {
                handshakeSteps++
                val msg = readFramedMessage(input)
                if (hasField(msg, 2) && !sentActive) {
                    val setActive = proto { writeVarintField(1, negotiatedCode) }
                    writeFramedMessage(output, proto { writeBytesField(2, setActive) })
                    sentActive = true
                }
                val pingVal = extractVarintSubField(msg, targetField = 8, subField = 1)
                if (pingVal != null) {
                    val pong = proto { writeBytesField(9, proto { writeVarintField(1, pingVal) }) }
                    writeFramedMessage(output, pong)
                }
                if (hasField(msg, 40)) {
                    // RemoteStart received! Ensure RemoteSetActive was sent at least once.
                    if (!sentActive) {
                        val setActive = proto { writeVarintField(1, negotiatedCode) }
                        writeFramedMessage(output, proto { writeBytesField(2, setActive) })
                    }
                    break
                }
            }

            // Clear read timeout for persistent listener and start ping responder
            sslSocket.soTimeout = 0
            val readerJob = scope.launch {
                listenAndAnswerPings(device.id, input, output)
            }

            val session = ControlSession(sslSocket, output, readerJob)
            controlSessions[device.id] = session
            onPaired(device.id)
            session
        }

        val session = connectAttempt.getOrNull()
        if (session != null) {
            return session to null
        }

        if (!triggerPairingOnFail) {
            return null to CommandResult.Error("No se pudo iniciar la sesión de control en ${device.ipAddress}:$port")
        }

        // If connection on 6466 failed (e.g. untrusted cert / first-time pairing required), launch 6467 PIN pairing!
        val pairingRes = startPairing(device)
        return null to pairingRes
    }

    private fun listenAndAnswerPings(deviceId: String, input: InputStream, output: OutputStream) {
        try {
            while (true) {
                val msg = readFramedMessage(input)
                val pingVal = extractVarintSubField(msg, targetField = 8, subField = 1)
                if (pingVal != null) {
                    val pong = proto {
                        writeBytesField(9, proto { writeVarintField(1, pingVal) })
                    }
                    synchronized(output) {
                        writeFramedMessage(output, pong)
                    }
                }
                if (hasField(msg, 3)) {
                    // RemoteError received from TV
                    closeControlSession(deviceId)
                    break
                }
            }
        } catch (_: Exception) {
            closeControlSession(deviceId)
        }
    }

    private fun writeMessageSafe(
        deviceId: String,
        session: ControlSession,
        bytes: ByteArray
    ): CommandResult {
        return runCatching {
            synchronized(session.output) {
                writeFramedMessage(session.output, bytes)
            }
            CommandResult.Success()
        }.getOrElse {
            closeControlSession(deviceId)
            CommandResult.Error("Se perdió la conexión con el TV. Intenta de nuevo.")
        }
    }

    private fun closePairingSession(deviceId: String) {
        pairingSessions.remove(deviceId)?.let { runCatching { it.socket.close() } }
    }

    private fun closeControlSession(deviceId: String) {
        controlSessions.remove(deviceId)?.let {
            it.readerJob.cancel()
            runCatching { it.socket.close() }
        }
    }

    private fun mapToAndroidKeyCode(command: RemoteCommand): Int? = when (command) {
        RemoteCommand.POWER -> 26
        RemoteCommand.VOLUME_UP -> 24
        RemoteCommand.VOLUME_DOWN -> 25
        RemoteCommand.MUTE -> 164
        RemoteCommand.CHANNEL_UP -> 166
        RemoteCommand.CHANNEL_DOWN -> 167
        RemoteCommand.DPAD_UP -> 19
        RemoteCommand.DPAD_DOWN -> 20
        RemoteCommand.DPAD_LEFT -> 21
        RemoteCommand.DPAD_RIGHT -> 22
        RemoteCommand.DPAD_OK -> 23
        RemoteCommand.BACK -> 4
        RemoteCommand.HOME -> 3
        RemoteCommand.MENU -> 82
        RemoteCommand.INPUT -> 178
        RemoteCommand.PLAY_PAUSE -> 85
        RemoteCommand.REWIND -> 89
        RemoteCommand.FAST_FORWARD -> 90
        RemoteCommand.STOP -> 86
        RemoteCommand.NUM_0 -> 7
        RemoteCommand.NUM_1 -> 8
        RemoteCommand.NUM_2 -> 9
        RemoteCommand.NUM_3 -> 10
        RemoteCommand.NUM_4 -> 11
        RemoteCommand.NUM_5 -> 12
        RemoteCommand.NUM_6 -> 13
        RemoteCommand.NUM_7 -> 14
        RemoteCommand.NUM_8 -> 15
        RemoteCommand.NUM_9 -> 16
        RemoteCommand.NUM_DASH -> 69
        RemoteCommand.NUM_ENTER -> 66
    }

    // --- Minimal Protobuf Wire Codec ---
    private class ProtoBuilder {
        private val out = ByteArrayOutputStream()

        fun writeVarintField(fieldNumber: Int, value: Int) {
            writeVarint((fieldNumber shl 3) or 0)
            writeVarint(value)
        }

        fun writeBytesField(fieldNumber: Int, data: ByteArray) {
            writeVarint((fieldNumber shl 3) or 2)
            writeVarint(data.size)
            out.write(data)
        }

        fun writeString(fieldNumber: Int, text: String) {
            writeBytesField(fieldNumber, text.toByteArray(Charsets.UTF_8))
        }

        private fun writeVarint(v: Int) {
            var value = v
            while ((value and 0x7F.inv()) != 0) {
                out.write((value and 0x7F) or 0x80)
                value = value ushr 7
            }
            out.write(value and 0x7F)
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun proto(block: ProtoBuilder.() -> Unit): ByteArray =
        ProtoBuilder().apply(block).toByteArray()

    private fun writeFramedMessage(output: OutputStream, payload: ByteArray) {
        var len = payload.size
        while ((len and 0x7F.inv()) != 0) {
            output.write((len and 0x7F) or 0x80)
            len = len ushr 7
        }
        output.write(len and 0x7F)
        output.write(payload)
        output.flush()
    }

    private fun readFramedMessage(input: InputStream): ByteArray {
        var len = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b == -1) throw EOFException("Stream closed")
            len = len or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
            if (shift > 28) throw IllegalStateException("Varint too long")
        }
        if (len <= 0 || len > 1024 * 1024) return ByteArray(0)
        val buf = ByteArray(len)
        DataInputStream(input).readFully(buf)
        return buf
    }

    private fun readStatus(msg: ByteArray): Int {
        var idx = 0
        while (idx < msg.size) {
            val (tag, nextIdx) = readVarintFrom(msg, idx)
            idx = nextIdx
            val field = tag ushr 3
            val wire = tag and 0x07
            when (wire) {
                0 -> {
                    val (value, afterVal) = readVarintFrom(msg, idx)
                    idx = afterVal
                    if (field == 2) return value
                }
                2 -> {
                    val (len, afterLen) = readVarintFrom(msg, idx)
                    idx = afterLen + len
                }
                else -> return -1
            }
        }
        return -1
    }

    private fun hasField(msg: ByteArray, targetField: Int): Boolean {
        var idx = 0
        while (idx < msg.size) {
            val (tag, nextIdx) = readVarintFrom(msg, idx)
            idx = nextIdx
            val field = tag ushr 3
            val wire = tag and 0x07
            if (field == targetField) return true
            when (wire) {
                0 -> {
                    val (_, afterVal) = readVarintFrom(msg, idx)
                    idx = afterVal
                }
                1 -> idx += 8
                2 -> {
                    val (len, afterLen) = readVarintFrom(msg, idx)
                    idx = afterLen + len
                }
                5 -> idx += 4
                else -> return false
            }
        }
        return false
    }

    private fun extractVarintSubField(msg: ByteArray, targetField: Int, subField: Int): Int? {
        var idx = 0
        while (idx < msg.size) {
            val (tag, nextIdx) = readVarintFrom(msg, idx)
            idx = nextIdx
            val field = tag ushr 3
            val wire = tag and 0x07
            when (wire) {
                0 -> {
                    val (_, afterVal) = readVarintFrom(msg, idx)
                    idx = afterVal
                }
                1 -> idx += 8
                2 -> {
                    val (len, afterLen) = readVarintFrom(msg, idx)
                    if (field == targetField && afterLen + len <= msg.size) {
                        val sub = msg.copyOfRange(afterLen, afterLen + len)
                        var sIdx = 0
                        while (sIdx < sub.size) {
                            val (sTag, sNext) = readVarintFrom(sub, sIdx)
                            sIdx = sNext
                            val sWire = sTag and 0x07
                            when (sWire) {
                                0 -> {
                                    val (v, sAfter) = readVarintFrom(sub, sIdx)
                                    sIdx = sAfter
                                    if ((sTag ushr 3) == subField) return v
                                }
                                1 -> sIdx += 8
                                2 -> {
                                    val (sLen, sAfterLen) = readVarintFrom(sub, sIdx)
                                    sIdx = sAfterLen + sLen
                                }
                                5 -> sIdx += 4
                                else -> break
                            }
                        }
                    }
                    idx = afterLen + len
                }
                5 -> idx += 4
                else -> return null
            }
        }
        return null
    }

    private fun readVarintFrom(buf: ByteArray, start: Int): Pair<Int, Int> {
        var idx = start
        var result = 0
        var shift = 0
        while (idx < buf.size) {
            val b = buf[idx++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result to idx
    }

    // --- Self-Signed X.509 v3 Certificate & TLS ---
    private fun loadOrCreateClientIdentity(): Pair<PrivateKey, X509Certificate> {
        val prefs = context.getSharedPreferences("bit_atv_identity", Context.MODE_PRIVATE)
        val savedKeyB64 = prefs.getString("priv_key", null)
        val savedCertB64 = prefs.getString("cert_der", null)
        if (savedKeyB64 != null && savedCertB64 != null) {
            val loaded = runCatching {
                val keyBytes = Base64.decode(savedKeyB64, Base64.NO_WRAP)
                val certBytes = Base64.decode(savedCertB64, Base64.NO_WRAP)
                val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(certBytes.inputStream()) as X509Certificate
                priv to cert
            }.getOrNull()
            if (loaded != null) return loaded
        }

        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val certBytes = buildSelfSignedX509Der(keyPair)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(certBytes.inputStream()) as X509Certificate

        prefs.edit()
            .putString("priv_key", Base64.encodeToString(keyPair.private.encoded, Base64.NO_WRAP))
            .putString("cert_der", Base64.encodeToString(certBytes, Base64.NO_WRAP))
            .apply()

        return keyPair.private to cert
    }

    private fun createSslContext(capturedServerCert: Array<X509Certificate?>?): SSLContext {
        val (privKey, cert) = clientIdentity
        val keyManager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String> =
                arrayOf("bit")
            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out java.security.Principal>?,
                socket: Socket?
            ): String = "bit"
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out java.security.Principal>?,
                socket: Socket?
            ): String? = null
            override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(cert)
            override fun getPrivateKey(alias: String?): PrivateKey = privKey
        }

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (capturedServerCert != null && !chain.isNullOrEmpty()) {
                    capturedServerCert[0] = chain[0]
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        return SSLContext.getInstance("TLS").apply {
            init(arrayOf<KeyManager>(keyManager), arrayOf<TrustManager>(trustManager), null)
        }
    }

    private fun buildSelfSignedX509Der(keyPair: KeyPair): ByteArray {
        val serial = BigInteger(63, java.security.SecureRandom()).abs().add(BigInteger.ONE)
        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
        val sigAlgId = derSequence(
            byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B) +
                byteArrayOf(0x05, 0x00)
        )
        // CN=Bit Remote
        val name = derSequence(
            derSet(
                derSequence(
                    byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03) +
                        derTag(0x0C, "Bit Remote".toByteArray(Charsets.UTF_8))
                )
            )
        )
        val validity = derSequence(
            derTag(0x17, "250101000000Z".toByteArray(Charsets.US_ASCII)) +
                derTag(0x17, "450101000000Z".toByteArray(Charsets.US_ASCII))
        )
        val version = derTag(0xA0.toByte(), derTag(0x02, byteArrayOf(0x02))) // v3
        val serialDer = derTag(0x02, serial.toByteArray())
        val spki = keyPair.public.encoded

        val tbsCert = derSequence(version + serialDer + sigAlgId + name + validity + name + spki)

        val sigBytes = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbsCert)
            sign()
        }
        val sigBitString = derTag(0x03, byteArrayOf(0x00) + sigBytes)
        return derSequence(tbsCert + sigAlgId + sigBitString)
    }

    private fun derSequence(content: ByteArray): ByteArray = derTag(0x30, content)
    private fun derSet(content: ByteArray): ByteArray = derTag(0x31, content)

    private fun derTag(tag: Byte, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
        }
        return byteArrayOf(tag) + lenBytes + content
    }

    private fun unsignedBigIntBytes(bigInt: BigInteger): ByteArray {
        val bytes = bigInt.toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) {
            bytes.copyOfRange(1, bytes.size)
        } else {
            bytes
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.filter { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }
        if (clean.length % 2 != 0) return ByteArray(0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
