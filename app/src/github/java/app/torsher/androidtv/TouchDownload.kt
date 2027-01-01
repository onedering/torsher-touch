package app.torsher.androidtv

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.DigestOutputStream
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

private const val REPOSITORY = "onedering/torsher-touch"
private const val RELEASES_URL = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"
private const val APK_DOWNLOAD_URL = "https://github.com/$REPOSITORY/releases/download"
private const val MAX_RELEASE_BYTES = 4L * 1024 * 1024
private const val MAX_APK_BYTES = 256L * 1024 * 1024
private const val UPDATE_CACHE_AGE_MS = 24 * 60 * 60 * 1000L
private val downloadLock = Mutex()
private val sha256Pattern = Regex("[0-9a-f]{64}")
private val downloadHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal data class TouchUpdate(val release: TouchRelease, val url: String, val sha256: String, val size: Long)

internal enum class TouchUpdateTarget(val apkPrefix: String) {
    MOBILE("Torsher-Touch"),
    TV("Torsher-Touch-TV"),
    VR("Touch-VR");

    companion object {
        fun forPackage(packageName: String): TouchUpdateTarget? = when (packageName) {
            "local.torsher.touch", "local.torsher.touch.debug" -> MOBILE
            "local.torsher.touch.tv" -> TV
            "local.torsher.touch.vr" -> VR
            else -> null
        }
    }
}

private fun Context.updateTarget(): TouchUpdateTarget =
    TouchUpdateTarget.forPackage(packageName) ?: throw IOException("Unrecognized app package")

internal suspend fun availableUpdate(context: Context): TouchUpdate? = withContext(Dispatchers.IO) {
    val target = context.updateTarget()
    val current = installedTouchRelease(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        ?: throw IOException("Unrecognized installed version")
    val connection = updateConnection(URI(RELEASES_URL), "application/vnd.github+json")
    try {
        if (connection.responseCode != 200) throw IOException("GitHub release request failed")
        val response = ByteArrayOutputStream()
        connection.inputStream.use { it.copyLimitedTo(response, MAX_RELEASE_BYTES) }
        selectTouchUpdate(JSONArray(response.toByteArray().decodeToString()), current, target)
    } catch (failure: JSONException) {
        throw IOException("Invalid GitHub release response", failure)
    } finally {
        connection.disconnect()
    }
}

internal fun selectTouchUpdate(releases: JSONArray, current: TouchRelease, target: TouchUpdateTarget): TouchUpdate? {
    val latest = newestRelease(releases, allowPreviews = current.prerelease != null) ?: return null
    if (latest <= current) return null
    val item = (0 until releases.length()).mapNotNull(releases::optJSONObject)
        .singleOrNull { !it.optBoolean("draft") && it.optString("tag_name") == latest.tag }
        ?: throw IOException("Ambiguous newer release")
    val filename = target.apkName(latest)
    val assets = item.optJSONArray("assets") ?: throw IOException("Release has no assets")
    val asset = (0 until assets.length()).mapNotNull(assets::optJSONObject)
        .singleOrNull { it.optString("name") == filename }
        ?: throw IOException("Release has no unique APK for this device")
    val size = (asset.opt("size") as? Number)?.toString()?.toLongOrNull() ?: 0L
    val digest = asset.optString("digest")
    val url = "$APK_DOWNLOAD_URL/${latest.tag}/$filename"
    if (asset.optString("state") != "uploaded" || asset.optString("browser_download_url") != url ||
        size !in 1..MAX_APK_BYTES || !digest.startsWith("sha256:") ||
        !sha256Pattern.matches(digest.removePrefix("sha256:"))
    ) {
        throw IOException("Invalid APK metadata")
    }
    return TouchUpdate(latest, url, digest.removePrefix("sha256:"), size)
}

private fun TouchUpdateTarget.apkName(release: TouchRelease): String =
    "$apkPrefix-${release.label.replace("-preview.", "-preview")}.apk"

internal suspend fun downloadUpdate(context: Context, update: TouchUpdate, progress: (Int) -> Unit): File = downloadLock.withLock {
    var apk: File? = null
    try {
        withContext(Dispatchers.IO) {
            val expected = "$APK_DOWNLOAD_URL/${update.release.tag}/${context.updateTarget().apkName(update.release)}"
            if (touchRelease(update.release.tag) != update.release || update.url != expected ||
                update.size !in 1..MAX_APK_BYTES || !sha256Pattern.matches(update.sha256)
            ) {
                throw IOException("Invalid update")
            }

            val directory = File(context.cacheDir, "updates")
            if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create update directory")
            val expired = System.currentTimeMillis() - UPDATE_CACHE_AGE_MS
            directory.listFiles { file -> file.name.startsWith("touch-") && file.extension == "apk" }
                ?.forEach { if (it.lastModified() < expired) it.delete() }
            val file = File.createTempFile("touch-", ".apk", directory)
            apk = file
            progress(0)
            val connection = openApkDownload(URI(update.url))
            try {
                val length = connection.contentLengthLong
                if (length >= 0L && length != update.size) throw IOException("Wrong APK size")
                connection.inputStream.use { input ->
                    file.outputStream().use { output -> copyVerifiedApk(input, output, update, progress) }
                }
            } finally {
                connection.disconnect()
            }
            ensureActive()
            verifyInstalledPackage(context, file, update.release)
            ensureActive()
            progress(100)
            file
        }
    } catch (failure: Throwable) {
        apk?.delete()
        throw failure
    }
}

private fun updateConnection(uri: URI, accept: String) = (uri.toURL().openConnection() as HttpsURLConnection).apply {
    instanceFollowRedirects = false
    useCaches = false
    connectTimeout = 7000
    readTimeout = 15000
    setRequestProperty("Accept", accept)
    setRequestProperty("Accept-Encoding", "identity")
    setRequestProperty("User-Agent", "Torsher-Touch")
}

internal fun allowedApkRedirect(uri: URI): Boolean =
    uri.scheme == "https" && uri.rawAuthority in downloadHosts && uri.rawFragment == null &&
        uri.rawPath?.startsWith("/") == true

private suspend fun openApkDownload(url: URI): HttpsURLConnection {
    var target = url
    repeat(5) {
        coroutineContext.ensureActive()
        val connection = updateConnection(target, "application/octet-stream")
        var keepConnection = false
        try {
            when (connection.responseCode) {
                200 -> {
                    keepConnection = true
                    return connection
                }
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location") ?: throw IOException("Empty APK redirect")
                    val redirect = try {
                        target.resolve(location)
                    } catch (failure: IllegalArgumentException) {
                        throw IOException("Invalid APK redirect", failure)
                    }
                    if (!allowedApkRedirect(redirect)) throw IOException("Untrusted APK redirect")
                    target = redirect
                }
                else -> throw IOException("APK request failed")
            }
        } finally {
            if (!keepConnection) connection.disconnect()
        }
    }
    throw IOException("Too many APK redirects")
}

