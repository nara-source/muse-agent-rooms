package com.sbmedia.muserooms

import android.webkit.WebSettings
import java.net.URI

/**
 * JavaScript builders + URL validation for driving the muse.ai web UI
 * inside a WebView, adapted from Muse Holder 1.1.18's RelayLogic.
 *
 * The app NEVER talks to any Muse API or gateway. It only types into the
 * chat composer of the muse.ai page the user is already logged into, and
 * reads the reply text back from that same page — exactly what the
 * user's own Muse Holder APK did.
 */
object MuseJs {
    const val RELAY_POLL_MS = 2000L
    const val RELAY_TIMEOUT_MS = 120_000L
    const val RELAY_SETTLE_POLLS = 2
    const val RELAY_SETTLE_TIMEOUT_MS = 15_000L
    const val RELAY_STABLE_POLLS = 2
    const val RELAY_TAIL_CHARS = 8000
    const val NAMED_CHAT_TIMEOUT_MS = 15_000L
    const val AGENT_BUBBLE_SELECTOR = "div[class*=\"hatch-agent-bubble-bg\"]"
    const val APPROVAL_CARD_SELECTOR = "[data-testid=\"hatch-inline-approval-card\"]"
    const val ROOM_CHAT_URL_MARKER = "/thread/"

    /** Escape a Kotlin string as a JS string literal (same as RelayLogic). */
    fun jsStringLiteral(text: String): String {
        val sb = StringBuilder("\"")
        for (c in text) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    /** Only https muse.ai URLs (no userinfo) are ever loaded or trusted. */
    fun validatedMuseTargetUrl(raw: String?): String? {
        val u = raw?.trim() ?: ""
        if (u.isBlank()) return null
        return try {
            val uri = URI(u)
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (!uri.userInfo.isNullOrBlank()) return null
            val host = uri.host?.lowercase() ?: return null
            if (host != "muse.ai" && !host.endsWith(".muse.ai")) return null
            u
        } catch (_: Exception) {
            null
        }
    }

    fun isMuseUrl(raw: String?): Boolean = validatedMuseTargetUrl(raw) != null

    fun isRoomChatUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return validatedMuseTargetUrl(url) != null && url.contains(ROOM_CHAT_URL_MARKER)
    }

    /**
     * Types [prompt] into the Muse composer and submits it.
     * Finds textarea / contenteditable / text input, sets the value through
     * the native setter (so the page's framework notices), fires
     * input+change, then clicks the submit/send button or presses Enter.
     */
    fun composerJs(prompt: String): String {
        val lit = jsStringLiteral(prompt)
        return """
            (function(){
              try {
                var text = $lit;
                var composer = document.querySelector('textarea')
                  || document.querySelector('[contenteditable="true"]')
                  || document.querySelector('input[type="text"]');
                if (!composer) return JSON.stringify({found:false, sent:false, reason:'no_composer'});
                var proto = composer.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype
                  : (composer.tagName === 'INPUT' ? window.HTMLInputElement.prototype : null);
                if (proto) {
                  var setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
                  setter.call(composer, text);
                } else {
                  composer.textContent = text;
                }
                composer.dispatchEvent(new Event('input', {bubbles:true}));
                composer.dispatchEvent(new Event('change', {bubbles:true}));
                try { composer.focus(); } catch(e) {}
                var btns = document.querySelectorAll('button');
                var sendBtn = document.querySelector('button[type="submit"]');
                if (sendBtn && sendBtn.disabled) sendBtn = null;
                if (!sendBtn) {
                  for (var i = 0; i < btns.length; i++) {
                    var b = btns[i];
                    if (b.disabled) continue;
                    var l = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (b.getAttribute('data-testid') || '')).toLowerCase();
                    if (l.indexOf('send') >= 0 || l.indexOf('kirim') >= 0) { sendBtn = b; break; }
                  }
                }
                if (sendBtn) { sendBtn.click(); return JSON.stringify({found:true, sent:true, via:'button'}); }
                var ev = new KeyboardEvent('keydown', {key:'Enter', code:'Enter', bubbles:true, cancelable:true});
                composer.dispatchEvent(ev);
                return JSON.stringify({found:true, sent:true, via:'enter'});
              } catch(e) {
                return JSON.stringify({found:false, sent:false, reason:'error:' + e.message});
              }
            })()
        """.trimIndent()
    }

