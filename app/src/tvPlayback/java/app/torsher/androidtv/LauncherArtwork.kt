package app.torsher.androidtv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

class LauncherArtProvider : FileProvider()

private const val WIDTH = 320
private const val HEIGHT = 180
private const val MAX_IMAGES = 48
private const val MAX_IMAGE_BYTES = 128 * 1024L
private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private val stillName = Regex("[A-Za-z0-9_-]{1,100}\\.(?:jpg|jpeg|webp|png)")
private val cacheFilename = Regex("[a-f0-9]{32}\\.jpg")
private val imageLock = Mutex()
private val diskLock = Any()

internal fun launcherPreviewPath(path: String): String? {
    val name = path.substringAfterLast('/')
    if (!stillName.matches(name)) return null
    return when (path) {
        "/api/img/w185/$name", "/api/img/w300/$name", "/api/img/w500/$name" -> path
        "/api/img/w342/$name", "/api/img/w780/$name", "/api/img/w1280/$name" -> previewPath(path)
        else -> null
    }
}

internal fun launcherArtworkCrop(width: Int, height: Int): RectF {
    val scale = maxOf(WIDTH.toFloat() / width, HEIGHT.toFloat() / height)
    val left = (WIDTH - width * scale) / 2f
    val top = (HEIGHT - height * scale) / 2f
    return RectF(left, top, WIDTH - left, HEIGHT - top)
}

internal fun launcherPosterBounds(width: Int, height: Int): RectF {
    val left = (WIDTH - width * (HEIGHT.toFloat() / height)) / 2f
    return RectF(left, 0f, WIDTH - left, HEIGHT.toFloat())
}

internal class LauncherArtwork(context: Context) {
    private val app = context.applicationContext
    private val authority = "${app.packageName}.launcher-art"
    private val rootUri = Uri.Builder().scheme("content").authority(authority).build()
    private val cache = File(app.cacheDir, "launcher-art")
    private val files = File(cache, "files")
    private val index = File(cache, "index")
    private val settings = app.getSharedPreferences("launcher_art", Context.MODE_PRIVATE)

    suspend fun image(api: NativeCatalog, path: String): Uri? {
        val preview = launcherPreviewPath(path) ?: return null
        val refName = MessageDigest.getInstance("SHA-256")
            .digest("${api.base}\n$preview".encodeToByteArray()).toHexString()
        val ref = File(index, refName)
        return imageLock.withLock {
            val request = currentCoroutineContext()
            try {
                synchronized(diskLock) {
                    val home = homePackage() ?: return@withLock null
                    cachedFile(ref)?.let { return@withLock grant(it, home) }
                    if (atCapacity()) return@withLock null
                }
                val source = api.image(preview) ?: return@withLock null
                synchronized(diskLock) {
                    request.ensureActive()
                    val home = homePackage() ?: return@withLock null
                    val file = save(ref, source) ?: return@withLock null
                    request.ensureActive()
                    grant(file, home)
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }

    fun prune(retain: Set<Uri>) = synchronized(diskLock) {
        try {
            val home = homePackage()
            for (file in files.listFiles().orEmpty()) {
                if (!cacheFilename.matches(file.name)) continue
                val uri = uriFor(file)
                if (uri in retain) {
                    if (home != null) app.grantUriPermission(home, uri, READ)
                } else {
                    app.revokeUriPermission(uri, READ)
                    file.delete()
                }
            }
        } catch (_: IllegalArgumentException) {
            // The provider may be absent from the debug manifest.
        } catch (_: SecurityException) {
            // Android can withdraw URI access while the home activity changes.
        } finally {
            for (ref in index.listFiles().orEmpty()) {
                if (cachedFile(ref) == null) ref.delete()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun homePackage(): String? {
        if (app.packageManager.resolveContentProvider(authority, 0) == null) return null
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val home = app.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeUnless { it == "android" || it == app.packageName }
        if (settings.getString("home", null) != home) {
            app.revokeUriPermission(rootUri, READ)
            settings.edit { putString("home", home) }
        }
        return home
    }

    private fun uriFor(file: File): Uri = FileProvider.getUriForFile(app, authority, file)

    private fun grant(file: File, home: String): Uri = uriFor(file).also {
        app.grantUriPermission(home, it, READ)
    }

    private fun atCapacity(): Boolean = files.listFiles().orEmpty().size >= MAX_IMAGES

    private fun cachedFile(ref: File): File? = try {
        if (ref.length() != 36L) null else ref.readText().takeIf(cacheFilename::matches)
            ?.let { File(files, it) }?.takeIf { it.isFile && it.length() in 1..MAX_IMAGE_BYTES }
    } catch (_: IOException) {
        null
    }

    private fun save(ref: File, source: Bitmap): File? {
        if (atCapacity()) return null
        if ((!files.mkdirs() && !files.isDirectory) || (!index.mkdirs() && !index.isDirectory)) return null
        val image = createBitmap(WIDTH, HEIGHT)
        val file = File(files, "${UUID.randomUUID().toString().replace("-", "")}.jpg")
        var saved = false
        try {
            val canvas = Canvas(image)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(source, null, launcherArtworkCrop(source.width, source.height), paint)
            if (source.width < source.height) {
                canvas.drawColor(Color.argb(160, 0, 0, 0))
                canvas.drawBitmap(source, null, launcherPosterBounds(source.width, source.height), paint)
            }
            val encoded = file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!encoded || file.length() !in 1..MAX_IMAGE_BYTES) return null
            ref.writeText(file.name)
            saved = true
            return file
        } finally {
            image.recycle()
            if (!saved) {
                file.delete()
                ref.delete()
            }
        }
    }
}
