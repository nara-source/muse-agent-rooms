package com.sbmedia.muserooms

import android.os.Handler
import android.webkit.ValueCallback
import android.webkit.WebView
import org.json.JSONObject

/**
 * Drives one relay job inside a background WebView that is already
 * logged into muse.ai, exactly like Muse Holder 1.1.18's RelayDriver:
 *
 *  1. Real login check (NOT_LOGGED_IN when the account is not really
 *     signed in — the signed-in chat UI must be showing and no login
 *     UI may be visible. Cookie presence is NOT used: muse.ai also
 *     sets cookies on its login page. No cookie value is ever read
 *     out, logged or sent anywhere).
 *  2. Named-chat phase: open the recorded room thread URL when known,
 *     otherwise find the chat named after the room in the chat list
 *     (MuseJs.findNamedChatJs) and verify its title.
 *  3. Settle phase: poll the page until its text is stable, then capture
 *     a Baseline of the page.
 *  4. Send phase: type the prompt into the composer and submit it.
 *  5. Wait phase: poll every 2s until the agent's new reply is stable
 *     across two polls (120s timeout; silence when nothing came).
 *
 * If an approval / secure card appears mid-relay, the job fails with
 * APPROVAL_NEEDED — the user then opens the account and decides in the
 * WebView themselves (v3 does not auto-click cards).
 */