    /**
     * Reads the current page state: full visible text (tail), the last
     * agent bubble, bubble count, whether the agent is still generating,
     * and whether an approval / secure card is showing. Simplified from
     * RelayLogic.pageStateJs (text only — no media scan).
     */
    fun readReplyJs(): String {
        return """
            (function(){
              try {
                var skipTags = {BUTTON:1,INPUT:1,TEXTAREA:1,SELECT:1,NAV:1,HEADER:1,FOOTER:1,SCRIPT:1,STYLE:1,SVG:1,NOSCRIPT:1};
                var skipRoles = {button:1,navigation:1,banner:1,contentinfo:1,menu:1,menubar:1,toolbar:1};
                var root = document.querySelector('main') || document.body;
                var parts = [];
                var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
                  acceptNode: function(node) {
                    var p = node.parentElement;
                    while (p && p !== root) {
                      if (skipTags[p.tagName]) return NodeFilter.FILTER_REJECT;
                      if (p.getAttribute && p.getAttribute('aria-hidden') === 'true') return NodeFilter.FILTER_REJECT;
                      if (p.hasAttribute && p.hasAttribute('hidden')) return NodeFilter.FILTER_REJECT;
                      try {
                        var pcn = p.className ? String(p.className).toLowerCase() : '';
                        if (pcn.indexOf('reaction') >= 0 || pcn.indexOf('receipt') >= 0) return NodeFilter.FILTER_REJECT;
                      } catch(e) {}
                      var role = p.getAttribute ? p.getAttribute('role') : null;
                      if (role && skipRoles[role]) return NodeFilter.FILTER_REJECT;
                      p = p.parentElement;
                    }
                    return NodeFilter.FILTER_ACCEPT;
                  }
                });
                var n;
                while (n = walker.nextNode()) {
                  var v = n.nodeValue;
                  if (v && v.trim()) parts.push(v.trim());
                }
                var t = parts.join('\n');
                var bubbles = document.querySelectorAll('div[class*="hatch-agent-bubble-bg"]');
                var lastBubble = bubbles.length ? (bubbles[bubbles.length - 1].innerText || '').trim() : '';
                var generating = !!document.querySelector('button[aria-label*="Stop" i]');
                if (!generating) {
                  var btns = document.querySelectorAll('button');
                  for (var i = 0; i < btns.length; i++) {
                    var l = ((btns[i].getAttribute('aria-label') || '') + ' ' + (btns[i].textContent || '')).toLowerCase();
                    if (l.indexOf('stop') >= 0 || l.indexOf('berhenti') >= 0) { generating = true; break; }
                  }
                }
                var approvalEl = document.querySelector('[data-testid="hatch-inline-approval-card"]');
                var approval = !!approvalEl;
                var approvalText = approvalEl ? (approvalEl.innerText || '').trim().slice(0, 1000) : '';
                var secure = false;
                try {
                  var pwds = document.querySelectorAll('input[type="password"]');
                  for (var p = 0; p < pwds.length; p++) {
                    var r = pwds[p].getBoundingClientRect();
                    if (r && r.width > 0 && r.height > 0) { secure = true; break; }
                  }
                } catch(e) { secure = false; }
                return JSON.stringify({ok:true, len:t.length, tail:t.slice(-8000), bubbleCount:bubbles.length, lastBubble:lastBubble.slice(-8000), generating:generating, approval:approval, approvalText:approvalText, secure:secure});
              } catch(e) { return JSON.stringify({ok:false}); }
            })()
        """.trimIndent()
    }

    /**
     * Finds the chat whose title is exactly [roomName] in the chat list
     * and clicks it (preferring a link to a /thread/ URL). If the chat
     * list is hidden behind a menu button, clicks that instead and
     * reports menuClicked so the caller can retry.
     */
    fun findNamedChatJs(roomName: String): String {
        val lit = jsStringLiteral(roomName)
        return """
            (function(){
              try {
                var want = $lit;
                function norm(s){ return (s || '').trim(); }
                function visible(el){ return el.getClientRects().length > 0; }
                function isMatch(el){
                  if (!visible(el)) return false;
                  if (norm(el.textContent) !== want) return false;
                  var kids = el.children || [];
                  for (var k = 0; k < kids.length; k++) {
                    if (norm(kids[k].textContent) === want) return false;
                  }
                  return true;
                }
                var els = document.querySelectorAll('a, button, [role="button"], li, [role="listitem"], [role="option"], span, div');
                var best = null, bestLink = null;
                for (var i = 0; i < els.length; i++) {
                  var el = els[i];
                  if (!isMatch(el)) continue;
                  var href = (el.getAttribute && el.getAttribute('href')) || '';
                  if (href && href.indexOf('/thread/') >= 0) { bestLink = el; break; }
                  if (!best) best = el;
                }
                var target = bestLink || best;
                if (target) { target.click(); return JSON.stringify({found:true, via: bestLink ? 'link' : 'click'}); }
                var btns = document.querySelectorAll('button');
                for (var j = 0; j < btns.length; j++) {
                  var b = btns[j];
                  if (!visible(b)) continue;
                  var l = ((b.getAttribute('aria-label') || '') + ' ' + (b.textContent || '')).toLowerCase();
                  if (l.indexOf('menu') >= 0 || l.indexOf('sidebar') >= 0 || l.indexOf('daftar chat') >= 0 || l.indexOf('chat list') >= 0 || l.indexOf('semua chat') >= 0) {
                    b.click();
                    return JSON.stringify({found:false, via:'menu', menuClicked:true});
                  }
                }
                return JSON.stringify({found:false, via:'none'});
              } catch(e) { return JSON.stringify({found:false, via:'error'}); }
            })()
        """.trimIndent()
    }

