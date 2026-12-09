package com.example.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.model.TvDevice
import com.example.model.TvProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class TvDiscoveryEngine(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    private data class SsdpHit(
        val location: String,
        val st: String,
        val usn: String,
        val server: String,
        val sourceIp: String
    )

    suspend fun discoverTvs(): List<TvDevice> = withContext(Dispatchers.IO) {
        coroutineScope {
            val ssdpDeferred = async { discoverViaSsdp() }
            val nsdDeferred = async { discoverViaNsd() }
            val subnetDeferred = async { discoverViaSubnetSweep() }

            val combined = ssdpDeferred.await() + nsdDeferred.await() + subnetDeferred.await()
            deduplicateDevices(combined)
        }
    }

    suspend fun probeTvAtIp(rawIp: String): TvDevice? = withContext(Dispatchers.IO) {
        val ip = rawIp.trim()
        if (ip.isBlank()) return@withContext null

        coroutineScope {
            val androidTvProbe = async { probeAndroidTv(ip) }
            val rokuProbe = async { probeRoku(ip) }
            val samsungProbe = async { probeSamsung(ip) }
            val samsungLegacyProbe = async { probeSamsungLegacy(ip) }
            val lgProbe = async { probeLgWebOs(ip) }
            val sonyProbe = async { probeSony(ip) }
            val philipsProbe = async { probePhilips(ip) }
            val dialProbe = async { probeDialFallback(ip) }

            listOf(
                rokuProbe,
                androidTvProbe,
                samsungProbe,
                lgProbe,
                sonyProbe,
                philipsProbe,
                samsungLegacyProbe,
                dialProbe
            ).awaitAll().firstOrNull { it != null }
        }
    }

    private suspend fun discoverViaSubnetSweep(): List<TvDevice> = coroutineScope {
        val localIp = findLocalWifiIpv4() ?: return@coroutineScope emptyList()
        val parts = localIp.split(".")
        if (parts.size != 4) return@coroutineScope emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfLastOctet = parts[3].toIntOrNull() ?: -1

        val semaphore = Semaphore(48)
        val candidatePorts = listOf(6466, 8060, 8001, 3000, 1925, 55000, 8008)

        val candidateIps = (1..254)
            .filter { it != selfLastOctet }
            .map { octet ->
                async {
                    val ip = "$prefix.$octet"
                    semaphore.withPermit {
                        val hasAnyTvPort = candidatePorts.any { port -> isPortOpen(ip, port, 230) }
                        if (hasAnyTvPort) probeTvAtIp(ip) else null
                    }
                }
            }
            .awaitAll()
            .filterNotNull()

        candidateIps
    }

    private fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    private suspend fun discoverViaSsdp(): List<TvDevice> = coroutineScope {
        val hits = ConcurrentHashMap<String, SsdpHit>()
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("BitTvSsdpLock")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                soTimeout = 450
                bind(InetSocketAddress(0))
            }

            socket.use { sock ->
                val multicastGroup = InetAddress.getByName("239.255.255.250")
                val searchTargets = listOf(
                    "urn:roku-com:device:ecp:1",
                    "urn:dial-multiscreen-org:service:dial:1",
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "ssdp:all"
                )

                for (st in searchTargets) {
                    val query = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: 239.255.255.250:1900\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 2\r\n")
                        append("ST: $st\r\n")
                        append("\r\n")
                    }.toByteArray(Charsets.UTF_8)

                    runCatching {
                        sock.send(DatagramPacket(query, query.size, multicastGroup, 1900))
                    }
                }

                val buffer = ByteArray(4096)
                val endTime = System.currentTimeMillis() + 2600L
                while (System.currentTimeMillis() < endTime) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    val received = runCatching {
                        sock.receive(packet)
                        true
                    }.getOrDefault(false)

                    if (!received) continue
                    val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val headers = parseSsdpHeaders(raw)
                    val location = headers["location"] ?: continue
                    val st = headers["st"].orEmpty()
                    val usn = headers["usn"].orEmpty()
                    val server = headers["server"].orEmpty()
                    val sourceIp = packet.address?.hostAddress ?: continue
                    hits.putIfAbsent(location, SsdpHit(location, st, usn, server, sourceIp))
                }
            }
        } catch (_: Exception) {
            // Network or multicast unavailable
        } finally {
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
        }

        hits.values.map { hit ->
            async { parseSsdpLocation(hit) }
        }.awaitAll().filterNotNull()
    }

    private fun parseSsdpHeaders(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        raw.lineSequence().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun parseSsdpLocation(hit: SsdpHit): TvDevice? {
        val uri = runCatching { URI(hit.location) }.getOrNull()
        val host = uri?.host ?: hit.sourceIp
        val basePort = if (uri != null && uri.port > 0) uri.port else 80

        val xml = fetchText(hit.location) ?: return null
        val info = parseDeviceXml(xml)

        val combinedText = listOf(
            hit.st,
            hit.server,
            info.friendlyName,
            info.manufacturer,
            info.modelName,
            info.deviceType
        ).joinToString(" ").lowercase()

        val isNonTvDevice = combinedText.contains("internetgatewaydevice") ||
            combinedText.contains("wandevice") ||
            combinedText.contains("printer") ||
            combinedText.contains("nas") ||
            combinedText.contains("philips hue")

        if (isNonTvDevice) return null

        val isRelevantTvOrRenderer = combinedText.contains("tv") ||
            combinedText.contains("roku") ||
            combinedText.contains("samsung") ||
            combinedText.contains("lg") ||
            combinedText.contains("webos") ||
            combinedText.contains("sony") ||
            combinedText.contains("bravia") ||
            combinedText.contains("vios") ||
            combinedText.contains("atvio") ||
            combinedText.contains("ghia") ||
            combinedText.contains("speler") ||
            combinedText.contains("hisense") ||
            combinedText.contains("tcl") ||
            combinedText.contains("philips") ||
            combinedText.contains("xiaomi") ||
            combinedText.contains("jvc") ||
            combinedText.contains("daewoo") ||
            combinedText.contains("mediarenderer") ||
            combinedText.contains("dial") ||
            combinedText.contains("chromecast") ||
            combinedText.contains("android") ||
            combinedText.contains("shield") ||
            combinedText.contains("fire") ||
            info.renderingControlUrl != null

        if (!isRelevantTvOrRenderer) return null

        val hasAndroidTvPort = isPortOpen(host, 6466, 350)

        val protocol = when {
            combinedText.contains("roku") || basePort == 8060 -> TvProtocol.ROKU_ECP
            hasAndroidTvPort -> TvProtocol.ANDROID_TV
            combinedText.contains("samsung") -> {
                if (isPortOpen(host, 55000, 350) && !isPortOpen(host, 8001, 350)) {
                    TvProtocol.SAMSUNG_LEGACY
                } else {
                    TvProtocol.SAMSUNG_TIZEN
                }
            }
            combinedText.contains("webos") || combinedText.contains("lge") ||
                info.manufacturer.equals("LG Electronics", ignoreCase = true) -> TvProtocol.LG_WEBOS
            combinedText.contains("sony") || combinedText.contains("bravia") -> TvProtocol.SONY_BRAVIA
            combinedText.contains("philips") && isPortOpen(host, 1925, 350) -> TvProtocol.PHILIPS_JOINTSPACE
            info.renderingControlUrl != null || info.avTransportUrl != null -> TvProtocol.UPNP_DLNA
            combinedText.contains("dial") || basePort == 8008 -> TvProtocol.ANDROID_TV
            else -> TvProtocol.UPNP_DLNA
        }

        val port = when (protocol) {
            TvProtocol.ANDROID_TV -> 6466
            TvProtocol.ROKU_ECP -> 8060
            TvProtocol.SAMSUNG_TIZEN -> 8001
            TvProtocol.SAMSUNG_LEGACY -> 55000
            TvProtocol.LG_WEBOS -> 3000
            TvProtocol.SONY_BRAVIA -> 80
            TvProtocol.PHILIPS_JOINTSPACE -> 1925
            TvProtocol.UPNP_DLNA -> basePort
        }

        val resolvedRenderingControl = info.renderingControlUrl?.let { resolveRelativeUrl(hit.location, it) }
        val resolvedAvTransport = info.avTransportUrl?.let { resolveRelativeUrl(hit.location, it) }

        val cleanName = info.friendlyName.ifBlank {
            info.modelName.ifBlank { "${protocol.displayName} ($host)" }
        }

        return TvDevice(
            id = "${protocol.name}_$host",
            name = cleanName,
            ipAddress = host,
            port = port,
            protocol = protocol,
            manufacturer = info.manufacturer,
            modelName = info.modelName,
            controlUrl = resolvedRenderingControl,
            avTransportUrl = resolvedAvTransport
        )
    }

    private data class ParsedUpnpXml(
        val friendlyName: String = "",
        val manufacturer: String = "",
        val modelName: String = "",
        val deviceType: String = "",
        val renderingControlUrl: String? = null,
        val avTransportUrl: String? = null
    )

    private fun parseDeviceXml(xml: String): ParsedUpnpXml {
        var friendlyName = ""
        var manufacturer = ""
        var modelName = ""
        var deviceType = ""
        var renderingControlUrl: String? = null
        var avTransportUrl: String? = null

        runCatching {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xml))

            var currentTag = ""
            var currentServiceType = ""
            var currentControlUrl = ""
            var inService = false

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name?.lowercase().orEmpty()
                        if (currentTag == "service") {
                            inService = true
                            currentServiceType = ""
                            currentControlUrl = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            if (inService) {
                                when (currentTag) {
                                    "servicetype" -> currentServiceType = text
                                    "controlurl" -> currentControlUrl = text
                                }
                            } else {
                                when (currentTag) {
                                    "friendlyname" -> if (friendlyName.isEmpty()) friendlyName = text
                                    "manufacturer" -> if (manufacturer.isEmpty()) manufacturer = text
                                    "modelname" -> if (modelName.isEmpty()) modelName = text
                                    "devicetype" -> if (deviceType.isEmpty()) deviceType = text
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val endName = parser.name?.lowercase().orEmpty()
                        if (endName == "service" && inService) {
                            if (currentServiceType.contains("RenderingControl", ignoreCase = true) &&
                                currentControlUrl.isNotEmpty()
                            ) {
                                renderingControlUrl = currentControlUrl
                            } else if (currentServiceType.contains("AVTransport", ignoreCase = true) &&
                                currentControlUrl.isNotEmpty()
                            ) {
                                avTransportUrl = currentControlUrl
                            }
                            inService = false
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
        }
        return ParsedUpnpXml(
            friendlyName = friendlyName,
            manufacturer = manufacturer,
            modelName = modelName,
            deviceType = deviceType,
            renderingControlUrl = renderingControlUrl,
            avTransportUrl = avTransportUrl
        )
    }

    private suspend fun discoverViaNsd(): List<TvDevice> {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val discovered = ConcurrentHashMap<String, TvDevice>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()

        val serviceTypes = listOf(
            "_androidtvremote2._tcp." to TvProtocol.ANDROID_TV,
            "_googlecast._tcp." to TvProtocol.ANDROID_TV,
            "_samsung-remote._tcp." to TvProtocol.SAMSUNG_TIZEN
        )

        for ((serviceType, defaultProtocol) in serviceTypes) {
            val discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    runCatching {
                        nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val host = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                    resolved.hostAddresses.firstOrNull()?.hostAddress
                                } else {
                                    resolved.host?.hostAddress
                                } ?: return

                                val name = resolved.serviceName.ifBlank { "Smart TV ($host)" }
                                val protocol = if (name.contains("samsung", ignoreCase = true)) {
                                    TvProtocol.SAMSUNG_TIZEN
                                } else {
                                    defaultProtocol
                                }
                                val port = if (protocol == TvProtocol.ANDROID_TV) 6466
                                else if (resolved.port > 0) resolved.port
                                else protocol.defaultPort
                                val id = "${protocol.name}_$host"
                                discovered[id] = TvDevice(
                                    id = id,
                                    name = name,
                                    ipAddress = host,
                                    port = port,
                                    protocol = protocol
                                )
                            }
                        })
                    }
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }

            val started = runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                true
            }.getOrDefault(false)
            if (started) {
                listeners.add(discoveryListener)
            }
        }

        delay(2600L)

        for (listener in listeners) {
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }

        return discovered.values.toList()
    }

    private fun probeAndroidTv(ip: String): TvDevice? {
        if (!isPortOpen(ip, 6466, 700) && !isPortOpen(ip, 6467, 700)) return null
        val dialXml = fetchText("http://$ip:8008/ssdp/device-description.xml")
        val info = dialXml?.let { parseDeviceXml(it) }
        val name = info?.friendlyName?.ifBlank { info.modelName }?.takeIf { it.isNotBlank() }
            ?: "Android TV / VIOS ($ip)"
        return TvDevice(
            id = "${TvProtocol.ANDROID_TV.name}_$ip",
            name = name,
            ipAddress = ip,
            port = 6466,
            protocol = TvProtocol.ANDROID_TV,
            manufacturer = info?.manufacturer.orEmpty(),
            modelName = info?.modelName.orEmpty()
        )
    }

    private fun probeRoku(ip: String): TvDevice? {
        val xml = fetchText("http://$ip:8060/query/device-info") ?: return null
        if (!xml.contains("roku", ignoreCase = true) && !xml.contains("friendly-device-name", ignoreCase = true)) {
            return null
        }
        val name = extractSimpleTag(xml, "friendly-device-name")
            ?: extractSimpleTag(xml, "user-device-name")
            ?: "Roku TV ($ip)"
        val model = extractSimpleTag(xml, "model-name").orEmpty()
        val vendor = extractSimpleTag(xml, "vendor-name") ?: "Roku"
        return TvDevice(
            id = "${TvProtocol.ROKU_ECP.name}_$ip",
            name = name,
            ipAddress = ip,
            port = 8060,
            protocol = TvProtocol.ROKU_ECP,
            manufacturer = vendor,
            modelName = model
        )
    }

    private fun probeSamsung(ip: String): TvDevice? {
        val json = fetchText("http://$ip:8001/api/v2/") ?: return null
        if (!json.contains("device", ignoreCase = true) && !json.contains("samsung", ignoreCase = true)) {
            return null
        }
        val nameMatch = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.getOrNull(1)
        val modelMatch = Regex("\"modelName\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.getOrNull(1)
        return TvDevice(
            id = "${TvProtocol.SAMSUNG_TIZEN.name}_$ip",
            name = nameMatch ?: "Samsung Smart TV",
            ipAddress = ip,
            port = 8001,
            protocol = TvProtocol.SAMSUNG_TIZEN,
            manufacturer = "Samsung",
            modelName = modelMatch.orEmpty()
        )
    }

    private fun probeSamsungLegacy(ip: String): TvDevice? {
        if (!isPortOpen(ip, 55000, 600)) return null
        return TvDevice(
            id = "${TvProtocol.SAMSUNG_LEGACY.name}_$ip",
            name = "Samsung TV ($ip)",
            ipAddress = ip,
            port = 55000,
            protocol = TvProtocol.SAMSUNG_LEGACY,
            manufacturer = "Samsung"
        )
    }

    private fun probeSony(ip: String): TvDevice? {
        return runCatching {
            val body = """{"method":"getSystemInformation","id":1,"params":[],"version":"1.0"}"""
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("http://$ip/sony/system")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 401 && resp.code != 403) return@use null
                val raw = resp.body?.string().orEmpty()
                val model = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.getOrNull(1).orEmpty()
                TvDevice(
                    id = "${TvProtocol.SONY_BRAVIA.name}_$ip",
                    name = if (model.isNotBlank()) "Sony $model" else "Sony Bravia ($ip)",
                    ipAddress = ip,
                    port = 80,
                    protocol = TvProtocol.SONY_BRAVIA,
                    manufacturer = "Sony",
                    modelName = model
                )
            }
        }.getOrNull()
    }

    private fun probePhilips(ip: String): TvDevice? {
        val json = fetchText("http://$ip:1925/1/system") ?: fetchText("http://$ip:1925/6/system") ?: return null
        if (!json.contains("name", ignoreCase = true) && !json.contains("model", ignoreCase = true)) return null
        val nameMatch = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.getOrNull(1)
        return TvDevice(
            id = "${TvProtocol.PHILIPS_JOINTSPACE.name}_$ip",
            name = nameMatch ?: "Philips TV ($ip)",
            ipAddress = ip,
            port = 1925,
            protocol = TvProtocol.PHILIPS_JOINTSPACE,
            manufacturer = "Philips"
        )
    }

    private fun probeDialFallback(ip: String): TvDevice? {
        val xmlUrl = "http://$ip:8008/ssdp/device-description.xml"
        val xml = fetchText(xmlUrl) ?: return null
        val info = parseDeviceXml(xml)
        val hasAtvRemote = isPortOpen(ip, 6466, 500) || isPortOpen(ip, 6467, 500)
        return if (hasAtvRemote) {
            TvDevice(
                id = "${TvProtocol.ANDROID_TV.name}_$ip",
                name = info.friendlyName.ifBlank { "Android TV / VIOS ($ip)" },
                ipAddress = ip,
                port = 6466,
                protocol = TvProtocol.ANDROID_TV,
                manufacturer = info.manufacturer,
                modelName = info.modelName
            )
        } else {
            TvDevice(
                id = "${TvProtocol.UPNP_DLNA.name}_$ip",
                name = info.friendlyName.ifBlank { "Smart TV ($ip)" },
                ipAddress = ip,
                port = 8008,
                protocol = TvProtocol.UPNP_DLNA,
                manufacturer = info.manufacturer,
                modelName = info.modelName,
                controlUrl = info.renderingControlUrl?.let { resolveRelativeUrl(xmlUrl, it) },
                avTransportUrl = info.avTransportUrl?.let { resolveRelativeUrl(xmlUrl, it) }
            )
        }
    }

    private fun probeLgWebOs(ip: String): TvDevice? {
        if (!isPortOpen(ip, 3000, 700)) return null
        return TvDevice(
            id = "${TvProtocol.LG_WEBOS.name}_$ip",
            name = "LG webOS TV ($ip)",
            ipAddress = ip,
            port = 3000,
            protocol = TvProtocol.LG_WEBOS,
            manufacturer = "LG Electronics"
        )
    }

    private fun findLocalWifiIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return@runCatching addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun fetchText(url: String): String? {
        return runCatching {
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()
    }

    private fun extractSimpleTag(xml: String, tag: String): String? {
        val regex = Regex("<$tag>(.*?)</$tag>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun resolveRelativeUrl(baseUrl: String, relativeOrAbsolute: String): String {
        if (relativeOrAbsolute.startsWith("http://", ignoreCase = true) ||
            relativeOrAbsolute.startsWith("https://", ignoreCase = true)
        ) {
            return relativeOrAbsolute
        }
        return runCatching {
            URI(baseUrl).resolve(relativeOrAbsolute).toString()
        }.getOrDefault(relativeOrAbsolute)
    }

    private fun deduplicateDevices(list: List<TvDevice>): List<TvDevice> {
        val byIp = LinkedHashMap<String, TvDevice>()
        for (item in list) {
            val existing = byIp[item.ipAddress]
            if (existing == null) {
                byIp[item.ipAddress] = item
            } else {
                val itemPriority = protocolPriority(item.protocol)
                val existingPriority = protocolPriority(existing.protocol)
                if (itemPriority > existingPriority) {
                    byIp[item.ipAddress] = item.copy(
                        name = if (item.name.contains("(") && !existing.name.contains("(")) existing.name else item.name,
                        controlUrl = item.controlUrl ?: existing.controlUrl,
                        avTransportUrl = item.avTransportUrl ?: existing.avTransportUrl
                    )
                } else {
                    byIp[item.ipAddress] = existing.copy(
                        name = if (existing.name.contains("(") && !item.name.contains("(")) item.name else existing.name,
                        controlUrl = existing.controlUrl ?: item.controlUrl,
                        avTransportUrl = existing.avTransportUrl ?: item.avTransportUrl
                    )
                }
            }
        }
        return byIp.values.toList()
    }

    private fun protocolPriority(protocol: TvProtocol): Int = when (protocol) {
        TvProtocol.ROKU_ECP -> 8
        TvProtocol.SAMSUNG_TIZEN -> 7
        TvProtocol.LG_WEBOS -> 6
        TvProtocol.SONY_BRAVIA -> 5
        TvProtocol.PHILIPS_JOINTSPACE -> 4
        TvProtocol.ANDROID_TV -> 3
        TvProtocol.SAMSUNG_LEGACY -> 2
        TvProtocol.UPNP_DLNA -> 1
    }
}
