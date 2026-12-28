package com.rt950pro.repo

import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteException
import com.rt950pro.session.FerriteSession
import java.io.ByteArrayOutputStream

/**
 * Exact Ferrite Live View codec mirrored 1:1 from:
 * - `ferrite-main/crates/ferrite-core/src/liveview.rs` (`DICT_VERSION = 1`)
 * - `ferrite-main/crates/ferrite-app/src/uistate.rs`
 * - `console-main/src/lib/components/ReadbackScreen.svelte`
 *
 * RT-950 Pro over Bluetooth uses compact dictionary-coded UI readback events
 * (`SUBSCRIBE` `SUB_UI = 4`, `EVENT` `UI = 4`, optional `TEXTS = 2` flag for drawn `t` items).
 * The RM-08 pixel mirror (`SCREEN = 11`, `PIXELS = 8`) is not used by RT-950 Pro over BLE.
 */
object LiveViewCodec {
    const val LINES: Int = 48
    const val LINE_ROOM: Int = 230
    const val HEAD: Int = 5
    const val DICT_VERSION: Int = 1

    const val FULL: Int = 1
    const val MORE: Int = 2

    const val OP_LINE: Int = 0
    const val OP_TOKENS: Int = 1
    const val OP_SAME: Int = 2
    const val VALUE: Int = 0x80

    const val FNV0: Int = 0x811C_9DC5.toInt()
    private const val FNV_PRIME: Int = 0x0100_0193

    /** Exact 31-entry dictionary; byte `k` (1..31) expands to `DICT[k - 1]`. */
    val DICT: List<ByteArray> = listOf(
        "row ",
        "\" \"",
        " sel",
        " dot",
        " grey",
        "card ",
        " active=",
        " head=\"",
        "\" state=\"",
        " freq=",
        " name=\"",
        "\" mode=\"",
        "\" tone=\"",
        "\" shift=\"",
        "\" power=\"",
        "\" s=\"S",
        "\" meter=",
        " rx=",
        " scan=",
        " kind=slot",
        "hints \"",
        "screen ",
        "\" title=\"",
        "bar lock=",
        " watch=",
        " inbox=",
        " battery=",
        " clock=",
        "state dark=",
        " keyed=",
        "qmenu \"",
    ).map { it.encodeToByteArray() }

    fun fnv(seed: Int, data: ByteArray, from: Int = 0, to: Int = data.size): Int {
        var h = seed
        for (i in from until to) {
            h = (h xor (data[i].toInt() and 0xFF)) * FNV_PRIME
        }
        return h
    }

    fun checkLines(lines: List<ByteArray>): Int {
        var h = FNV0
        val nl = byteArrayOf('\n'.code.toByte())
        for (line in lines) {
            h = fnv(fnv(h, line), nl)
        }
        return h and 0xFFFF
    }

    fun encodeDict(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(raw.size)
        var i = 0
        while (i < raw.size) {
            var bestIdx = -1
            var bestLen = 1
            for (k in DICT.indices) {
                val e = DICT[k]
                if (e.size > bestLen && startsWith(raw, i, e)) {
                    bestIdx = k
                    bestLen = e.size
                }
            }
            if (bestIdx >= 0) {
                out.write(bestIdx + 1)
                i += bestLen
            } else {
                val b = raw[i].toInt() and 0xFF
                out.write(if (b < 0x20) '?'.code else b)
                i++
            }
        }
        return out.toByteArray()
    }

    fun decodeDict(coded: ByteArray, from: Int = 0, to: Int = coded.size): ByteArray {
        val out = ByteArrayOutputStream((to - from) * 2)
        for (i in from until to) {
            val c = coded[i].toInt() and 0xFF
            if (c in 1..DICT.size) {
                out.write(DICT[c - 1])
            } else {
                out.write(c)
            }
        }
        return out.toByteArray()
    }

