package com.app.assistant.voice

import java.util.Locale

/**
 * Result emitted by [WakePhraseDetector] when inspecting an ASR transcript.
 *
 * Security invariant: wake-phrase detection ONLY activates command listening.
 * It NEVER proves speaker identity and NEVER grants authorization for sensitive actions.
 */
sealed class WakePhraseResult {
    data class BareWakePhrase(
        val matchedPrefix: String,
        val matchMethod: String,
        val confidence: Float
    ) : WakePhraseResult()

    data class WakePhraseWithCommand(
        val matchedPrefix: String,
        val command: String,
        val matchMethod: String,
        val confidence: Float
    ) : WakePhraseResult()

    object NoMatch : WakePhraseResult()
}

/**
 * Context-aware, phonetic wake-phrase detector independent of any AI provider or regex alias list.
 *
 * Design rules:
 * - Normalizes case, whitespace, and punctuation.
 * - Uses a bounded English / Indian-English phonetic skeleton (`phoneticKey`) rather than an
 *   unbounded list of hardcoded spelling patches.
 * - Enforces context boundaries: phonetic variants like "Babli"/"Bably" match ONLY after an
 *   explicit greeting prefix ("hey", "hi", "ok", "okay", "hello"), so ordinary commands such
 *   as "Call Babli" or standalone "Babli" are never hijacked.
 * - Ordinary sentences containing similar words ("What is a bubbly drink?", "I like bubble tea")
 *   never trigger wake activation.
 */
object WakePhraseDetector {

    private val greetingTokens = setOf("hey", "hi", "ok", "okay", "hello", "yo")
    private val exactStandaloneCanonical = "bubbly"
    private val wordRegex = Regex("[A-Za-z0-9]+")

    // Common non-assistant English words / names that share vowel-consonant shape and must never match.
    private val excludedWords = setOf(
        "bobby", "baby", "billy", "belly", "bully", "bailey", "bali", "bob", "boby",
        "bible", "public", "lovely", "bubble", "bubbles", "bubbled", "bubbling", "bubblier"
    )

    private data class WordSpan(
        val raw: String,
        val normalized: String,
        val startIndex: Int,
        val endIndexExclusive: Int
    )

    fun analyze(rawInput: String): WakePhraseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return WakePhraseResult.NoMatch

        val spans = extractWordSpans(trimmed)
        if (spans.isEmpty()) return WakePhraseResult.NoMatch

        // Case 1: Greeting + Wake Token (e.g. "Hey Bubbly", "Hey, Babli!", "Hi Bably, set an alarm")
        val first = spans[0]
        if (first.normalized in greetingTokens && spans.size >= 2) {
            val second = spans[1]
            val match = matchWakeToken(second.normalized, hasGreetingPrefix = true)
            if (match != null) {
                val remainder = extractRemainder(trimmed, second.endIndexExclusive)
                val prefix = trimmed.substring(0, second.endIndexExclusive).trim()
                return buildResult(prefix, remainder, match.first, match.second)
            }
        }

        // Case 2: Standalone exact/near-exact canonical "Bubbly" (NO greeting required)
        // Phonetic variants like "Babli" are intentionally NOT allowed standalone.
        val standaloneMatch = matchWakeToken(first.normalized, hasGreetingPrefix = false)
        if (standaloneMatch != null) {
            val remainder = extractRemainder(trimmed, first.endIndexExclusive)
            // If standalone "bubbly" is followed by ordinary non-command chat like "bubbly drink is good",
            // do NOT hijack it unless it's bare OR followed by comma/colon/clear command start.
            if (remainder.isNotEmpty() && !hasExplicitWakeSeparator(trimmed, first.endIndexExclusive) &&
                !startsWithLikelyCommand(remainder)
            ) {
                return WakePhraseResult.NoMatch
            }
            val prefix = trimmed.substring(0, first.endIndexExclusive).trim()
            return buildResult(prefix, remainder, standaloneMatch.first, standaloneMatch.second)
        }

