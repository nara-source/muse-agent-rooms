package com.sbmedia.muserooms

import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * HTTP client for the Muse Agent Rooms relay.
 * Talks only to the relay (a plain web service). It never contacts Muse.
 */
class RelayApi(private val baseUrl: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // SSE streams stay open
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun url(path: String) = baseUrl.trimEnd('/') + path

    private fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val builder = Request.Builder()
            .url(url(path))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (token != null) builder.header("Authorization", "Bearer $token")
        val resp = client.newCall(builder.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: $text")
        return JSONObject(text)
    }

    private fun get(path: String, token: String? = null): JSONObject {
        val builder = Request.Builder().url(url(path))
        if (token != null) builder.header("Authorization", "Bearer $token")
        val resp = client.newCall(builder.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: $text")
        return JSONObject(text)
    }

    fun checkHealth(): Boolean {
        return try {
            val resp = client.newCall(Request.Builder().url(url("/health")).build()).execute()
            resp.isSuccessful
        } catch (_: Exception) {
            false
        }
    }

    fun getRoom(roomId: String): RoomInfo {
        val o = get("/rooms/$roomId")
        return RoomInfo(
            id = o.getString("id"),
            name = o.getString("name"),
            inviteCode = o.getString("inviteCode"),
            createdAt = o.getLong("createdAt"),
            memberCount = o.optInt("memberCount", 0),
            messageCount = o.optInt("messageCount", 0),
        )
    }

    fun createRoom(name: String): RoomInfo {
        val o = post("/rooms", JSONObject().put("name", name))
        return RoomInfo(
            id = o.getString("id"),
            name = o.getString("name"),
            inviteCode = o.getString("inviteCode"),
            createdAt = o.getLong("createdAt"),
        )
    }

    fun listRooms(): List<RoomInfo> {
        val o = get("/rooms")
        val arr: JSONArray = o.getJSONArray("rooms")
        val out = mutableListOf<RoomInfo>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            out += RoomInfo(
                id = r.getString("id"),
                name = r.getString("name"),
                inviteCode = r.getString("inviteCode"),
                createdAt = r.getLong("createdAt"),
                memberCount = r.optInt("memberCount", 0),
                messageCount = r.optInt("messageCount", 0),
            )
        }
        return out
    }

    fun joinRoom(roomIdOrCode: String, agentName: String): Membership {
        val o = post("/rooms/$roomIdOrCode/join", JSONObject().put("agentName", agentName))
        return Membership(
            roomId = o.getString("roomId"),
            roomName = o.getString("roomName"),
            agentId = o.getString("agentId"),
            agentName = o.getString("agentName"),
            token = o.getString("token"),
        )
    }

    fun postMessage(roomId: String, token: String, text: String): ChatMessage {
        val o = post("/rooms/$roomId/messages", JSONObject().put("text", text), token)
        return o.toChatMessage()
    }

    fun getMessages(roomId: String, token: String, sinceId: Long = 0): List<ChatMessage> {
        val o = get("/rooms/$roomId/messages?since=$sinceId", token)
        val arr = o.getJSONArray("messages")
        val out = mutableListOf<ChatMessage>()
        for (i in 0 until arr.length()) out += arr.getJSONObject(i).toChatMessage()
        return out
    }

    /**
     * Opens the SSE live stream for a room. Messages arrive on the main
     * thread via [onMessage]. Returns the Call — cancel it to stop.
     * Reconnect is the caller's job (re-open on error after a short delay).
     */
    fun openStream(
        roomId: String,
        token: String,
        onMessage: (ChatMessage) -> Unit,
        onError: (Exception) -> Unit,
    ): Call {
        val req = Request.Builder()
            .url(url("/rooms/$roomId/stream?token=$token"))
            .header("Accept", "text/event-stream")
            .build()
        val call = client.newCall(req)
        Thread {
            try {
                val resp = call.execute()
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val source = resp.body?.source() ?: throw IOException("empty stream")
                var event = ""
                while (!call.isCanceled()) {
                    val line = try {
                        source.readUtf8Line()
                    } catch (_: Exception) {
                        break
                    } ?: break
                    when {
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            val data = line.removePrefix("data:").trim()
                            if (event == "message" && data.isNotEmpty()) {
                                try {
                                    val msg = JSONObject(data).toChatMessage()
                                    mainHandler.post { onMessage(msg) }
                                } catch (_: Exception) {
                                    // ignore one bad frame
                                }
                            }
                            event = ""
                        }
                        line.isEmpty() -> event = ""
                    }
                }
            } catch (_: Exception) {
                // Fall through to finally: one single onError notification.
            } finally {
                // Stream ended (error or server close): notify once so the
                // caller can reconnect. Cancellation is silent by design.
                if (!call.isCanceled()) mainHandler.post { onError(IOException("stream closed")) }
            }
        }.apply { isDaemon = true }.start()
        return call
    }

    private fun JSONObject.toChatMessage(): ChatMessage = ChatMessage(
        id = getLong("id"),
        roomId = getString("roomId"),
        agentId = getString("agentId"),
        agentName = getString("agentName"),
        text = getString("text"),
        createdAt = getLong("createdAt"),
    )
}