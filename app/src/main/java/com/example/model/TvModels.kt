package com.example.model

import com.squareup.moshi.JsonClass

enum class TvProtocol(
    val displayName: String,
    val defaultPort: Int,
    val subtitle: String
) {
    ANDROID_TV("Android TV / VIOS / Google TV", 6466, "Protocolo nativo Wi-Fi con código PIN"),
    ROKU_ECP("Roku / TCL / Hisense", 8060, "Protocolo ECP por Wi-Fi"),
    SAMSUNG_TIZEN("Samsung Smart TV (2016+)", 8001, "WebSocket Tizen LAN"),
    SAMSUNG_LEGACY("Samsung Clásica (pre-2016)", 55000, "Socket TCP puerto 55000"),
    LG_WEBOS("LG webOS", 3000, "Protocolo SSAP webOS"),
    SONY_BRAVIA("Sony Bravia", 80, "IRCC-IP sobre HTTP"),
    PHILIPS_JOINTSPACE("Philips Smart TV", 1925, "JointSpace HTTP API"),
    UPNP_DLNA("UPnP / DLNA Universal", 0, "Volumen y reproducción multimedia")
}

enum class RemoteCommand {
    POWER,
    VOLUME_UP,
    VOLUME_DOWN,
    MUTE,
    CHANNEL_UP,
    CHANNEL_DOWN,
    DPAD_UP,
    DPAD_DOWN,
    DPAD_LEFT,
    DPAD_RIGHT,
    DPAD_OK,
    BACK,
    HOME,
    MENU,
    INPUT,
    PLAY_PAUSE,
    REWIND,
    FAST_FORWARD,
    STOP,
    NUM_0,
    NUM_1,
    NUM_2,
    NUM_3,
    NUM_4,
    NUM_5,
    NUM_6,
    NUM_7,
    NUM_8,
    NUM_9,
    NUM_DASH,
    NUM_ENTER
}

enum class TvAppShortcut(
    val label: String,
    val rokuKeyOrId: String?,
    val dialAppName: String?,
    val webOsAppId: String?,
    val androidDeepLink: String?,
    val isInputSource: Boolean = false
) {
    NETFLIX("Netflix", "12", "Netflix", "netflix", "https://www.netflix.com"),
    YOUTUBE("YouTube", "837", "YouTube", "youtube.leanback.v4", "https://www.youtube.com"),
    PRIME("Prime Video", "13", "AmazonInstantVideo", "amazon", "https://app.primevideo.com"),
    DISNEY("Disney+", "291097", "DisneyPlus", "com.disney.disneyplus-prod", "https://www.disneyplus.com"),
    HDMI_1("HDMI 1", "InputHDMI1", null, "com.webos.app.hdmi1", null, isInputSource = true),
    HDMI_2("HDMI 2", "InputHDMI2", null, "com.webos.app.hdmi2", null, isInputSource = true)
}

@JsonClass(generateAdapter = true)
data class TvDevice(
    val id: String,
    val name: String,
    val ipAddress: String,
    val port: Int,
    val protocol: TvProtocol,
    val manufacturer: String = "",
    val modelName: String = "",
    val authToken: String? = null,
    val controlUrl: String? = null,
    val avTransportUrl: String? = null,
    val isSaved: Boolean = false,
    val lastSeenMillis: Long = System.currentTimeMillis()
)

@JsonClass(generateAdapter = true)
data class BitPreferences(
    val hapticEnabled: Boolean = true,
    val darkMode: Boolean = true,
    val amoledBlack: Boolean = false,
    val keepScreenOn: Boolean = true,
    val lastSelectedTvId: String? = null
)

sealed class CommandResult {
    data class Success(val message: String? = null) : CommandResult()
    data class NeedsPairing(val instruction: String) : CommandResult()
    data class NeedsPinPairing(val device: TvDevice, val instruction: String) : CommandResult()
    data class Error(val reason: String) : CommandResult()
}