internal suspend fun copyVerifiedApk(
    input: InputStream,
    output: OutputStream,
    update: TouchUpdate,
    progress: (Int) -> Unit,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    var percent = 0
    val received = input.copyLimitedTo(DigestOutputStream(output, digest), update.size) { count ->
        val next = (count * 100 / update.size).toInt().coerceAtMost(99)
        if (next != percent) {
            percent = next
            progress(percent)
        }
    }
    if (received != update.size || digest.digest().toHexString() != update.sha256) {
        throw IOException("APK checksum or size mismatch")
    }
}

private suspend fun InputStream.copyLimitedTo(output: OutputStream, limit: Long, progress: (Long) -> Unit = {}): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        coroutineContext.ensureActive()
        val count = read(buffer)
        if (count < 0) return total
        total += count
        if (total > limit) throw IOException("Update exceeded size limit")
        output.write(buffer, 0, count)
        progress(total)
    }
}

@Suppress("DEPRECATION")
private fun verifyInstalledPackage(context: Context, file: File, release: TouchRelease) {
    val manager = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }
    val installed = manager.getPackageInfo(context.packageName, flags)
    val archive = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Invalid APK")
    val installedCode = PackageInfoCompat.getLongVersionCode(installed)
    val archiveCode = PackageInfoCompat.getLongVersionCode(archive)
    val installedRelease = installed.versionName?.let { installedTouchRelease(it, (installedCode % 100).toInt()) }
    val archiveRelease = archive.versionName?.let { installedTouchRelease(it, (archiveCode % 100).toInt()) }
    if (archive.packageName != context.packageName || archiveCode <= installedCode ||
        installedRelease == null || archiveRelease == null || archiveRelease <= installedRelease ||
        archiveRelease.label != release.label
    ) {
        throw IOException("APK does not match the installed package and selected update")
    }
    val signers = installed.currentSigners()
    if (signers.isEmpty() || signers != archive.currentSigners()) throw IOException("APK signature mismatch")
}

@Suppress("DEPRECATION")
private fun PackageInfo.currentSigners(): Set<Signature> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners.orEmpty().toSet()
    } else {
        signatures.orEmpty().toSet()
    }
