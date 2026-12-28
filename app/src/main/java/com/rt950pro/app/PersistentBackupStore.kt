package com.rt950pro.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedBackupMeta(
    val id: String,
    val name: String,
    val timestampMs: Long,
    val channelCount: Int,
    val zoneCount: Int,
    val isAuto: Boolean,
    val sizeBytes: Long = 0L,
    val aprsCallsign: String = "",
    val notes: String = "",
    val pinned: Boolean = false,
)

/**
 * Persistent on-disk Backup Manager stored in app-private `filesDir/backups/`.
 * Supports pinning, notes, size tracking, duplication, and atomic index writes.
 * Retains up to [MAX_BACKUPS] unpinned backups while never auto-evicting pinned snapshots.
 */
class PersistentBackupStore(context: Context) {
    private val dir: File = File(context.filesDir, "backups").apply { mkdirs() }
    private val indexFile: File = File(dir, "index.json")

    fun list(): List<SavedBackupMeta> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val storedSize = o.optLong("size", 0L)
                val size = if (storedSize > 0L) storedSize else runCatching { File(dir, "$id.json").length() }.getOrDefault(0L)
                SavedBackupMeta(
                    id = id,
                    name = o.optString("name"),
                    timestampMs = o.optLong("ts"),
                    channelCount = o.optInt("ch"),
                    zoneCount = o.optInt("z"),
                    isAuto = o.optBoolean("auto", false),
                    sizeBytes = size,
                    aprsCallsign = o.optString("aprs", ""),
                    notes = o.optString("notes", ""),
                    pinned = o.optBoolean("pinned", false),
                )
            }.sortedWith(compareByDescending<SavedBackupMeta> { it.pinned }.thenByDescending { it.timestampMs })
        }.getOrDefault(emptyList())
    }

    fun save(
        name: String,
        jsonPayload: String,
        channelCount: Int,
        zoneCount: Int,
        isAuto: Boolean = false,
        aprsCallsign: String = "",
        notes: String = "",
        pinned: Boolean = false,
    ): SavedBackupMeta {
        val now = System.currentTimeMillis()
        val id = "${now}_${(100..999).random()}"
        val file = File(dir, "$id.json")
        val bytes = jsonPayload.toByteArray(Charsets.UTF_8)
        file.writeBytes(bytes)
        val meta = SavedBackupMeta(
            id = id,
            name = name.trim().ifEmpty { "Backup $now" },
            timestampMs = now,
            channelCount = channelCount,
            zoneCount = zoneCount,
            isAuto = isAuto,
            sizeBytes = bytes.size.toLong(),
            aprsCallsign = aprsCallsign.trim(),
            notes = notes.trim(),
            pinned = pinned,
        )
        // Keep a copy of an unreadable index instead of silently replacing it.
        if (indexFile.exists() && runCatching { JSONArray(indexFile.readText(Charsets.UTF_8)) }.isFailure) {
            indexFile.copyTo(File(dir, "index.corrupt-$now.json"), overwrite = true)
        }
        val all = listOf(meta) + list()
        val pinnedItems = all.filter { it.pinned }
        val unpinnedItems = all.filterNot { it.pinned }.sortedByDescending { it.timestampMs }
        val keptUnpinned = unpinnedItems.take(MAX_BACKUPS)
        val evicted = unpinnedItems.drop(MAX_BACKUPS)
        val updated = (pinnedItems + keptUnpinned)
            .sortedWith(compareByDescending<SavedBackupMeta> { it.pinned }.thenByDescending { it.timestampMs })
        writeIndex(updated)
        evicted.forEach { runCatching { File(dir, "${it.id}.json").delete() } }
        return meta
    }

    fun readPayload(id: String): String? {
        val file = File(dir, "$id.json")
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    fun rename(id: String, newName: String): List<SavedBackupMeta> {
        val clean = newName.trim()
        if (clean.isEmpty()) return list()
        val updated = list().map { if (it.id == id) it.copy(name = clean) else it }
        writeIndex(updated)
        return updated
    }

    fun updateNotes(id: String, notes: String): List<SavedBackupMeta> {
        val updated = list().map { if (it.id == id) it.copy(notes = notes.trim()) else it }
        writeIndex(updated)
        return updated
    }

    fun togglePin(id: String): List<SavedBackupMeta> {
        val updated = list()
            .map { if (it.id == id) it.copy(pinned = !it.pinned) else it }
            .sortedWith(compareByDescending<SavedBackupMeta> { it.pinned }.thenByDescending { it.timestampMs })
        writeIndex(updated)
        return updated
    }

    fun duplicate(id: String): SavedBackupMeta? {
        val source = list().firstOrNull { it.id == id } ?: return null
        val payload = readPayload(id) ?: return null
        return save(
            name = "${source.name} (copy)",
            jsonPayload = payload,
            channelCount = source.channelCount,
            zoneCount = source.zoneCount,
            isAuto = false,
            aprsCallsign = source.aprsCallsign,
            notes = source.notes,
            pinned = false,
        )
    }

    fun delete(id: String): List<SavedBackupMeta> {
        runCatching { File(dir, "$id.json").delete() }
        val updated = list().filterNot { it.id == id }
        writeIndex(updated)
        return updated
    }

    fun totalBytes(): Long = list().sumOf { it.sizeBytes }

    private fun writeIndex(items: List<SavedBackupMeta>) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("ts", m.timestampMs)
                    .put("ch", m.channelCount)
                    .put("z", m.zoneCount)
                    .put("auto", m.isAuto)
                    .put("size", m.sizeBytes)
                    .put("aprs", m.aprsCallsign)
                    .put("notes", m.notes)
                    .put("pinned", m.pinned),
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        check(tmp.renameTo(indexFile)) { "Could not save the backup index" }
    }

    companion object {
        const val MAX_BACKUPS: Int = 50
    }
}
