package com.raulshma.grack.core.terminal

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bounded in-memory transcript of one terminal session (Phase F, opt-in capture). Content is
 * the node's rendered PTY output — the same bytes the emulator consumes — never the app's
 * stdin payloads, so credential deliveries (`stdinText`) cannot enter the buffer by
 * construction; the capture suite's leak-scan test pins that contract.
 *
 * Capacity: **2,000,000 chars** (≈2 MB of UTF-16 text per capturing tab). That is the same
 * order as the transport's own per-stream capture cap (`MAX_CAPTURED_OUTPUT_BYTES` in the
 * Android SSH client), chosen over the 200k-char alternative so a normal working session
 * (days of scrollback) survives export instead of being pruned to a sliver. Oldest content
 * is dropped first; a single append larger than the cap keeps only its tail, so `cat` of a
 * huge file cannot momentarily exceed the bound. Guarded by a [Mutex] because appends run
 * on the manager's background dispatcher while exports read from the caller's context.
 */
class SessionLogBuffer(private val maxChars: Int = DEFAULT_MAX_CHARS) {

    init {
        require(maxChars > 0) { "SessionLogBuffer capacity must be positive" }
    }

    private val mutex = Mutex()
    private val chunks = ArrayDeque<String>()
    private var totalChars = 0

    /** Appends [text], dropping oldest content while the buffer exceeds [maxChars]. */
    suspend fun append(text: String) {
        if (text.isEmpty()) return
        mutex.withLock {
            val chunk = if (text.length > maxChars) text.substring(text.length - maxChars) else text
            chunks.addLast(chunk)
            totalChars += chunk.length
            // The head drop always makes room: a single chunk is itself capped above, so
            // the buffer never has to empty to get back under the bound.
            while (totalChars > maxChars && chunks.size > 1) {
                totalChars -= chunks.first().length
                chunks.removeFirst()
            }
        }
    }

    /** The transcript, oldest content first. Empty when nothing was captured. */
    suspend fun snapshot(): String = mutex.withLock {
        buildString(totalChars) { chunks.forEach { append(it) } }
    }

    suspend fun clear() {
        mutex.withLock {
            chunks.clear()
            totalChars = 0
        }
    }

    companion object {
        /** ≈2 MB of UTF-16 text per capturing tab; see the class KDoc for the rationale. */
        const val DEFAULT_MAX_CHARS: Int = 2_000_000
    }
}

/**
 * Stateful PTY-output decoder: decodes UTF-8 chunks that split multi-byte sequences at
 * arbitrary byte boundaries (a chunk edge may fall in the middle of a character), carrying
 * the incomplete tail into the next chunk instead of emitting a corrupted replacement char.
 *
 * Invalid bytes (a bad lead, or a lead whose continuation is not a continuation byte) each
 * decode to one U+FFFD and are consumed — like the platform renderers do. Consuming them is
 * what keeps the decoder live on binary/latin-1 output: a byte the validator can never
 * accept must never stay at the carry head, or every later chunk would pile up behind it
 * unbounded and the transcript would silently lose the rest of the session.
 */
class Utf8ChunkDecoder {
    private var carry: ByteArray = ByteArray(0)

    fun decode(chunk: ByteArray): String {
        if (chunk.isEmpty()) return ""
        val bytes = if (carry.isEmpty()) chunk else carry + chunk
        val text = StringBuilder(bytes.size)
        var index = 0
        while (index < bytes.size) {
            val lead = bytes[index].toInt() and 0xFF
            val sequenceLength = when {
                lead < 0x80 -> 1
                lead >= 0xC2 && lead <= 0xDF -> 2
                lead >= 0xE0 && lead <= 0xEF -> 3
                lead >= 0xF0 && lead <= 0xF4 -> 4
                else -> 0 // invalid lead byte
            }
            val complete = sequenceLength > 0 &&
                index + sequenceLength <= bytes.size &&
                (1 until sequenceLength).all { bytes[index + it].toInt() and 0xC0 == 0x80 }
            if (!complete && (sequenceLength == 0 || index + sequenceLength <= bytes.size)) {
                // Invalid or provably broken sequence: one U+FFFD, consume the lead byte,
                // let the rest decode on its own (forward progress is unconditional).
                text.append('\uFFFD')
                index += 1
                continue
            }
            if (!complete) break // incomplete tail at the chunk edge: carry it into the next chunk
            text.append(bytes.decodeToString(index, index + sequenceLength))
            index += sequenceLength
        }
        carry = bytes.copyOfRange(index, bytes.size)
        return text.toString()
    }
}

/**
 * Turns raw PTY bytes into transcript text: terminal output is full of ANSI/VT control
 * sequences and cursor addressing that would render a text export unreadable, so this
 * strips CSI/OSC/escape sequences and non-text control characters while keeping newlines
 * and tabs. CR is dropped (PTY lines arrive as CRLF; the LF carries the line break).
 */
object SessionLogTranscript {

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val ch = raw[index]
            when {
                ch == '\u001B' -> index = skipEscapeSequence(raw, index)

                ch == '\n' || ch == '\t' -> {
                    out.append(ch)
                    index += 1
                }

                ch < ' ' || ch == '\u007F' -> index += 1 // other C0 controls and DEL

                else -> {
                    out.append(ch)
                    index += 1
                }
            }
        }
        return out.toString()
    }

    /** Returns the index after the escape sequence starting at [escIndex]. */
    private fun skipEscapeSequence(raw: String, escIndex: Int): Int {
        val afterEsc = escIndex + 1
        if (afterEsc >= raw.length) return raw.length // trailing ESC
        return when (raw[afterEsc]) {
            '[' -> { // CSI: parameter bytes, then intermediate bytes, then a final byte
                var index = afterEsc + 1
                while (index < raw.length && raw[index] in '\u0030'..'\u003F') index += 1
                while (index < raw.length && raw[index] in '\u0020'..'\u002F') index += 1
                if (index < raw.length && raw[index] in '\u0040'..'\u007E') index + 1 else index
            }

            ']' -> { // OSC: terminated by BEL or ST (ESC \)
                var index = afterEsc + 1
                while (index < raw.length) {
                    if (raw[index] == '\u0007') return index + 1
                    if (raw[index] == '\u001B' && index + 1 < raw.length && raw[index + 1] == '\\') {
                        return index + 2
                    }
                    index += 1
                }
                raw.length
            }

            'P', 'X', '^', '_' -> { // DCS, SOS, PM, APC: terminated by ST (ESC \)
                var index = afterEsc + 1
                while (index < raw.length) {
                    if (raw[index] == '\u001B' && index + 1 < raw.length && raw[index + 1] == '\\') {
                        return index + 2
                    }
                    index += 1
                }
                raw.length
            }

            else -> {
                // Two-character escapes (ESC 7, ESC M) and escapes with intermediate
                // bytes such as ESC ( B or ESC # 8: consume any intermediates, then the
                // one final byte.
                var index = afterEsc
                while (index < raw.length && raw[index] in '\u0020'..'\u002F') index += 1
                if (index < raw.length) index + 1 else index
            }
        }
    }
}
