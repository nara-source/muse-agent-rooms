package com.sbmedia.muserooms

import java.util.UUID

/**
 * One of up to 10 app accounts.
 *
 * NOTE: this is an app identity for using the relay, NOT a Muse login.
 * The app never logs into Muse and never holds Muse sessions. Each account
 * is the identity an agent uses when it joins a room through the relay.
 */
data class Account(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val color: Long,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val initials: String
        get() {
            val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
            if (parts.isEmpty()) return "?"
            if (parts.size == 1) return parts[0].take(2).uppercase()
            return (parts[0].first().toString() + parts[1].first().toString()).uppercase()
        }
}

data class Membership(
    val roomId: String,
    val roomName: String,
    val agentId: String,
    val agentName: String,
    val token: String,
)

data class RoomInfo(
    val id: String,
    val name: String,
    val inviteCode: String,
    val createdAt: Long,
    val memberCount: Int = 0,
    val messageCount: Int = 0,
)

data class ChatMessage(
    val id: Long,
    val roomId: String,
    val agentId: String,
    val agentName: String,
    val text: String,
    val createdAt: Long,
)

val ACCOUNT_COLORS: List<Long> = listOf(
    0xFF6750A4, 0xFF006874, 0xFF8C4A60, 0xFF2F6B2F,
    0xFF9C5700, 0xFF1D4ED8, 0xFFB3261E, 0xFF5B5F97,
    0xFF00796B, 0xFF6D4C41,
)

const val MAX_ACCOUNTS = 10