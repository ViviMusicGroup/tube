/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex

import android.content.Context
import android.net.ConnectivityManager
import com.vivimusic.tubex.cipher.CipherDeobfuscator
import com.vivimusic.tubex.cipher.EjsCipherSolver
import com.vivimusic.tubex.cipher.PlayerConfigStore
import com.vivimusic.tubex.cipher.PlayerJsFetcher
import com.vivimusic.tubex.potoken.PoTokenGenerator
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.IOException
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Standalone YouTube stream extraction engine for ViviMusic, backed by vivi-playerx. */
object TubeX {
    val VERSION: String = BuildConfig.TUBEX_VERSION
    private const val TAG = "TubeX"
    private const val STREAM_CLIENT_FAILURE_TTL_MS = 5 * 60 * 1000L
    private const val DEFAULT_STREAM_TTL_SECONDS = 5 * 60
    private const val POTOKEN_WARMUP_VIDEO_ID = "jNQXAC9IVRw"

    @Volatile var cookie: String? = null
    @Volatile var visitorData: String? = null
    @Volatile var dataSyncId: String? = null
    @Volatile var gl: String = "US"
    @Volatile var hl: String = "en"
    @Volatile var proxy: Proxy? = null
    @Volatile var proxyAuth: String? = null
    @Volatile var ipVersion: IpVersion = IpVersion.AUTO
    @Volatile var isDebug: Boolean = false
    @Volatile var disabledStreamClients: Set<String> = emptySet()

    @Volatile
    private var applicationContext: Context? = null
    private val streamClientFailures = ConcurrentHashMap<String, FailedStreamClients>()

    private data class FailedStreamClients(
        val clientNames: Set<String>,
        val failedAtMs: Long,
    )

    private val poTokenGenerator: PoTokenGenerator by lazy {
        PoTokenGenerator(requireNotNull(applicationContext) { "TubeX is not initialized" })
    }

    @Synchronized
    fun initialize(context: Context) {
        if (applicationContext == null) {
            val appCtx = context.applicationContext
            applicationContext = appCtx
            CipherDeobfuscator.initialize(appCtx)
        }
    }

    suspend fun prewarm() {
        val vd = visitorData
        if (!vd.isNullOrBlank()) {
            poTokenGenerator.getWebClientPoToken(POTOKEN_WARMUP_VIDEO_ID, vd)
        }
    }

    suspend fun resolveStream(
        videoId: String,
        playlistId: String? = null,
        quality: StreamQuality = StreamQuality.AUTO,
        connectivityManager: ConnectivityManager,
        contentHints: ContentHints = ContentHints(),
    ): Result<PlaybackData> =
        try {
            val isLoggedIn = !cookie.isNullOrBlank()
            val failedClients = failedStreamClients(videoId)
            val isMetered = connectivityManager.isActiveNetworkMetered
            val hints = contentHints.copy(
                isUploaded = contentHints.isUploaded == true ||
                    playlistId == "MLPT" ||
                    playlistId?.contains("MLPT") == true,
            )

            var playbackData: PlaybackData? = null

            if (quality != StreamQuality.LOW && isLoggedIn && "WEB_REMIX" !in failedClients) {
                try {
                    val candidate = extractFromClients(
                        videoId = videoId,
                        playlistId = playlistId,
                        clients = listOf(TubeXClient.WEB_REMIX).filterNot { it.clientName in disabledStreamClients },
                        quality = StreamQuality.HIGH,
                        isMetered = isMetered,
                        preferHighestAudio = true,
                    )
                    if (candidate.format.itag == 141 || candidate.format.bitrate >= 250_000) {
                        playbackData = candidate
                    } else {
                        markStreamClientFailed(videoId, "WEB_REMIX")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).w(e, "WEB_REMIX extraction failed for $videoId; falling back")
                    markStreamClientFailed(videoId, "WEB_REMIX")
                }
            }

            if (playbackData == null) {
                val excluded = failedStreamClients(videoId) + disabledStreamClients + "WEB_REMIX"
                val clients = TubeXClient.resolveClients(hints).filter { client ->
                    client.clientName !in excluded && !(client.loginRequired && !isLoggedIn)
                }
                playbackData = extractFromClients(
                    videoId = videoId,
                    playlistId = playlistId,
                    clients = clients,
                    quality = quality,
                    isMetered = isMetered,
                )
            }

            Result.success(playbackData)
        } catch (error: CancellationException) {
            throw error
        } catch (error: StreamResolveException) {
            val cause = error.cause
            Result.failure(if (error.reason == StreamResolveException.Reason.NETWORK && cause != null) cause else error)
        } catch (error: Exception) {
            Result.failure(error)
        }

