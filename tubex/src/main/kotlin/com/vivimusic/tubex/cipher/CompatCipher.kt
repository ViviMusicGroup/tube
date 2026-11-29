/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex.cipher

import com.vivimusic.tubex.InnerTubeLogger
import com.vivimusic.tubex.TubeX
import io.ktor.client.HttpClient

interface PlayerConfigRepository {
    val enabled: Boolean
    val sourceUrl: String
    val defaultSourceUrl: String
    var cachedJson: String
    var cachedAtMs: Long
    var cachedSourceUrl: String
    var cachedEtag: String
}

class RemotePlayerConfigStore(
    val httpClient: HttpClient,
    val repository: PlayerConfigRepository,
    val logger: InnerTubeLogger,
)

class YouTubeCipherService(
    val httpClient: HttpClient,
    val remoteStore: RemotePlayerConfigStore,
    val logger: InnerTubeLogger,
) {
    suspend fun refreshAfterStreamRejection(): Boolean = TubeX.refreshAfterStreamRejection()
    fun dispose() {}
}
