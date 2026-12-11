package com.sbmedia.muserooms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Foreground service that runs ONE relay job for one account, in that
 * account's process (:accN), mirroring Muse Holder 1.1.18's RelayService:
 *
 *  - a background WebView (JS on, DOM storage on, database on, cookies
 *    accepted incl. third-party) measured/laid out full-screen, with
 *    focus requested and timers resumed;
 *  - a MuseRelayDriver driving the muse.ai page (find room chat, type
 *    the prompt, poll the reply);
 *  - on success the reply is posted to the Railway relay as a message
 *    from the agent; on failure a broadcast with the failure reason is
 *    sent so the UI can explain it.
 *
 * The service verifies its own process suffix before creating the
 * WebView — a relay for slot N must run as :accN so it shares that
 * account's isolated WebView data directory.
 */
open class RelayService : Service() {
    companion object {
        const val EXTRA_ROOM_ID = "roomId"
        const val EXTRA_ROOM_NAME = "roomName"
        const val EXTRA_ACCOUNT_ID = "accountId"
        const val EXTRA_ACCOUNT_NAME = "accountName"
        const val EXTRA_PROMPT = "prompt"
        const val EXTRA_NAMED_CHAT_URL = "namedChatUrl"
        const val EXTRA_ROOM_TOKEN = "roomToken"
        const val EXTRA_ROOM_LINK = "roomLink"
        const val EXTRA_MESSAGE_ID = "messageId"
        const val ACTION_RELAY_STARTED = "com.sbmedia.muserooms.RELAY_STARTED"
        const val ACTION_RELAY_DONE = "com.sbmedia.muserooms.RELAY_DONE"
        const val ACTION_RELAY_FAILED = "com.sbmedia.muserooms.RELAY_FAILED"
        const val CHANNEL_ID = "muse_rooms_relay"
        const val NOTIFICATION_ID = 4201
        const val LOAD_TIMEOUT_MS = 30_000L

        fun startJob(context: Context, slot: Int, job: RelayJob) {
            val cls = serviceClassFor(slot)
            val intent = Intent(context, cls).apply {
                putExtra(EXTRA_ROOM_ID, job.roomId)
                putExtra(EXTRA_ROOM_NAME, job.roomName)
                putExtra(EXTRA_ACCOUNT_ID, job.accountId)
                putExtra(EXTRA_ACCOUNT_NAME, job.accountName)
                putExtra(EXTRA_PROMPT, job.prompt)
                putExtra(EXTRA_NAMED_CHAT_URL, job.namedChatUrl)
                putExtra(EXTRA_ROOM_TOKEN, job.roomToken)
                putExtra(EXTRA_ROOM_LINK, job.roomLink)
                putExtra(EXTRA_MESSAGE_ID, job.messageId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun serviceClassFor(slot: Int): Class<out RelayService> = when (slot) {
            0 -> RelayServiceAcc0::class.java
            1 -> RelayServiceAcc1::class.java
            2 -> RelayServiceAcc2::class.java
            3 -> RelayServiceAcc3::class.java
            4 -> RelayServiceAcc4::class.java
            5 -> RelayServiceAcc5::class.java
            6 -> RelayServiceAcc6::class.java
            7 -> RelayServiceAcc7::class.java
            8 -> RelayServiceAcc8::class.java
            else -> RelayServiceAcc9::class.java
        }
    }

    data class RelayJob(
        val roomId: String,
        val roomName: String,
        val accountId: String,
        val accountName: String,
        val prompt: String,
        val namedChatUrl: String?,
        val roomToken: String,
        val roomLink: String?,
        val messageId: String?,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var driver: MuseRelayDriver? = null
    private var webView: WebView? = null
    private var job: RelayJob? = null
    private var loadTimer: Runnable? = null
    private var finishing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm?.getNotificationChannel(CHANNEL_ID) == null) {
                nm?.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Relay Muse",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Menjalankan relay jawaban agent Muse ke room"
                    },
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val slot = MuseApp.webViewSuffix?.removePrefix("acc")?.toIntOrNull() ?: -1
        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID) ?: ""
        val account = AccountStore.find(this, accountId)
        if (account == null || account.slot != slot || slot < 0) {
            sendFailed(accountId, "", RelayFailure.NOT_LOGGED_IN, intent.getStringExtra(EXTRA_MESSAGE_ID))
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (driver != null) {
            // One relay at a time per account.
            return START_NOT_STICKY
        }
        job = RelayJob(
            roomId = intent.getStringExtra(EXTRA_ROOM_ID) ?: "",
            roomName = intent.getStringExtra(EXTRA_ROOM_NAME) ?: "",
            accountId = accountId,
            accountName = intent.getStringExtra(EXTRA_ACCOUNT_NAME) ?: account.name,
            prompt = intent.getStringExtra(EXTRA_PROMPT) ?: "",
            namedChatUrl = intent.getStringExtra(EXTRA_NAMED_CHAT_URL),
            roomToken = intent.getStringExtra(EXTRA_ROOM_TOKEN) ?: "",
            roomLink = intent.getStringExtra(EXTRA_ROOM_LINK),
            messageId = intent.getStringExtra(EXTRA_MESSAGE_ID),
        )
        val current = job ?: run {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (current.roomId.isBlank() || current.prompt.isBlank() || current.roomToken.isBlank()) {
            sendFailed(accountId, current.roomId, RelayFailure.SEND_FAILED, current.messageId)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Relay Muse")
                .setContentText("Menjawab sebagai ${current.accountName} di ${current.roomName}")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Relay Muse")
                .setContentText("Menjawab sebagai ${current.accountName} di ${current.roomName}")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        }
        startForeground(NOTIFICATION_ID, notification)
        sendStarted(current)

        // The process suffix must match the account slot, otherwise this
        // WebView would read the wrong account's cookies.
        if (MuseApp.webViewSuffix != "acc" + account.slot) {
            fail(RelayFailure.NOT_LOGGED_IN)
            return START_NOT_STICKY
        }
        // No cookie check here: cookies alone cannot prove a login —
        // muse.ai also sets cookies on its login page. The real check
        // (signed-in chat UI present, no login UI) runs in
        // MuseRelayDriver.start() via JavaScript once the page loads.

        val container = FrameLayout(this)
        val view = WebView(this)
        val settings: WebSettings = view.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // Full Chrome UA (no "wv"): same reason as AccountActivity —
        // Google sign-in is rejected inside a stock Android WebView.
        MuseJs.applyChromeUserAgent(settings)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest,
            ): Boolean {
                // muse.ai + the Google login hosts stay inside this
                // WebView; anything else is dropped (a background
                // service must not open a browser on its own).
                return !MuseJs.shouldStayInWebView(request.url?.host)
            }

            override fun onPageFinished(v: WebView?, url: String?) {
                loadTimer?.let { handler.removeCallbacks(it) }
                super.onPageFinished(v, url)
                // MuseRelayDriver.start() verifies the real login via
                // JavaScript before doing anything with the page.
                if (driver == null && !finishing) startDriver(view, current)
            }
        }
        container.addView(view)
        webView = view
        try {
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1080, 1920)
            view.requestFocus()
            view.resumeTimers()
        } catch (_: Exception) {
        }
        val load = Runnable {
            if (driver == null && !finishing) {
                fail(RelayFailure.PAGE_ERROR)
            }
        }
        loadTimer = load
        handler.postDelayed(load, LOAD_TIMEOUT_MS)
        val startUrl = if (!current.namedChatUrl.isNullOrBlank() &&
            MuseJs.isRoomChatUrl(current.namedChatUrl)
        ) {
            current.namedChatUrl
        } else {
            MUSE_URL
        }
        try {
            view.loadUrl(startUrl)
        } catch (_: Exception) {
            fail(RelayFailure.PAGE_ERROR)
        }
        return START_NOT_STICKY
    }