    private suspend fun extractFromClients(
        videoId: String,
        playlistId: String?,
        clients: List<TubeXClient>,
        quality: StreamQuality,
        isMetered: Boolean,
        preferHighestAudio: Boolean = false,
    ): PlaybackData {
        if (clients.isEmpty()) {
            throw StreamResolveException("No eligible clients for $videoId", StreamResolveException.Reason.UNPLAYABLE)
        }

        var lastError: Throwable? = null
        var lastReason = StreamResolveException.Reason.UNKNOWN

        for (client in clients) {
            try {
                val sts = if (client.useSignatureTimestamp) CipherDeobfuscator.signatureTimestamp() else null
                val poToken = if (client.useWebPoTokens) {
                    visitorData?.takeIf { it.isNotBlank() }?.let { vd ->
                        poTokenGenerator.getWebClientPoToken(videoId, vd)
                    }
                } else {
                    null
                }
                if (client.requirePoToken && poToken?.playerRequestPoToken.isNullOrBlank()) continue

                val response = TubeXHttpClient.fetchPlayer(
                    client = client,
                    videoId = videoId,
                    playlistId = playlistId,
                    signatureTimestamp = sts,
                    poToken = poToken?.playerRequestPoToken,
                )

                if (response.playabilityStatus.status != "OK") {
                    lastReason = StreamResolveException.Reason.UNPLAYABLE
                    lastError = IllegalStateException("${client.clientName}: ${response.playabilityStatus.status}")
                    continue
                }

                val format = selectAudioFormat(response.streamingData, quality, isMetered, preferHighestAudio)
                if (format == null) {
                    lastReason = StreamResolveException.Reason.NO_FORMATS
                    lastError = IllegalStateException("${client.clientName}: no audio formats")
                    continue
                }

                val rawUrl = format.url?.takeIf { it.isNotBlank() }
                    ?: (format.signatureCipher ?: format.cipher)?.let {
                        CipherDeobfuscator.deobfuscateStreamUrl(it, videoId)
                    }
                if (rawUrl.isNullOrBlank()) {
                    lastReason = StreamResolveException.Reason.NO_FORMATS
                    lastError = IllegalStateException("${client.clientName}: could not resolve URL")
                    continue
                }

                var finalUrl = if (client.useSignatureTimestamp || client.useWebPoTokens) {
                    CipherDeobfuscator.transformNParamInUrl(rawUrl)
                } else {
                    rawUrl
                }
                val streamingPot = poToken?.streamingDataPoToken
                if (client.useWebPoTokens && !streamingPot.isNullOrBlank() && "pot=" !in finalUrl) {
                    val sep = if ('?' in finalUrl) '&' else '?'
                    finalUrl = "$finalUrl${sep}pot=${URLEncoder.encode(streamingPot, "UTF-8")}"
                }

                return PlaybackData(
                    audioConfig = response.playerConfig?.audioConfig,
                    videoDetails = response.videoDetails,
                    playbackTracking = response.playbackTracking,
                    format = format,
                    streamUrl = finalUrl,
                    streamExpiresInSeconds = response.streamingData?.expiresInSeconds ?: DEFAULT_STREAM_TTL_SECONDS,
                    streamClient = client.clientName,
                    streamHeaders = mapOf("User-Agent" to client.userAgent),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastReason = StreamResolveException.Reason.NETWORK
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }

        throw StreamResolveException(
            message = lastError?.message ?: "All clients failed for $videoId",
            reason = lastReason,
            cause = lastError,
        )
    }

    private fun selectAudioFormat(
        streamingData: TubeXPlayerResponse.StreamingData?,
        quality: StreamQuality,
        isMetered: Boolean,
        preferHighestAudio: Boolean,
    ): TubeXPlayerResponse.StreamingData.Format? {
        if (streamingData == null) return null
        val audioFormats = streamingData.adaptiveFormats.filter { it.isAudio && hasPlayableSource(it) }
            .ifEmpty { streamingData.formats.orEmpty().filter { it.isAudio && hasPlayableSource(it) } }
        if (audioFormats.isEmpty()) return null

        val formats = audioFormats.filter { it.isOriginal }.ifEmpty { audioFormats }
        if (preferHighestAudio) {
            return formats.firstOrNull { it.itag == 141 } ?: formats.maxByOrNull { it.bitrate }
        }
        return when (quality) {
            StreamQuality.LOW -> formats.minByOrNull { it.bitrate }
            StreamQuality.HIGH -> formats.maxByOrNull { it.bitrate }
            StreamQuality.AUTO -> if (isMetered) {
                formats.filter { it.bitrate <= 160_000 }.maxByOrNull { it.bitrate } ?: formats.minByOrNull { it.bitrate }
            } else {
                formats.maxByOrNull { it.bitrate }
            }
        }
    }

    private fun hasPlayableSource(format: TubeXPlayerResponse.StreamingData.Format): Boolean =
        !format.url.isNullOrBlank() || !format.signatureCipher.isNullOrBlank() || !format.cipher.isNullOrBlank()

    fun markStreamClientFailed(videoId: String, clientName: String, nowMs: Long = System.currentTimeMillis()) {
        streamClientFailures.compute(videoId) { _, failures ->
            FailedStreamClients(failures?.clientNames.orEmpty() + clientName, nowMs)
        }
    }

    fun clearStreamClientFailures() {
        streamClientFailures.clear()
    }

    suspend fun refreshAfterStreamRejection(): Boolean {
        com.vivimusic.tubex.extraction.InnerTubeExtractor.clearStreamCache()
        PlayerJsFetcher.invalidateCache()
        EjsCipherSolver.close()
        return PlayerConfigStore.triggerUpdate()
    }

    fun failedStreamClients(videoId: String, nowMs: Long = System.currentTimeMillis()): Set<String> {
        val failures = streamClientFailures[videoId] ?: return emptySet()
        if ((nowMs - failures.failedAtMs) !in 0 until STREAM_CLIENT_FAILURE_TTL_MS) {
            streamClientFailures.remove(videoId, failures)
            return emptySet()
        }
        return failures.clientNames
    }

    data class PlaybackData(
        val audioConfig: TubeXPlayerResponse.PlayerConfig.AudioConfig?,
        val videoDetails: TubeXPlayerResponse.VideoDetails?,
        val playbackTracking: TubeXPlayerResponse.PlaybackTracking?,
        val format: TubeXPlayerResponse.StreamingData.Format,
        val streamUrl: String,
        val streamExpiresInSeconds: Int,
        val streamClient: String,
        val streamHeaders: Map<String, String>,
    )
}
