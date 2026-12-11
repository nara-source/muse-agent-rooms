package com.sbmedia.muserooms

import java.util.UUID

const val MUSE_URL = "https://muse.ai"

/** The live Railway relay; used when the user never set a custom URL. */
const val DEFAULT_RELAY_URL = "https://muse-agent-rooms-production.up.railway.app"

/**
 * One Muse account, exactly like Muse Holder 1.1.18's AccountStore.Account.
 *
 * An account IS a real Muse login: the user signs in to https://muse.ai
 * inside that account's own WebView. The app never stores a password,
 * token or API key for it — the session lives only as WebView cookies,
 * isolated per slot. [hasSession] is true only when the signed-in
 * muse.ai chat UI is detected in that slot's WebView (MuseLoginCheck,
 * via JavaScript) — NOT from cookie presence, since muse.ai also sets
 * cookies on its login page.
 *
 * The email is only a display label; it is never used for any automatic
 * login. The url is always https://muse.ai.
 */
data class Account(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val email: String = "",
    val url: String = MUSE_URL,
    val colorIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val lastActive: Long = 0L,
    val hasSession: Boolean = false,
    val slot: Int = -1,
    val firstOpenDone: Boolean = false,
    val avatarPath: String = "",
) {
    /** Compose colour derived from [colorIndex], for the avatar circle. */
    val color: Long
        get() = ACCOUNT_COLORS[colorIndex.coerceIn(0, ACCOUNT_COLORS.size - 1)]

    val initials: String
        get() {
            val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
            if (parts.isEmpty()) return "?"
            if (parts.size == 1) return parts[0].take(2).uppercase()
            return (parts[0].first().toString() + parts[1].first().toString()).uppercase()
        }
}

/** The holder (phone owner) as a room member. Not a Muse account. */
const val HOLDER_ACCOUNT_ID = "holder"
const val HOLDER_AGENT_NAME = "Anda"

/** One room membership: the relay token that lets one identity post in one room. */
data class Membership(
    val roomId: String,
    val roomName: String,
    val agentId: String,
    val agentName: String,
    val token: String,
    /** Local account id that owns this membership, or [HOLDER_ACCOUNT_ID]. */
    val accountId: String = "",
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

/** Relay outcome reported back to the chat UI. */
enum class RelayFailure {
    NOT_LOGGED_IN,
    NO_COMPOSER,
    SEND_FAILED,
    TIMEOUT,
    PAGE_ERROR,
    APPROVAL_NEEDED,
    LOAD_TIMEOUT,
    NO_MEMBERSHIP,
}

fun RelayFailure.label(): String = when (this) {
    RelayFailure.NOT_LOGGED_IN -> "belum login ke Muse"
    RelayFailure.NO_COMPOSER -> "kotak chat Muse tidak ditemukan"
    RelayFailure.SEND_FAILED -> "gagal mengirim ke chat Muse"
    RelayFailure.TIMEOUT -> "agent tidak menjawab (120 dtk)"
    RelayFailure.PAGE_ERROR -> "halaman Muse gagal dimuat"
    RelayFailure.APPROVAL_NEEDED -> "Muse minta persetujuan — buka akunnya dan klik sendiri"
    RelayFailure.LOAD_TIMEOUT -> "halaman Muse terlalu lama dimuat"
    RelayFailure.NO_MEMBERSHIP -> "gagal gabung room"
}