    private fun startDriver(view: WebView, current: RelayJob) {
        val drv = MuseRelayDriver(
            webView = view,
            request = MuseRelayDriver.RelayRequest(
                roomId = current.roomId,
                roomName = current.roomName,
                accountId = current.accountId,
                accountName = current.accountName,
                prompt = current.prompt,
                namedChatUrl = current.namedChatUrl,
            ),
            handler = handler,
            listener = object : MuseRelayDriver.Listener {
                override fun onStage(stage: MuseRelayDriver.RelayStage) {
                    // Stage changes are only surfaced through the UI's
                    // relay-status text; nothing else needs them here.
                }

                override fun onRoomChatResolved(url: String, stale: Boolean) {
                    if (MuseJs.isRoomChatUrl(url)) {
                        RoomChatStore.save(this@RelayService, current.accountId, current.roomId, url)
                    }
                }

                override fun onSuccess(reply: String) {
                    val clean = RelayEngine.stripRoomPromptLines(reply, current.roomName, current.roomLink)
                        .trim()
                    if (clean.isBlank()) {
                        fail(RelayFailure.SEND_FAILED)
                        return
                    }
                    scope.launch {
                        val store = Store(this@RelayService)
                        val ok = try {
                            RelayApi(store.relayUrl)
                                .postMessage(current.roomId, current.roomToken, clean)
                            true
                        } catch (_: Exception) {
                            false
                        }
                        handler.post {
                            if (ok) {
                                sendDone(current)
                                finish()
                            } else {
                                fail(RelayFailure.SEND_FAILED)
                            }
                        }
                    }
                }

                override fun onFailure(failure: RelayFailure) {
                    fail(failure)
                }

                override fun onSilence() {
                    // The agent stayed silent: no message is posted and
                    // the job simply ends without an error broadcast.
                    finish()
                }
            },
        )
        driver = drv
        drv.start()
    }

