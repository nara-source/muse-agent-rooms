package com.sbmedia.muserooms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers the muse.ai thread URL of a room for one account, mirroring
 * Muse Holder 1.1.18's `named_room_chats` table (accountId, roomId,
 * threadUrl, updatedAt). The relay records the URL once a room chat has
 * been found in the agent's WebView, so the next relay for the same
 * (account, room) can open that thread directly instead of searching
 * the chat list again.
 *
 * Only the thread URL is stored — never any chat content or session data.
 */
object RoomChatStore {
    private const val FILE_NAME = "named_room_chats.json"

    fun get(context: Context, accountId: String, roomId: String): String? {
        return loadAll(context).firstOrNull {
            it.first == accountId && it.second == roomId
        }?.third
    }

    fun save(context: Context, accountId: String, roomId: String, threadUrl: String) {
        val url = threadUrl.trim()
        if (url.isEmpty()) return
        val list = loadAll(context)
            .filterNot { it.first == accountId && it.second == roomId }
            .toMutableList()
        list += Triple(accountId, roomId, url)
        saveAll(context, list)
    }

    fun clear(context: Context, accountId: String, roomId: String) {
        saveAll(
            context,
            loadAll(context).filterNot { it.first == accountId && it.second == roomId },
        )
    }

    private fun loadAll(context: Context): List<Triple<String, String, String>> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<Triple<String, String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val accountId = o.optString("accountId", "")
                val roomId = o.optString("roomId", "")
                val threadUrl = o.optString("threadUrl", "")
                if (accountId.isNotEmpty() && roomId.isNotEmpty() && threadUrl.isNotEmpty()) {
                    out += Triple(accountId, roomId, threadUrl)
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveAll(context: Context, list: List<Triple<String, String, String>>) {
        val arr = JSONArray()
        for ((accountId, roomId, threadUrl) in list) {
            arr.put(
                JSONObject().apply {
                    put("accountId", accountId)
                    put("roomId", roomId)
                    put("threadUrl", threadUrl)
                    put("updatedAt", System.currentTimeMillis())
                },
            )
        }
        try {
            val dir = context.filesDir
            val tmp = File(dir, "$FILE_NAME.tmp")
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