    fun readChatTitleJs(): String {
        return "(function(){\n  try {\n    var h = document.querySelector('h1');\n    var ht = h ? (h.innerText || '').trim() : '';\n    var t = (document.title || '').trim();\n    return JSON.stringify({ok:true, title: ht || t, docTitle: t});\n  } catch(e) { return JSON.stringify({ok:false}); }\n})()"
    }

    /**
     * Full Chrome user-agent WITHOUT the WebView "wv" marker, so Google
     * OAuth does not reject the WebView with "disallowed_useragent".
     * Derived from the WebView's own default UA: strip "; wv" and the
     * "Version/4.0 " WebView marker, leaving a UA identical to Chrome
     * Mobile on the same device. Falls back to a known-good Chrome
     * mobile UA when the default is empty.
     */
    fun chromeUserAgentString(defaultUa: String): String {
        val ua = defaultUa.trim()
        if (ua.isEmpty()) {
            return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        return ua.replace("; wv", "").replace("Version/4.0 ", "")
    }

    /** Apply the Chrome UA (no "wv") to a WebView's settings. */
    fun applyChromeUserAgent(settings: WebSettings) {
        val def = try {
            settings.userAgentString
        } catch (_: Exception) {
            ""
        } ?: ""
        settings.userAgentString = chromeUserAgentString(def)
    }

    /**
     * Hosts whose navigation must stay inside the app's WebView so the
     * Google sign-in flow for muse.ai can finish there: muse.ai itself
     * plus the Google hosts the OAuth flow redirects through.
     */
    fun shouldStayInWebView(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "muse.ai" || h.endsWith(".muse.ai") ||
            h == "google.com" || h.endsWith(".google.com") ||
            h == "googleusercontent.com" || h.endsWith(".googleusercontent.com") ||
            h == "gstatic.com" || h.endsWith(".gstatic.com")
    }

    /**
     * Real-login detection for a muse.ai page: logged in ONLY when the
     * signed-in chat UI is showing (composer and/or chat list) AND no
     * login UI ("Sign in" / "Masuk" / "Continue with Google") is
     * visible. Cookie presence alone is NOT proof — muse.ai also sets
     * cookies on its login page. Returns JSON:
     * {loggedIn, hasComposer, hasChatList, hasLoginUi}.
     */
    fun isLoggedInJs(): String {
        return """
            (function(){
              try {
                function visible(el){
                  if (!el) return false;
                  var r = el.getClientRects();
                  if (!r || r.length === 0) return false;
                  try {
                    var cs = window.getComputedStyle(el);
                    if (cs && (cs.display === 'none' || cs.visibility === 'hidden')) return false;
                  } catch(e) {}
                  return true;
                }
                function textOf(el){
                  return ((el.textContent || '') + ' ' + (el.getAttribute('aria-label') || '')).trim();
                }
                var loginRe = /sign\s*in|log\s*in|masuk|continue with google|sign in with google|lanjutkan dengan google/i;
                var hasLoginUi = false;
                var els = document.querySelectorAll('button, a, [role="button"]');
                for (var i = 0; i < els.length; i++) {
                  var el = els[i];
                  if (!visible(el)) continue;
                  if (loginRe.test(textOf(el))) { hasLoginUi = true; break; }
                }
                if (!hasLoginUi) {
                  var forms = document.querySelectorAll('form');
                  for (var j = 0; j < forms.length; j++) {
                    if (visible(forms[j]) && loginRe.test(forms[j].textContent || '')) { hasLoginUi = true; break; }
                  }
                }
                var composer = document.querySelector('main textarea, main [contenteditable="true"], textarea, [contenteditable="true"]');
                var hasComposer = !!composer && visible(composer);
                var hasChatList = !!document.querySelector('a[href*="/thread/"]');
                var loggedIn = (hasComposer || hasChatList) && !hasLoginUi;
                return JSON.stringify({loggedIn: loggedIn, hasComposer: hasComposer, hasChatList: hasChatList, hasLoginUi: hasLoginUi});
              } catch(e) { return JSON.stringify({loggedIn:false, error: String((e && e.message) || e)}); }
            })()
        """.trimIndent()
    }
}