    /** Split a line into tokens at spaces outside double quotes (respecting backslash escapes). */
    fun tokenize(line: ByteArray): List<ByteArray> {
        if (line.isEmpty()) return listOf(ByteArray(0))
        val out = mutableListOf<ByteArray>()
        var start = 0
        var i = 0
        var quoted = false
        var esc = false
        while (i < line.size) {
            val c = line[i].toInt() and 0xFF
            if (esc) {
                esc = false
            } else if (quoted && c == '\\'.code) {
                esc = true
            } else if (c == '"'.code) {
                quoted = !quoted
            } else if (c == ' '.code && !quoted) {
                out.add(line.copyOfRange(start, i))
                start = i + 1
            }
            i++
        }
        out.add(line.copyOfRange(start, line.size))
        return out
    }

    /** Token's key up to and including its first `=` outside quotes; null for bare/quoted tokens. */
    fun tokenKey(token: ByteArray): ByteArray? {
        for (i in token.indices) {
            val c = token[i]
            if (c == '"'.code.toByte()) return null
            if (c == '='.code.toByte()) return if (i > 0) token.copyOfRange(0, i + 1) else null
        }
        return null
    }

    /** Compact form matching `liveview.rs::compact`: drops `frame=`/`ago=` from `state` and caps at `LINE_ROOM`. */
    fun compactLine(raw: ByteArray): ByteArray {
        val str = raw.decodeToString()
        val isState = str.startsWith("state ") || str == "state"
        val kept = mutableListOf<ByteArray>()
        var codedLen = 0
        var rawLen = 0
        for (tok in tokenize(raw)) {
            if (isState) {
                val ts = tok.decodeToString()
                if (ts.startsWith("frame=") || ts.startsWith("ago=")) continue
            }
            val sep = if (kept.isNotEmpty()) 1 else 0
            val cLen = encodeDict(tok).size + sep
            if (codedLen + cLen > LINE_ROOM || rawLen + sep + tok.size > 256) break
            kept.add(tok)
            codedLen += cLen
            rawLen += sep + tok.size
        }
        return joinTokens(kept)
    }

    fun joinTokens(tokens: List<ByteArray>): ByteArray {
        if (tokens.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream()
        for ((i, t) in tokens.withIndex()) {
            if (i > 0) out.write(' '.code)
            out.write(t)
        }
        return out.toByteArray()
    }

    private fun startsWith(haystack: ByteArray, offset: Int, needle: ByteArray): Boolean {
        if (offset + needle.size > haystack.size) return false
        for (i in needle.indices) {
            if (haystack[offset + i] != needle[i]) return false
        }
        return true
    }
}

enum class LiveViewResync { SEQ, BAD, CHECK }

sealed interface LiveViewApplyResult {
    data class Applied(
        val seq: Int,
        val lines: List<String>,
        val full: Boolean,
        val moreFollows: Boolean,
    ) : LiveViewApplyResult

    data class Resync(val reason: LiveViewResync) : LiveViewApplyResult
}

/** Stateful client decoder for Ferrite `EVENT` `UI (4)` payloads. */
class LiveViewDecoder {
    private val lines = mutableListOf<ByteArray>()
    private var lastSeq: Int? = null

    val currentLines: List<String>
        get() = lines.map { it.decodeToString() }

    fun reset() {
        lines.clear()
        lastSeq = null
    }

