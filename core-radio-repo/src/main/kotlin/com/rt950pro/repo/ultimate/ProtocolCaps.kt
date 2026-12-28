package com.rt950pro.repo.ultimate

import com.rt950pro.protocol.Link

/**
 * Official Ferrite protocol-3 capability flags (HELLO `caps` and `caps2`).
 * Separate from legacy `Link.Caps` (LZ=1, AUDIO=2, LINE_CMDS=4) which belong to protocol-1 constants.
 */
data class ProtocolCaps(
    val protocol: Int = 1,
    val maxPayload: Int = Link.MAX_PAYLOAD,
    val authorised: Boolean = true,
    val version: String = "",
    val build: Int? = null,
    val capsRaw: Int = 0,
    val caps2Raw: Int = 0,
    val hasCaps2: Boolean = false,
    val layoutOwn: Int? = null,
    val layoutFound: Int? = null,
    val listsGen: Long? = null,
    val legacyLayout: Boolean = true,
) {
    // Protocol-3 `caps` bits (official link-protocol doc)
    val stream: Boolean get() = capsRaw and 1 != 0
    val writeManyWindow2: Boolean get() = capsRaw and 2 != 0
    val compressed: Boolean get() = capsRaw and 4 != 0
    val writeManyDeletes: Boolean get() = capsRaw and 8 != 0
    val audioOverCable: Boolean get() = capsRaw and 16 != 0
    val texts: Boolean get() = capsRaw and 32 != 0
    val channelPositions: Boolean get() = capsRaw and 64 != 0
    val quickWaypointDtmfAndLogEvents: Boolean get() = capsRaw and 128 != 0

    // Protocol-3 `caps2` bits
    val presetSkipLists: Boolean get() = hasCaps2 && caps2Raw and 1 != 0
    val rawDataAndLayouts: Boolean get() = hasCaps2 && caps2Raw and 2 != 0
    val satellites: Boolean get() = hasCaps2 && caps2Raw and 4 != 0
    val radioRecordAndFullAprs: Boolean get() = hasCaps2 && caps2Raw and 8 != 0
    val lineCommands: Boolean get() = hasCaps2 && caps2Raw and 16 != 0

    /** READ (0x10) and WRITE (0x11) are defined ONLY for what = 1 (settings), 5 (APRS), 14 (radio record). */
    fun supportsRecordReadWrite(what: Int): Boolean = when (what) {
        Link.What.SETTINGS -> true
        Link.What.APRS -> true
        Link.What.RADIO -> radioRecordAndFullAprs
        else -> false
    }

    /** READ_MANY / WRITE_MANY support per official record table + capability bits. */
    fun supportsReadMany(what: Int): Boolean = when (what) {
        Link.What.CHANNEL, Link.What.ZONE, Link.What.PRESET -> true
        Link.What.CONTACT -> true
        Link.What.POSITION -> channelPositions
        Link.What.QUICK, Link.What.WAYPOINT, Link.What.DTMF -> quickWaypointDtmfAndLogEvents
        Link.What.PRESET_SKIPS -> presetSkipLists
        Link.What.SAT, Link.What.SAT_INFO -> satellites
        else -> false
    }

    fun supportsUsed(what: Int): Boolean = when (what) {
        Link.What.CHANNEL, Link.What.ZONE, Link.What.PRESET, Link.What.CONTACT -> true
        else -> false // positions & radio explicitly bad argument for USED; other lists use READ_MANY
    }

    fun supportsDelete(what: Int): Boolean = when (what) {
        Link.What.CHANNEL, Link.What.ZONE -> true
        Link.What.PRESET -> writeManyDeletes
        else -> false
    }

    fun supportsLogRead(): Boolean = quickWaypointDtmfAndLogEvents

    fun summaryList(): List<Pair<String, Boolean>> = listOf(
        "STREAM (bit 1)" to stream,
        "WRITE_MANY window 2 (bit 2)" to writeManyWindow2,
        "Compressed LZ (bit 4)" to compressed,
        "WRITE_MANY deletes (bit 8)" to writeManyDeletes,
        "Audio over cable only (bit 16)" to audioOverCable,
        "Texts (bit 32)" to texts,
        "Channel positions what=7 (bit 64)" to channelPositions,
        "Quick/Waypoint/DTMF + log events (bit 128)" to quickWaypointDtmfAndLogEvents,
        "caps2: Preset skips what=11" to presetSkipLists,
        "caps2: Raw SPI data/layouts" to rawDataAndLayouts,
        "caps2: Satellites what=12,13" to satellites,
        "caps2: Radio record what=14 + 72B APRS" to radioRecordAndFullAprs,
        "caps2: Line commands CMD 0x31 (cable/custom)" to lineCommands,
    )

    companion object {
        /**
         * Defensive parser over HELLO rawPayload ([status, protocol, maxPayload, authorised, verLen, version..., build, caps, ...]).
         * Handles both official protocol-3 layout (caps2 present when non-layout byte follows caps) and legacy protocol-1 layout
         * where layoutOwn/layoutFound (3,3) immediately follow caps.
         */
        fun fromHelloRaw(raw: ByteArray, fallbackCaps: Int = 0): ProtocolCaps {
            if (raw.size < 2) {
                return ProtocolCaps(capsRaw = fallbackCaps)
            }
            // Note: Session.hello puts f.payload (incl. status byte 0) into rawPayload.
            val statusOff = if (raw[0].toInt() == 0) 1 else 0
            if (raw.size < statusOff + 5) return ProtocolCaps(capsRaw = fallbackCaps)
            val protocol = raw[statusOff].toInt() and 0xFF
            val maxPayload = (raw[statusOff + 1].toInt() and 0xFF).let { if (it in 32..240) it else Link.MAX_PAYLOAD }
            val authorised = raw[statusOff + 2].toInt() != 0
            val verLen = raw[statusOff + 3].toInt() and 0xFF
            val verStart = statusOff + 4
            if (verLen !in 1..32 || verStart + verLen > raw.size) {
                return ProtocolCaps(protocol = protocol, maxPayload = maxPayload, authorised = authorised, capsRaw = fallbackCaps)
            }
            val version = raw.copyOfRange(verStart, verStart + verLen).decodeToString()
            val p = verStart + verLen // build byte offset
            if (p + 1 >= raw.size) return ProtocolCaps(protocol = protocol, maxPayload = maxPayload, authorised = authorised, version = version)
            val build = raw[p].toInt() and 0xFF
            val caps = raw[p + 1].toInt() and 0xFF

            val hasCaps2Byte = p + 2 < raw.size
            val nextByte = if (hasCaps2Byte) raw[p + 2].toInt() and 0xFF else -1

            // Legacy protocol-1 app layout: [caps, layoutOwn, layoutFound, listsGen u32 LE]
            val legacyLayoutOk = protocol < 3 && raw.size >= p + 8 &&
                (raw[p + 2].toInt() and 0xFF) in 1..16 &&
                (raw[p + 3].toInt() and 0xFF) in 1..16 &&
                (raw[p + 2].toInt() and 0xFF) == (raw[p + 3].toInt() and 0xFF)

            if (legacyLayoutOk) {
                return ProtocolCaps(
                    protocol = protocol,
                    maxPayload = maxPayload,
                    authorised = authorised,
                    version = version,
                    build = build,
                    capsRaw = caps,
                    caps2Raw = 0,
                    hasCaps2 = false,
                    layoutOwn = raw[p + 2].toInt() and 0xFF,
                    layoutFound = raw[p + 3].toInt() and 0xFF,
                    listsGen = readU32(raw, p + 4),
                    legacyLayout = true,
                )
            }

            // Official protocol 3: [caps, caps2, if (caps2 & 2 != 0) layoutOwn, layoutFound] (no listsGen).
            // Protocol < 3 without legacy layout bytes has no caps2 and no layout bytes.
            val isOfficialV3 = protocol >= 3
            val caps2 = if (hasCaps2Byte && isOfficialV3) nextByte else 0
            val hasCaps2 = isOfficialV3 && hasCaps2Byte
            val hasDataBit = caps2 and 2 != 0
            val layoutOff = p + 3
            val hasLayouts = hasCaps2 && hasDataBit && layoutOff + 1 < raw.size
            val layoutOwn = if (hasLayouts) raw[layoutOff].toInt() and 0xFF else null
            val layoutFound = if (hasLayouts) raw[layoutOff + 1].toInt() and 0xFF else null
            return ProtocolCaps(
                protocol = protocol,
                maxPayload = maxPayload,
                authorised = authorised,
                version = version,
                build = build,
                capsRaw = caps,
                caps2Raw = caps2,
                hasCaps2 = hasCaps2,
                layoutOwn = layoutOwn,
                layoutFound = layoutFound,
                listsGen = null,
                legacyLayout = !isOfficialV3,
            )
        }

        private fun readU32(b: ByteArray, off: Int): Long =
            (b[off].toLong() and 0xFFL) or
                ((b[off + 1].toLong() and 0xFFL) shl 8) or
                ((b[off + 2].toLong() and 0xFFL) shl 16) or
                ((b[off + 3].toLong() and 0xFFL) shl 24)
    }
}