        return WakePhraseResult.NoMatch
    }

    fun isBareWakePhrase(rawInput: String): Boolean =
        analyze(rawInput) is WakePhraseResult.BareWakePhrase

    fun stripWakePrefix(rawInput: String): String {
        var current = rawInput.trim()
        // Safely strip up to 2 consecutive leading wake prefixes (e.g. "Hey Bubbly, hey Bubbly set alarm")
        repeat(2) {
            when (val res = analyze(current)) {
                is WakePhraseResult.BareWakePhrase -> return ""
                is WakePhraseResult.WakePhraseWithCommand -> current = res.command
                is WakePhraseResult.NoMatch -> return current
            }
        }
        return current
    }

    /**
     * Bounded English / Indian-English phonetic skeleton targeting bilabial + lateral + high-vowel
     * endings (`b-V-b-l-I`) without collapsing distinct consonants like `p`/`t`/`k`/`r`/`n`.
     */
    internal fun phoneticKey(word: String): String {
        val clean = word.lowercase(Locale.ROOT).filter { it in 'a'..'z' }
        if (clean.isEmpty()) return ""

        // Normalize common trailing English -i/-y/-ie/-ey/-ee into a single vowel sound marker 'i'
        val normalizedTail = clean
            .replace(Regex("(?:ie|ey|ee|y|i)$"), "I")

        val out = StringBuilder(normalizedTail.length)
        var prevChar = '\u0000'
        for (i in normalizedTail.indices) {
            val ch = normalizedTail[i]
            val mapped = when (ch) {
                'I' -> 'I'
                'a', 'e', 'i', 'o', 'u', 'y' -> 'V'
                else -> ch
            }
            if (mapped == 'V' && prevChar == 'V') continue
            if (mapped != 'V' && mapped != 'I' && mapped == prevChar) continue
            out.append(mapped)
            prevChar = mapped
        }
        return out.toString()
    }

    internal fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = minOf(curr[j] + 1, prev[j + 1] + 1, prev[j] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private fun matchWakeToken(
        normalizedWord: String,
        hasGreetingPrefix: Boolean
    ): Pair<String, Float>? {
        if (normalizedWord.length < 4 || normalizedWord.length > 9) return null
        if (normalizedWord in excludedWords) {
            // Allow "Hey bubble" ONLY? No — keep "bubble" excluded so "Hey bubble tea" isn't hijacked.
            return null
        }

        // Exact canonical match always wins
        if (normalizedWord == exactStandaloneCanonical) {
            return "exact" to 1.0f
        }

        val key = phoneticKey(normalizedWord)
        if (hasGreetingPrefix) {
            // Phonetic skeleton "bVblI" matches English & Indian-English ASR renderings:
            // bubbly, bubly, bubbley, bubbli, babli, bably, babbly, babbli, bobbly, bubblie, bablie...
            if (key == "bVblI") {
                return "phonetic_greeting" to 0.92f
            }
            // Also tolerate a single missing/dropped final vowel sound only when edit distance is small
            // and bilabial-lateral structure ("bVbl") is intact (e.g. "bubbl", "bubel").
            if (key == "bVbl" && levenshteinDistance(normalizedWord, exactStandaloneCanonical) <= 2) {
                return "fuzzy_greeting" to 0.84f
            }
            // Bounded fuzzy fallback strictly requiring leading 'b', internal 'b', and 'l'
            val dist = levenshteinDistance(normalizedWord, exactStandaloneCanonical)
            if (dist <= 1 && normalizedWord.startsWith('b') && normalizedWord.contains('l')) {
                return "fuzzy_greeting" to 0.86f
            }
            return null
        }

        // Standalone (NO greeting prefix): strict canonical neighborhood only — never "babli"/"bably".
        val dist = levenshteinDistance(normalizedWord, exactStandaloneCanonical)
        if (dist <= 1 &&
            normalizedWord.startsWith("bu") &&
            normalizedWord.contains('l') &&
            (normalizedWord.endsWith('y') || normalizedWord.endsWith('i') || normalizedWord.endsWith('e'))
        ) {
            return "fuzzy_standalone" to 0.88f
        }
        return null
    }

    private fun extractWordSpans(text: String): List<WordSpan> =
        wordRegex.findAll(text).map { match ->
            WordSpan(
                raw = match.value,
                normalized = match.value.lowercase(Locale.ROOT),
                startIndex = match.range.first,
                endIndexExclusive = match.range.last + 1
            )
        }.toList()

    private fun extractRemainder(text: String, afterIndex: Int): String {
        if (afterIndex >= text.length) return ""
        return text.substring(afterIndex)
            .trimStart(',', ':', ';', '!', '?', '.', '-', '—', ' ', '\t', '\n')
            .trim()
    }

    private fun hasExplicitWakeSeparator(text: String, afterIndex: Int): Boolean {
        if (afterIndex >= text.length) return false
        val sep = text.substring(afterIndex).takeWhile { it == ' ' || it == ',' || it == ':' || it == '!' || it == '?' || it == '.' || it == '-' }
        return sep.any { it == ',' || it == ':' || it == '!' || it == '?' || it == '.' }
    }

    private fun startsWithLikelyCommand(remainder: String): Boolean {
        val firstWord = wordRegex.find(remainder)?.value?.lowercase(Locale.ROOT) ?: return false
        return firstWord in setOf(
            "call", "dial", "ring", "phone", "send", "text", "message", "sms",
            "set", "remind", "wake", "open", "launch", "start", "play", "navigate",
            "directions", "weather", "read", "check", "remember", "save", "what",
            "whats", "who", "how", "when", "where", "why", "tell", "explain", "please"
        )
    }

    private fun buildResult(
        prefix: String,
        remainder: String,
        method: String,
        confidence: Float
    ): WakePhraseResult {
        return if (remainder.isEmpty()) {
            WakePhraseResult.BareWakePhrase(
                matchedPrefix = prefix,
                matchMethod = method,
                confidence = confidence
            )
        } else {
            WakePhraseResult.WakePhraseWithCommand(
                matchedPrefix = prefix,
                command = remainder,
                matchMethod = method,
                confidence = confidence
            )
        }
    }
}
