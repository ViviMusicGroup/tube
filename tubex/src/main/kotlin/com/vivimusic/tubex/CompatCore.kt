/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex

import com.vivimusic.tubex.models.YouTubeLocale
import io.ktor.client.HttpClient

enum class InnerTubeLogLevel { DEBUG, INFO, WARN, ERROR }

data class InnerTubeLogEvent(
    val level: InnerTubeLogLevel,
    val tag: String,
    val message: String,
    val details: Map<String, String> = emptyMap(),
)

fun interface InnerTubeLogger {
    fun log(event: InnerTubeLogEvent)
}

class InnerTube(val httpClient: HttpClient) {
    @Volatile
    var cookie: String? = null
        set(value) {
            field = value
            TubeX.cookie = value
        }

    @Volatile
    var visitorData: String? = null
        set(value) {
            field = value
            TubeX.visitorData = value
        }

    @Volatile
    var locale: YouTubeLocale = YouTubeLocale("US", "en")
        set(value) {
            field = value
            TubeX.gl = value.gl
            TubeX.hl = value.hl
        }
}
