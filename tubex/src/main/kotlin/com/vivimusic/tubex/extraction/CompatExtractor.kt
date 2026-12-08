/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex.extraction

import androidx.collection.LruCache
import com.vivimusic.tubex.ContentHints as CoreContentHints
import com.vivimusic.tubex.InnerTube
import com.vivimusic.tubex.InnerTubeLogger
import com.vivimusic.tubex.StreamQuality
import com.vivimusic.tubex.StreamResolveException as CoreStreamResolveException
import com.vivimusic.tubex.TubeX
import com.vivimusic.tubex.TubeXClient
import com.vivimusic.tubex.TubeXHttpClient
import com.vivimusic.tubex.TubeXPlayerResponse
import com.vivimusic.tubex.cipher.CipherDeobfuscator
import com.vivimusic.tubex.cipher.RemotePlayerConfigStore
import com.vivimusic.tubex.cipher.YouTubeCipherService
import com.vivimusic.tubex.extraction.strategy.ClientHealthTracker
import com.vivimusic.tubex.extraction.strategy.PoTokenProviderKind
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.URLEncoder
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant

enum class AudioQuality { HIGH, LOW, AUTO }

data class ContentHints(
    val isKidsContent: Boolean? = null,
    val isExplicit: Boolean? = null,
    val isLive: Boolean? = null,
    val isUploaded: Boolean? = null,
    val playbackClientOverrideId: String? = null,
    val allowHls: Boolean = false,
    val allowSabr: Boolean = false,
    val allowBoundedRange: Boolean = true,
    val isPremium: Boolean = false,
) {
    fun withStreamCapabilities(
        allowHls: Boolean = this.allowHls,
        allowSabr: Boolean = this.allowSabr,
        allowBoundedRange: Boolean = this.allowBoundedRange,
    ) = copy(allowHls = allowHls, allowSabr = allowSabr, allowBoundedRange = allowBoundedRange)

    fun withPremium(isPremium: Boolean) = copy(isPremium = isPremium)
}

data class PoTokenResult(
    val playerRequestToken: String?,
    val streamingDataToken: String?,
    val visitorData: String,
)

data class TokenProviderCapabilities(
    val providers: Set<PoTokenProviderKind>,
    val usesWebView: Boolean,
)

interface TokenProvider {
    val capabilities: TokenProviderCapabilities
    suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult?
    suspend fun prewarm(cookie: String?)
    suspend fun close()
}

class StreamResolveException(
    message: String,
    val reason: Reason = Reason.UNKNOWN,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason { NETWORK, UNPLAYABLE, NO_FORMATS, UNKNOWN }
}

data class ExtractedStream(
    val videoId: String,
    val itag: Int,
    val audioUrl: String,
    val mimeType: String?,
    val codecs: String?,
    val bitrate: Int?,
    val sampleRate: Int?,
    val contentLengthBytes: Long?,
    val loudnessDb: Double?,
    val perceptualLoudnessDb: Double?,
    val clientName: String,
    val headers: Map<String, String>,
    val expiresAt: Instant?,
    val mediaMetadata: MediaMetadata?,
    val playbackTracking: PlaybackTracking?,
    val requireBoundedRange: Boolean = false,
    val rangeChunkSizeBytes: Long = 0L,
    val useRangeChunks: Boolean = false,
    val sabrBootstrap: Any? = null,
) {
    data class MediaMetadata(
        val title: String?,
        val author: String?,
        val channelId: String?,
        val durationSeconds: Long?,
        val musicVideoType: String?,
        val viewCount: String?,
        val thumbnails: List<Thumbnail>,
    ) {
        data class Thumbnail(val url: String, val width: Int, val height: Int)
    }

    data class PlaybackTracking(
        val playbackUrl: String?,
        val watchtimeUrl: String?,
    )
}

class YtConfigParserImpl(
    val httpClient: HttpClient,
    val innerTube: InnerTube,
    val remoteStore: RemotePlayerConfigStore,
    val logger: InnerTubeLogger,
)

private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"

fun generateClientPlaybackNonce(): String =
    (1..16).map { CPN_ALPHABET[Random.nextInt(CPN_ALPHABET.length)] }.joinToString("")

