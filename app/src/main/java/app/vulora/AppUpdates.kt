package app.vulora

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val releases = "https://github.com/yipj1202-oss/vulora/releases"
private const val latestManifest = "$releases/latest/download/update.json"
private const val latestRelease = "https://api.github.com/repos/yipj1202-oss/vulora/releases/latest"
private const val maxApkSize = 100L * 1024 * 1024
private val releaseVersion = Regex("""\d{1,6}\.\d{1,6}\.\d{1,6}""")
private val sha256 = Regex("[a-f0-9]{64}")

data class AppRelease(val version: String, val bytes: Long, val digest: String) {
    val downloadUrl get() = "$releases/download/v$version/vulora-$version.apk"
}

internal fun newerVersion(candidate: String, current: String): Boolean {
    if (!releaseVersion.matches(candidate) || !releaseVersion.matches(current)) return false
    val differences = candidate.split('.').zip(current.split('.')).map { (left, right) ->
        left.toInt().compareTo(right.toInt())
    }
    return (differences.firstOrNull { it != 0 } ?: 0) > 0
}

internal fun validatedUpdate(version: String, size: Long, digest: String): AppRelease {
    if (!releaseVersion.matches(version) || size !in 1..maxApkSize || !sha256.matches(digest)) {
        throw IOException("安装包的版本或校验信息不完整。")
    }
    return AppRelease(version, size, digest)
}

internal suspend fun checkPublishedVersion(
    current: String, manifest: suspend () -> AppRelease, api: suspend () -> AppRelease?
): AppRelease? {
    val release = try {
        manifest()
    } catch (e: IOException) {
        return api()
    } catch (e: org.json.JSONException) {
        return api()
    }
    return release.takeIf { newerVersion(it.version, current) }
}

class AppUpdates(private val context: Context) {
    suspend fun check(): AppRelease? = checkPublishedVersion(BuildConfig.VERSION_NAME, {
        val json = ByteArrayOutputStream()
        download(latestManifest, json, 8 * 1024, "application/json")
        val metadata = JSONObject(json.toString(Charsets.UTF_8.name()))
        validatedUpdate(metadata.getString("version"), metadata.getLong("size"), metadata.getString("sha256"))
    }, ::checkApi)

    private suspend fun checkApi(): AppRelease? {
        val json = ByteArrayOutputStream()
        download(latestRelease, json, 512 * 1024, "application/vnd.github+json")
        val release = JSONObject(json.toString(Charsets.UTF_8.name()))
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val version = release.optString("tag_name").removePrefix("v")
        if (!newerVersion(version, BuildConfig.VERSION_NAME)) return null
        val assets = release.getJSONArray("assets")
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            if (asset.optString("name") != "vulora-$version.apk" || asset.optString("state") != "uploaded") continue
            val size = asset.optLong("size")
            val digest = asset.optString("digest").removePrefix("sha256:")
            return validatedUpdate(version, size, digest)
        }
        throw IOException("找不到带校验摘要的安装包，可在 GitHub 查看该版本。")
    }

    @Suppress("DEPRECATION")
    suspend fun prepareInstall(release: AppRelease): Intent {
        val directory = File(context.cacheDir, "updates")
        directory.mkdirs()
        val partial = File(directory, "download.partial.apk")
        val apk = File(directory, "vulora.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val size = partial.outputStream().use {
                download(release.downloadUrl, it, release.bytes, "application/octet-stream", digest)
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (size != release.bytes || hash != release.digest) throw IOException("安装包校验失败，请重新下载。")
            val manager = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val installed = manager.getPackageInfo(context.packageName, flags)
            val candidate = manager.getPackageArchiveInfo(partial.absolutePath, flags)
                ?: throw IOException("无法读取安装包信息。")
            val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
            val candidateSigners = candidate.signingInfo?.apkContentsSigners?.toSet().orEmpty()
            if (candidate.packageName != context.packageName || candidate.versionName != release.version ||
                candidate.longVersionCode <= installed.longVersionCode ||
                installedSigners.isEmpty() || candidateSigners != installedSigners
            ) throw IOException("安装包的应用、版本或签名无法匹配。")
            if (!partial.renameTo(apk)) throw IOException("无法保存安装包。")
        } finally {
            partial.delete()
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private suspend fun download(
    address: String, output: OutputStream, limit: Long, accept: String, digest: MessageDigest? = null
): Long {
    var url = URL(address)
    repeat(6) {
        check(url.protocol == "https" && url.userInfo == null &&
            (url.host in setOf("github.com", "api.github.com") || url.host.endsWith(".githubusercontent.com")))
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", accept)
            when (connection.responseCode) {
                in 300..399 -> {
                    val location = connection.getHeaderField("Location") ?: throw IOException()
                    url = URL(url, location)
                }
                200 -> return connection.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > limit) throw IOException()
                        digest?.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    total
                }
                else -> throw IOException()
            }
        } finally {
            connection.disconnect()
        }
    }
    throw IOException()
}