    fun applyEvent(payloadAfterKind: ByteArray): LiveViewApplyResult {
        if (payloadAfterKind.size < LiveViewCodec.HEAD) {
            return LiveViewApplyResult.Resync(LiveViewResync.BAD)
        }
        val seq = payloadAfterKind[0].toInt() and 0xFF
        val flags = payloadAfterKind[1].toInt() and 0xFF
        val expectedCheck = (payloadAfterKind[2].toInt() and 0xFF) or
            ((payloadAfterKind[3].toInt() and 0xFF) shl 8)
        val newLineCount = payloadAfterKind[4].toInt() and 0xFF
        val isFull = (flags and LiveViewCodec.FULL) != 0
        val hasMore = (flags and LiveViewCodec.MORE) != 0

        if (isFull) {
            lines.clear()
        } else {
            val prev = lastSeq
            if (prev == null || ((prev + 1) and 0xFF) != seq) {
                return LiveViewApplyResult.Resync(LiveViewResync.SEQ)
            }
        }

        // Resize line array to match header count
        while (lines.size > newLineCount) lines.removeAt(lines.lastIndex)
        while (lines.size < newLineCount) lines.add(ByteArray(0))

        var i = LiveViewCodec.HEAD
        while (i < payloadAfterKind.size) {
            val tag = payloadAfterKind[i].toInt() and 0xFF
            val op = tag ushr 6
            val ln = tag and 0x3F
            if (ln >= newLineCount) return LiveViewApplyResult.Resync(LiveViewResync.BAD)

            when (op) {
                LiveViewCodec.OP_LINE -> {
                    if (i + 1 >= payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                    val len = payloadAfterKind[i + 1].toInt() and 0xFF
                    if (i + 2 + len > payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                    lines[ln] = LiveViewCodec.decodeDict(payloadAfterKind, i + 2, i + 2 + len)
                    i += 2 + len
                }
                LiveViewCodec.OP_TOKENS, LiveViewCodec.OP_SAME -> {
                    val count: Int
                    val entriesAt: Int
                    if (op == LiveViewCodec.OP_SAME) {
                        count = LiveViewCodec.tokenize(lines[ln]).size
                        entriesAt = i + 1
                    } else {
                        if (i + 1 >= payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                        count = payloadAfterKind[i + 1].toInt() and 0xFF
                        entriesAt = i + 2
                    }
                    if (entriesAt >= payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                    val entries = payloadAfterKind[entriesAt].toInt() and 0xFF
                    i = entriesAt + 1

                    val capped = minOf(count, 128)
                    val existing = LiveViewCodec.tokenize(lines[ln])
                    val toks = MutableList(capped) { idx -> existing.getOrNull(idx) ?: ByteArray(0) }

                    repeat(entries) {
                        if (i + 1 >= payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                        val idxByte = payloadAfterKind[i].toInt() and 0xFF
                        val len = payloadAfterKind[i + 1].toInt() and 0xFF
                        if (i + 2 + len > payloadAfterKind.size) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                        val valueBytes = LiveViewCodec.decodeDict(payloadAfterKind, i + 2, i + 2 + len)
                        i += 2 + len

                        val tokIdx = idxByte and (LiveViewCodec.VALUE.inv())
                        if (tokIdx >= capped) return LiveViewApplyResult.Resync(LiveViewResync.BAD)
                        if ((idxByte and LiveViewCodec.VALUE) != 0) {
                            val keyPrefix = LiveViewCodec.tokenKey(toks[tokIdx]) ?: ByteArray(0)
                            toks[tokIdx] = keyPrefix + valueBytes
                        } else {
                            toks[tokIdx] = valueBytes
                        }
                    }
                    lines[ln] = LiveViewCodec.joinTokens(toks)
                }
                else -> return LiveViewApplyResult.Resync(LiveViewResync.BAD)
            }
        }

        if (!hasMore && LiveViewCodec.checkLines(lines) != expectedCheck) {
            return LiveViewApplyResult.Resync(LiveViewResync.CHECK)
        }
        lastSeq = seq
        return LiveViewApplyResult.Applied(
            seq = seq,
            lines = currentLines,
            full = isFull,
            moreFollows = hasMore,
        )
    }
}

/**
 * Stateful encoder matching `liveview.rs::Track` for unit tests and Mock mode.
 * Produces `EVENT` `UI` payloads (after the event kind byte).
 */
class LiveViewEncoder {
    private val sent = mutableListOf<ByteArray>()
    private var seq: Int = 0
    private var needFull: Boolean = true

    fun restart() {
        sent.clear()
        needFull = true
    }

    fun encodeUpdate(rawLines: List<String>, maxPayload: Int = Link.MAX_PAYLOAD - 1): ByteArray? {
        val compact = rawLines.take(LiveViewCodec.LINES).map {
            LiveViewCodec.compactLine(it.encodeToByteArray())
        }
        val full = needFull
        if (full) sent.clear()

        val ops = ByteArrayOutputStream(maxPayload)
        var complete = true
        var opsCount = 0
        for (i in compact.indices) {
            val next = compact[i]
            val old = sent.getOrNull(i)
            if (!complete) break
            if (old != null && old.contentEquals(next)) continue

            val candidate = if (old != null) buildTokensOp(i, old, next) else null
            val lineOp = buildLineOp(i, next)
            val chosen = if (candidate != null && candidate.size < lineOp.size) candidate else lineOp
            if (LiveViewCodec.HEAD + ops.size() + chosen.size > maxPayload) {
                complete = false
                break
            }
            ops.write(chosen)
            opsCount++
            if (i < sent.size) sent[i] = next else sent.add(next)
        }
        while (sent.size > compact.size) sent.removeAt(sent.lastIndex)

        if (opsCount == 0 && !full && sent.size == compact.size) return null

        seq = (seq + 1) and 0xFF
        needFull = false
        val flags = (if (full) LiveViewCodec.FULL else 0) or (if (complete) 0 else LiveViewCodec.MORE)
        val check = if (complete) LiveViewCodec.checkLines(compact) else 0
        val out = ByteArrayOutputStream(LiveViewCodec.HEAD + ops.size())
        out.write(seq)
        out.write(flags)
        out.write(check and 0xFF)
        out.write((check ushr 8) and 0xFF)
        out.write(compact.size)
        out.write(ops.toByteArray())
        return out.toByteArray()
    }

    private fun buildLineOp(lineIdx: Int, line: ByteArray): ByteArray {
        val coded = LiveViewCodec.encodeDict(line)
        val out = ByteArray(2 + coded.size)
        out[0] = ((LiveViewCodec.OP_LINE shl 6) or lineIdx).toByte()
        out[1] = coded.size.toByte()
        coded.copyInto(out, destinationOffset = 2)
        return out
    }

    private fun buildTokensOp(lineIdx: Int, old: ByteArray, next: ByteArray): ByteArray? {
        val oldToks = LiveViewCodec.tokenize(old)
        val newToks = LiveViewCodec.tokenize(next)
        if (newToks.size > 128) return null
        val entriesOut = ByteArrayOutputStream()
        var entryCount = 0
        for (k in newToks.indices) {
            val nt = newToks[k]
            val ot = oldToks.getOrNull(k)
            if (ot != null && ot.contentEquals(nt)) continue
            if (k > 0x7F) return null
            val ok = ot?.let { LiveViewCodec.tokenKey(it) }
            val nk = LiveViewCodec.tokenKey(nt)
            val useValueOnly = ok != null && nk != null && ok.contentEquals(nk)
            val body = if (useValueOnly) nt.copyOfRange(nk!!.size, nt.size) else nt
            val coded = LiveViewCodec.encodeDict(body)
            entriesOut.write(if (useValueOnly) (k or LiveViewCodec.VALUE) else k)
            entriesOut.write(coded.size)
            entriesOut.write(coded)
            entryCount++
        }
        val sameCount = oldToks.size == newToks.size
        val out = ByteArrayOutputStream(3 + entriesOut.size())
        out.write(((if (sameCount) LiveViewCodec.OP_SAME else LiveViewCodec.OP_TOKENS) shl 6) or lineIdx)
        if (!sameCount) out.write(newToks.size)
        out.write(entryCount)
        out.write(entriesOut.toByteArray())
        return out.toByteArray()
    }
}

// --- Parsed RT-950 Pro Live View UI Model ---

sealed interface ScreenItem {
    val x: Int
    val y: Int
    val w: Int
    val h: Int

    data class FillRect(
        override val x: Int,
        override val y: Int,
        override val w: Int,
        override val h: Int,
        val rgb565: Int,
    ) : ScreenItem

    data class IconDot(
        override val x: Int,
        override val y: Int,
        override val w: Int,
        override val h: Int,
        val rgb565: Int,
    ) : ScreenItem

    data class DrawnText(
        override val x: Int,
        override val y: Int,
        override val w: Int,
        override val h: Int,
        val fontId: Int,
        val fg565: Int,
        val bg565: Int?,
        val text: String,
    ) : ScreenItem
}

data class LiveCard(
    val slot: String,
    val active: Boolean,
    val kind: String,
    val head: String,
    val state: String,
    val hint: String,
    val freq: String,
    val name: String,
    val mode: String,
    val tone: String,
    val shift: String,
    val power: String,
    val place: String,
    val sLabel: String,
    val meter: Int,
    val rx: Boolean,
    val scan: Boolean,
    val lastHit: String,
    val rawKv: Map<String, String>,
)

data class LiveRow(
    val num: String,
    val name: String,
    val value: String,
    val selected: Boolean,
    val dot: Boolean,
    val grey: Boolean,
)

data class LivePopup(val head: String, val body: String)

data class LiveQMenuItem(val key: String, val label: String, val value: String)

data class LiveViewSnapshot(
    val screenId: String = "",
    val screenName: String = "",
    val title: String = "",
    val dark: Boolean = false,
    val theme: Int? = null,
    val keyed: Boolean = false,
    val bar: Map<String, String> = emptyMap(),
    val state: Map<String, String> = emptyMap(),
    val cards: List<LiveCard> = emptyList(),
    val rows: List<LiveRow> = emptyList(),
    val items: List<ScreenItem> = emptyList(),
    val hints: List<Pair<String, String>> = emptyList(),
    val toast: LivePopup? = null,
    val popup: LivePopup? = null,
    val qmenu: List<LiveQMenuItem> = emptyList(),
    val help: String? = null,
    val aprsCard: Map<String, String> = emptyMap(),
    val rawLines: List<String> = emptyList(),
    val seq: Int? = null,
    val width: Int = 240,
    val height: Int = 320,
) {
    val isDaylight: Boolean
        get() {
            val t = theme
            if (t != null) return t == 1
            val textOnBg = items.filterIsInstance<ScreenItem.DrawnText>().filter { it.bg565 == null }
            if (textOnBg.isEmpty()) return false
            val darkCount = textOnBg.count { rgb565Luminance(it.fg565) < 128 }
            return darkCount * 2 > textOnBg.size
        }

    val batteryPct: Int get() = bar["battery"]?.toIntOrNull() ?: 0
    val clockText: String
        get() {
            val clk = bar["clock"].orEmpty()
            return if (clk.isEmpty() || clk == "-") bar["call"].orEmpty()
            else clk + if (bar["utc"] == "1") "Z" else ""
        }
}

fun rgb565ToArgb(c: Int): Int {
    val r = ((c ushr 11) and 31) * 255 / 31
    val g = ((c ushr 5) and 63) * 255 / 63
    val b = (c and 31) * 255 / 31
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun rgb565Luminance(c: Int): Double {
    val r = ((c ushr 11) and 31) * 8.0
    val g = ((c ushr 5) and 63) * 4.0
    val b = (c and 31) * 8.0
    return r * 0.3 + g * 0.59 + b * 0.11
}

object LiveViewParser {
    fun parse(lines: List<String>, seq: Int? = null): LiveViewSnapshot {
        var screenId = ""
        var screenName = ""
        var title = ""
        val bar = LinkedHashMap<String, String>()
        val state = LinkedHashMap<String, String>()
        val cards = mutableListOf<LiveCard>()
        val rows = mutableListOf<LiveRow>()
        val items = mutableListOf<ScreenItem>()
        val hints = mutableListOf<Pair<String, String>>()
        var toast: LivePopup? = null
        var popup: LivePopup? = null
        val qmenu = mutableListOf<LiveQMenuItem>()
        var help: String? = null
        val aprsCard = LinkedHashMap<String, String>()

        for (raw in lines) {
            if (raw.isBlank()) continue
            val toks = parseTokens(raw)
            if (toks.isEmpty()) continue
            val kind = toks[0]
            val args = mutableListOf<String>()
            val kv = LinkedHashMap<String, String>()
            for (t in toks.drop(1)) {
                val eq = t.indexOf('=')
                if (eq > 0 && !t.startsWith("\"")) {
                    kv[t.substring(0, eq)] = unquote(t.substring(eq + 1))
                } else {
                    args.add(unquote(t))
                }
            }
            when (kind) {
                "screen" -> {
                    screenId = args.getOrNull(0).orEmpty()
                    screenName = args.getOrNull(1).orEmpty()
                    title = kv["title"].orEmpty()
                }
                "bar" -> bar.putAll(kv)
                "state" -> state.putAll(kv)
                "card" -> {
                    val slot = args.getOrNull(0) ?: kv["slot"] ?: "A"
                    cards.add(
                        LiveCard(
                            slot = slot,
                            active = kv["active"] == "1",
                            kind = kv["kind"] ?: "slot",
                            head = kv["head"].orEmpty(),
                            state = kv["state"].orEmpty(),
                            hint = kv["hint"].orEmpty(),
                            freq = kv["freq"].orEmpty(),
                            name = kv["name"].orEmpty(),
                            mode = kv["mode"].orEmpty(),
                            tone = kv["tone"].orEmpty(),
                            shift = kv["shift"].orEmpty(),
                            power = kv["power"].orEmpty(),
                            place = kv["place"].orEmpty(),
                            sLabel = kv["s"].orEmpty(),
                            meter = kv["meter"]?.toIntOrNull() ?: 0,
                            rx = kv["rx"] == "1",
                            scan = kv["scan"] == "1",
                            lastHit = kv["lasthit"].orEmpty(),
                            rawKv = kv,
                        ),
                    )
                }
                "row" -> {
                    val flags = args.drop(3).toSet()
                    val rowNum = args.getOrNull(0).orEmpty()
                    val isBareFlag = rowNum in setOf("sel", "dot", "grey")
                    if (!isBareFlag) {
                        rows.add(
                            LiveRow(
                                num = rowNum,
                                name = args.getOrNull(1).orEmpty(),
                                value = args.getOrNull(2).orEmpty(),
                                selected = "sel" in flags || kv["sel"] == "1",
                                dot = "dot" in flags || kv["dot"] == "1",
                                grey = "grey" in flags || kv["grey"] == "1",
                            ),
                        )
                    }
                }
                "t" -> parseDrawnItem(raw.removePrefix("t ").trim())?.let { items.add(it) }
                "hints" -> {
                    var i = 0
                    while (i + 1 < args.size) {
                        hints.add(args[i] to args[i + 1])
                        i += 2
                    }
                }
                "toast" -> toast = LivePopup(args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                "popup" -> popup = LivePopup(args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                "qmenu" -> {
                    var i = 0
                    while (i + 2 < args.size) {
                        qmenu.add(LiveQMenuItem(args[i], args[i + 1], args[i + 2]))
                        i += 3
                    }
                }
                "help" -> help = args.joinToString(" ")
                "aprs_card" -> aprsCard.putAll(kv)
            }
        }

        return LiveViewSnapshot(
            screenId = screenId,
            screenName = screenName,
            title = title,
            dark = state["dark"] == "1",
            theme = state["theme"]?.toIntOrNull(),
            keyed = state["keyed"] == "1",
            bar = bar,
            state = state,
            cards = cards,
            rows = rows,
            items = items,
            hints = hints,
            toast = toast,
            popup = popup,
            qmenu = qmenu,
            help = help,
            aprsCard = aprsCard,
            rawLines = lines,
            seq = seq,
        )
    }

    private fun parseDrawnItem(body: String): ScreenItem? {
        // Formats from ferrite-app/src/uistate.rs:
        // - Fill rect:  x,y,w,h,cccc
        // - Icon mask:  x,y,w,h,cccc,o
        // - Drawn text: x,y,w,h,font,fg,bg,"text"
        val parts = splitCommaRespectingQuotes(body)
        if (parts.size < 5) return null
        val x = parts[0].toIntOrNull() ?: return null
        val y = parts[1].toIntOrNull() ?: return null
        val w = parts[2].toIntOrNull() ?: return null
        val h = parts[3].toIntOrNull() ?: return null
        return when {
            parts.size == 5 -> {
                val c = parts[4].toIntOrNull(16) ?: return null
                ScreenItem.FillRect(x, y, w, h, c)
            }
            parts.size == 6 && parts[5] == "o" -> {
                val c = parts[4].toIntOrNull(16) ?: return null
                ScreenItem.IconDot(x, y, w, h, c)
            }
            parts.size >= 8 -> {
                val fontId = parts[4].toIntOrNull() ?: 0
                val fg = parts[5].toIntOrNull(16) ?: 0xFFFF
                val bg = if (parts[6] == "-") null else parts[6].toIntOrNull(16)
                val text = unquote(parts.drop(7).joinToString(","))
                ScreenItem.DrawnText(x, y, w, h, fontId, fg, bg, text)
            }
            else -> null
        }
    }

    private fun parseTokens(raw: String): List<String> =
        LiveViewCodec.tokenize(raw.encodeToByteArray()).map { it.decodeToString() }

    private fun splitCommaRespectingQuotes(s: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQ = false
        var esc = false
        for (c in s) {
            when {
                esc -> { cur.append(c); esc = false }
                inQ && c == '\\' -> { cur.append(c); esc = true }
                c == '"' -> { cur.append(c); inQ = !inQ }
                c == ',' && !inQ -> { out.add(cur.toString()); cur.clear() }
                else -> cur.append(c)
            }
        }
        out.add(cur.toString())
        return out
    }

    private fun unquote(s: String): String {
        if (s.length < 2 || !s.startsWith("\"") || !s.endsWith("\"")) return s
        val sb = StringBuilder(s.length - 2)
        var i = 1
        val end = s.length - 1
        while (i < end) {
            val c = s[i++]
            if (c == '\\' && i < end) {
                when (val e = s[i++]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(e)
                }
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }
}

data class SubscribeResult(
    val mask: Int,
    val dictVersion: Int,
)

/**
 * Live View session client: sends `SUBSCRIBE (0x50)` for `SUB_UI | SUB_STATE` with `TEXTS` flag,
 * and supports one-shot `UI (0x33)` + `MORE (0x32)` fallback readback when needed.
 */
class LiveViewClient(
    private val session: FerriteSession,
    private val timeoutMs: Long = 2_500L,
) {
    suspend fun subscribe(
        mask: Int = Link.Event.SUB_UI or Link.Event.SUB_STATE,
        gap100ms: Int = 5,
        flags: Int = Link.Event.TEXTS,
        renew: Boolean = false,
    ): SubscribeResult {
        val effectiveFlags = if (renew) (flags or Link.Event.RENEW) else (flags and Link.Event.RENEW.inv())
        val payload = byteArrayOf(
            (mask and 0xFF).toByte(),
            gap100ms.coerceIn(1, 255).toByte(),
            (effectiveFlags and 0xFF).toByte(),
        )
        val resp = session.request(Link.Msg.SUBSCRIBE, payload, timeoutMs = timeoutMs, idempotent = true)
        val st = resp.status ?: Status.BAD_FRAME
        if (st != Status.OK) throw FerriteException(st, "SUBSCRIBE zwróciło $st")
        val gotMask = resp.rest.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
        val dictVer = resp.rest.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
        return SubscribeResult(mask = gotMask, dictVersion = dictVer)
    }

    companion object {
        /** Ferrite drops subscriptions after 10 s without a frame (LINK-46). */
        const val RENEW_INTERVAL_MS: Long = 5_000L
        /** Trigger full resync if no UI event arrives for this long while subscribed. */
        const val UI_SILENT_TIMEOUT_MS: Long = 12_000L
        /** Minimum interval between automatic resync requests. */
        const val RESYNC_DEBOUNCE_MS: Long = 1_200L
    }

    suspend fun unsubscribe() {
        runCatching {
            session.request(
                Link.Msg.SUBSCRIBE,
                byteArrayOf(0, 0, 0),
                timeoutMs = timeoutMs,
                idempotent = true,
            )
        }
    }

    /** Fallback one-shot readback using `UI (0x33)` + `MORE (0x32)`. `what=3` is UiTexts, `0` is Ui. */
    suspend fun readUiReadback(what: Int = 3, maxPages: Int = 16): List<String> {
        val out = ByteArrayOutputStream()
        var first = true
        var pages = 0
        while (pages < maxPages) {
            val resp = if (first) {
                first = false
                session.request(Link.Msg.UI, byteArrayOf(what.toByte()), timeoutMs = timeoutMs, idempotent = true)
            } else {
                session.request(Link.Msg.MORE, ByteArray(0), timeoutMs = timeoutMs, idempotent = true)
            }
            val st = resp.status ?: Status.BAD_FRAME
            if (st != Status.OK) throw FerriteException(st, "UI readback zwróciło $st")
            val more = (resp.rest.getOrNull(0)?.toInt() ?: 0) != 0
            if (resp.rest.size > 1) {
                out.write(resp.rest, 1, resp.rest.size - 1)
            }
            pages++
            if (!more) break
        }
        return out.toByteArray().decodeToString().lines().filter { it.isNotBlank() }
    }
}
