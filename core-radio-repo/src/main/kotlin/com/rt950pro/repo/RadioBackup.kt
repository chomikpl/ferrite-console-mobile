package com.rt950pro.repo

data class RadioSettingsProfile(
    val defaultPower: PowerLevel = PowerLevel.HIGH,
    val defaultSquelch: Int = 4,
    val squelchMode: String = "CHIP",
    val totSeconds: Int = 60,
    val dualWatch: Boolean = true,
    val beepEnabled: Boolean = true,
    val backlightSeconds: Int = 15,
    val backlightLevel: Int = 8,
    val voxEnabled: Boolean = false,
    val voxLevel: Int = 3,
    val voxDelayMs: Int = 1000,
    val busyChannelLockout: Boolean = false,
    val batterySaveMode: String = "AUTO",
    val scanMode: String = "TO",
    val displayMode: String = "NAME",
    val micGain: Int = 5,
    val compander: Boolean = false,
    val rogerToneIndex: Int = 0,
    val defaultStepIndex: Int = ChannelRecord.DEFAULT_STEP,
    val btRate: Int = 9_600,
    val endToneEnabled: Boolean = false,
    val tailElimination: Boolean = false,
    val enableFf31Unlock: Boolean = false,
    val observerLat: Double = 50.7289,
    val observerLon: Double = 16.6512,
)

data class AprsProfileBackup(
    val callsign: String = "",
    val ssid: Int = 7,
    val path: String = "WIDE1-1,WIDE2-1",
    val intervalMinutes: Int = 15,
    val comment: String = "RT-950 Pro Ferrite BLE",
)

data class FullRadioBackup(
    val schema: String = SCHEMA,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val codeplug: RadioCodeplug,
    val aprs: AprsProfileBackup = AprsProfileBackup(),
    val tleText: String = "",
    val settings: RadioSettingsProfile = RadioSettingsProfile(),
) {
    companion object {
        const val SCHEMA = "rt950pro-full-backup-v1"
    }
}

data class BackupDiff(
    val addedChannels: Int,
    val removedChannels: Int,
    val changedChannels: Int,
    val addedZones: Int,
    val removedZones: Int,
    val changedZones: Int,
    val aprsChanged: Boolean,
    val settingsChanged: Boolean,
    val tleChanged: Boolean,
    val details: List<String>,
) {
    val hasChanges: Boolean
        get() = addedChannels > 0 || removedChannels > 0 || changedChannels > 0 ||
            addedZones > 0 || removedZones > 0 || changedZones > 0 ||
            aprsChanged || settingsChanged || tleChanged
}

object RadioBackupIo {
    fun exportJson(backup: FullRadioBackup): String {
        val codeplugJson = CodeplugIo.exportJson(backup.codeplug).trim()
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("  \"schema\": \"${esc(FullRadioBackup.SCHEMA)}\",")
        sb.appendLine("  \"exportedAtMs\": ${backup.exportedAtMs},")
        sb.appendLine("  \"codeplug\": $codeplugJson,")
        sb.appendLine("  \"aprs\": {")
        sb.appendLine("    \"callsign\": \"${esc(backup.aprs.callsign)}\",")
        sb.appendLine("    \"ssid\": ${backup.aprs.ssid},")
        sb.appendLine("    \"path\": \"${esc(backup.aprs.path)}\",")
        sb.appendLine("    \"intervalMinutes\": ${backup.aprs.intervalMinutes},")
        sb.appendLine("    \"comment\": \"${esc(backup.aprs.comment)}\"")
        sb.appendLine("  },")
        sb.appendLine("  \"settings\": {")
        sb.appendLine("    \"defaultPower\": \"${backup.settings.defaultPower.name}\",")
        sb.appendLine("    \"defaultSquelch\": ${backup.settings.defaultSquelch},")
        sb.appendLine("    \"squelchMode\": \"${esc(backup.settings.squelchMode)}\",")
        sb.appendLine("    \"totSeconds\": ${backup.settings.totSeconds},")
        sb.appendLine("    \"dualWatch\": ${backup.settings.dualWatch},")
        sb.appendLine("    \"beepEnabled\": ${backup.settings.beepEnabled},")
        sb.appendLine("    \"backlightSeconds\": ${backup.settings.backlightSeconds},")
        sb.appendLine("    \"backlightLevel\": ${backup.settings.backlightLevel},")
        sb.appendLine("    \"voxEnabled\": ${backup.settings.voxEnabled},")
        sb.appendLine("    \"voxLevel\": ${backup.settings.voxLevel},")
        sb.appendLine("    \"voxDelayMs\": ${backup.settings.voxDelayMs},")
        sb.appendLine("    \"busyChannelLockout\": ${backup.settings.busyChannelLockout},")
        sb.appendLine("    \"batterySaveMode\": \"${esc(backup.settings.batterySaveMode)}\",")
        sb.appendLine("    \"scanMode\": \"${esc(backup.settings.scanMode)}\",")
        sb.appendLine("    \"displayMode\": \"${esc(backup.settings.displayMode)}\",")
        sb.appendLine("    \"micGain\": ${backup.settings.micGain},")
        sb.appendLine("    \"compander\": ${backup.settings.compander},")
        sb.appendLine("    \"rogerToneIndex\": ${backup.settings.rogerToneIndex},")
        sb.appendLine("    \"defaultStepIndex\": ${backup.settings.defaultStepIndex},")
        sb.appendLine("    \"btRate\": ${backup.settings.btRate},")
        sb.appendLine("    \"endToneEnabled\": ${backup.settings.endToneEnabled},")
        sb.appendLine("    \"tailElimination\": ${backup.settings.tailElimination},")
        sb.appendLine("    \"enableFf31Unlock\": ${backup.settings.enableFf31Unlock},")
        sb.appendLine("    \"observerLat\": ${backup.settings.observerLat},")
        sb.appendLine("    \"observerLon\": ${backup.settings.observerLon}")
        sb.appendLine("  },")
        sb.appendLine("  \"tleText\": \"${esc(backup.tleText)}\"")
        sb.appendLine("}")
        return sb.toString()
    }

