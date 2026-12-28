package com.rt950pro.repo

import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteException
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.HelloResult
import com.rt950pro.session.LinkTimeoutException
import com.rt950pro.session.NotAuthorisedException
import com.rt950pro.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * High-level repository over [FerriteSession] matching real Ferrite Link Protocol v1:
 * - Discovery via paginated `USED` (0x15): `[what, first: u16 LE]` -> exact occupied slot indices.
 * - Reads via 5-byte `READ_MANY` (0x17): `[what, first: u16 LE, count: u16 LE]` (`idempotent = true`),
 *   filtered against `USED` bitmap with safe chunk fallback on `BAD_ARG`.
 * - Transactional writes via `BEGIN(total: u16 LE)` -> `WRITE_MANY(what, [idx, len, rec]...)` (<= 240 B,
 *   NO count byte, `idempotent = false`) -> `END()` (empty payload).
 * - Best-effort `END()` on error/cancellation, field-by-field read-back verify, targeted retry for mismatches.
 * - Explicit MVP guards blocking `AUDIO` and `STOCK_RESTORE` over Bluetooth LE.
 * - `wantLz` is never negotiated (always `false` in `FerriteSession.hello`).
 */
class RadioRepository(
    private val session: FerriteSession,
    private val isBle: Boolean = true,
    /** BLE notification delivery varies across Android stacks; keep reads patient and bounded. */
    private val readTimeoutMs: Long = 12_000,
    private val writeTimeoutMs: Long = 8_000,
    private val channelReadBatchSize: Int = 5,
    private val zoneReadBatchSize: Int = 8,
    private val helloInfoProvider: () -> HelloResult? = { null },
    private val onDiagnosticLog: (String) -> Unit = {},
    /** Maximum codeplug channel reads per second (auto-throttled on timeout). */
    private val maxChannelReadsPerSecond: Int = 25,
    /** Maximum codeplug channel writes per second. */
    private val maxChannelWritesPerSecond: Int = 15,
) {
    fun assertFeatureAllowedOverTransport(feature: String) {
        if (!isBle) return
        when (feature.uppercase()) {
            "AUDIO" -> throw UnsupportedOverBleException(
                feature = "AUDIO",
                message = "AUDIO (0x56–0x58) is disabled over Bluetooth LE (BT513 bandwidth limit / outside BLE MVP).",
            )
            "STOCK_RESTORE" -> throw UnsupportedOverBleException(
                feature = "STOCK_RESTORE",
                message = "STOCK_RESTORE (0x60) is disabled over Bluetooth LE for safety (requires cable connection).",
            )
        }
    }

    fun requestAudioOverBt(): Nothing {
        assertFeatureAllowedOverTransport("AUDIO")
        throw UnsupportedOperationException("AUDIO is not implemented in MVP.")
    }

    fun requestStockRestoreOverBt(): Nothing {
        assertFeatureAllowedOverTransport("STOCK_RESTORE")
        throw UnsupportedOperationException("STOCK_RESTORE is not implemented in MVP.")
    }

    /**
     * Fetches the exact list of occupied 0-based wire indices for [what] using paginated `USED` (0x15).
     * For 4000 channels this takes 3 frames (`first = 0, 1880, 3760`).
     */
    suspend fun readUsedIndices(
        what: Int,
        whatName: String = "WHAT_$what",
        onPage: (pages: Int, found: Int, total: Int) -> Unit = { _, _, _ -> },
    ): Pair<Int, List<Int>> {
        ensureReady()
        val present = mutableListOf<Int>()
        var first = 0
        var total = 1
        var pages = 0
        while (first < total && pages < 16) {
            val payload = RadioWireCodec.encodeUsed(what, first)
            onDiagnosticLog("USED TX: what=$whatName($what) first=$first hex=${payload.toHexBrief()}")
            val resp = session.request(
                type = Link.Msg.USED,
                payload = payload,
                timeoutMs = readTimeoutMs,
                idempotent = true,
            )
            val rxHex = resp.payload.toHexBrief()
            when (val st = resp.status ?: Status.BAD_FRAME) {
                Status.OK -> {
                    val page = RadioWireCodec.decodeUsed(resp.rest)
                    total = page.totalIndexes
                    present.addAll(page.presentIndices)
                    pages++
                    onDiagnosticLog("USED RX: page=$pages total=$total first=${page.firstIndex} found=${page.presentIndices.size} bytes=${resp.payload.size}")
                    onPage(pages, present.size, total)
                    if (page.nextIndex <= first) break
                    first = page.nextIndex
                }
                Status.NOT_AUTHORISED -> throw NotAuthorisedException()
                else -> {
                    onDiagnosticLog("USED RX: status=$st hex=$rxHex")
                    throw FerriteException(st, "USED($whatName) returned $st")
                }
            }
        }
        val unique = present.distinct().sorted()
        onDiagnosticLog("USED($whatName) summary: total=$total occupied=${unique.size} pages=$pages")
        return total to unique
    }

    @Volatile
    var lastReadStats: TransferStats? = null
        private set

    @Volatile
    var lastWriteStats: TransferStats? = null
        private set

    private class ChannelReadState(
        val startWireIndex: Int,
        val maxCount: Int,
        val hello: HelloResult?,
        val startedNs: Long,
        var usedSorted: IntArray? = null,
        var usedFilter: Set<Int>? = null,
        var cursor: Int = 0,
        var sortedPtr: Int = 0,
        var endExclusive: Int = 0,
        var currentChunk: Int = 1,
        val attemptedChunks: MutableList<Int> = mutableListOf(),
        val result: LinkedHashMap<Int, ChannelRecord> = linkedMapOf(),
        var bytesTransferred: Long = 0L,
        var framesTransferred: Int = 0,
        var errorCount: Int = 0,
        var peakChPerSec: Double = 0.0,
        var lastTickNs: Long = startedNs,
        var lastTickCount: Int = 0,
        var nextBatchAllowedNs: Long = startedNs,
    )

    suspend fun readChannels(
        startWireIndex: Int = 0,
        maxCount: Int = RadioWireCodec.MAX_CHANNELS,
        useUsedBitmap: Boolean = true,
        onProgress: (TransactionProgress) -> Unit = {},
    ): List<ChannelRecord> {
        ensureReady()
        require(startWireIndex >= 0 && maxCount >= 1) { "Invalid READ_MANY range: start=$startWireIndex maxCount=$maxCount" }
        val state = ChannelReadState(
            startWireIndex = startWireIndex,
            maxCount = maxCount,
            hello = checkHelloLayout(Link.What.CHANNEL),
            startedNs = System.nanoTime(),
            currentChunk = channelReadBatchSize.coerceIn(1, 0xFFFF),
        )

        if (!prepareChannelReadRange(state, useUsedBitmap, onProgress)) {
            lastReadStats = TransferStats(timestampMs = System.currentTimeMillis())
            return emptyList()
        }

        session.setHighPriority(true)
        try {
            runChannelReadLoop(state, onProgress)
        } finally {
            session.setHighPriority(false)
        }
        lastReadStats = buildReadStats(state)
        return state.result.values.sortedBy { it.index }
    }

    private suspend fun prepareChannelReadRange(
        state: ChannelReadState,
        useUsedBitmap: Boolean,
        onProgress: (TransactionProgress) -> Unit,
    ): Boolean {
        if (useUsedBitmap) {
            onProgress(TransactionProgress(TxStage.VERIFY_READ, 0, 1, "Discovering channels (USED)…"))
            val (totalSlots, usedIndices) = readUsedIndices(Link.What.CHANNEL, "CHANNEL") { page, found, total ->
                onProgress(TransactionProgress(TxStage.VERIFY_READ, page, (page + 1), "Channel bitmap page $page ($found found / $total slots)…"))
            }
            val endLimit = state.startWireIndex + state.maxCount
            val inRange = usedIndices.filter { it in state.startWireIndex until endLimit }
            if (inRange.isEmpty()) {
                onDiagnosticLog("READ_MANY(CHANNEL): no occupied channels (total=$totalSlots, used=0)")
                return false
            }
            state.usedSorted = inRange.toIntArray()
            state.usedFilter = inRange.toHashSet()
            state.cursor = inRange.first()
            state.endExclusive = inRange.last() + 1
            onProgress(TransactionProgress(TxStage.VERIFY_READ, 0, inRange.size, "Reading ${inRange.size} channels…"))
        } else {
            state.cursor = state.startWireIndex
            state.endExclusive = state.startWireIndex + state.maxCount
        }
        return true
    }

    private suspend fun runChannelReadLoop(
        state: ChannelReadState,
        onProgress: (TransactionProgress) -> Unit,
    ) {
        while (state.cursor < state.endExclusive) {
            val sorted = state.usedSorted
            if (sorted != null) {
                while (state.sortedPtr < sorted.size && sorted[state.sortedPtr] < state.cursor) {
                    state.sortedPtr++
                }
                if (state.sortedPtr >= sorted.size) break
                state.cursor = sorted[state.sortedPtr]
            }
            val shouldContinue = readNextChannelBatch(state, onProgress)
            if (!shouldContinue) break
        }
    }

    private suspend fun readNextChannelBatch(
        state: ChannelReadState,
        onProgress: (TransactionProgress) -> Unit,
    ): Boolean {
        delayUntil(state.nextBatchAllowedNs)
        val batchStartedNs = System.nanoTime()
        val spanCount = minOf(state.endExclusive - state.cursor, 0xFFFF)
        // Keep each response bounded even when USED gave us a sparse bitmap. Requesting the
        // whole occupied span can produce a multi-kilobyte reply that a BLE UART cannot drain
        // before the per-request deadline.
        val reqCount = minOf(spanCount, state.currentChunk)
        if (state.attemptedChunks.lastOrNull() != reqCount) {
            state.attemptedChunks.add(reqCount)
        }

        val payload = RadioWireCodec.encodeReadMany(Link.What.CHANNEL, state.cursor, reqCount)
        val diagBase = buildDiagnostics(
            what = Link.What.CHANNEL,
            whatName = "CHANNEL",
            startIndex = state.cursor,
            count = reqCount,
            chunkSize = state.currentChunk,
            hello = state.hello,
            payload = payload,
            usedCount = state.usedFilter?.size,
            attemptedChunks = state.attemptedChunks.toList(),
        )
        onDiagnosticLog("READ_MANY5 TX: ${diagBase.shortSummary()} hex=${diagBase.payloadHex}")
        state.bytesTransferred += payload.size + 4
        state.framesTransferred++

        val resp = try {
            session.request(
                type = Link.Msg.READ_MANY,
                payload = payload,
                timeoutMs = readTimeoutMs,
                idempotent = true,
            )
        } catch (t: Throwable) {
            state.errorCount++
            if (t is LinkTimeoutException && reqCount > 1) {
                val next = (reqCount / 2).coerceAtLeast(1)
                state.currentChunk = next
                onDiagnosticLog("READ_MANY timeout at ${state.cursor} (batch=$reqCount); retrying same range with batch=$next")
                onProgress(TransactionProgress(TxStage.VERIFY_READ, state.result.size, state.result.size + 1, "Radio response timed out; retrying with smaller batches…"))
                kotlinx.coroutines.delay(100L)
                return readNextChannelBatch(state, onProgress)
            }
            throw t
        }
        state.bytesTransferred += resp.payload.size + 4
        state.framesTransferred++
        val rxHex = resp.payload.toHexBrief()

        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> {
                val countBefore = state.result.size
                val shouldContinue = handleChannelBatchOk(state, resp.rest, rxHex, diagBase, onProgress)
                val recordsRead = (state.result.size - countBefore).coerceAtLeast(0)
                if (recordsRead > 0) {
                    state.nextBatchAllowedNs = batchStartedNs + recordsRead.toLong() * 1_000_000_000L /
                        maxChannelReadsPerSecond.coerceAtLeast(1)
                }
                shouldContinue
            }
            Status.BAD_ARG -> {
                state.errorCount++
                val diag = diagBase.copy(responseHex = rxHex, statusName = st.name)
                onDiagnosticLog("READ_MANY5 RX: status=BAD_ARG bytes=${resp.payload.size} hex=$rxHex (${diag.shortSummary()})")
                if (reqCount > 1) {
                    val next = (minOf(reqCount, state.currentChunk) / 2).coerceAtLeast(1)
                    onDiagnosticLog("READ_MANY5 fallback: shrinking batch $reqCount -> $next at start=${state.cursor}")
                    state.currentChunk = next
                    true
                } else {
                    throw ReadManyException(st.name, "READ_MANY5(CHANNEL) returned BAD_ARG", diag)
                }
            }
            Status.NOT_FOUND -> false
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> {
                state.errorCount++
                val diag = diagBase.copy(responseHex = rxHex, statusName = st.name)
                onDiagnosticLog("READ_MANY5 RX: status=$st bytes=${resp.payload.size} hex=$rxHex")
                throw ReadManyException(st.name, "READ_MANY5(CHANNEL) returned $st", diag)
            }
        }
    }

    private fun handleChannelBatchOk(
        state: ChannelReadState,
        rest: ByteArray,
        rxHex: String,
        diagBase: ReadManyDiagnostics,
        onProgress: (TransactionProgress) -> Unit,
    ): Boolean {
        onDiagnosticLog("READ_MANY5 RX: status=OK bytes=${rest.size + 1} hex=$rxHex")
        val page = try {
            RadioWireCodec.decodeReadMany(rest)
        } catch (e: Exception) {
            state.errorCount++
            val diag = diagBase.copy(responseHex = rxHex, statusName = "DECODE_ERR")
            throw ReadManyException("DECODE_ERR", "READ_MANY5(CHANNEL) decode error: ${e.message}", diag)
        }
        val filter = state.usedFilter
        for ((wireIdx, data) in page.entries) {
            if (filter != null && wireIdx !in filter) continue
            val decoded = RadioWireCodec.decodeChannel(wireIdx, data)
            state.result[decoded.index] = decoded
        }
        onProgress(buildReadProgress(state))
        if (filter != null && state.result.size >= filter.size) return false
        if (page.nextIndex <= state.cursor) return false
        state.cursor = page.nextIndex
        return true
    }

    private fun buildReadProgress(state: ChannelReadState): TransactionProgress {
        val nowNs = System.nanoTime()
        val elapsedMs = ((nowNs - state.startedNs) / 1_000_000L).coerceAtLeast(1L)
        val count = state.result.size
        val avgRate = count * 1000.0 / elapsedMs
        val deltaNs = (nowNs - state.lastTickNs).coerceAtLeast(1L)
        val deltaCh = count - state.lastTickCount
        val curRate = if (deltaCh > 0 && deltaNs >= 150_000_000L) {
            val r = deltaCh * 1_000_000_000.0 / deltaNs
            state.lastTickNs = nowNs
            state.lastTickCount = count
            r
        } else {
            avgRate
        }
        if (curRate > state.peakChPerSec) state.peakChPerSec = curRate
        val totalGoal = (state.usedFilter?.size ?: state.maxCount).coerceAtLeast(1)
        val remainingCh = (totalGoal - count).coerceAtLeast(0)
        val etaMs = if (avgRate > 0.1 && remainingCh > 0) (remainingCh * 1000.0 / avgRate).toLong() else null
        return TransactionProgress(
            TxStage.VERIFY_READ,
            count,
            totalGoal,
            "Read $count/$totalGoal channels (${"%.1f".format(java.util.Locale.US, avgRate)} ch/s)",
            telemetry = TransferTelemetry(
                processed = count,
                total = totalGoal,
                currentRateChPerSec = curRate,
                avgRateChPerSec = avgRate,
                elapsedMs = elapsedMs,
                etaMs = etaMs,
                errorCount = state.errorCount,
                bytesTransferred = state.bytesTransferred,
                framesTransferred = state.framesTransferred,
            ),
        )
    }

    private fun buildReadStats(state: ChannelReadState): TransferStats {
        val totalMs = ((System.nanoTime() - state.startedNs) / 1_000_000L).coerceAtLeast(1L)
        val count = state.result.size
        val avg = count * 1000.0 / totalMs
        val expected = state.usedFilter?.size ?: count
        return TransferStats(
            succeededCount = count,
            failedCount = (expected - count).coerceAtLeast(0),
            errorCount = state.errorCount,
            durationMs = totalMs,
            avgChPerSec = avg,
            peakChPerSec = maxOf(state.peakChPerSec, avg),
            bytesTransferred = state.bytesTransferred,
            framesTransferred = state.framesTransferred,
            timestampMs = System.currentTimeMillis(),
        )
    }

    suspend fun readZones(
        startWireIndex: Int = 0,
        maxCount: Int = RadioWireCodec.MAX_ZONES,
        useUsedBitmap: Boolean = true,
        onProgress: (TransactionProgress) -> Unit = {},
    ): List<ZoneRecord> {
        ensureReady()
        require(startWireIndex >= 0 && maxCount >= 1) { "Invalid READ_MANY(ZONE) range: start=$startWireIndex maxCount=$maxCount" }
        val hello = checkHelloLayout(Link.What.ZONE)

        val usedFilter: Set<Int>?
        val targetRange: IntRange
        if (useUsedBitmap) {
            val (totalSlots, usedIndices) = readUsedIndices(Link.What.ZONE, "ZONE")
            val inRange = usedIndices.filter { it in startWireIndex until (startWireIndex + maxCount) }
            if (inRange.isEmpty()) {
                onDiagnosticLog("READ_MANY(ZONE): no occupied zones (total=$totalSlots, used=0)")
                return emptyList()
            }
            usedFilter = inRange.toSet()
            targetRange = inRange.first()..inRange.last()
        } else {
            usedFilter = null
            targetRange = startWireIndex..(startWireIndex + maxCount - 1)
        }

        val usedSorted = usedFilter?.sorted()?.toIntArray()
        val usedCount = usedFilter?.size
        val result = linkedMapOf<Int, ZoneRecord>()
        var cursor = targetRange.first
        var sortedPtr = 0
        val endExclusive = targetRange.last + 1
        var currentChunk = zoneReadBatchSize.coerceIn(1, 0xFFFF)

        while (cursor < endExclusive) {
            if (usedSorted != null) {
                while (sortedPtr < usedSorted.size && usedSorted[sortedPtr] < cursor) sortedPtr++
                if (sortedPtr >= usedSorted.size) break
                cursor = usedSorted[sortedPtr]
            }
            val remaining = endExclusive - cursor
            // A USED bitmap only filters records locally; it must not expand the BLE reply size.
            val reqCount = minOf(remaining, currentChunk)
            val payload = RadioWireCodec.encodeReadMany(Link.What.ZONE, cursor, reqCount)
            val diagBase = buildDiagnostics(
                what = Link.What.ZONE,
                whatName = "ZONE",
                startIndex = cursor,
                count = reqCount,
                chunkSize = currentChunk,
                hello = hello,
                payload = payload,
                usedCount = usedCount,
            )
            onDiagnosticLog("READ_MANY5 TX: ${diagBase.shortSummary()} hex=${diagBase.payloadHex}")
            val resp = try {
                session.request(
                    type = Link.Msg.READ_MANY,
                    payload = payload,
                    timeoutMs = readTimeoutMs,
                    idempotent = true,
                )
            } catch (t: Throwable) {
                if (t is LinkTimeoutException && reqCount > 1) {
                    val next = (reqCount / 2).coerceAtLeast(1)
                    currentChunk = next
                    onDiagnosticLog("READ_MANY(ZONE) timeout at $cursor (batch=$reqCount); retrying with batch=$next")
                    onProgress(
                        TransactionProgress(
                            TxStage.VERIFY_READ,
                            result.size,
                            (usedCount ?: maxCount).coerceAtLeast(1),
                            "Radio response timed out; retrying with smaller batches…",
                        ),
                    )
                    continue
                }
                throw t
            }
            val rxHex = resp.payload.toHexBrief()
            when (val st = resp.status ?: Status.BAD_FRAME) {
                Status.OK -> {
                    onDiagnosticLog("READ_MANY5 RX: status=OK bytes=${resp.payload.size} hex=$rxHex")
                    val page = try {
                        RadioWireCodec.decodeReadMany(resp.rest)
                    } catch (e: Exception) {
                        val diag = diagBase.copy(responseHex = rxHex, statusName = "DECODE_ERR")
                        throw ReadManyException("DECODE_ERR", "READ_MANY5(ZONE) decode error: ${e.message}", diag)
                    }
                    for ((wireIdx, data) in page.entries) {
                        if (usedFilter != null && wireIdx !in usedFilter) continue
                        val decoded = RadioWireCodec.decodeZone(wireIdx, data)
                        result[decoded.id] = decoded
                    }
                    onProgress(
                        TransactionProgress(
                            TxStage.VERIFY_READ,
                            result.size,
                            (usedCount ?: maxCount).coerceAtLeast(1),
                            "Read ${result.size} zones (READ_MANY5)",
                        ),
                    )
                    if (usedFilter != null && result.size >= usedFilter.size) break
                    if (page.nextIndex <= cursor) break
                    cursor = page.nextIndex
                }
                Status.BAD_ARG -> {
                    val diag = diagBase.copy(responseHex = rxHex, statusName = st.name)
                    if (reqCount > 1) {
                        currentChunk = (minOf(reqCount, currentChunk) / 2).coerceAtLeast(1)
                        continue
                    }
                    throw ReadManyException(st.name, "READ_MANY5(ZONE) returned BAD_ARG", diag)
                }
                Status.NOT_FOUND -> break
                Status.NOT_AUTHORISED -> throw NotAuthorisedException()
                else -> {
                    val diag = diagBase.copy(responseHex = rxHex, statusName = st.name)
                    throw ReadManyException(st.name, "READ_MANY5(ZONE) returned $st", diag)
                }
            }
        }
        return result.values.sortedBy { it.id }
    }

    suspend fun readCodeplug(onProgress: (TransactionProgress) -> Unit = {}): RadioCodeplug {
        val zones = readZones(onProgress = onProgress)
        onProgress(TransactionProgress(TxStage.VERIFY_READ, zones.size, zones.size.coerceAtLeast(1), "Read ${zones.size} zones. Preparing channel read…"))
        // Allow BT513 UART buffer to settle after the final ZONE reply before querying USED(CHANNEL).
        kotlinx.coroutines.delay(80L)
        val channels = readChannels(onProgress = onProgress)
        return hydrateZoneMembership(channels, zones)
    }

    /** Read-only diagnostic probe for RT-950 Pro firmware format verification. Never writes to the radio. */
    suspend fun probeChannelReadFormats(): List<String> {
        ensureReady()
        val hello = checkHelloLayout(Link.What.CHANNEL)
        val probes = listOf(
            "USED(CH)" to (Link.Msg.USED to RadioWireCodec.encodeUsed(Link.What.CHANNEL, 0)),
            "READ_MANY5(0,1)" to (Link.Msg.READ_MANY to RadioWireCodec.encodeReadMany(Link.What.CHANNEL, 0, 1)),
            "READ_MANY5(0,8)" to (Link.Msg.READ_MANY to RadioWireCodec.encodeReadMany(Link.What.CHANNEL, 0, 8)),
            "USED(ZONE)" to (Link.Msg.USED to RadioWireCodec.encodeUsed(Link.What.ZONE, 0)),
            "READ_MANY5(ZONE,0,8)" to (Link.Msg.READ_MANY to RadioWireCodec.encodeReadMany(Link.What.ZONE, 0, 8)),
        )
        val lines = mutableListOf<String>()
        if (hello != null) {
            lines.add("HELLO: proto=${hello.protocol ?: "?"} ver=${hello.version ?: "?"} max=${hello.maxPayload ?: "?"} layout=${hello.layoutOwn ?: "?"}/${hello.layoutFound ?: "?"} gen=${hello.listsGen ?: "-"}")
        }
        for ((label, req) in probes) {
            val (type, payload) = req
            val txHex = payload.toHexBrief()
            val line = try {
                val resp = session.request(type = type, payload = payload, timeoutMs = readTimeoutMs, idempotent = false)
                val st = resp.status ?: Status.BAD_FRAME
                val rxHex = resp.payload.toHexBrief()
                "$label -> $st (len=${resp.payload.size}) tx=[$txHex] rx=[$rxHex]"
            } catch (t: Throwable) {
                "$label -> ERR(${t.message ?: t::class.simpleName}) tx=[$txHex]"
            }
            onDiagnosticLog("PROBE: $line")
            lines.add(line)
        }
        return lines
    }

    private class WriteSessionState(
        val normChannels: List<ChannelRecord>,
        val normZones: List<ZoneRecord>,
        val zBatches: List<RadioWireCodec.WriteBatch>,
        val chBatches: List<RadioWireCodec.WriteBatch>,
        val startedNs: Long,
        var step: Int = 0,
        var sessionOpen: Boolean = false,
        var writtenZ: Int = 0,
        var writtenCh: Int = 0,
        var writeErrors: Int = 0,
        var bytesTransferred: Long = 0L,
        var framesTransferred: Int = 0,
        var nextChannelWriteAllowedNs: Long = startedNs,
    ) {
        val totalRecords: Int get() = normZones.size + normChannels.size
        val totalWriteSteps: Int get() = 2 + zBatches.size + chBatches.size
        val failedChannels: Int get() = (normChannels.size - writtenCh).coerceAtLeast(0)
    }

    /**
     * Transactional write matching real Ferrite v1:
     * `BEGIN(total: u16 LE)` -> `WRITE_MANY` (zones first, then channels; NO count byte, <= 240 B,
     * `idempotent = false`) -> `END()`.
     * Runs [ChannelValidator.validateForWrite] *before* opening `BEGIN` so invalid records are
     * rejected immediately with exact record index and field name.
     * On any failure or cancellation before commit, performs best-effort `END()`.
     * Optionally performs field-by-field read-back verify using 5-byte `READ_MANY5`.
     */
    suspend fun writeAndVerify(
        channels: List<ChannelRecord>,
        zones: List<ZoneRecord>,
        verifyAfterWrite: Boolean = true,
        onProgress: (TransactionProgress) -> Unit = {},
    ): WriteResult {
        ensureReady()

        val normZones = zones.map { it.normalized() }.sortedBy { it.id }
        val normChannels = channels.map { it.normalized() }.sortedBy { it.index }
        val validation = ChannelValidator.validateForWrite(normChannels, normZones)
        if (!validation.isValid) {
            val msg = "Pre-write validation failed: ${validation.summary()}"
            onDiagnosticLog("WRITE ABORTED: $msg")
            onProgress(TransactionProgress(TxStage.FAILED, 0, 1, msg))
            return WriteResult(
                ok = false,
                committed = false,
                rolledBack = false,
                writtenChannels = 0,
                writtenZones = 0,
                verifyReport = null,
                errorMessage = msg,
                failedChannels = normChannels.size,
            )
        }
        for (w in validation.warnings.take(10)) {
            onDiagnosticLog("WRITE WARNING: ${w.format()}")
        }

        val state = WriteSessionState(
            normChannels = normChannels,
            normZones = normZones,
            zBatches = RadioWireCodec.packWriteManyWithMeta(
                what = Link.What.ZONE,
                entries = normZones.map { (it.id - 1) to RadioWireCodec.encodeZone(it) },
            ),
            chBatches = RadioWireCodec.packWriteManyWithMeta(
                what = Link.What.CHANNEL,
                entries = normChannels.map { (it.index - 1) to RadioWireCodec.encodeChannel(it) },
            ),
            startedNs = System.nanoTime(),
        )

        val failure = runWriteTransaction(state, onProgress)
        if (failure != null) return failure

        val finalStats = buildWriteStats(state)
        lastWriteStats = finalStats

        if (!verifyAfterWrite) {
            return finalizeWriteResult(state, finalStats, report = null, onProgress = onProgress)
        }
        return verifyAfterWrite(state, finalStats, onProgress)
    }

    private suspend fun runWriteTransaction(
        state: WriteSessionState,
        onProgress: (TransactionProgress) -> Unit,
    ): WriteResult? {
        session.setHighPriority(true)
        if (isBle) {
            // Give the BLE connection-interval update a moment to settle before BEGIN.
            kotlinx.coroutines.delay(50L)
        }
        try {
            executeWriteSession(state, onProgress)
            return null
        } catch (ce: CancellationException) {
            return handleWriteCancelled(state, onProgress)
        } catch (t: Throwable) {
            return handleWriteFailure(state, t, onProgress)
        } finally {
            session.setHighPriority(false)
        }
    }

    private suspend fun executeWriteSession(
        state: WriteSessionState,
        onProgress: (TransactionProgress) -> Unit,
    ) {
        // 1. BEGIN(totalRecords: u16 LE)
        onProgress(TransactionProgress(TxStage.BEGIN, state.step, state.totalWriteSteps, "Starting transaction (BEGIN n=${state.totalRecords})..."))
        val beginPayload = RadioWireCodec.encodeBegin(state.totalRecords)
        state.bytesTransferred += beginPayload.size + 4
        state.framesTransferred++
        val beginResp = session.request(
            type = Link.Msg.BEGIN,
            payload = beginPayload,
            timeoutMs = writeTimeoutMs,
            idempotent = false,
        )
        state.bytesTransferred += beginResp.payload.size + 4
        state.framesTransferred++
        checkWriteStatus(beginResp.status, "BEGIN", beginResp.rest)
        state.sessionOpen = true
        state.step++

        // 2. WRITE_MANY zones first (so channel zone IDs always reference existing zones)
        writeZoneBatches(state, onProgress)

        // 3. WRITE_MANY channels
        writeChannelBatches(state, onProgress)

        // 4. END() (empty payload closes write session)
        onProgress(TransactionProgress(TxStage.END_COMMIT, state.step, state.totalWriteSteps, "Committing transaction (END)..."))
        state.bytesTransferred += 4
        state.framesTransferred++
        val endResp = session.request(
            type = Link.Msg.END,
            payload = RadioWireCodec.encodeEnd(),
            timeoutMs = writeTimeoutMs,
            idempotent = false,
        )
        state.bytesTransferred += endResp.payload.size + 4
        state.framesTransferred++
        checkWriteStatus(endResp.status, "END", endResp.rest)
        state.sessionOpen = false
        state.step++
    }

    private suspend fun writeZoneBatches(
        state: WriteSessionState,
        onProgress: (TransactionProgress) -> Unit,
    ) {
        for ((idx, batch) in state.zBatches.withIndex()) {
            onProgress(buildWriteBatchProgress(state, TxStage.WRITE_ZONES, idx, isZone = true))
            val uiIds = batch.wireIndices.joinToString(",") { "#${it + 1}" }
            val applied = sendWriteBatch(state, batch, "WRITE_MANY(ZONE #${idx + 1} [$uiIds])")
            state.writtenZ += applied
            state.step++
        }
    }

    private suspend fun writeChannelBatches(
        state: WriteSessionState,
        onProgress: (TransactionProgress) -> Unit,
    ) {
        for ((idx, batch) in state.chBatches.withIndex()) {
            onProgress(buildWriteBatchProgress(state, TxStage.WRITE_CHANNELS, idx, isZone = false))
            val uiIds = batch.wireIndices.joinToString(",") { "#${it + 1}" }
            val applied = sendWriteBatch(state, batch, "WRITE_MANY(CHANNEL #${idx + 1} [$uiIds])")
            state.writtenCh += applied
            state.step++
        }
    }

    private suspend fun sendWriteBatch(
        state: WriteSessionState,
        batch: RadioWireCodec.WriteBatch,
        label: String,
    ): Int {
        val isChannelBatch = batch.payload.firstOrNull()?.toInt()?.and(0xFF) == Link.What.CHANNEL
        if (isChannelBatch) delayUntil(state.nextChannelWriteAllowedNs)
        val batchStartedNs = System.nanoTime()
        state.bytesTransferred += batch.payload.size + 4
        state.framesTransferred++
        val resp = session.request(
            type = Link.Msg.WRITE_MANY,
            payload = batch.payload,
            timeoutMs = writeTimeoutMs,
            idempotent = false,
        )
        state.bytesTransferred += resp.payload.size + 4
        state.framesTransferred++
        val applied = resp.rest.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
        checkWriteStatus(resp.status, "$label, applied=$applied/${batch.wireIndices.size}", resp.rest)
        if (isChannelBatch && batch.wireIndices.isNotEmpty()) {
            state.nextChannelWriteAllowedNs = batchStartedNs + batch.wireIndices.size.toLong() * 1_000_000_000L /
                maxChannelWritesPerSecond.coerceAtLeast(1)
        }
        if (applied < batch.wireIndices.size) {
            val unapplied = batch.wireIndices.drop(applied).joinToString(",") { "#${it + 1}" }
            onDiagnosticLog("WRITE_MANY partial apply: $label unapplied=[$unapplied]")
        }
        return applied
    }

    private suspend fun delayUntil(deadlineNs: Long) {
        val remainingNs = deadlineNs - System.nanoTime()
        if (remainingNs > 0L) {
            kotlinx.coroutines.delay((remainingNs + 999_999L) / 1_000_000L)
        }
    }

    private fun buildWriteBatchProgress(
        state: WriteSessionState,
        stage: TxStage,
        idx: Int,
        isZone: Boolean,
    ): TransactionProgress {
        val elapsedMs = ((System.nanoTime() - state.startedNs) / 1_000_000L).coerceAtLeast(1L)
        val processed = if (isZone) state.writtenZ else state.writtenCh
        val total = (if (isZone) state.normZones.size else state.normChannels.size).coerceAtLeast(1)
        val avgRate = processed * 1000.0 / elapsedMs
        val rem = (total - processed).coerceAtLeast(0)
        val etaMs = if (!isZone && avgRate > 0.1 && rem > 0) (rem * 1000.0 / avgRate).toLong() else null
        val msg = if (isZone) {
            "Writing zones: ${state.writtenZ}/${state.normZones.size} (batch ${idx + 1}/${state.zBatches.size})"
        } else {
            "Writing channels: ${state.writtenCh}/${state.normChannels.size} (batch ${idx + 1}/${state.chBatches.size})"
        }
        return TransactionProgress(
            stage = stage,
            current = state.step,
            total = state.totalWriteSteps,
            message = msg,
            telemetry = TransferTelemetry(
                processed = processed,
                total = total,
                currentRateChPerSec = avgRate,
                avgRateChPerSec = avgRate,
                elapsedMs = elapsedMs,
                etaMs = etaMs,
                errorCount = state.writeErrors,
                bytesTransferred = state.bytesTransferred,
                framesTransferred = state.framesTransferred,
            ),
        )
    }

    private suspend fun handleWriteCancelled(
        state: WriteSessionState,
        onProgress: (TransactionProgress) -> Unit,
    ): WriteResult {
        state.writeErrors++
        val closed = if (state.sessionOpen) {
            onProgress(TransactionProgress(TxStage.ROLLBACK, state.step, state.totalWriteSteps, "Cancelled — closing session (END)..."))
            withContext(NonCancellable) { attemptEnd() }
        } else {
            false
        }
        val stats = buildWriteStats(state)
        lastWriteStats = stats
        onProgress(TransactionProgress(TxStage.CANCELLED, state.step, state.totalWriteSteps, "Transaction cancelled (END=$closed)."))
        return WriteResult(
            ok = false,
            committed = false,
            rolledBack = closed,
            writtenChannels = state.writtenCh,
            writtenZones = state.writtenZ,
            verifyReport = null,
            errorMessage = "Transaction cancelled (END=${if (closed) "OK" else "failed/disconnected"}).",
            failedChannels = state.failedChannels,
            stats = stats,
        )
    }

    private suspend fun handleWriteFailure(
        state: WriteSessionState,
        t: Throwable,
        onProgress: (TransactionProgress) -> Unit,
    ): WriteResult {
        state.writeErrors++
        val closed = if (state.sessionOpen) {
            onProgress(TransactionProgress(TxStage.ROLLBACK, state.step, state.totalWriteSteps, "Error — closing session (END)..."))
            attemptEnd()
        } else {
            false
        }
        val msg = t.message ?: t::class.simpleName ?: "Unknown write error"
        val stats = buildWriteStats(state)
        lastWriteStats = stats
        onProgress(TransactionProgress(TxStage.FAILED, state.step, state.totalWriteSteps, "Error: $msg"))
        return WriteResult(
            ok = false,
            committed = false,
            rolledBack = closed,
            writtenChannels = state.writtenCh,
            writtenZones = state.writtenZ,
            verifyReport = null,
            errorMessage = msg,
            failedChannels = state.failedChannels,
            stats = stats,
        )
    }

    private fun buildWriteStats(state: WriteSessionState): TransferStats {
        val totalMs = ((System.nanoTime() - state.startedNs) / 1_000_000L).coerceAtLeast(1L)
        val avg = state.writtenCh * 1000.0 / totalMs
        return TransferStats(
            succeededCount = state.writtenCh,
            failedCount = state.failedChannels,
            errorCount = state.writeErrors,
            durationMs = totalMs,
            avgChPerSec = avg,
            peakChPerSec = avg,
            bytesTransferred = state.bytesTransferred,
            framesTransferred = state.framesTransferred,
            timestampMs = System.currentTimeMillis(),
        )
    }

    private suspend fun verifyAfterWrite(
        state: WriteSessionState,
        finalStats: TransferStats,
        onProgress: (TransactionProgress) -> Unit,
    ): WriteResult {
        onProgress(TransactionProgress(TxStage.VERIFY_READ, 0, state.totalRecords, "Verifying read-back (READ_MANY5)..."))
        val report = try {
            val readBackCh = readSpecificChannels(state.normChannels.map { it.index })
            val readBackZ = readSpecificZones(state.normZones.map { it.id })
            compareCodeplug(
                expectedChannels = state.normChannels,
                actualChannels = readBackCh,
                expectedZones = state.normZones,
                actualZones = readBackZ,
            )
        } catch (t: Throwable) {
            val msg = "Write committed, but read-back verify failed: ${t.message}"
            onProgress(TransactionProgress(TxStage.FAILED, 0, 1, msg))
            return WriteResult(
                ok = false,
                committed = true,
                rolledBack = false,
                writtenChannels = state.writtenCh,
                writtenZones = state.writtenZ,
                verifyReport = null,
                errorMessage = msg,
                failedChannels = state.failedChannels,
                stats = finalStats,
            )
        }
        return finalizeWriteResult(state, finalStats, report, onProgress)
    }

    private fun finalizeWriteResult(
        state: WriteSessionState,
        finalStats: TransferStats,
        report: VerifyReport?,
        onProgress: (TransactionProgress) -> Unit,
    ): WriteResult {
        val failedCh = state.failedChannels
        val ok = failedCh == 0 && (report == null || report.isOk)
        onProgress(
            TransactionProgress(
                stage = TxStage.DONE,
                current = 1,
                total = 1,
                message = when {
                    failedCh > 0 -> "Partial write: ${state.writtenCh}/${state.normChannels.size} channels confirmed ($failedCh failed)."
                    report == null -> "Wrote ${state.writtenCh} channels & ${state.writtenZ} zones (unverified)."
                    report.isOk -> "Write & verify OK (${report.matched}/${report.totalChecked})."
                    else -> "Found ${report.diffs.size} mismatch(es) during read-back verify."
                },
            ),
        )
        return WriteResult(
            ok = ok,
            committed = true,
            rolledBack = false,
            writtenChannels = state.writtenCh,
            writtenZones = state.writtenZ,
            verifyReport = report,
            errorMessage = when {
                failedCh > 0 -> "Partial write: only ${state.writtenCh}/${state.normChannels.size} channels confirmed by radio"
                !ok -> "Read-back verify mismatches (${report?.diffs?.size ?: 0})"
                else -> null
            },
            failedChannels = failedCh,
            stats = finalStats,
        )
    }

    suspend fun retryMismatched(
        targetChannels: List<ChannelRecord>,
        targetZones: List<ZoneRecord>,
        previousReport: VerifyReport,
        onProgress: (TransactionProgress) -> Unit = {},
    ): WriteResult {
        val chRetry = targetChannels.filter { it.index in previousReport.mismatchedChannelIndices }
        val zRetry = targetZones.filter { it.id in previousReport.mismatchedZoneIds }
        if (chRetry.isEmpty() && zRetry.isEmpty()) {
            return WriteResult(
                ok = true,
                committed = false,
                rolledBack = false,
                writtenChannels = 0,
                writtenZones = 0,
                verifyReport = VerifyReport(0, 0, emptyList()),
            )
        }
        return writeAndVerify(
            channels = chRetry,
            zones = zRetry,
            verifyAfterWrite = true,
            onProgress = onProgress,
        )
    }

    private suspend fun readSpecificChannels(uiIndices: List<Int>): List<ChannelRecord> {
        if (uiIndices.isEmpty()) return emptyList()
        val wantedWire = uiIndices.map { it - 1 }.toSet()
        val out = LinkedHashMap<Int, ChannelRecord>()
        var cursor = wantedWire.min()
        val endExclusive = wantedWire.max() + 1
        var currentChunk = channelReadBatchSize.coerceIn(1, 0xFFFF)
        while (cursor < endExclusive && out.size < wantedWire.size) {
            val count = minOf(endExclusive - cursor, currentChunk)
            val resp = session.request(
                type = Link.Msg.READ_MANY,
                payload = RadioWireCodec.encodeReadMany(Link.What.CHANNEL, cursor, count),
                timeoutMs = readTimeoutMs,
                idempotent = true,
            )
            val st = resp.status ?: Status.BAD_FRAME
            if (st == Status.NOT_FOUND) break
            if (st == Status.BAD_ARG && count > 1) {
                currentChunk = (minOf(count, channelReadBatchSize) / 2).coerceAtLeast(1)
                continue
            }
            if (st != Status.OK) throw FerriteException(st, "Verify READ_MANY5(CHANNEL) status=$st")
            val page = RadioWireCodec.decodeReadMany(resp.rest)
            for ((wireIdx, data) in page.entries) {
                if (wireIdx in wantedWire) {
                    val decoded = RadioWireCodec.decodeChannel(wireIdx, data)
                    out[decoded.index] = decoded
                }
            }
            if (page.nextIndex <= cursor) break
            cursor = page.nextIndex
        }
        return out.values.sortedBy { it.index }
    }

    private suspend fun readSpecificZones(uiIds: List<Int>): List<ZoneRecord> {
        if (uiIds.isEmpty()) return emptyList()
        val wantedWire = uiIds.map { it - 1 }.toSet()
        val out = LinkedHashMap<Int, ZoneRecord>()
        var cursor = wantedWire.min()
        val endExclusive = wantedWire.max() + 1
        var currentChunk = zoneReadBatchSize.coerceIn(1, 0xFFFF)
        while (cursor < endExclusive && out.size < wantedWire.size) {
            val count = minOf(endExclusive - cursor, currentChunk)
            val resp = session.request(
                type = Link.Msg.READ_MANY,
                payload = RadioWireCodec.encodeReadMany(Link.What.ZONE, cursor, count),
                timeoutMs = readTimeoutMs,
                idempotent = true,
            )
            val st = resp.status ?: Status.BAD_FRAME
            if (st == Status.NOT_FOUND) break
            if (st == Status.BAD_ARG && count > 1) {
                currentChunk = (minOf(count, zoneReadBatchSize) / 2).coerceAtLeast(1)
                continue
            }
            if (st != Status.OK) throw FerriteException(st, "Verify READ_MANY5(ZONE) status=$st")
            val page = RadioWireCodec.decodeReadMany(resp.rest)
            for ((wireIdx, data) in page.entries) {
                if (wireIdx in wantedWire) {
                    val decoded = RadioWireCodec.decodeZone(wireIdx, data)
                    out[decoded.id] = decoded
                }
            }
            if (page.nextIndex <= cursor) break
            cursor = page.nextIndex
        }
        return out.values.sortedBy { it.id }
    }

    private suspend fun attemptEnd(): Boolean = try {
        val resp = session.request(
            type = Link.Msg.END,
            payload = RadioWireCodec.encodeEnd(),
            timeoutMs = 1_500,
            idempotent = false,
        )
        resp.status == Status.OK
    } catch (_: Throwable) {
        false
    }

    private fun checkHelloLayout(what: Int): HelloResult? {
        val hello = helloInfoProvider() ?: return null
        if (hello.layoutOwn != null && hello.layoutFound != null && hello.layoutOwn != hello.layoutFound) {
            onDiagnosticLog(
                "WARNING layout mismatch in HELLO for what=$what: layoutOwn=${hello.layoutOwn}, layoutFound=${hello.layoutFound}, listsGen=${hello.listsGen ?: "-"}",
            )
        } else if (hello.layoutOwn != null || hello.listsGen != null) {
            onDiagnosticLog(
                "HELLO layout check (what=$what): layout=${hello.layoutOwn ?: "?"}/${hello.layoutFound ?: "?"}, maxPayload=${hello.maxPayload ?: Link.MAX_PAYLOAD}, listsGen=${hello.listsGen ?: "-"}",
            )
        }
        return hello
    }

    private fun buildDiagnostics(
        what: Int,
        whatName: String,
        startIndex: Int,
        count: Int,
        chunkSize: Int,
        hello: HelloResult?,
        payload: ByteArray,
        usedCount: Int? = null,
        attemptedChunks: List<Int> = emptyList(),
    ): ReadManyDiagnostics = ReadManyDiagnostics(
        what = what,
        whatName = whatName,
        startIndex = startIndex,
        count = count,
        chunkSize = chunkSize,
        maxPayload = hello?.maxPayload ?: Link.MAX_PAYLOAD,
        layoutOwn = hello?.layoutOwn,
        layoutFound = hello?.layoutFound,
        listsGen = hello?.listsGen,
        payloadHex = payload.toHexBrief(),
        usedCount = usedCount,
        attemptedChunks = attemptedChunks,
    )

    private fun ByteArray.toHexBrief(maxBytes: Int = 24): String {
        val slice = if (size > maxBytes) copyOfRange(0, maxBytes) else this
        val hex = slice.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
        return if (size > maxBytes) "$hex ... (+${size - maxBytes} B)" else hex
    }

    private fun ensureReady() {
        when (session.state) {
            SessionState.READY -> Unit
            SessionState.NEEDS_AUTH -> throw NotAuthorisedException()
            SessionState.IDLE -> throw IllegalStateException("Send HELLO first (session is IDLE).")
            SessionState.CLOSED -> throw LinkTimeoutException("Session is closed (CLOSED).")
        }
    }

    private fun checkWriteStatus(status: Status?, op: String, rest: ByteArray = ByteArray(0)) {
        val st = status ?: Status.BAD_FRAME
        if (st == Status.OK) return
        val detail = formatStatusDetail(rest)
        if (detail.isNotEmpty()) {
            onDiagnosticLog("WRITE STATUS $st for $op: $detail")
        }
        val suffix = if (detail.isNotEmpty()) " — $detail" else ""
        when (st) {
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            Status.BUSY -> throw FerriteException(st, "$op rejected: radio busy (BUSY)$suffix")
            Status.PENDING -> throw FerriteException(st, "$op pending on radio (PENDING); no blind retry$suffix")
            else -> throw FerriteException(st, "$op failed with status $st$suffix")
        }
    }

    private fun formatStatusDetail(rest: ByteArray): String {
        if (rest.isEmpty()) return ""
        val printable = rest.filter { (it.toInt() and 0xFF) in 0x20..0x7E }
            .toByteArray().decodeToString().trim()
        val hex = rest.toHexBrief(24)
        return when {
            printable.length >= 2 -> "\"$printable\" [hex: $hex]"
            else -> "[hex: $hex]"
        }
    }

    companion object {
        /**
         * In Ferrite, zone membership lives on each channel (`channel.zone`).
         * This rebuilds both `ZoneRecord.channelIndices` and `ChannelRecord.zoneIds` consistently.
         */
        fun hydrateZoneMembership(channels: List<ChannelRecord>, zones: List<ZoneRecord>): RadioCodeplug {
            val chByZone = mutableMapOf<Int, MutableList<Int>>()
            val zonesByCh = mutableMapOf<Int, MutableSet<Int>>()
            for (z in zones) {
                for (chIdx in z.channelIndices) {
                    chByZone.getOrPut(z.id) { mutableListOf() }.add(chIdx)
                    zonesByCh.getOrPut(chIdx) { linkedSetOf() }.add(z.id)
                }
            }
            for (ch in channels) {
                for (zId in ch.zoneIds) {
                    chByZone.getOrPut(zId) { mutableListOf() }.add(ch.index)
                    zonesByCh.getOrPut(ch.index) { linkedSetOf() }.add(zId)
                }
            }
            val hydratedZones = zones.map { z ->
                z.copy(channelIndices = chByZone[z.id]?.distinct()?.sorted() ?: emptyList())
            }
            val hydratedChannels = channels.map { ch ->
                ch.copy(zoneIds = zonesByCh[ch.index]?.toSet() ?: emptySet())
            }
            return RadioCodeplug(channels = hydratedChannels, zones = hydratedZones)
        }

        fun compareCodeplug(
            expectedChannels: List<ChannelRecord>,
            actualChannels: List<ChannelRecord>,
            expectedZones: List<ZoneRecord>,
            actualZones: List<ZoneRecord>,
        ): VerifyReport {
            val actualChByIdx = actualChannels.associateBy { it.index }
            val actualZById = actualZones.associateBy { it.id }
            val diffs = mutableListOf<RecordDiff>()
            var matched = 0

            for (expRaw in expectedChannels) {
                val exp = expRaw.normalized()
                val act = actualChByIdx[exp.index]?.normalized()
                if (act == null) {
                    diffs.add(
                        RecordDiff(
                            kind = RecordKind.CHANNEL,
                            index = exp.index,
                            name = exp.name,
                            mismatches = listOf(FieldMismatch("record", "present", "missing on radio")),
                        ),
                    )
                    continue
                }
                val m = diffChannels(exp, act)
                if (m.isEmpty()) matched++ else diffs.add(RecordDiff(RecordKind.CHANNEL, exp.index, exp.name, m))
            }

            for (expRaw in expectedZones) {
                val exp = expRaw.normalized()
                val act = actualZById[exp.id]?.normalized()
                if (act == null) {
                    diffs.add(
                        RecordDiff(
                            kind = RecordKind.ZONE,
                            index = exp.id,
                            name = exp.name,
                            mismatches = listOf(FieldMismatch("record", "present", "missing on radio")),
                        ),
                    )
                    continue
                }
                val m = diffZones(exp, act)
                if (m.isEmpty()) matched++ else diffs.add(RecordDiff(RecordKind.ZONE, exp.id, exp.name, m))
            }

            return VerifyReport(
                totalChecked = expectedChannels.size + expectedZones.size,
                matched = matched,
                diffs = diffs,
            )
        }

        fun diffChannels(expected: ChannelRecord, actual: ChannelRecord): List<FieldMismatch> {
            val m = mutableListOf<FieldMismatch>()
            if (expected.name != actual.name) m.add(FieldMismatch("name", expected.name, actual.name))
            if (expected.rxHz != actual.rxHz) m.add(FieldMismatch("rxHz", formatMhz(expected.rxHz), formatMhz(actual.rxHz)))
            if (expected.txHz != actual.txHz) m.add(FieldMismatch("txHz", formatMhz(expected.txHz), formatMhz(actual.txHz)))
            if (expected.duplex != actual.duplex) m.add(FieldMismatch("duplex", expected.duplex.name, actual.duplex.name))
            if (expected.offsetHz != actual.offsetHz) m.add(FieldMismatch("offsetHz", formatMhz(expected.offsetHz), formatMhz(actual.offsetHz)))
            if (expected.power != actual.power) m.add(FieldMismatch("power", expected.power.name, actual.power.name))
            if (expected.modulation != actual.modulation) m.add(FieldMismatch("modulation", expected.modulation.name, actual.modulation.name))
            if (expected.rxTone != actual.rxTone) m.add(FieldMismatch("rxTone", expected.rxTone.format(), actual.rxTone.format()))
            if (expected.txTone != actual.txTone) m.add(FieldMismatch("txTone", expected.txTone.format(), actual.txTone.format()))
            if (expected.scanSkip != actual.scanSkip) m.add(FieldMismatch("scanSkip", expected.scanSkip.toString(), actual.scanSkip.toString()))
            val expPrimaryZone = expected.zoneIds.minOrNull()
            val actPrimaryZone = actual.zoneIds.minOrNull()
            if (expPrimaryZone != actPrimaryZone) {
                m.add(FieldMismatch("zone", expPrimaryZone?.toString() ?: "none", actPrimaryZone?.toString() ?: "none"))
            }
            return m
        }

        fun diffZones(expected: ZoneRecord, actual: ZoneRecord): List<FieldMismatch> {
            val m = mutableListOf<FieldMismatch>()
            if (expected.name != actual.name) m.add(FieldMismatch("name", expected.name, actual.name))
            return m
        }
    }
}