class InnerTubeExtractor(
    private val configParser: YtConfigParserImpl,
    private val cipherService: YouTubeCipherService,
    private val innerTube: InnerTube,
    private val tokenProvider: TokenProvider,
    private val logger: InnerTubeLogger,
) {
    suspend fun prewarm(): Unit = coroutineScope {
        launch { runCatching { CipherDeobfuscator.signatureTimestamp() } }
        launch { runCatching { CipherDeobfuscator.prewarm() } }
        launch { runCatching { tokenProvider.prewarm(innerTube.cookie) } }
    }

    companion object {
        private val N_PARAM_REGEX = Regex("(?:[?&]|%26)n(?:=|%3[dD])", RegexOption.IGNORE_CASE)
        private val healthTracker = ClientHealthTracker()
        private val streamCache = LruCache<String, ExtractedStream>(20)

        internal fun clearStreamCache() {
            streamCache.evictAll()
        }
    }

    suspend fun extract(
        videoId: String,
        hints: ContentHints = ContentHints(),
        excludedClients: Set<String> = emptySet(),
        audioQuality: AudioQuality = AudioQuality.AUTO,
        clientPlaybackNonce: String = generateClientPlaybackNonce(),
    ): ExtractedStream? {
        val isLoggedIn = !innerTube.cookie.isNullOrBlank()
        healthTracker.syncSession(innerTube.cookie, innerTube.visitorData)

        val cacheKey = "$videoId|${audioQuality.name}|${hints.isPremium}|${hints.playbackClientOverrideId.orEmpty()}|${hints.allowBoundedRange}"
        streamCache.get(cacheKey)?.let { cached ->
            val remainingMs = (cached.expiresAt?.toEpochMilliseconds() ?: 0L) - System.currentTimeMillis()
            if (remainingMs > 60_000L && cached.clientName !in excludedClients) {
                return cached
            }
            streamCache.remove(cacheKey)
        }

        val coreHints = CoreContentHints(
            isExplicit = hints.isExplicit,
            isKidsContent = hints.isKidsContent,
            isLive = hints.isLive,
            isUploaded = hints.isUploaded,
        )

        val candidates = if (hints.playbackClientOverrideId == "WEB_REMIX") {
            listOf(TubeXClient.WEB_REMIX)
        } else {
            TubeXClient.resolveClients(coreHints)
        }.filter { client ->
            client.clientName !in excludedClients && !(client.loginRequired && !isLoggedIn)
        }

        if (candidates.isEmpty()) {
            throw StreamResolveException("No eligible clients for $videoId", StreamResolveException.Reason.UNPLAYABLE)
        }

        val activeCandidates = healthTracker.orderCandidates(candidates)

        var lastError: Throwable? = null
        var lastReason = StreamResolveException.Reason.UNKNOWN
        var unverifiedFallback: ExtractedStream? = null

        for (client in activeCandidates) {
            try {
                val (response, poToken) = coroutineScope {
                    val poTokenDeferred = if (client.useWebPoTokens && !client.sendPoTokenInPlayerRequest) {
                        async {
                            withTimeoutOrNull(4000L) {
                                tokenProvider.getPoToken(
                                    videoId = videoId,
                                    visitorData = innerTube.visitorData.orEmpty(),
                                    cookie = innerTube.cookie,
                                )
                            }
                        }
                    } else {
                        null
                    }

                    val playerPoToken = if (client.useWebPoTokens && client.sendPoTokenInPlayerRequest) {
                        withTimeoutOrNull(4000L) {
                            tokenProvider.getPoToken(
                                videoId = videoId,
                                visitorData = innerTube.visitorData.orEmpty(),
                                cookie = innerTube.cookie,
                            )
                        }
                    } else {
                        null
                    }

                    if (client.requirePoToken && client.sendPoTokenInPlayerRequest && playerPoToken?.playerRequestToken.isNullOrBlank()) {
                        poTokenDeferred?.cancel()
                        return@coroutineScope null to null
                    }

                    val sts = if (client.useSignatureTimestamp) CipherDeobfuscator.signatureTimestamp() else null
                    val playerResponse = TubeXHttpClient.fetchPlayer(
                        client = client,
                        videoId = videoId,
                        playlistId = null,
                        signatureTimestamp = sts,
                        poToken = playerPoToken?.playerRequestToken,
                    )
                    val resolvedPoToken = playerPoToken ?: poTokenDeferred?.await()
                    playerResponse to resolvedPoToken
                }

                if (response == null) continue

                if (response.playabilityStatus.status != "OK") {
                    lastReason = StreamResolveException.Reason.UNPLAYABLE
                    val status = response.playabilityStatus.status
                    val reason = response.playabilityStatus.reason.orEmpty()
                    val msg = "${client.clientName}: $status ($reason)"
                    timber.log.Timber.tag("TubeX").w("Client rejected for $videoId -> $msg")
                    if (status == "LOGIN_REQUIRED" ||
                        reason.contains("not a bot", ignoreCase = true) ||
                        reason.contains("Sign in to confirm", ignoreCase = true)
                    ) {
                        healthTracker.recordBotRejection(client)
                    } else {
                        healthTracker.recordFailure(client)
                    }
                    lastError = IllegalStateException(msg)
                    continue
                }

                val format = selectFormat(response.streamingData, audioQuality, hints.isPremium)
                if (format == null) {
                    lastReason = StreamResolveException.Reason.NO_FORMATS
                    healthTracker.recordFailure(client)
                    lastError = IllegalStateException("${client.clientName}: no audio formats")
                    continue
                }

                val rawUrl = format.url?.takeIf { it.isNotBlank() }
                    ?: (format.signatureCipher ?: format.cipher)?.let {
                        CipherDeobfuscator.deobfuscateStreamUrl(it, videoId)
                    }
                if (rawUrl.isNullOrBlank()) {
                    lastReason = StreamResolveException.Reason.NO_FORMATS
                    healthTracker.recordFailure(client)
                    lastError = IllegalStateException("${client.clientName}: could not resolve URL")
                    continue
                }

                var finalUrl = if (client.useSignatureTimestamp || client.useWebPoTokens || N_PARAM_REGEX.containsMatchIn(rawUrl)) {
                    CipherDeobfuscator.transformNParamInUrl(rawUrl)
                } else {
                    rawUrl
                }
                val streamingPot = poToken?.streamingDataToken
                if (client.useWebPoTokens && !streamingPot.isNullOrBlank() && "pot=" !in finalUrl) {
                    val sep = if ('?' in finalUrl) '&' else '?'
                    finalUrl = "$finalUrl${sep}pot=${URLEncoder.encode(streamingPot, "UTF-8")}"
                }

                val stream = response.toExtractedStream(videoId, format, finalUrl, client, hints.allowBoundedRange)
                if (client.clientName == "TVHTML5_SIMPLY" ||
                    healthTracker.isProvenHealthy(client) ||
                    TubeXHttpClient.probeStreamUrl(finalUrl, client.userAgent, format.contentLength)
                ) {
                    healthTracker.recordSuccess(client)
                    streamCache.put(cacheKey, stream)
                    return stream
                }

                timber.log.Timber.tag("TubeX").w("Stream URL probe failed for $videoId (${client.clientName}), trying next client")
                healthTracker.recordProbeFailure(client)
                if (unverifiedFallback == null) unverifiedFallback = stream
                continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastReason = StreamResolveException.Reason.NETWORK
                lastError = e
                healthTracker.recordFailure(client)
                timber.log.Timber.tag("TubeX").w("Client IO error for $videoId (${client.clientName}): ${e.message}")
            } catch (e: CoreStreamResolveException) {
                lastError = e
                healthTracker.recordFailure(client)
                timber.log.Timber.tag("TubeX").w("Client resolve error for $videoId (${client.clientName}): ${e.message}")
            } catch (e: Exception) {
                lastError = e
                healthTracker.recordFailure(client)
                timber.log.Timber.tag("TubeX").w("Client exception for $videoId (${client.clientName}): ${e.message}")
            }
        }

        if (unverifiedFallback != null) {
            return unverifiedFallback
        }

        throw StreamResolveException(
            message = lastError?.message ?: "All clients failed for $videoId",
            reason = lastReason,
            cause = lastError,
        )
    }

    private fun selectFormat(
        streamingData: TubeXPlayerResponse.StreamingData?,
        audioQuality: AudioQuality,
        preferHighest: Boolean,
    ): TubeXPlayerResponse.StreamingData.Format? {
        if (streamingData == null) return null
        val validFormats = streamingData.adaptiveFormats.filter {
            it.isAudio &&
                it.mimeType.startsWith("audio/", ignoreCase = true) &&
                (!it.url.isNullOrBlank() || !it.signatureCipher.isNullOrBlank() || !it.cipher.isNullOrBlank())
        }
        if (validFormats.isEmpty()) return null
        val formats = validFormats.filter { it.audioTrack?.audioIsDefault == true }
            .ifEmpty { validFormats.filter { it.isOriginal } }
            .ifEmpty { validFormats }

        if (preferHighest) {
            return formats.firstOrNull { it.itag == 141 } ?: formats.maxByOrNull(::audioFormatScore)
        }
        return when (audioQuality) {
            AudioQuality.LOW -> {
                formats.filter { it.mimeType.contains("audio/mp4", ignoreCase = true) }.minByOrNull { it.bitrate }
                    ?: formats.minByOrNull { it.bitrate }
            }
            AudioQuality.AUTO -> {
                formats.filter { it.mimeType.contains("audio/webm", ignoreCase = true) }.maxByOrNull(::audioFormatScore)
                    ?: formats.maxByOrNull(::audioFormatScore)
            }
            AudioQuality.HIGH -> formats.maxByOrNull(::audioFormatScore)
        }
    }

    private fun audioFormatScore(format: TubeXPlayerResponse.StreamingData.Format): Long {
        val codecRank = when {
            format.mimeType.contains("audio/webm", ignoreCase = true) -> 100
            format.mimeType.contains("audio/mp4", ignoreCase = true) -> 50
            else -> 0
        }
        val channelBonus = when (format.audioChannels) {
            2 -> 50_000
            1 -> 0
            else -> 25_000
        }
        return codecRank * 1_000_000L +
            channelBonus +
            format.bitrate.toLong() +
            (format.audioSampleRate ?: 0).coerceIn(0, 48_000) / 10
    }

    private fun TubeXPlayerResponse.toExtractedStream(
        videoId: String,
        format: TubeXPlayerResponse.StreamingData.Format,
        audioUrl: String,
        client: TubeXClient,
        allowBoundedRange: Boolean,
    ): ExtractedStream {
        val mimeBase = format.mimeType.substringBefore(";").trim().ifBlank { null }
        val codecs = Regex("""codecs="([^"]+)"""").find(format.mimeType)?.groupValues?.getOrNull(1)
        val ttlSeconds = streamingData?.expiresInSeconds?.toLong() ?: 300L
        return ExtractedStream(
            videoId = videoId,
            itag = format.itag,
            audioUrl = audioUrl,
            mimeType = mimeBase,
            codecs = codecs,
            bitrate = format.bitrate,
            sampleRate = format.audioSampleRate,
            contentLengthBytes = format.contentLength,
            loudnessDb = format.loudnessDb ?: playerConfig?.audioConfig?.loudnessDb,
            perceptualLoudnessDb = playerConfig?.audioConfig?.perceptualLoudnessDb,
            clientName = client.clientName,
            headers = mapOf("User-Agent" to client.userAgent),
            expiresAt = Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds() + ttlSeconds * 1000L),
            requireBoundedRange = allowBoundedRange,
            rangeChunkSizeBytes = if (allowBoundedRange) 512L * 1024L else 0L,
            useRangeChunks = allowBoundedRange,
            mediaMetadata = videoDetails?.let { vd ->
                ExtractedStream.MediaMetadata(
                    title = vd.title,
                    author = vd.author,
                    channelId = vd.channelId,
                    durationSeconds = vd.lengthSeconds.toLongOrNull(),
                    musicVideoType = vd.musicVideoType,
                    viewCount = vd.viewCount,
                    thumbnails = vd.thumbnail?.thumbnails.orEmpty().map { t ->
                        ExtractedStream.MediaMetadata.Thumbnail(t.url, t.width, t.height)
                    },
                )
            },
            playbackTracking = playbackTracking?.let { pt ->
                ExtractedStream.PlaybackTracking(
                    playbackUrl = pt.videostatsPlaybackUrl?.baseUrl,
                    watchtimeUrl = pt.videostatsWatchtimeUrl?.baseUrl,
                )
            },
        )
    }
}
