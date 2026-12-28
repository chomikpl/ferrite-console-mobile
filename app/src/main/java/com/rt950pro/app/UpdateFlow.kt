package com.rt950pro.app

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateRelease(
    val tag: String,
    val version: String,
    val name: String,
    val publishedAt: String,
    val notes: String,
    val apkUrl: String?,
    val sha256: String?,
    val options: List<String>,
)

object UpdateChecker {
    private const val RELEASES = "https://api.github.com/repos/chomikpl/ferrite-console-mobile/releases"

    suspend fun latest(app: Application, channel: UpdateChannel = UpdateChannel.BETA): UpdateRelease? = withContext(Dispatchers.IO) {
        val connection = URL(RELEASES).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            val releases = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            val currentVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty().removePrefix("v")
            (0 until releases.length()).asSequence().map { releases.getJSONObject(it) }
                .filter { !it.optBoolean("draft") }
                .filter { channel == UpdateChannel.BETA || !it.optBoolean("prerelease") }
                .mapNotNull { json ->
                    val tag = json.optString("tag_name")
                    val version = tag.removePrefix("v")
                    if (!version.matches(Regex("\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.-]+)?"))) return@mapNotNull null
                    if (compareVersions(version, currentVersion) <= 0) return@mapNotNull null
                    val assets = json.optJSONArray("assets") ?: JSONArray()
                    val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }
                        .filter { it.optString("name").matches(Regex("Ferrite-Console-Mobile-(?:v)?${Regex.escape(version)}\\.apk", RegexOption.IGNORE_CASE)) }
                    val apk = candidates.singleOrNull()
                    val checksum = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".sha256", true) }
                    UpdateRelease(tag, version, json.optString("name", tag), json.optString("published_at"), json.optString("body"), apk?.optString("browser_download_url"), checksum?.optString("browser_download_url"), candidates.map { it.optString("name") })
                }.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        } finally { connection.disconnect() }
    }

    private fun compareVersions(a: String, b: String): Int {
        val ap = a.split('-', limit = 2); val bp = b.split('-', limit = 2)
        val av = ap[0].split('.').map { it.toIntOrNull() ?: 0 }; val bv = bp[0].split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(av.size, bv.size)) { val c = (av.getOrElse(i) { 0 }).compareTo(bv.getOrElse(i) { 0 }); if (c != 0) return c }
        if (ap.size == 1 && bp.size > 1) return 1
        if (ap.size > 1 && bp.size == 1) return -1
        if (ap.size > 1 && bp.size > 1) return comparePrerelease(ap[1], bp[1])
        return 0
    }

    private fun comparePrerelease(a: String, b: String): Int {
        val aa = a.split('.'); val bb = b.split('.')
        for (i in 0 until maxOf(aa.size, bb.size)) {
            if (i >= aa.size) return -1
            if (i >= bb.size) return 1
            val an = aa[i].toLongOrNull(); val bn = bb[i].toLongOrNull()
            val c = when {
                an != null && bn != null -> an.compareTo(bn)
                an != null -> -1
                bn != null -> 1
                else -> aa[i].compareTo(bb[i])
            }
            if (c != 0) return c
        }
        return 0
    }
}

class UpdateInstaller(private val app: Application) {
    suspend fun downloadAndOffer(url: String, checksumUrl: String?, report: (String) -> Unit, ready: (File) -> Unit) = withContext(Dispatchers.IO) {
        val target = File(app.cacheDir, "rt950pro-update.apk")
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            val total = c.contentLengthLong
            c.inputStream.use { input -> target.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024); var count = 0L; var n: Int
                while (input.read(buffer).also { n = it } >= 0) {
                    output.write(buffer, 0, n); count += n
                    if (total > 0) report("Downloading update: ${count * 100 / total}% (${count / 1024} KB / ${total / 1024} KB)")
                }
            } }; c.disconnect()
            if (checksumUrl != null) {
                val expected = URL(checksumUrl).readText().trim().substringBefore(' ').lowercase()
                val actual = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it) }
                require(expected == actual) { "Update checksum verification failed" }
            }
            val signingFlag = PackageManager.GET_SIGNING_CERTIFICATES
            val archive = app.packageManager.getPackageArchiveInfo(target.absolutePath, signingFlag) ?: error("Downloaded file is not a valid APK")
            require(archive.packageName == app.packageName) { "APK is for a different application" }
            require(archive.longVersionCode > app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode) { "APK version is not newer" }
            val installed = app.packageManager.getPackageInfo(app.packageName, signingFlag)
            val installedSigners = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            val offeredSigners = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            require(installedSigners.isNotEmpty() && installedSigners == offeredSigners) { "APK signer does not match the installed application" }
            ready(target)
        } catch (e: CancellationException) {
            target.delete()
            throw e
        } catch (e: Exception) {
            target.delete()
            report("Update download or verification failed: ${e.message}")
        }
    }
}
