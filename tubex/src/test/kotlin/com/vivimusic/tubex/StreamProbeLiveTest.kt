package com.vivimusic.tubex

import kotlinx.coroutines.runBlocking
import org.junit.Test

class StreamProbeLiveTest {
    @Test
    fun probeAllClientsOnFailingVideo() = runBlocking {
        val videoIds = listOf("i1o1p_DD6TU", "AxN0RjNx6WM", "I94fhjQ-U30")
        val clients = listOf(
            "WEB_REMIX" to TubeXClient.WEB_REMIX,
            "TVHTML5" to TubeXClient.TVHTML5,
            "TVHTML5_SIMPLY" to TubeXClient.TVHTML5_SIMPLY,
            "IOS" to TubeXClient.IOS,
            "ANDROID_VR_1_61_48" to TubeXClient.ANDROID_VR_1_61_48,
            "ANDROID_VR_1_43_32" to TubeXClient.ANDROID_VR_1_43_32,
            "ANDROID_VR_1_65_10" to TubeXClient.ANDROID_VR_1_65_10,
            "VISIONOS" to TubeXClient.VISIONOS,
        )

        // Fetch fresh visitorData from YouTube Music just like the app does
        val clientHttp = okhttp3.OkHttpClient()
        val visitorReq = okhttp3.Request.Builder()
            .url("https://music.youtube.com/sw.js_data")
            .header("User-Agent", TubeXClient.WEB_REMIX.userAgent)
            .build()
        val visitorBody = clientHttp.newCall(visitorReq).execute().body?.string().orEmpty()
        val visitorData = Regex(""""(Cg[A-Za-z0-9_-]{20,})"""").find(visitorBody)?.groupValues?.getOrNull(1)
        TubeX.visitorData = visitorData
        println("VISITOR_DATA=${visitorData?.take(20)}...")

        var anyWorking = false
        for (videoId in videoIds) {
            println("=== VIDEO $videoId ===")
            for ((name, client) in clients) {
            try {
                val sts = if (client.useSignatureTimestamp) 20779 else null
                val resp = TubeXHttpClient.fetchPlayer(
                    client = client,
                    videoId = videoId,
                    playlistId = null,
                    signatureTimestamp = sts,
                    poToken = null,
                )
                val status = resp.playabilityStatus.status
                val reason = resp.playabilityStatus.reason.orEmpty()
                val audioFormats = resp.streamingData?.adaptiveFormats?.filter { it.isAudio } ?: emptyList()
                val legacyFormats = resp.streamingData?.formats ?: emptyList()
                val directUrl = audioFormats.firstOrNull { !it.url.isNullOrBlank() }?.url
                val cipherCount = audioFormats.count { !it.signatureCipher.isNullOrBlank() || !it.cipher.isNullOrBlank() }
                val len = audioFormats.firstOrNull { !it.url.isNullOrBlank() }?.contentLength

                val probe0 = if (directUrl != null) TubeXHttpClient.probeStreamUrl(directUrl, client.userAgent, 0L) else false
                val probe512k = if (directUrl != null) TubeXHttpClient.probeStreamUrl(directUrl, client.userAgent, len) else false
                val unboundedCode = if (directUrl != null) {
                    val req = okhttp3.Request.Builder().url(directUrl).get().header("User-Agent", client.userAgent).build()
                    clientHttp.newCall(req).execute().use { it.code }
                } else -1

                println("CLIENT=$name | status=$status | reason=$reason | adaptiveAudio=${audioFormats.size} | legacy=${legacyFormats.size} | direct=${directUrl != null} | cipher=$cipherCount | probe0=$probe0 | probe512k=$probe512k | unbounded=$unboundedCode")
                if (status == "OK" && probe512k) {
                    anyWorking = true
                }
            } catch (e: Exception) {
                println("CLIENT=$name | EXCEPTION=${e.message}")
            }
            }
        }
        println("ANY_DIRECT_WORKING=$anyWorking")
    }
}

