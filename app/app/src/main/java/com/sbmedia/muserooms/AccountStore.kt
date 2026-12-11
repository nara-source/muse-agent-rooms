package com.sbmedia.muserooms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Storage for the up-to-10 Muse accounts, mirroring Muse Holder 1.1.18's
 * AccountStore: a plain `accounts.json` in the app files dir, written
 * atomically via a `.tmp` file + rename. No password, token or API key is
 * ever stored here — the session lives only as WebView cookies.
 */
object AccountStore {
    const val DEFAULT_URL = MUSE_URL
    const val MAX_ACCOUNTS = 10
    private const val FILE_NAME = "accounts.json"
    private const val FILE_TMP = "accounts.json.tmp"

    fun loadAll(context: Context): List<Account> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<Account>()
            for (i in 0 until arr.length()) {
                fromJson(arr.optJSONObject(i) ?: continue)?.let { out += it }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun find(context: Context, id: String): Account? {
        if (id.isBlank()) return null
        return loadAll(context).firstOrNull { it.id == id }
    }

    fun slotOf(context: Context, id: String): Int = find(context, id)?.slot ?: -1

    /** Adds a new account in the first free slot (0..9), or null when full. */
    fun add(context: Context, name: String, email: String, colorIndex: Int): Account? {
        val list = loadAll(context)
        if (list.size >= MAX_ACCOUNTS) return null
        val slot = firstFreeSlot(list)
        if (slot < 0) return null
        val account = Account(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "Akun ${list.size + 1}" },
            email = email.trim(),
            url = DEFAULT_URL,
            colorIndex = colorIndex.coerceIn(0, ACCOUNT_COLORS.size - 1),
            createdAt = System.currentTimeMillis(),
            lastActive = 0L,
            hasSession = false,
            slot = slot,
            firstOpenDone = false,
            avatarPath = "",
        )
        saveAll(context, list + account)
        return account
    }

    fun update(context: Context, account: Account) {
        val list = loadAll(context).toMutableList()
        val idx = list.indexOfFirst { it.id == account.id }
        if (idx >= 0) {
            list[idx] = account
            saveAll(context, list)
        }
    }

    fun delete(context: Context, id: String) {
        saveAll(context, loadAll(context).filter { it.id != id })
    }

    fun deleteAll(context: Context) {
        saveAll(context, emptyList())
    }

    /** Clears only the session flags (account stays in the list). */
    fun clearSessionFlags(context: Context, account: Account) {
        update(context, account.copy(hasSession = false, lastActive = 0L, firstOpenDone = false))
    }

    /** Deletes the whole WebView data directory of one slot (logout). */
    fun deleteWebViewData(context: Context, slot: Int) {
        try {
            val dataDir = context.applicationInfo.dataDir ?: return
            val dir = File(dataDir, "app_webview_acc$slot")
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {
        }
    }

    fun normalizeUrl(raw: String?): String {
        val u = raw?.trim() ?: ""
        if (u.isEmpty()) return DEFAULT_URL
        if (u.startsWith("http://") || u.startsWith("https://")) return u
        return "https://$u"
    }

    private fun firstFreeSlot(list: List<Account>): Int {
        val used = list.map { it.slot }.toSet()
        for (s in 0 until MAX_ACCOUNTS) {
            if (s !in used) return s
        }
        return -1
    }

    private fun saveAll(context: Context, list: List<Account>) {
        val arr = JSONArray()
        for (a in list) arr.put(toJson(a))
        synchronized(this) {
            try {
                val dir = context.filesDir
                val tmp = File(dir, FILE_TMP)
                val target = File(dir, FILE_NAME)
                tmp.writeText(arr.toString())
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun toJson(a: Account): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("name", a.name)
        put("email", a.email)
        put("url", a.url)
        put("colorIndex", a.colorIndex)
        put("createdAt", a.createdAt)
        put("lastActive", a.lastActive)
        put("hasSession", a.hasSession)
        put("slot", a.slot)
        put("firstOpenDone", a.firstOpenDone)
        put("avatarPath", a.avatarPath)
    }

    private fun fromJson(j: JSONObject): Account? {
        return try {
            Account(
                id = j.getString("id"),
                name = j.optString("name", "Akun"),
                email = j.optString("email", ""),
                url = j.optString("url", DEFAULT_URL).ifBlank { DEFAULT_URL },
                colorIndex = j.optInt("colorIndex", 0).coerceIn(0, ACCOUNT_COLORS.size - 1),
                createdAt = j.optLong("createdAt", 0L),
                lastActive = j.optLong("lastActive", 0L),
                hasSession = j.optBoolean("hasSession", false),
                slot = j.optInt("slot", -1),
                firstOpenDone = j.optBoolean("firstOpenDone", false),
                avatarPath = j.optString("avatarPath", ""),
            )
        } catch (_: Exception) {
            null
        }
    }
}
