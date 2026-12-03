/**
 * vivimusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.vivimusic.tubex.cipher

import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device AST-based cipher solver using yt-dlp's EJS solver (meriyah + astring + yt.solver.core.js).
 * Solves both `sig` and `n` directly from YouTube's player.js without needing remote config updates.
 */
object EjsCipherSolver {
    private const val TAG = "TubeX_EjsSolver"

    private val solverMutex = Mutex()
    private var solverWebView: SolverWebView? = null
    private var solverHash: String? = null
    private var failedInitHash: String? = null

    suspend fun deobfuscateSignature(obfuscatedSig: String, forceRefresh: Boolean = false): String? =
        solverMutex.withLock {
            try {
                val solver = getOrCreateSolver(forceRefresh) ?: return@withLock null
                if (!solver.sigFunctionAvailable) return@withLock null
                solver.solveSig(obfuscatedSig)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "EJS sig solve failed: ${e.message}")
                null
            }
        }

    suspend fun transformN(nValue: String, forceRefresh: Boolean = false): String? =
        solverMutex.withLock {
            try {
                val solver = getOrCreateSolver(forceRefresh) ?: return@withLock null
                if (!solver.nFunctionAvailable) return@withLock null
                solver.solveN(nValue)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "EJS n-transform failed: ${e.message}")
                null
            }
        }

    suspend fun prewarm() {
        solverMutex.withLock {
            try {
                getOrCreateSolver(forceRefresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "EJS prewarm failed: ${e.message}")
            }
        }
    }

    suspend fun close() {
        solverMutex.withLock {
            closeLocked()
        }
    }

    private suspend fun closeLocked() {
        withContext(Dispatchers.Main + NonCancellable) {
            solverWebView?.close()
        }
        solverWebView = null
        solverHash = null
        failedInitHash = null
    }

    private suspend fun getOrCreateSolver(forceRefresh: Boolean): SolverWebView? {
        if (forceRefresh) {
            closeLocked()
        }
        val result = PlayerJsFetcher.getPlayerJs(forceRefresh = forceRefresh) ?: return null
        val (playerJs, hash) = result
        if (failedInitHash == hash) return null
        solverWebView?.let { existing ->
            if (solverHash == hash) return existing
            closeLocked()
        }
        return try {
            Timber.tag(TAG).d("Initializing EJS AST solver (hash=$hash, ${playerJs.length} chars)")
            SolverWebView.create(CipherDeobfuscator.appContext, playerJs, hash).also {
                if (!it.sigFunctionAvailable && !it.nFunctionAvailable) {
                    failedInitHash = hash
                }
                solverWebView = it
                solverHash = hash
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to initialize EJS solver: ${e.message}")
            null
        }
    }

    private class SolverWebView private constructor(
        context: Context,
        private val playerJs: String,
        private val playerHash: String,
        private val initContinuation: Continuation<SolverWebView>,
    ) {
        private val webView = WebView(context)
        private var pendingContinuation: Continuation<String>? = null

        @Volatile var sigFunctionAvailable: Boolean = false
            private set

        @Volatile var nFunctionAvailable: Boolean = false
            private set

        init {
            val settings = webView.settings
            @Suppress("SetJavaScriptEnabled")
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            @Suppress("DEPRECATION")
            settings.allowFileAccessFromFileURLs = true
            settings.blockNetworkLoads = true

            webView.addJavascriptInterface(this, "EjsBridge")
            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.message().contains("Uncaught")) {
                        Timber.tag(TAG).e("EJS WebView error: ${m.message()} at ${m.sourceId()}:${m.lineNumber()}")
                    }
                    return super.onConsoleMessage(m)
                }
            }
        }

        private fun loadSolverAndPlayer() {
            val cacheDir = File(webView.context.cacheDir, "tubex_ejs_solver").apply { mkdirs() }
            val prepFile = File(cacheDir, "$playerHash.prep.js")
            val hasCachedPrep = prepFile.exists() && prepFile.length() > 1000L

            if (!hasCachedPrep) {
                val assetManager = webView.context.assets
                for (file in listOf("meriyah.js", "astring.js", "yt.solver.core.js")) {
                    assetManager.open("tubex_solver/$file").use { input ->
                        File(cacheDir, file).outputStream().use { output -> input.copyTo(output) }
                    }
                }
                File(cacheDir, "player.js").writeText(playerJs)
            }

            val scriptsBlock = if (hasCachedPrep) {
                ""
            } else {
                """
<script src="meriyah.js"></script>
<script src="astring.js"></script>
<script>
function require(name) {
    if (name === 'meriyah') return meriyah;
    if (name === 'astring') return astring;
    throw new Error('Unknown module: ' + name);
}
</script>
<script src="yt.solver.core.js"></script>"""
            }

            val html = """<!DOCTYPE html>
<html><head>$scriptsBlock
<script>
var _sigSolver = null;
var _nSolver = null;

function initSolver() {
    try {
        var xhr = new XMLHttpRequest();
        xhr.open('GET', '${if (hasCachedPrep) prepFile.name else "player.js"}', true);
        xhr.onload = function() {
            try {
                var text = xhr.responseText;
                if (!text || text.length < 1000) {
                    EjsBridge.onSolverError('JS payload too small');
                    return;
                }
                var prepCode = text;
                if (${!hasCachedPrep}) {
                    var jscFn = typeof jsc === 'function' ? jsc : jsc.default;
                    var result = jscFn({
                        type: 'player',
                        player: text,
                        requests: [],
                        output_preprocessed: true
                    });
                    if (result.type === 'error') {
                        EjsBridge.onSolverError('EJS preprocess: ' + result.error);
                        return;
                    }
                    prepCode = result.preprocessed_player;
                    EjsBridge.savePreprocessed(prepCode);
                }
                var resultObj = { n: null, sig: null };
                (new Function('_result', prepCode))(resultObj);
                _sigSolver = resultObj.sig;
                _nSolver = resultObj.n;
                EjsBridge.onSolverReady(
                    (typeof _sigSolver === 'function').toString(),
                    (typeof _nSolver === 'function').toString()
                );
            } catch (e) {
                if ($hasCachedPrep) { EjsBridge.clearPreprocessed(); }
                EjsBridge.onSolverError(e.toString());
            }
        };
        xhr.onerror = function() { EjsBridge.onSolverError('XHR failed'); };
        xhr.send();
    } catch (e) {
        EjsBridge.onSolverError(e.toString());
    }
}

function solveSig(sig) {
    try {
        if (!_sigSolver) { EjsBridge.onSolveError('Sig solver unavailable'); return; }
        var out = _sigSolver(sig);
        if (out === undefined || out === null) { EjsBridge.onSolveError('Null sig'); return; }
        EjsBridge.onSolveResult(String(out));
    } catch (e) {
        EjsBridge.onSolveError(e.toString());
    }
}

function solveN(nVal) {
    try {
        if (!_nSolver) { EjsBridge.onSolveError('N solver unavailable'); return; }
        var out = _nSolver(nVal);
        if (out === undefined || out === null) { EjsBridge.onSolveError('Null n'); return; }
        EjsBridge.onSolveResult(String(out));
    } catch (e) {
        EjsBridge.onSolveError(e.toString());
    }
}
</script>
</head><body onload="initSolver()"></body></html>"""

            webView.loadDataWithBaseURL("file://${cacheDir.absolutePath}/", html, "text/html", "utf-8", null)
        }

        @JavascriptInterface
        fun savePreprocessed(code: String) {
            runCatching {
                val cacheDir = File(webView.context.cacheDir, "tubex_ejs_solver").apply { mkdirs() }
                File(cacheDir, "$playerHash.prep.js").writeText(code)
            }
        }

        @JavascriptInterface
        fun clearPreprocessed() {
            runCatching {
                val cacheDir = File(webView.context.cacheDir, "tubex_ejs_solver")
                File(cacheDir, "$playerHash.prep.js").delete()
            }
        }

        @JavascriptInterface
        fun onSolverReady(sigAvailable: String, nAvailable: String) {
            sigFunctionAvailable = sigAvailable == "true"
            nFunctionAvailable = nAvailable == "true"
            Timber.tag(TAG).d("EJS solver ready: sig=$sigFunctionAvailable, n=$nFunctionAvailable")
            initContinuation.resume(this)
        }

        @JavascriptInterface
        fun onSolverError(error: String) {
            Timber.tag(TAG).e("EJS solver init error: $error")
            initContinuation.resume(this)
        }

        suspend fun solveSig(sig: String): String = evalCall("solveSig('${escapeJs(sig)}')")

        suspend fun solveN(nVal: String): String = evalCall("solveN('${escapeJs(nVal)}')")

        private suspend fun evalCall(js: String): String = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                pendingContinuation = cont
                webView.evaluateJavascript(js, null)
            }
        }

        @JavascriptInterface
        fun onSolveResult(result: String) {
            pendingContinuation?.resume(result)
            pendingContinuation = null
        }

        @JavascriptInterface
        fun onSolveError(error: String) {
            pendingContinuation?.resumeWithException(IllegalStateException(error))
            pendingContinuation = null
        }

        fun close() {
            webView.clearHistory()
            webView.clearCache(true)
            webView.loadUrl("about:blank")
            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }

        private fun escapeJs(s: String): String =
            s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")

        companion object {
            suspend fun create(context: Context, playerJs: String, playerHash: String): SolverWebView =
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        SolverWebView(context, playerJs, playerHash, cont).loadSolverAndPlayer()
                    }
                }
        }
    }
}
