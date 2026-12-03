/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex.extraction.strategy

import com.vivimusic.tubex.TubeXClient
import java.util.concurrent.ConcurrentHashMap

internal class ClientHealthTracker {
    private companion object {
        private const val BOT_COOLDOWN_MS = 5 * 60 * 1000L
        private const val PROBE_FAIL_COOLDOWN_MS = 60 * 1000L
        private const val MAX_SCORE = 30
        private const val MIN_SCORE = -60
    }

    private val scores = ConcurrentHashMap<String, Int>()
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    @Volatile private var lastSessionKey: String? = null
    @Volatile private var stickyClientKey: String? = null

    private fun key(client: TubeXClient): String = "${client.clientName}:${client.clientVersion}"

    fun syncSession(cookie: String?, visitorData: String?) {
        val sessionKey = "${cookie.orEmpty()}|${visitorData.orEmpty()}"
        if (sessionKey != lastSessionKey) {
            scores.clear()
            cooldownUntilMs.clear()
            stickyClientKey = null
            lastSessionKey = sessionKey
        }
    }

    fun orderCandidates(candidates: List<TubeXClient>): List<TubeXClient> {
        val now = System.currentTimeMillis()
        val healthy = candidates.filter { (cooldownUntilMs[key(it)] ?: 0L) <= now }
            .ifEmpty { candidates }

        val indexed = healthy.withIndex().sortedWith(
            compareByDescending<IndexedValue<TubeXClient>> { (_, client) ->
                if (key(client) == stickyClientKey) Int.MAX_VALUE else (scores[key(client)] ?: 0)
            }.thenBy { it.index },
        )
        return indexed.map { it.value }
    }

    fun isProvenHealthy(client: TubeXClient): Boolean {
        val k = key(client)
        val now = System.currentTimeMillis()
        return (scores[k] ?: 0) > 0 && (cooldownUntilMs[k] ?: 0L) <= now
    }

    fun recordSuccess(client: TubeXClient) {
        val k = key(client)
        stickyClientKey = k
        cooldownUntilMs.remove(k)
        scores[k] = ((scores[k] ?: 0) + 10).coerceAtMost(MAX_SCORE)
    }

    fun recordBotRejection(client: TubeXClient) {
        val k = key(client)
        if (stickyClientKey == k) stickyClientKey = null
        cooldownUntilMs[k] = System.currentTimeMillis() + BOT_COOLDOWN_MS
        scores[k] = ((scores[k] ?: 0) - 30).coerceAtLeast(MIN_SCORE)
    }

    fun recordProbeFailure(client: TubeXClient) {
        val k = key(client)
        if (stickyClientKey == k) stickyClientKey = null
        cooldownUntilMs[k] = System.currentTimeMillis() + PROBE_FAIL_COOLDOWN_MS
        scores[k] = ((scores[k] ?: 0) - 20).coerceAtLeast(MIN_SCORE)
    }

    fun recordFailure(client: TubeXClient) {
        val k = key(client)
        if (stickyClientKey == k) stickyClientKey = null
        scores[k] = ((scores[k] ?: 0) - 10).coerceAtLeast(MIN_SCORE)
    }
}
