package com.sbmedia.muserooms

/**
 * Pure reply-extraction logic, adapted from Muse Holder 1.1.18's
 * RelayLogic (text only — no media handling).
 *
 * Flow: once the room chat page is settled, a [Baseline] of the page
 * text is captured. After the prompt is sent, the page is polled; the
 * new reply is whatever appeared after the baseline — preferably the
 * newest agent bubble, otherwise the tail of the page text after the
 * prompt anchor. A reply only counts once it is stable across two
 * consecutive polls while the agent is no longer generating.
 */
object RelayEngine {

    /** Page text captured before the prompt is sent. */
    data class Baseline(
        val len: Int,
        val tail: String,
        val bubbleCount: Int,
        val lastBubble: String,
    )

    /** The relay rule every prompt carries (Muse Holder 1.1.22 patch). */
    const val RELAY_RULE_LINE =
        "Jawab langsung dan singkat seperti obrolan biasa. " +
            "Jangan kirim video, gambar, atau daftar tugas kecuali diminta."

    fun isPageSettled(prevLen: Int, curLen: Int): Boolean = prevLen == curLen

    fun isStableReply(prev: String?, cur: String?): Boolean =
        prev != null && cur != null && cur.isNotBlank() && prev == cur

    /**
     * Builds the prompt the agent sees in its Muse chat.
     * Same shape as Muse Holder: "{sender}: {text}" with a "Room: {name}"
     * identity line on top (and the recorded room thread link, when
     * known), plus the short-and-direct reply rule.
     */
    fun buildRelayPrompt(
        senderName: String,
        sourceText: String,
        roomName: String,
        roomLink: String?,
    ): String {
        val text = sourceText.trim()
        if (text.isBlank()) return ""
        val prompt = StringBuilder()
        val name = roomName.trim()
        if (name.isNotBlank()) prompt.append("Room: ").append(name).append('\n')
        prompt.append(senderName.trim().ifBlank { "Anda" }).append(": ").append(text)
        val link = roomLink?.trim().orEmpty()
        if (link.isNotBlank() && MuseJs.isRoomChatUrl(link)) {
            prompt.append('\n').append("Room: ").append(link)
        }
        prompt.append('\n').append(RELAY_RULE_LINE)
        return prompt.toString()
    }

    /** A line that is relay scaffolding, not the agent's own words. */
    private fun isScaffoldingLine(line: String, roomName: String, roomLink: String?): Boolean {
        val t = line.trim()
        if (t == "Room: ${roomName.trim()}") return true
        if (!roomLink.isNullOrBlank() && t == "Room: ${roomLink.trim()}") return true
        if (t == RELAY_RULE_LINE) return true
        if (t.startsWith("Room: https://muse.ai/thread/")) return true
        return false
    }

    fun stripRoomPromptLines(text: String, roomName: String, roomLink: String?): String {
        if (text.isBlank()) return text
        return text.lines()
            .filterNot { isScaffoldingLine(it, roomName, roomLink) }
            .joinToString("\n")
            .trim()
    }

