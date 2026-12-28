package com.rt950pro.repo.ultimate

import com.rt950pro.repo.RadioCodeplug

/** A codeplug plus the optional local and radio-record data available for a detailed comparison. */
data class ConfigDocument(
    val name: String,
    val codeplug: RadioCodeplug,
    val metaBook: ZoneMetaBook = ZoneMetaBook(),
    val hasSettingsData: Boolean = false,
    val settingsExtras: Map<String, String> = emptyMap(),
    val settingsDisplay: Map<String, String> = emptyMap(),
    val settingsRecordHex: String? = null,
    val aprsRecord: ExtraRecordCodec.AprsRecord? = null,
    val aprsRecordHex: String? = null,
    val presets: List<ExtraRecordCodec.PresetRecord> = emptyList(),
    val contacts: List<ExtraRecordCodec.ContactRecord> = emptyList(),
    val quickMessages: List<ExtraRecordCodec.QuickMessageRecord> = emptyList(),
    val missingParts: Set<String> = emptySet(),
    val waypoints: List<ExtraRecordCodec.WaypointRecord> = emptyList(),
    val dtmf: List<ExtraRecordCodec.DtmfMemoryRecord> = emptyList(),
    val positions: Map<Int, Pair<Int, Int>> = emptyMap(),
    val positionsUnsupported: Boolean = false,
    val channelMeta: Map<Int, ChannelMeta> = emptyMap(),
)
