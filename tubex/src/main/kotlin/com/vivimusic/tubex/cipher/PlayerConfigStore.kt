/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.vivimusic.tubex.cipher

import android.content.Context
import com.vivimusic.tubex.TubeX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File

/**
 * Manages the player-config mappings. Loads the bundled local fallback configs
 * and updates them dynamically in the background from Cloudflare without complex caching or ETag overhead.
 */
object PlayerConfigStore {
    private const val TAG = "vivimusic_CipherConfig"
    private const val JSDELIVR_URL =
        "https://cdn.jsdelivr.net/gh/ViviMusicGroup/vivi-playerx@main/player_configs.json"
    private const val GITHUB_RAW_URL =
        "https://raw.githubusercontent.com/ViviMusicGroup/vivi-playerx/main/player_configs.json"

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .apply { TubeX.proxy?.let { proxy(it) } }
            .build()
    }

    @Volatile
    private var configs: Map<String, FunctionNameExtractor.HardcodedPlayerConfig> = emptyMap()

    fun initialize(context: Context) {
        val appContext = context.applicationContext

        // Load bundled asset fallback configs if present
        val bundledJson = try {
            appContext.assets.open("player_configs.json").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        }
        val bundledMap = bundledJson?.let { parseJson(it) } ?: emptyMap()

        // Load cached remote configs if present
        val cacheDir = File(appContext.filesDir, "cipher_configs").apply { mkdirs() }
        val cacheFile = File(cacheDir, "configs_remote.json")
        val cachedMap = if (cacheFile.exists()) {
            try {
                parseJson(cacheFile.readText())
            } catch (e: Exception) {
                cacheFile.delete()
                emptyMap()
            }
        } else {
            emptyMap()
        }

        // Merge them: Remote updates overlay bundled configs
        configs = bundledMap + cachedMap
        Timber.tag(TAG).d("Loaded ${configs.size} configs (bundled: ${bundledMap.size}, cached: ${cachedMap.size})")

        // Trigger silent background sync if cache is older than 6 hours (or never loaded)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = appContext.getSharedPreferences("tubex_cipher", Context.MODE_PRIVATE)
                val lastUpdated = prefs.getLong("last_updated", 0L)
                val now = System.currentTimeMillis()
                if (now - lastUpdated > 6 * 60 * 60 * 1000L) {
                    Timber.tag(TAG).d("Config cache is older than 6 hours. Running background update...")
                    triggerUpdate()
                }
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to run background update check")
            }
        }
    }

    /**
     * Trigger a background update from the Cloudflare Worker URL.
     */
    suspend fun triggerUpdate(): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = fetchConfigBody()
            if (!body.isNullOrEmpty()) {
                        val remoteMap = parseJson(body)
                        if (remoteMap.isNotEmpty()) {
                            // Load bundled asset fallback configs to merge
                            val bundledJson = try {
                                CipherDeobfuscator.appContext.assets.open("player_configs.json").bufferedReader().use { it.readText() }
                            } catch (e: Exception) {
                                null
                            }
                            val bundledMap = bundledJson?.let { parseJson(it) } ?: emptyMap()

                            // Update active configurations
                            configs = bundledMap + remoteMap

                            // Save to local cache file
                            val cacheDir = File(CipherDeobfuscator.appContext.filesDir, "cipher_configs").apply { mkdirs() }
                            val cacheFile = File(cacheDir, "configs_remote.json")
                            cacheFile.writeText(body)
                            Timber.tag(TAG).d("Successfully updated remote configs, total: ${configs.size}")
                            
                            // Save update timestamp to preferences
                            CoroutineScope(Dispatchers.IO).launch {
                                try {
                                    CipherDeobfuscator.appContext
                                        .getSharedPreferences("tubex_cipher", Context.MODE_PRIVATE)
                                        .edit()
                                        .putLong("last_updated", System.currentTimeMillis())
                                        .apply()
                                } catch (e: Exception) {
                                    Timber.tag(TAG).e(e, "Failed to save update timestamp")
                                }
                            }

                            return@withContext true
                        }
                    }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to update remote configs: ${e.message}")
        }
        false
    }

    private fun fetchConfigBody(): String? {
        for (url in listOf(JSDELIVR_URL, GITHUB_RAW_URL)) {
            runCatching {
                val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) return response.body?.string()
                    Timber.tag(TAG).w("Remote configs update ($url) returned HTTP ${response.code}")
                }
            }.onFailure { Timber.tag(TAG).w(it, "Failed to fetch configs from $url") }
        }
        return null
    }

    /**
     * Manually trigger updates and return status in callback on main thread (for Settings UI).
     */
    fun forceUpdateNow(onResult: (success: Boolean, message: String) -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            val success = triggerUpdate()
            withContext(Dispatchers.Main) {
                if (success) {
                    onResult(true, "")
                } else {
                    onResult(false, "Download failed or invalid configurations")
                }
            }
        }
    }

    fun get(hash: String): FunctionNameExtractor.HardcodedPlayerConfig? = configs[hash]

    fun knownHashes(): Set<String> = configs.keys

    private fun parseJson(text: String): Map<String, FunctionNameExtractor.HardcodedPlayerConfig> {
        val result = PlayerConfigParser.parse(text)
        return if (result is PlayerConfigParser.ParseResult.Success) {
            result.configs
        } else {
            emptyMap()
        }
    }
}
