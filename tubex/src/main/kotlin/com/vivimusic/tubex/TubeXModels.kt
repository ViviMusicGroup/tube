/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class StreamQuality { HIGH, LOW, AUTO }

enum class IpVersion { AUTO, IPV4, IPV6 }

enum class PoTokenBinding { VIDEO_ID, VISITOR_DATA }

data class ContentHints(
    val isExplicit: Boolean? = null,
    val isKidsContent: Boolean? = null,
    val isLive: Boolean? = null,
    val isUploaded: Boolean? = null,
)

class StreamResolveException(
    message: String,
    val reason: Reason = Reason.UNKNOWN,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason { NETWORK, UNPLAYABLE, NO_FORMATS, UNKNOWN }
}

data class TubeXClient(
    val clientName: String,
    val clientVersion: String,
    val clientId: String,
    val userAgent: String,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: String? = null,
    val loginSupported: Boolean = false,
    val loginRequired: Boolean = false,
    val useSignatureTimestamp: Boolean = false,
    val isEmbedded: Boolean = false,
    val useWebPoTokens: Boolean = false,
    val requirePoToken: Boolean = false,
    val poTokenBinding: PoTokenBinding = PoTokenBinding.VIDEO_ID,
    val sendPoTokenInPlayerRequest: Boolean = false,
    val includeUserAgentInContext: Boolean = false,
    val apiOrigin: String = "https://www.youtube.com",
    val sendOriginHeaders: Boolean = false,
) {
    companion object {
        private const val UA_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        val WEB_REMIX = TubeXClient(
            clientName = "WEB_REMIX",
            clientVersion = "1.20260707.12.00",
            clientId = "67",
            userAgent = UA_WEB,
            loginSupported = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            poTokenBinding = PoTokenBinding.VIDEO_ID,
            sendPoTokenInPlayerRequest = false,
            apiOrigin = "https://music.youtube.com",
            sendOriginHeaders = true,
        )

        val ANDROID_VR_1_43_32 = TubeXClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.43.32",
            clientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)",
            osName = "Android",
            osVersion = "12",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
            includeUserAgentInContext = true,
            apiOrigin = "https://music.youtube.com",
        )

        val ANDROID_VR_1_61_48 = TubeXClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.61.48",
            clientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12; en_US; Oculus Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
            osName = "Android",
            osVersion = "12",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
            includeUserAgentInContext = true,
            apiOrigin = "https://music.youtube.com",
        )

        val ANDROID_VR_1_65_10 = TubeXClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            clientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12L",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
            includeUserAgentInContext = true,
            apiOrigin = "https://music.youtube.com",
        )

        val IOS = TubeXClient(
            clientName = "IOS",
            clientVersion = "21.26.4",
            clientId = "5",
            userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            includeUserAgentInContext = true,
        )

        val VISIONOS = TubeXClient(
            clientName = "VISIONOS",
            clientVersion = "1.02",
            clientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            osName = "visionOS",
            osVersion = "26.5.23O471",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            apiOrigin = "https://music.youtube.com",
        )

        val TVHTML5 = TubeXClient(
            clientName = "TVHTML5",
            clientVersion = "7.20260707.07.00",
            clientId = "7",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            loginSupported = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            includeUserAgentInContext = true,
            sendOriginHeaders = true,
        )

        val TVHTML5_SIMPLY = TubeXClient(
            clientName = "TVHTML5_SIMPLY",
            clientVersion = "1.0",
            clientId = "75",
            userAgent = TVHTML5.userAgent,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            requirePoToken = true,
            poTokenBinding = PoTokenBinding.VISITOR_DATA,
            sendPoTokenInPlayerRequest = true,
            apiOrigin = "https://music.youtube.com",
            sendOriginHeaders = true,
        )

        val WEB_CREATOR = TubeXClient(
            clientName = "WEB_CREATOR",
            clientVersion = "1.20260708.06.00",
            clientId = "62",
            userAgent = UA_WEB,
            loginSupported = true,
            loginRequired = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            sendOriginHeaders = true,
        )

        fun resolveClients(hints: ContentHints): List<TubeXClient> = when {
            hints.isUploaded == true -> listOf(TVHTML5, WEB_REMIX, WEB_CREATOR, IOS)
            hints.isLive == true -> listOf(ANDROID_VR_1_65_10, ANDROID_VR_1_61_48, TVHTML5, WEB_REMIX, WEB_CREATOR, TVHTML5_SIMPLY, IOS, VISIONOS)
            hints.isKidsContent == true -> listOf(WEB_REMIX, TVHTML5, WEB_CREATOR, TVHTML5_SIMPLY, ANDROID_VR_1_65_10, IOS, VISIONOS)
            hints.isExplicit == true -> listOf(TVHTML5, WEB_REMIX, TVHTML5_SIMPLY, IOS, ANDROID_VR_1_65_10, VISIONOS)
            else -> listOf(ANDROID_VR_1_65_10, ANDROID_VR_1_61_48, ANDROID_VR_1_43_32, WEB_REMIX, TVHTML5, TVHTML5_SIMPLY, IOS, VISIONOS)
        }
    }
}

