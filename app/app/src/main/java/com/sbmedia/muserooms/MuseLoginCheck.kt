package com.sbmedia.muserooms

import android.os.Handler
import android.webkit.WebView
import org.json.JSONObject

/**
 * Real-login detection for a muse.ai page loaded in a WebView.
 *
 * This is the ONLY place that decides whether an account is really
 * logged in. It runs [MuseJs.isLoggedInJs] in the page: logged in
 * means the signed-in chat UI is showing (composer and/or chat list)
 * and no login UI is visible. Cookie presence is deliberately NOT
 * used — muse.ai also sets cookies on its login page, so "any cookie"
 * produced the fake "Sudah login" of v3.
 *
 * Only a boolean comes back. No cookie value is ever read, logged or
 * sent anywhere — exactly like the rest of the app.
 *
 * The check is retried a few times (2s apart) because muse.ai is a
 * single-page app: right after a page load the chat UI may not have
 * rendered yet, and a single early "not logged in" would be wrong.
 */
object MuseLoginCheck {
    /** Parse the JSON string returned by evaluateJavascript. */
    fun parseLoggedIn(raw: String?): Boolean {
        if (raw.isNullOrBlank() || raw == "null") return false
        return try {
            val inner = JSONObject("{\"v\":$raw}").optString("v")
            if (inner.isEmpty()) false else JSONObject(inner).optBoolean("loggedIn", false)
        } catch (_: Exception) {
            false
        }
    }

    /** One-shot async check; the callback runs on the calling thread. */
    fun checkOnce(webView: WebView, onResult: (Boolean) -> Unit) {
        try {
            webView.evaluateJavascript(MuseJs.isLoggedInJs()) { raw ->
                onResult(parseLoggedIn(raw))
            }
        } catch (_: Exception) {
            onResult(false)
        }
    }

    /**
     * Retried check: tries up to [attempts] times, [delayMs] apart,
     * and reports true as soon as any attempt sees a real login.
     * Reports false only after every attempt said "not logged in".
     */
    fun checkWithRetries(
        webView: WebView,
        handler: Handler,
        attempts: Int = 3,
        delayMs: Long = 2000L,
        onResult: (Boolean) -> Unit,
    ) {
        var left = attempts
        fun attempt() {
            checkOnce(webView) { ok ->
                if (ok) {
                    onResult(true)
                } else if (--left > 0) {
                    handler.postDelayed(::attempt, delayMs)
                } else {
                    onResult(false)
                }
            }
        }
        attempt()
    }
}