    fun importJson(json: String): Result<FullRadioBackup> = runCatching {
        val root = extractObject(json)
        val cpJson = root["codeplugRaw"]
        val codeplugResult = if (cpJson != null) {
            CodeplugIo.importJson(cpJson)
        } else {
            // Backwards compatibility: allow importing plain codeplug JSON as backup
            CodeplugIo.importJson(json)
        }
        require(!codeplugResult.hasErrors || codeplugResult.codeplug.channels.isNotEmpty()) {
            codeplugResult.errors.joinToString("; ") { "L${it.line}: ${it.reason}" }
        }

        val aprs = AprsProfileBackup(
            callsign = strField(json, "callsign") ?: "",
            ssid = intField(json, "ssid") ?: 7,
            path = strField(json, "path") ?: "WIDE1-1,WIDE2-1",
            intervalMinutes = intField(json, "intervalMinutes") ?: 15,
            comment = strField(json, "comment") ?: "RT-950 Pro Ferrite BLE",
        )
        val settings = RadioSettingsProfile(
            defaultPower = strField(json, "defaultPower")
                ?.let { p -> PowerLevel.entries.firstOrNull { it.name.equals(p, true) } }
                ?: PowerLevel.HIGH,
            defaultSquelch = (intField(json, "defaultSquelch") ?: 4).coerceIn(0, 9),
            squelchMode = strField(json, "squelchMode")?.uppercase()?.takeIf { it == "CHIP" || it == "SOFTWARE" } ?: "CHIP",
            totSeconds = (intField(json, "totSeconds") ?: 60).coerceIn(0, 300),
            dualWatch = boolField(json, "dualWatch") ?: true,
            beepEnabled = boolField(json, "beepEnabled") ?: true,
            backlightSeconds = (intField(json, "backlightSeconds") ?: 15).coerceIn(0, 300),
            backlightLevel = (intField(json, "backlightLevel") ?: 8).coerceIn(1, 10),
            voxEnabled = boolField(json, "voxEnabled") ?: false,
            voxLevel = (intField(json, "voxLevel") ?: 3).coerceIn(1, 9),
            voxDelayMs = (intField(json, "voxDelayMs") ?: 1000).coerceIn(300, 3000),
            busyChannelLockout = boolField(json, "busyChannelLockout") ?: false,
            batterySaveMode = strField(json, "batterySaveMode")?.uppercase()?.takeIf { it in setOf("OFF", "AUTO", "1:2", "1:4") } ?: "AUTO",
            scanMode = strField(json, "scanMode")?.uppercase()?.takeIf { it in setOf("TO", "CO", "SE") } ?: "TO",
            displayMode = strField(json, "displayMode")?.uppercase()?.takeIf { it in setOf("NAME", "FREQ", "CH") } ?: "NAME",
            micGain = (intField(json, "micGain") ?: 5).coerceIn(0, 9),
            compander = boolField(json, "compander") ?: false,
            rogerToneIndex = (intField(json, "rogerToneIndex") ?: 0).coerceIn(0, 5),
            defaultStepIndex = (intField(json, "defaultStepIndex") ?: ChannelRecord.DEFAULT_STEP).coerceIn(0, 13),
            btRate = intField(json, "btRate")?.takeIf { it == 9_600 || it == 115_200 } ?: 9_600,
            endToneEnabled = boolField(json, "endToneEnabled") ?: false,
            tailElimination = boolField(json, "tailElimination") ?: false,
            enableFf31Unlock = boolField(json, "enableFf31Unlock") ?: false,
            observerLat = doubleField(json, "observerLat") ?: 50.7289,
            observerLon = doubleField(json, "observerLon") ?: 16.6512,
        )
        val tleText = strField(json, "tleText") ?: ""
        FullRadioBackup(
            exportedAtMs = longField(json, "exportedAtMs") ?: System.currentTimeMillis(),
            codeplug = codeplugResult.codeplug,
            aprs = aprs,
            tleText = tleText,
            settings = settings,
        )
    }

