package com.aeri.android

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val LATEST_RELEASE_API = "https://api.github.com/repos/vansh12125/Auralis-Android/releases/latest"
private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

data class ReleaseInfo(
    val versionName: String,
    val tagName: String,
    val downloadUrl: String,
    val isNewerThanInstalled: Boolean
)

suspend fun checkLatestAuralisRelease(context: Context): ReleaseInfo? = withContext(Dispatchers.IO) {
    val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8_000
        readTimeout = 8_000
        requestMethod = "GET"
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "Auralis-Android")
    }
    try {
        if (connection.responseCode !in 200..299) return@withContext null
        val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        val tag = json.optString("tag_name")
        val assets = json.optJSONArray("assets")
        var apkUrl = ""
        if (assets != null) {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url")
                    break
                }
            }
        }
        if (tag.isBlank() || apkUrl.isBlank()) return@withContext null
        val latestVersion = tag.removePrefix("v")
        val installedVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        ReleaseInfo(latestVersion, tag, apkUrl, compareVersions(latestVersion, installedVersion) > 0)
    } finally {
        connection.disconnect()
    }
}

private fun compareVersions(first: String, second: String): Int {
    val a = first.split('.').map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
    val b = second.split('.').map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
    for (index in 0 until maxOf(a.size, b.size)) {
        val diff = (a.getOrElse(index) { 0 }).compareTo(b.getOrElse(index) { 0 })
        if (diff != 0) return diff
    }
    return 0
}

suspend fun downloadAndInstallAuralisRelease(context: Context, release: ReleaseInfo) {
    if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
        val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(settingsIntent)
        throw IllegalStateException("Allow Auralis to install updates, then tap Download & install again.")
    }

    val request = DownloadManager.Request(Uri.parse(release.downloadUrl))
        .setTitle("Auralis ${release.versionName}")
        .setDescription("Downloading the latest Auralis update")
        .setMimeType(APK_MIME_TYPE)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setAllowedOverMetered(true)
        .setAllowedOverRoaming(false)
        .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "Auralis-${release.tagName}.apk")
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val id = manager.enqueue(request)

    // Back off polling interval from 1.5s to 5s to avoid waking the CPU every second.
    var waitedMs = 0L
    var delayMs = 1_500L
    val timeoutMs = 10 * 60 * 1000L
    while (waitedMs < timeoutMs) {
        delay(delayMs)
        waitedMs += delayMs
        delayMs = (delayMs + 500L).coerceAtMost(5_000L)

        val status = withContext(Dispatchers.IO) {
            val cursor = manager.query(DownloadManager.Query().setFilterById(id))
            cursor?.use {
                val statusIndex = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                if (statusIndex >= 0 && it.moveToFirst()) it.getInt(statusIndex)
                else DownloadManager.STATUS_FAILED
            } ?: DownloadManager.STATUS_FAILED
        }
        when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                val apkUri = manager.getUriForDownloadedFile(id)
                    ?: throw IllegalStateException("Downloaded APK could not be opened.")
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, APK_MIME_TYPE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                return
            }
            DownloadManager.STATUS_FAILED -> throw IllegalStateException("Android could not download the update.")
        }
    }
    throw IllegalStateException("Update download timed out. You can retry.")
}