@Serializable
data class TubeXPlayerResponse(
    val playabilityStatus: PlayabilityStatus,
    val playerConfig: PlayerConfig? = null,
    val streamingData: StreamingData? = null,
    val videoDetails: VideoDetails? = null,
    @SerialName("playbackTracking")
    val playbackTracking: PlaybackTracking? = null,
) {
    @Serializable
    data class PlayabilityStatus(
        val status: String,
        val reason: String? = null,
    )

    @Serializable
    data class PlayerConfig(
        val audioConfig: AudioConfig? = null,
    ) {
        @Serializable
        data class AudioConfig(
            val loudnessDb: Double? = null,
            val perceptualLoudnessDb: Double? = null,
        )
    }

    @Serializable
    data class StreamingData(
        val formats: List<Format>? = null,
        val adaptiveFormats: List<Format> = emptyList(),
        val expiresInSeconds: Int = 300,
    ) {
        @Serializable
        data class Format(
            val itag: Int,
            val url: String? = null,
            val mimeType: String = "",
            val bitrate: Int = 0,
            val width: Int? = null,
            val height: Int? = null,
            val contentLength: Long? = null,
            val quality: String = "",
            val fps: Int? = null,
            val qualityLabel: String? = null,
            val averageBitrate: Int? = null,
            val audioQuality: String? = null,
            val approxDurationMs: String? = null,
            val audioSampleRate: Int? = null,
            val audioChannels: Int? = null,
            val loudnessDb: Double? = null,
            val lastModified: Long? = null,
            val signatureCipher: String? = null,
            val cipher: String? = null,
            val audioTrack: AudioTrack? = null,
        ) {
            val isAudio: Boolean get() = width == null
            val isOriginal: Boolean get() = audioTrack?.isAutoDubbed == null

            @Serializable
            data class AudioTrack(
                val displayName: String? = null,
                val id: String? = null,
                val audioIsDefault: Boolean? = null,
                val isAutoDubbed: Boolean? = null,
            )
        }
    }

    @Serializable
    data class VideoDetails(
        val videoId: String,
        val title: String? = null,
        val author: String? = null,
        val channelId: String = "",
        val lengthSeconds: String = "",
        val musicVideoType: String? = null,
        val viewCount: String? = null,
        val thumbnail: Thumbnails? = null,
    ) {
        @Serializable
        data class Thumbnails(val thumbnails: List<Thumbnail> = emptyList())

        @Serializable
        data class Thumbnail(val url: String, val width: Int = 0, val height: Int = 0)
    }

    @Serializable
    data class PlaybackTracking(
        @SerialName("videostatsPlaybackUrl")
        val videostatsPlaybackUrl: UrlHolder? = null,
        @SerialName("videostatsWatchtimeUrl")
        val videostatsWatchtimeUrl: UrlHolder? = null,
    ) {
        @Serializable
        data class UrlHolder(@SerialName("baseUrl") val baseUrl: String? = null)
    }
}