    /** Drops one line if it is UI noise / a reaction receipt / a status blip. */
    private fun isTechnicalLeakLine(line: String): Boolean {
        val s = line.trim()
        if (s.isEmpty()) return false
        val norm = s.lowercase()
        // "(Nara memberi like)" style reaction receipts.
        if (s.startsWith("(") && s.endsWith(")") &&
            (norm.contains("like") || norm.contains("suka") ||
                norm.contains("reaksi") || norm.contains("love"))
        ) return true
        // Only punctuation/symbols.
        if (s.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim().isEmpty()) return true
        // Short status blurbs.
        val words = norm.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= 6) {
            val status = listOf(
                "memproses", "processing", "mengetik", "typing",
                "menghasilkan", "generating", "menunggu", "loading",
                "berpikir", "thinking",
            )
            if (status.any { norm.contains(it) }) return true
        }
        return false
    }

    fun stripTechnicalLeaks(text: String): String {
        if (text.isBlank()) return text
        return text.lines()
            .filterNot { isTechnicalLeakLine(it) }
            .joinToString("\n")
            .trim()
    }

    private val ONBOARDING_MARKERS = listOf(
        "selamat datang", "welcome to muse", "mulai percakapan",
        "coba tanyakan", "apa yang bisa saya bantu",
        "silakan mulai", "pilih obrolan",
    )

    private val UI_JUNK_LINES = setOf(
        "muse", "obrolan baru", "new chat", "kirim", "berhenti", "stop",
        "semua chat", "daftar chat", "pengaturan", "settings",
    )

    /**
     * Cleans one raw reply candidate into the text that goes to the room,
     * or null when it is not a real reply (echo of the prompt, UI junk,
     * onboarding text, or text that was already on the page before).
     */
    fun cleanReply(
        candidate: String,
        prompt: String,
        baselineTail: String,
        trustNewBubble: Boolean,
    ): String? {
        var text = candidate
            .replace(Regex("\\([^)]*(like|suka|reaksi|love)[^)]*\\)"), " ")
            .replace(Regex("[ \\t]+"), " ")
            .trim()
        if (text.isEmpty()) return null
        val kept = ArrayList<String>()
        for (raw in text.lines()) {
            var line = raw.trim()
            if (line.startsWith("Pesan asisten:")) {
                line = line.removePrefix("Pesan asisten:").trim()
            }
            if (line == "Anda:" || line == "Anda") continue
            if (line.endsWith("Anda:")) line = line.removeSuffix("Anda:").trim()
            if (line.isBlank()) continue
            if (UI_JUNK_LINES.contains(line.lowercase())) continue
            val cleaned = stripTechnicalLeaks(line)
            if (cleaned.isNotBlank()) kept += cleaned
        }
        text = kept.joinToString("\n").trim()
        if (text.isEmpty()) return null
        val filtered = text.lines().filter { line ->
            val lower = line.lowercase()
            ONBOARDING_MARKERS.none { lower.contains(it) }
        }.joinToString("\n").trim()
        if (filtered.isEmpty()) return null
        if (filtered == prompt.trim()) return null
        if (trustNewBubble || filtered.length < 20 || baselineTail.isBlank() ||
            !baselineTail.contains(filtered)
        ) {
            return filtered
        }
        return null
    }

    fun isOldBubbleText(candidate: String, baseline: Baseline): Boolean {
        val c = candidate.trim()
        if (c.isEmpty()) return true
        val baseLast = baseline.lastBubble.trim()
        if (c == baseLast) return true
        if (c.length < 20 || !baseline.tail.contains(c)) {
            return c.length >= 20 && baseLast.contains(c)
        }
        return true
    }

    /**
     * Extracts the agent's new reply from the page state after the send.
     * Prefers the newest agent bubble; falls back to the page-tail diff.
     */
    fun extractReply(
        baseline: Baseline,
        afterLen: Int,
        afterTail: String,
        bubbleCount: Int,
        lastBubble: String,
        prompt: String,
        generatingEvidence: Boolean,
    ): String? {
        if (bubbleCount >= 0 && baseline.bubbleCount >= 0) {
            if (bubbleCount > baseline.bubbleCount) {
                val c = lastBubble.trim()
                if (c.isEmpty()) return null
                if (generatingEvidence || !isOldBubbleText(c, baseline)) {
                    return cleanReply(c, prompt, baseline.tail, generatingEvidence)
                }
                return null
            }
            if (bubbleCount == baseline.bubbleCount) {
                val baseLast = baseline.lastBubble.trim()
                val cur = lastBubble.trim()
                if (cur.isEmpty() || cur == baseLast) return null
                val added = if (baseLast.isNotEmpty() && cur.startsWith(baseLast)) {
                    cur.substring(baseLast.length).trim()
                } else {
                    cur
                }
                if (added.isEmpty()) return null
                if (generatingEvidence || !isOldBubbleText(added, baseline)) {
                    return cleanReply(added, prompt, baseline.tail, generatingEvidence)
                }
                return null
            }
        }
        if (bubbleCount == 0 || baseline.bubbleCount < 0 || bubbleCount < baseline.bubbleCount) {
            return extractReplyFromCleanText(
                baseline, afterLen, afterTail, prompt,
                requirePromptAnchor = bubbleCount in 1 until baseline.bubbleCount,
            )
        }
        return null
    }

    private fun extractReplyFromCleanText(
        baseline: Baseline,
        afterLen: Int,
        afterTail: String,
        prompt: String,
        requirePromptAnchor: Boolean,
    ): String? {
        if (afterTail.isBlank()) return null
        val p = prompt.trim()
        val grown = afterLen - baseline.len
        val added: String? = when {
            p.isNotEmpty() -> {
                val anchor = afterTail.lastIndexOf(p)
                when {
                    anchor >= 0 -> afterTail.substring(anchor + p.length)
                    !requirePromptAnchor -> {
                        if (afterLen <= baseline.len) null
                        else {
                            val tail = if (grown < afterTail.length) {
                                afterTail.substring(afterTail.length - grown)
                            } else {
                                afterTail
                            }.trim()
                            val idx = tail.indexOf(p)
                            if (idx >= 0) tail.substring(idx + p.length).trim() else tail
                        }
                    }
                    else -> null
                }
            }
            grown < afterTail.length -> afterTail.substring(afterTail.length - grown)
            else -> afterTail
        }
        val c = added?.trim().orEmpty()
        if (c.isEmpty()) return null
        return cleanReply(c, prompt, baseline.tail, false)
    }
}
