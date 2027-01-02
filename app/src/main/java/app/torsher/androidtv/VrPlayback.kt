package app.torsher.androidtv

import android.content.Context
import androidx.core.content.edit
import java.security.MessageDigest

internal fun VrFormat.supported(
    canStereo: Boolean, canPanorama: Boolean, canCurve: Boolean, canFlip: Boolean = false,
): VrFormat {
    val allowed = when (projection) {
        VrProjection.HalfSphere, VrProjection.Sphere -> canPanorama
        VrProjection.Curved -> canCurve
        else -> true
    }
    return copy(
        projection = if (allowed) projection else VrProjection.Flat,
        stereo = if (canStereo) stereo else VrStereo.Mono,
        packing = if (canStereo) packing else VrPacking.Full,
        swapEyes = canStereo && swapEyes,
        orientation = if (orientation == VrOrientation.FlipY && !canFlip) VrOrientation.Normal else orientation,
    )
}

// Prefer the actual filename to a plain display title. Never infer SBS from the frame ratio alone.
internal fun vrPlaybackName(streamName: String, heading: String): String {
    if (heading.isBlank()) return streamName
    val stream = detectVrFormat(streamName, -1, 0, 0)
    if (stream.stereo == VrStereo.Mono && stream.projection == VrProjection.Flat) return heading
    val label = detectVrFormat(heading, -1, 0, 0)
    return if (label.stereo == VrStereo.Mono && label.projection == VrProjection.Flat) streamName else heading
}

// Explicit protocol values for vr.cpp. Never depend on enum ordering or persisted strings.
internal val VrProjection.nativeCode get() = when (this) {
    VrProjection.Auto, VrProjection.Flat -> 0
    VrProjection.Curved -> 1
    VrProjection.HalfSphere -> 2
    VrProjection.Sphere -> 3
    VrProjection.Fill -> 4
    VrProjection.Fit -> 5
}

// A rectangular stereo pair can fill the view without being projected onto a sphere.
internal fun VrFormat.forHeadset(): VrFormat =
    if (projection == VrProjection.Flat && (stereo == VrStereo.SideBySide || stereo == VrStereo.TopBottom))
        copy(projection = VrProjection.Fill)
    else this

internal class VrAutoEntry {
    private var attempted = false

    fun claim(format: VrFormat, foreground: Boolean): Boolean {
        if (attempted || !foreground) return false
        if (format.projection == VrProjection.Auto || format.projection == VrProjection.Flat ||
            format.projection == VrProjection.Curved) return false
        attempted = true
        return true
    }

    fun opened() { attempted = true }
}

internal val VrStereo.nativeCode get() = when (this) {
    VrStereo.Auto, VrStereo.Mono -> 0
    VrStereo.SideBySide -> 1
    VrStereo.TopBottom -> 2
}

private val playbackPath = Regex("/play/(?:library/[A-Za-z0-9_:-]{1,160}|[A-Za-z0-9_-]{1,160}/[0-9]{1,10})")

/** Bind only to a persistent Torsher file. Room, add-on and signed playback URLs are ephemeral. */
internal fun vrMediaKey(server: String, account: String, route: String): String? {
    val path = route.substringBefore('?').substringBefore('#').trimEnd('/')
    if (!playbackPath.matches(path) || path == "/play/library/room" || path.startsWith("/play/addon/")) return null
    val token = listOf(server.trimEnd('/'), account, path).joinToString("\u0000")
    return MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString()
}

internal class VrOverrides(context: Context) {
    private val prefs = context.getSharedPreferences("vr-format", Context.MODE_PRIVATE)

    // The device compositor is shared across servers. Video format overrides below are per file.
    fun surfaceFlip(default: Boolean) = prefs.getBoolean("surface-y", default)
    fun setSurfaceFlip(enabled: Boolean) = prefs.edit { putBoolean("surface-y", enabled) }

    fun read(id: String?) = VrFormat.decode(id?.let { prefs.getString(it, null) })

    fun write(id: String?, format: VrFormat) {
        if (id == null) return
        prefs.edit {
            if (format == VrFormat()) remove(id) else putString(id, format.encode())
        }
    }
}

// MP4 Spherical Video V2. Media3 supplies the complete 'proj' box, when present.
// A custom mesh or a cropped projection must never be treated as a full equirectangular image.
internal fun vrProjectionHint(data: ByteArray?): VrProjection? {
    if (data == null || data.isEmpty()) return null
    if (data.size < 8) return VrProjection.Flat
    val bytes = java.nio.ByteBuffer.wrap(data)
    if (bytes.int != data.size || bytes.int != 0x70726f6a) return VrProjection.Flat // proj
    var found = VrProjection.Flat
    while (bytes.remaining() >= 8) {
        val start = bytes.position()
        val length = bytes.int
        val kind = bytes.int
        if (length < 8 || length > data.size - start) return VrProjection.Flat
        when (kind) {
            0x65717569 -> { // equi, unsigned 0.32 fractions of the original panorama
                if (length != 28 || bytes.int != 0 || bytes.int != 0 || bytes.int != 0) return VrProjection.Flat
                val left = bytes.int
                val right = bytes.int
                found = when {
                    left == 0 && right == 0 -> VrProjection.Sphere
                    left in 0x3fffffff..0x40000000 && right in 0x3fffffff..0x40000000 -> VrProjection.HalfSphere
                    else -> return VrProjection.Flat
                }
            }
            0x6d736870, 0x63626d70 -> return VrProjection.Flat // mshp, cbmp
        }
        bytes.position(start + length)
    }
    return if (bytes.hasRemaining()) VrProjection.Flat else found
}
