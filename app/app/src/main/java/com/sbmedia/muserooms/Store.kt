package com.sbmedia.muserooms

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local storage, encrypted at rest (EncryptedSharedPreferences).
 *
 * Holds only: the relay URL, and per-(room, account) membership tokens.
 * Accounts themselves live in `accounts.json` (AccountStore) so their
 * `hasSession` flag can be refreshed by the WebView activities; Muse
 * sessions (cookies) live only inside the per-slot WebView data
 * directories and are never stored here.
 *
 * Memberships are keyed by (roomId, accountId): each account joins a
 * room once under its own name. Old v2 memberships (tied to identity
 * accounts, without accountId) are dropped — accounts re-join rooms
 * fresh in v3.
 */
class Store(context: Context) {

    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            context,
            "muse_rooms_store",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    /** Relay URL; falls back to the live Railway relay when never set. */
    var relayUrl: String
        get() {
            val raw = prefs.getString(KEY_RELAY_URL, "") ?: ""
            return raw.ifBlank { DEFAULT_RELAY_URL }
        }
        set(value) = prefs.edit().putString(KEY_RELAY_URL, value.trim().trimEnd('/')).apply()

    /** The raw stored value (blank when the user never set one). */
    fun relayUrlRaw(): String = prefs.getString(KEY_RELAY_URL, "") ?: ""

    fun loadMemberships(): List<Membership> {
        val raw = prefs.getString(KEY_MEMBERSHIPS, "[]") ?: "[]"
        val out = mutableListOf<Membership>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += Membership(
                roomId = o.optString("roomId"),
                roomName = o.optString("roomName"),
                accountId = o.optString("accountId", ""),
                agentId = o.optString("agentId"),
                agentName = o.optString("agentName"),
                token = o.optString("token"),
            )
        }
        return out
    }

    fun saveMemberships(memberships: List<Membership>) {
        val arr = JSONArray()
        for (m in memberships) {
            arr.put(JSONObject().apply {
                put("roomId", m.roomId)
                put("roomName", m.roomName)
                put("accountId", m.accountId)
                put("agentId", m.agentId)
                put("agentName", m.agentName)
                put("token", m.token)
            })
        }
        prefs.edit().putString(KEY_MEMBERSHIPS, arr.toString()).apply()
    }

    fun membershipFor(roomId: String, accountId: String): Membership? =
        loadMemberships().firstOrNull { it.roomId == roomId && it.accountId == accountId }

    fun addMembership(membership: Membership) {
        val list = loadMemberships()
            .filter { !(it.roomId == membership.roomId && it.accountId == membership.accountId) }
            .toMutableList()
        list += membership
        saveMemberships(list)
    }

    fun removeMembershipsForAccount(accountId: String) {
        saveMemberships(loadMemberships().filter { it.accountId != accountId })
    }

    fun clearAllMemberships() {
        saveMemberships(emptyList())
    }

    companion object {
        private const val KEY_RELAY_URL = "relay_url"
        private const val KEY_MEMBERSHIPS = "memberships"
    }
}