    private fun sendStarted(current: RelayJob) {
        val b = Intent(ACTION_RELAY_STARTED)
        b.putExtra(EXTRA_ACCOUNT_ID, current.accountId)
        b.putExtra(EXTRA_ROOM_ID, current.roomId)
        b.putExtra(EXTRA_ACCOUNT_NAME, current.accountName)
        sendBroadcast(b)
    }

    private fun sendDone(current: RelayJob) {
        val b = Intent(ACTION_RELAY_DONE)
        b.putExtra(EXTRA_ACCOUNT_ID, current.accountId)
        b.putExtra(EXTRA_ROOM_ID, current.roomId)
        b.putExtra(EXTRA_ACCOUNT_NAME, current.accountName)
        sendBroadcast(b)
    }

    private fun sendFailed(accountId: String, roomId: String, failure: RelayFailure, messageId: String?) {
        val b = Intent(ACTION_RELAY_FAILED)
        b.putExtra(EXTRA_ACCOUNT_ID, accountId)
        b.putExtra(EXTRA_ROOM_ID, roomId)
        b.putExtra("failure", failure.name)
        b.putExtra(EXTRA_MESSAGE_ID, messageId)
        sendBroadcast(b)
    }

    private fun fail(failure: RelayFailure) {
        val current = job
        if (current != null) {
            sendFailed(current.accountId, current.roomId, failure, current.messageId)
        }
        finish()
    }

    private fun finish() {
        if (finishing) return
        finishing = true
        driver?.cancel()
        driver = null
        loadTimer?.let { handler.removeCallbacks(it) }
        loadTimer = null
        try {
            webView?.destroy()
        } catch (_: Exception) {
        }
        webView = null
        stopSelf()
    }

    override fun onDestroy() {
        driver?.cancel()
        driver = null
        loadTimer?.let { handler.removeCallbacks(it) }
        loadTimer = null
        try {
            webView?.destroy()
        } catch (_: Exception) {
        }
        webView = null
        super.onDestroy()
    }
}

class RelayServiceAcc0 : RelayService()
class RelayServiceAcc1 : RelayService()
class RelayServiceAcc2 : RelayService()
class RelayServiceAcc3 : RelayService()
class RelayServiceAcc4 : RelayService()
class RelayServiceAcc5 : RelayService()
class RelayServiceAcc6 : RelayService()
class RelayServiceAcc7 : RelayService()
class RelayServiceAcc8 : RelayService()
class RelayServiceAcc9 : RelayService()