class MuseRelayDriver(
    private val webView: WebView,
    private val request: RelayRequest,
    private val handler: Handler,
    private val listener: Listener,
) {
    data class RelayRequest(
        val roomId: String,
        val roomName: String,
        val accountId: String,
        val accountName: String,
        val prompt: String,
        val namedChatUrl: String?,
    )

    enum class RelayStage { FINDING_CHAT, SETTLING, SENDING, WAITING }

    interface Listener {
        fun onStage(stage: RelayStage)
        fun onRoomChatResolved(url: String, stale: Boolean)
        fun onSuccess(reply: String)
        fun onFailure(failure: RelayFailure)
        fun onSilence()
    }

    private var started = false
    private var cancelled = false
    private var baseline: RelayEngine.Baseline? = null
    private var lastReply: String? = null
    private var stableCount = 0
    private var lastGenerating = false
    private var sawGeneratingSinceSend = false
    private var sentAtMs = 0L
    private var deadlineMs = 0L
    private var settlePrevLen = -1
    private var settleStableCount = 0
    private var settleStartMs = 0L
    private var namedChatResolved = false
    private var namedChatStartMs = 0L
    private var namedChatMenuTried = false
    private var namedChatRunnable: Runnable? = null
    private var settleRunnable: Runnable? = null
    private var pollRunnable: Runnable? = null

    fun start() {
        if (started || cancelled) return
        started = true
        // Real login detection, not a cookie check: muse.ai sets cookies
        // on its login page too, so "any cookie" is not proof of a
        // session. The signed-in chat UI must be present and no login
        // UI may be showing (MuseLoginCheck). Retried a few times
        // because the single-page app may still be rendering.
        MuseLoginCheck.checkWithRetries(webView, handler, attempts = 3, delayMs = 2000L) { loggedIn ->
            if (cancelled) return@checkWithRetries
            if (loggedIn) {
                startNamedChatPhase()
            } else {
                fail(RelayFailure.NOT_LOGGED_IN)
            }
        }
    }

    fun cancel() {
        cancelled = true
        cancelCallbacks()
    }

    private fun cancelCallbacks() {
        namedChatRunnable?.let { handler.removeCallbacks(it) }
        settleRunnable?.let { handler.removeCallbacks(it) }
        pollRunnable?.let { handler.removeCallbacks(it) }
        namedChatRunnable = null
        settleRunnable = null
        pollRunnable = null
    }

    private fun decodeJsJson(result: String?): JSONObject? {
        if (result.isNullOrBlank() || result == "null") return null
        return try {
            val raw = JSONObject("{\"v\":$result}").optString("v")
            if (raw.isEmpty()) null else JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun evaluate(js: String, onValue: (String?) -> Unit) {
        try {
            webView.evaluateJavascript(js, ValueCallback { onValue(it) })
        } catch (_: Exception) {
            fail(RelayFailure.PAGE_ERROR)
        }
    }

    // ------------------------------------------------------- named chat ----
    private fun startNamedChatPhase() {
        listener.onStage(RelayStage.FINDING_CHAT)
        val recorded = request.namedChatUrl
        if (!recorded.isNullOrBlank() && MuseJs.isRoomChatUrl(recorded)) {
            namedChatStartMs = System.currentTimeMillis()
            try {
                webView.loadUrl(recorded)
                scheduleNamedChatTitlePoll(recorded)
                return
            } catch (_: Exception) {
                findNamedChatPhase()
                return
            }
        }
        findNamedChatPhase()
    }

    private fun scheduleNamedChatTitlePoll(url: String) {
        if (cancelled) return
        val poll = Runnable {
            if (cancelled) return@Runnable
            evaluate(MuseJs.readChatTitleJs()) { result ->
                if (cancelled) return@evaluate
                val json = decodeJsJson(result)
                val title = json?.optString("title", "").orEmpty()
                val elapsed = System.currentTimeMillis() - namedChatStartMs
                if (title.isNotBlank() || elapsed > MuseJs.NAMED_CHAT_TIMEOUT_MS) {
                    resolveRoomChat(url, false)
                } else {
                    scheduleNamedChatTitlePoll(url)
                }
            }
        }
        namedChatRunnable = poll
        handler.postDelayed(poll, MuseJs.RELAY_POLL_MS)
    }

    private fun findNamedChatPhase() {
        if (cancelled) return
        evaluate(MuseJs.findNamedChatJs(request.roomName)) { result ->
            if (cancelled) return@evaluate
            val json = decodeJsJson(result)
            val found = json?.optBoolean("found", false) ?: false
            val menuClicked = json?.optBoolean("menuClicked", false) ?: false
            if (!found && menuClicked && !namedChatMenuTried) {
                namedChatMenuTried = true
                val retry = Runnable { findNamedChatPhase() }
                namedChatRunnable = retry
                handler.postDelayed(retry, 1500L)
                return@evaluate
            }
            if (!found) {
                resolveRoomChat(null, false)
            } else {
                namedChatStartMs = System.currentTimeMillis()
                verifyFoundNamedChat()
            }
        }
    }

    private fun verifyFoundNamedChat() {
        if (cancelled) return
        val poll = Runnable {
            if (cancelled) return@Runnable
            evaluate(MuseJs.readChatTitleJs()) { result ->
                if (cancelled) return@evaluate
                val json = decodeJsJson(result)
                val title = json?.optString("title", "").orEmpty()
                val elapsed = System.currentTimeMillis() - namedChatStartMs
                if ((title.isNotBlank() && title.contains(request.roomName, ignoreCase = true)) ||
                    elapsed > MuseJs.NAMED_CHAT_TIMEOUT_MS
                ) {
                    resolveRoomChat(webView.url, false)
                } else {
                    verifyFoundNamedChat()
                }
            }
        }
        namedChatRunnable = poll
        handler.postDelayed(poll, MuseJs.RELAY_POLL_MS)
    }

    private fun resolveRoomChat(url: String?, stale: Boolean) {
        if (namedChatResolved) return
        namedChatResolved = true
        val resolved = url ?: webView.url
        try {
            listener.onRoomChatResolved(resolved ?: "", stale)
        } catch (_: Exception) {
        }
        beginSettling()
    }

    // ---------------------------------------------------------- settle -----
    private fun beginSettling() {
        if (cancelled) return
        listener.onStage(RelayStage.SETTLING)
        settlePrevLen = -1
        settleStableCount = 0
        settleStartMs = System.currentTimeMillis()
        scheduleSettlePoll()
    }

    private fun scheduleSettlePoll() {
        if (cancelled) return
        val poll = Runnable {
            if (cancelled) return@Runnable
            evaluate(MuseJs.readReplyJs()) { result ->
                if (cancelled) return@evaluate
                val json = decodeJsJson(result)
                if (json == null || !json.optBoolean("ok", false)) {
                    scheduleSettlePoll()
                    return@evaluate
                }
                if (json.optBoolean("approval", false) || json.optBoolean("secure", false)) {
                    fail(RelayFailure.APPROVAL_NEEDED)
                    return@evaluate
                }
                val len = json.optInt("len", -1)
                if (len < 0) {
                    scheduleSettlePoll()
                    return@evaluate
                }
                if (RelayEngine.isPageSettled(settlePrevLen, len)) settleStableCount++
                else settleStableCount = 0
                settlePrevLen = len
                val timedOut =
                    System.currentTimeMillis() - settleStartMs > MuseJs.RELAY_SETTLE_TIMEOUT_MS
                if (settleStableCount < MuseJs.RELAY_SETTLE_POLLS && !timedOut) {
                    scheduleSettlePoll()
                    return@evaluate
                }
                baseline = RelayEngine.Baseline(
                    len = len,
                    tail = json.optString("tail", ""),
                    bubbleCount = json.optInt("bubbleCount", -1),
                    lastBubble = json.optString("lastBubble", ""),
                )
                runRelaySend()
            }
        }
        settleRunnable = poll
        handler.postDelayed(poll, MuseJs.RELAY_POLL_MS)
    }

    // ------------------------------------------------------------ send -----
    private fun runRelaySend() {
        if (cancelled) return
        listener.onStage(RelayStage.SENDING)
        evaluate(MuseJs.composerJs(request.prompt)) { result ->
            if (cancelled) return@evaluate
            val json = decodeJsJson(result)
            val found = json?.optBoolean("found", false) ?: false
            val sent = json?.optBoolean("sent", false) ?: false
            if (!found) {
                fail(RelayFailure.NO_COMPOSER)
                return@evaluate
            }
            if (!sent) {
                fail(RelayFailure.SEND_FAILED)
                return@evaluate
            }
            listener.onStage(RelayStage.WAITING)
            sentAtMs = System.currentTimeMillis()
            deadlineMs = sentAtMs + MuseJs.RELAY_TIMEOUT_MS
            lastReply = null
            lastGenerating = false
            sawGeneratingSinceSend = false
            stableCount = 0
            scheduleWaitPoll()
        }
    }

    // ------------------------------------------------------------ wait -----
    private fun scheduleWaitPoll() {
        if (cancelled) return
        val poll = Runnable {
            if (cancelled) return@Runnable
            if (System.currentTimeMillis() > deadlineMs) {
                val last = lastReply
                if (last != null && !lastGenerating) {
                    succeed(last)
                    return@Runnable
                }
                if (last == null && !lastGenerating) {
                    silence()
                    return@Runnable
                }
                fail(RelayFailure.TIMEOUT)
                return@Runnable
            }
            evaluate(MuseJs.readReplyJs()) { result ->
                if (cancelled) return@evaluate
                val json = decodeJsJson(result)
                if (json == null || !json.optBoolean("ok", false)) {
                    scheduleWaitPoll()
                    return@evaluate
                }
                if (json.optBoolean("approval", false) || json.optBoolean("secure", false)) {
                    fail(RelayFailure.APPROVAL_NEEDED)
                    return@evaluate
                }
                val generating = json.optBoolean("generating", false)
                if (generating) sawGeneratingSinceSend = true
                val base = baseline
                if (base != null) {
                    val candidate = RelayEngine.extractReply(
                        base,
                        json.optInt("len", -1),
                        json.optString("tail", ""),
                        json.optInt("bubbleCount", -1),
                        json.optString("lastBubble", ""),
                        request.prompt,
                        sawGeneratingSinceSend,
                    )
                    if (candidate != null) {
                        lastGenerating = generating
                        if (!generating && RelayEngine.isStableReply(lastReply, candidate)) {
                            stableCount++
                        } else if (!generating) {
                            stableCount = 1
                        } else {
                            stableCount = 0
                        }
                        lastReply = candidate
                        if (!generating && stableCount >= MuseJs.RELAY_STABLE_POLLS) {
                            succeed(candidate)
                            return@evaluate
                        }
                    }
                }
                scheduleWaitPoll()
            }
        }
        pollRunnable = poll
        handler.postDelayed(poll, MuseJs.RELAY_POLL_MS)
    }

    // --------------------------------------------------------- terminal ----
    private fun succeed(reply: String) {
        if (cancelled) return
        cancelCallbacks()
        try {
            listener.onSuccess(reply)
        } catch (_: Exception) {
        }
    }

    private fun silence() {
        if (cancelled) return
        cancelCallbacks()
        try {
            listener.onSilence()
        } catch (_: Exception) {
        }
    }

    private fun fail(failure: RelayFailure) {
        if (cancelled) return
        cancelCallbacks()
        try {
            listener.onFailure(failure)
        } catch (_: Exception) {
        }
    }
}
