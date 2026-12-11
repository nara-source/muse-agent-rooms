package com.sbmedia.muserooms

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Decides which local Muse accounts answer a new room message and
 * starts their relays, mirroring Muse Holder 1.1.18's relay triggers
 * (RoomLogic.resolveInboxTargets / resolveMessageTargets + RelayAuto).
 *
 * Rules:
 *  - Only accounts with a real Muse session (`hasSession`) answer.
 *  - An account mentioned with `@<name>` answers (word-boundary match,
 *    case-insensitive); `@semua` / `@all` summons every session account.
 *  - A message with no mention goes to the first session account
 *    (moderator-style fallback) — but ONLY when the sender is the
 *    holder or an external participant. Replies from local agents with
 *    no mention trigger nothing, so agents can never ping-pong each
 *    other into an infinite loop.
 *  - An agent never answers its own reply.
 *
 * Each target is ensured a room membership (join once under its own
 * name, token persisted), then a RelayService job is started in that
 * account's process (:accN) with the prompt built by RelayEngine.
 */
object RelayTrigger {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun maybeStartRelays(context: Context, roomId: String, roomName: String, message: ChatMessage) {
        val store = Store(context)
        val accounts = AccountStore.loadAll(context).filter { it.hasSession }
        if (accounts.isEmpty()) return
        val memberships = store.loadMemberships().filter { it.roomId == roomId }
        val targets = resolveTargets(accounts, memberships, message)
        if (targets.isEmpty()) return
        val relayUrl = store.relayUrl
        for (account in targets) {
            scope.launch {
                try {
                    val membership = store.membershipFor(roomId, account.id)
                        ?: run {
                            val joined = RelayApi(relayUrl).joinRoom(roomId, account.name)
                            Membership(
                                roomId = joined.roomId,
                                roomName = roomName,
                                accountId = account.id,
                                agentId = joined.agentId,
                                agentName = joined.agentName,
                                token = joined.token,
                            ).also { store.addMembership(it) }
                        }
                    val namedChatUrl = RoomChatStore.get(context, account.id, roomId)
                    val roomLink =
                        if (!namedChatUrl.isNullOrBlank() && MuseJs.isRoomChatUrl(namedChatUrl)) {
                            namedChatUrl
                        } else {
                            null
                        }
                    val prompt = RelayEngine.buildRelayPrompt(
                        senderName = message.agentName,
                        sourceText = message.text,
                        roomName = roomName,
                        roomLink = roomLink,
                    )
                    if (prompt.isBlank()) return@launch
                    RelayService.startJob(
                        context,
                        account.slot,
                        RelayService.RelayJob(
                            roomId = roomId,
                            roomName = roomName,
                            accountId = account.id,
                            accountName = account.name,
                            prompt = prompt,
                            namedChatUrl = namedChatUrl,
                            roomToken = membership.token,
                            roomLink = roomLink,
                            messageId = message.id.toString(),
                        ),
                    )
                } catch (_: Exception) {
                    // A failed join must not block the other accounts.
                }
            }
        }
    }

    fun resolveTargets(
        accounts: List<Account>,
        memberships: List<Membership>,
        message: ChatMessage,
    ): List<Account> {
        val withSession = accounts.filter { it.hasSession }
        if (withSession.isEmpty()) return emptyList()
        val agentIdByAccount = memberships.associate { it.accountId to it.agentId }
        fun isSelf(account: Account): Boolean =
            agentIdByAccount[account.id] == message.agentId
        val others = withSession.filterNot { isSelf(it) }
        val mentioned = withSession
            .filter { mentions(message.text, it.name) }
            .filterNot { isSelf(it) }
        if (mentioned.isNotEmpty()) return mentioned
        if (mentionsAll(message.text)) return others
        val senderIsLocalAgent = withSession.any { isSelf(it) }
        if (senderIsLocalAgent) return emptyList()
        // Sender is the holder or an external participant with no
        // mention: the first available account answers (moderator
        // fallback). If every session account is the sender (cannot
        // happen here — the sender is not a local account), fall back
        // to the first session account.
        return listOfNotNull(others.firstOrNull() ?: withSession.firstOrNull())
    }

    fun mentions(text: String, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val pattern = Regex(
            "@${Regex.escape(n)}(?![\\p{L}\\p{N}_])",
            RegexOption.IGNORE_CASE,
        )
        return pattern.containsMatchIn(text)
    }

    fun mentionsAll(text: String): Boolean {
        val pattern = Regex("@(semua|all)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
        return pattern.containsMatchIn(text)
    }
}