    fun computeBackupDiff(current: FullRadioBackup, incoming: FullRadioBackup): BackupDiff {
        val curCh = current.codeplug.channels.associateBy { it.index }
        val newCh = incoming.codeplug.channels.associateBy { it.index }
        val addedCh = newCh.keys - curCh.keys
        val removedCh = curCh.keys - newCh.keys
        val changedCh = (newCh.keys intersect curCh.keys).filter { idx ->
            RadioRepository.diffChannels(curCh[idx]!!.normalized(), newCh[idx]!!.normalized()).isNotEmpty()
        }

        val curZ = current.codeplug.zones.associateBy { it.id }
        val newZ = incoming.codeplug.zones.associateBy { it.id }
        val addedZ = newZ.keys - curZ.keys
        val removedZ = curZ.keys - newZ.keys
        val changedZ = (newZ.keys intersect curZ.keys).filter { id ->
            curZ[id]!!.name != newZ[id]!!.name
        }

        val aprsChanged = current.aprs != incoming.aprs
        val settingsChanged = current.settings != incoming.settings
        val tleChanged = current.tleText.trim() != incoming.tleText.trim()

        val details = mutableListOf<String>()
        if (addedCh.isNotEmpty()) details.add("+${addedCh.size} added channels: ${addedCh.sorted().take(6).joinToString(",")}")
        if (removedCh.isNotEmpty()) details.add("-${removedCh.size} removed channels: ${removedCh.sorted().take(6).joinToString(",")}")
        if (changedCh.isNotEmpty()) details.add("~${changedCh.size} changed channels: ${changedCh.sorted().take(6).joinToString(",")}")
        if (addedZ.isNotEmpty()) details.add("+${addedZ.size} added zones")
        if (removedZ.isNotEmpty()) details.add("-${removedZ.size} removed zones")
        if (changedZ.isNotEmpty()) details.add("~${changedZ.size} changed zones")
        if (aprsChanged) details.add("APRS profile changed (${current.aprs.callsign} -> ${incoming.aprs.callsign})")
        if (settingsChanged) details.add("Radio settings changed (BT=${incoming.settings.btRate}, SQ=${incoming.settings.defaultSquelch}, ${incoming.settings.squelchMode})")
        if (tleChanged) details.add("TLE data changed")

        return BackupDiff(
            addedChannels = addedCh.size,
            removedChannels = removedCh.size,
            changedChannels = changedCh.size,
            addedZones = addedZ.size,
            removedZones = removedZ.size,
            changedZones = changedZ.size,
            aprsChanged = aprsChanged,
            settingsChanged = settingsChanged,
            tleChanged = tleChanged,
            details = details,
        )
    }

    private fun extractObject(json: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val key = "\"codeplug\""
        val idx = json.indexOf(key)
        if (idx >= 0) {
            val braceStart = json.indexOf('{', idx + key.length)
            if (braceStart >= 0) {
                var depth = 0
                var inStr = false
                var escNext = false
                for (i in braceStart until json.length) {
                    val c = json[i]
                    if (escNext) {
                        escNext = false
                        continue
                    }
                    if (inStr) {
                        if (c == '\\') escNext = true
                        else if (c == '"') inStr = false
                    } else {
                        when (c) {
                            '"' -> inStr = true
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) {
                                    out["codeplugRaw"] = json.substring(braceStart, i + 1)
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun strField(json: String, key: String): String? {
        val m = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json) ?: return null
        return unesc(m.groupValues[1])
    }

    private fun intField(json: String, key: String): Int? =
        Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()

    private fun longField(json: String, key: String): Long? =
        Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull()

    private fun doubleField(json: String, key: String): Double? =
        Regex("\"$key\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(json)?.groupValues?.get(1)?.toDoubleOrNull()

    private fun boolField(json: String, key: String): Boolean? =
        Regex("\"$key\"\\s*:\\s*(true|false)").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()

    private fun esc(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun unesc(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c == '\\' && i < s.length) {
                when (val e = s[i++]) {
                    '\\' -> append('\\')
                    '"' -> append('"')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    else -> append(e)
                }
            } else {
                append(c)
            }
        }
    }
}
