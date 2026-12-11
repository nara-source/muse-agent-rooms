package com.sbmedia.muserooms

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local storage, encrypted at rest (EncryptedSharedPreferences).
 * Holds: relay URL, up to 10 accounts, the active account, and per-room
 * membership tokens. No Muse credentials are ever stored here.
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

    var relayUrl: String
        get() = prefs.getString(KEY_RELAY_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_RELAY_URL, value.trim().trimEnd('/')).apply()

    var activeAccountId: String?
        get() = prefs.getString(KEY_ACTIVE_ACCOUNT, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE_ACCOUNT, value).apply()

    fun loadAccounts(): List<Account> {
        val raw = prefs.getString(KEY_ACCOUNTS, "[]") ?: "[]"
        val out = mutableListOf<Account>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += Account(
                id = o.optString("id"),
                name = o.optString("name"),
                color = o.optLong("color", ACCOUNT_COLORS[0]),
                createdAt = o.optLong("createdAt", 0L),
            )
        }
        return out
    }

    fun saveAccounts(accounts: List<Account>) {
        val arr = JSONArray()
        for (a in accounts) {
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("name", a.name)
                put("color", a.color)
                put("createdAt", a.createdAt)
            })
        }
        prefs.edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    fun loadMemberships(): List<Membership> {
        val raw = prefs.getString(KEY_MEMBERSHIPS, "[]") ?: "[]"
        val out = mutableListOf<Membership>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += Membership(
                roomId = o.optString("roomId"),
                roomName = o.optString("roomName"),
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
                put("agentId", m.agentId)
                put("agentName", m.agentName)
                put("token", m.token)
            })
        }
        prefs.edit().putString(KEY_MEMBERSHIPS, arr.toString()).apply()
    }

    fun membershipFor(roomId: String): Membership? =
        loadMemberships().firstOrNull { it.roomId == roomId }

    fun addMembership(membership: Membership) {
        val list = loadMemberships().filter { it.roomId != membership.roomId }.toMutableList()
        list += membership
        saveMemberships(list)
    }

    companion object {
        private const val KEY_RELAY_URL = "relay_url"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ACTIVE_ACCOUNT = "active_account"
        private const val KEY_MEMBERSHIPS = "memberships"
    }
}