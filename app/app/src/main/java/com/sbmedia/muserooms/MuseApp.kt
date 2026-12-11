package com.sbmedia.muserooms

import android.app.Application
import android.os.Build
import android.webkit.WebView

/**
 * Application entry point.
 *
 * Mirrors Muse Holder 1.1.18's HolderApplication: each account slot runs
 * in its own process (":acc0" .. ":acc9"). On API 28+ the WebView data
 * directory suffix is set from the process name, so every Muse account
 * keeps its own isolated WebView cookies — the login session of one
 * account can never leak into another.
 *
 * This runs in EVERY process (main + each :accN), before any WebView is
 * created there.
 */
class MuseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val processName = Application.getProcessName()
                val suffix = processName.substringAfter(":", "")
                if (suffix.startsWith("acc")) {
                    WebView.setDataDirectorySuffix(suffix)
                    webViewSuffix = suffix
                    webViewSuffixApplied = true
                }
            } catch (_: Exception) {
                webViewSuffix = null
                webViewSuffixApplied = false
            }
        }
    }

    companion object {
        @Volatile
        var webViewSuffix: String? = null

        @Volatile
        var webViewSuffixApplied: Boolean = false
    }
}
