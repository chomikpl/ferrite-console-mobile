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
)

/**
 * Persistent on-disk Backup Manager stored in app-private `filesDir/backups/`.
 * Never overwrites existing backups silently; survives app restarts.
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
                SavedBackupMeta(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    timestampMs = o.optLong("ts"),
                    channelCount = o.optInt("ch"),
                    zoneCount = o.optInt("z"),
                    isAuto = o.optBoolean("auto", false),
                )
            }.sortedByDescending { it.timestampMs }
        }.getOrDefault(emptyList())
    }

    fun save(
        name: String,
        jsonPayload: String,
        channelCount: Int,
        zoneCount: Int,
        isAuto: Boolean = false,
    ): SavedBackupMeta {
        val now = System.currentTimeMillis()
        val id = "${now}_${(100..999).random()}"
        val file = File(dir, "$id.json")
        file.writeText(jsonPayload, Charsets.UTF_8)
        val meta = SavedBackupMeta(
            id = id,
            name = name.trim().ifEmpty { "Backup $now" },
            timestampMs = now,
            channelCount = channelCount,
            zoneCount = zoneCount,
            isAuto = isAuto,
        )
        val updated = (listOf(meta) + list()).take(25)
        // Clean up evicted files
        val keepIds = updated.map { it.id }.toSet()
        dir.listFiles()?.forEach { f ->
            if (f.name != "index.json" && f.nameWithoutExtension !in keepIds) {
                runCatching { f.delete() }
            }
        }
        writeIndex(updated)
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

    fun delete(id: String): List<SavedBackupMeta> {
        runCatching { File(dir, "$id.json").delete() }
        val updated = list().filterNot { it.id == id }
        writeIndex(updated)
        return updated
    }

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
                    .put("auto", m.isAuto),
            )
        }
        indexFile.writeText(arr.toString(), Charsets.UTF_8)
    }
}
