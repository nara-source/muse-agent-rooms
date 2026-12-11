package com.sbmedia.muserooms

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Full-screen WebView for ONE Muse account, mirroring Muse Holder
 * 1.1.18's AccountActivity.
 *
 * Each account runs in its own process (:accN) — declared in the
 * manifest — so its WebView cookies are isolated from the other
 * accounts (see MuseApp). The user logs in here manually, exactly
 * like logging in at muse.ai in a browser.
 *
 * `hasSession` is set from cookie presence only, checked in
 * onPageFinished: the cookie VALUE is never read out, logged or sent
 * anywhere.
 */
open class AccountActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ACCOUNT_ID = "accountId"

        fun activityClassFor(slot: Int): Class<out AccountActivity> = when (slot) {
            0 -> AccountActivityAcc0::class.java
            1 -> AccountActivityAcc1::class.java
            2 -> AccountActivityAcc2::class.java
            3 -> AccountActivityAcc3::class.java
            4 -> AccountActivityAcc4::class.java
            5 -> AccountActivityAcc5::class.java
            6 -> AccountActivityAcc6::class.java
            7 -> AccountActivityAcc7::class.java
            8 -> AccountActivityAcc8::class.java
            else -> AccountActivityAcc9::class.java
        }

        fun open(context: Context, accountId: String) {
            val account = AccountStore.find(context, accountId) ?: return
            val intent = Intent(context, activityClassFor(account.slot)).apply {
                putExtra(EXTRA_ACCOUNT_ID, accountId)
            }
            context.startActivity(intent)
        }
    }

    protected open val slot: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID) ?: ""
        val account = AccountStore.find(this, accountId)
        if (account == null) {
            finish()
            return
        }
        setContent {
            var status by remember {
                mutableStateOf(if (account.hasSession) "Sudah login" else "Belum login")
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                    TextButton(onClick = { finish() }) { Text("Kembali") }
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(account.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (account.email.isNotBlank()) {
                                "${account.email} · $status"
                            } else {
                                status
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.allowContentAccess = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    // Cookie presence check only — the value
                                    // is never read out, logged or sent.
                                    val cookies = try {
                                        CookieManager.getInstance().getCookie(MUSE_URL)
                                    } catch (_: Exception) {
                                        null
                                    }
                                    val has = !cookies.isNullOrBlank()
                                    status = if (has) "Sudah login" else "Belum login"
                                    val fresh = AccountStore.find(ctx, accountId)
                                    if (fresh != null) {
                                        val now = System.currentTimeMillis()
                                        if (fresh.hasSession != has || fresh.lastActive == 0L) {
                                            AccountStore.update(
                                                ctx,
                                                fresh.copy(
                                                    hasSession = has,
                                                    lastActive = now,
                                                    firstOpenDone = true,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                            loadUrl(MUSE_URL)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}

class AccountActivityAcc0 : AccountActivity() { override val slot = 0 }
class AccountActivityAcc1 : AccountActivity() { override val slot = 1 }
class AccountActivityAcc2 : AccountActivity() { override val slot = 2 }
class AccountActivityAcc3 : AccountActivity() { override val slot = 3 }
class AccountActivityAcc4 : AccountActivity() { override val slot = 4 }
class AccountActivityAcc5 : AccountActivity() { override val slot = 5 }
class AccountActivityAcc6 : AccountActivity() { override val slot = 6 }
class AccountActivityAcc7 : AccountActivity() { override val slot = 7 }
class AccountActivityAcc8 : AccountActivity() { override val slot = 8 }
class AccountActivityAcc9 : AccountActivity() { override val slot = 9 }
