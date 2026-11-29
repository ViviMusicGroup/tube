/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object TubeXHttpClient {
    private const val ORIGIN_YTM = "https://music.youtube.com"
    private const val PLAYER_URL = "$ORIGIN_YTM/youtubei/v1/player?prettyPrint=false"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                return when (TubeX.ipVersion) {
                    IpVersion.IPV4 -> addresses.filterIsInstance<Inet4Address>().ifEmpty { addresses }
                    IpVersion.IPV6 -> addresses.filterIsInstance<Inet6Address>().ifEmpty { addresses }
                    IpVersion.AUTO -> addresses
                }
            }
        })
        .proxySelector(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOfNotNull(TubeX.proxy ?: Proxy.NO_PROXY)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
        .proxyAuthenticator { _, response ->
            TubeX.proxyAuth?.let { auth ->
                response.request.newBuilder().header("Proxy-Authorization", auth).build()
            } ?: response.request
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun fetchPlayer(
        client: TubeXClient,
        videoId: String,
        playlistId: String?,
        signatureTimestamp: Int?,
        poToken: String?,
    ): TubeXPlayerResponse = withContext(Dispatchers.IO) {
        val bodyJson = buildPlayerBody(client, videoId, playlistId, signatureTimestamp, poToken)
        val isWebClient = client.clientName.startsWith("WEB") || client.clientName.startsWith("TVHTML5")
        val reqBuilder = Request.Builder()
            .url(PLAYER_URL)
            .post(json.encodeToString(bodyJson).toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", client.userAgent)
            .header("X-YouTube-Client-Name", client.clientId)
            .header("X-YouTube-Client-Version", client.clientVersion)
            .apply {
                if (isWebClient) {
                    header("Origin", ORIGIN_YTM)
                    header("Referer", "$ORIGIN_YTM/")
                }
            }

        TubeX.visitorData?.takeIf { it.isNotBlank() }?.let {
            reqBuilder.header("X-Goog-Visitor-Id", it)
        }

        if (client.loginSupported) {
            val cookie = TubeX.cookie
            if (!cookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookie)
                computeSapisidAuth(cookie)?.let { reqBuilder.header("Authorization", it) }
            }
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string() ?: throw IOException("Empty response (${response.code})")
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from ${client.clientName}")
            }
            json.decodeFromString<TubeXPlayerResponse>(raw)
        }
    }

    private fun buildPlayerBody(
        client: TubeXClient,
        videoId: String,
        playlistId: String?,
        signatureTimestamp: Int?,
        poToken: String?,
    ): JsonObject = buildJsonObject {
        put("context", buildJsonObject {
            put("client", buildJsonObject {
                put("clientName", client.clientName)
                put("clientVersion", client.clientVersion)
                if (client.includeUserAgentInContext) put("userAgent", client.userAgent)
                client.osName?.let { put("osName", it) }
                client.osVersion?.let { put("osVersion", it) }
                client.deviceMake?.let { put("deviceMake", it) }
                client.deviceModel?.let { put("deviceModel", it) }
                client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                put("gl", TubeX.gl)
                put("hl", TubeX.hl)
                TubeX.visitorData?.let { put("visitorData", it) }
            })
            if (client.loginSupported && !TubeX.dataSyncId.isNullOrBlank()) {
                put("user", buildJsonObject {
                    put("onBehalfOfUser", TubeX.dataSyncId)
                })
            }
            if (client.isEmbedded) {
                put("thirdParty", buildJsonObject {
                    put("embedUrl", "https://www.youtube.com/watch?v=$videoId")
                })
            }
        })
        put("videoId", videoId)
        playlistId?.let { put("playlistId", it) }
        if (client.useSignatureTimestamp && signatureTimestamp != null) {
            put("playbackContext", buildJsonObject {
                put("contentPlaybackContext", buildJsonObject {
                    put("signatureTimestamp", signatureTimestamp)
                })
            })
        }
        if (client.useWebPoTokens && !poToken.isNullOrBlank()) {
            put("serviceIntegrityDimensions", buildJsonObject {
                put("poToken", poToken)
            })
        }
        put("contentCheckOk", true)
        put("racyCheckOk", true)
    }

    private fun computeSapisidAuth(cookie: String): String? {
        val sapisid = cookie.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("SAPISID=") }
            ?.substringAfter("SAPISID=")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val timestamp = System.currentTimeMillis() / 1000L
        val input = "$timestamp $sapisid $ORIGIN_YTM"
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestamp}_$hex"
    }
}
