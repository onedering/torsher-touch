package app.torsher.androidtv

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import kotlin.math.sqrt

internal enum class VrProjection(val storageKey: String) {
    Auto("auto"), Flat("flat"), Fill("fill"), Fit("fit"), Curved("curved"), HalfSphere("180"), Sphere("360"),
}

internal enum class VrStereo(val storageKey: String) {
    Auto("auto"), Mono("mono"), SideBySide("sbs"), TopBottom("tb"),
}

internal enum class VrPacking(val storageKey: String) {
    Auto("auto"), Half("half"), Full("full"),
}

internal data class VrFormat(
    val projection: VrProjection = VrProjection.Auto,
    val stereo: VrStereo = VrStereo.Auto,
    val packing: VrPacking = VrPacking.Auto,
    val swapEyes: Boolean = false,
) {
    fun encode(): String = listOf(
        "1", projection.storageKey, stereo.storageKey, packing.storageKey, if (swapEyes) "1" else "0",
    ).joinToString("|")

    companion object {
        fun decode(raw: String?): VrFormat {
            val fields = raw?.split('|', limit = 6) ?: return VrFormat()
            if (fields.size != 5 || fields[0] != "1") return VrFormat()
            return VrFormat(
                projection = VrProjection.entries.firstOrNull { it.storageKey == fields[1] } ?: VrProjection.Auto,
                stereo = VrStereo.entries.firstOrNull { it.storageKey == fields[2] } ?: VrStereo.Auto,
                packing = VrPacking.entries.firstOrNull { it.storageKey == fields[3] } ?: VrPacking.Auto,
                swapEyes = fields[4] == "1",
            )
        }
    }
}

internal fun VrFormat.resolve(detected: VrFormat): VrFormat {
    val selectedProjection = when {
        projection != VrProjection.Auto -> projection
        detected.projection != VrProjection.Auto -> detected.projection
        else -> VrProjection.Flat
    }
    val selectedStereo = when {
        stereo != VrStereo.Auto -> stereo
        detected.stereo != VrStereo.Auto -> detected.stereo
        else -> VrStereo.Mono
    }
    val matchingLayout = selectedStereo == detected.stereo
    return VrFormat(
        projection = selectedProjection,
        stereo = selectedStereo,
        packing = when {
            selectedStereo == VrStereo.Mono -> VrPacking.Full
            packing != VrPacking.Auto -> packing
            matchingLayout && detected.packing != VrPacking.Auto -> detected.packing
            else -> VrPacking.Half
        },
        swapEyes = selectedStereo != VrStereo.Mono && (swapEyes xor (matchingLayout && detected.swapEyes)),
    )
}

private const val MARKER_SEPARATOR = "[ ._-]"
private const val SBS_LAYOUT = "sbs|side${MARKER_SEPARATOR}*by${MARKER_SEPARATOR}*side"
private const val OU_LAYOUT = "over${MARKER_SEPARATOR}*under|top${MARKER_SEPARATOR}*bottom|bottom${MARKER_SEPARATOR}*top"
private const val PACKING_PREFIX = "(half|full|h|f)$MARKER_SEPARATOR*"
private const val SHORT_PACKED_LAYOUT = "[hf]?(?:sbs|ou|tb|tab)"

private fun filenameMarker(pattern: String) = Regex(
    "(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE,
)

private val sbsMarkers = filenameMarker(
    "(?:$PACKING_PREFIX)?(?:$SBS_LAYOUT)|left${MARKER_SEPARATOR}*right|right${MARKER_SEPARATOR}*left" +
        "|(?-i:LR|RL)|(?:3d${MARKER_SEPARATOR}+|(?<=_))(?:lr|rl)",
)
private val ouMarkers = filenameMarker(
    "$PACKING_PREFIX(?:ou|tb|tab|$OU_LAYOUT)|$OU_LAYOUT|(?-i:OU|TB|TAB|BT)|(?:3d${MARKER_SEPARATOR}+|(?<=_))(?:ou|tb|tab|bt)",
)
private val rightLeftMarker = filenameMarker("right${MARKER_SEPARATOR}*left|rl")
private val bottomTopMarker = filenameMarker("bottom${MARKER_SEPARATOR}*top|bt")
private val swapEyesMarker = filenameMarker(
    "(?:swap|reverse|invert)${MARKER_SEPARATOR}*eyes|right${MARKER_SEPARATOR}*(?:eye${MARKER_SEPARATOR}*)?first",
)
private val vr180Marker = panoramaMarker(180)
private val vr360Marker = panoramaMarker(360)
private val unsupportedProjectionMarker = filenameMarker("fisheye(?:190|180)?|vr190|cubemap|eac")

private fun panoramaMarker(degrees: Int) = filenameMarker(
    "vr$MARKER_SEPARATOR*$degrees|$degrees$MARKER_SEPARATOR*vr|$degrees°|${degrees}x180" +
        "|$degrees$MARKER_SEPARATOR*deg(?:rees)?" +
        "|$degrees$MARKER_SEPARATOR+(?:3d$MARKER_SEPARATOR+)?$SHORT_PACKED_LAYOUT" +
        "|$SHORT_PACKED_LAYOUT$MARKER_SEPARATOR+$degrees",
)

@OptIn(UnstableApi::class)
internal fun detectVrFormat(
    name: String,
    stereoMode: Int,
    width: Int,
    height: Int,
    projectionHint: VrProjection? = null,
): VrFormat {
    val filename = name.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('\\')
    val sbsMatches = sbsMarkers.findAll(filename).toList()
    val ouMatches = ouMarkers.findAll(filename).toList()
    val stereo = when {
        stereoMode == C.STEREO_MODE_LEFT_RIGHT -> VrStereo.SideBySide
        stereoMode == C.STEREO_MODE_TOP_BOTTOM -> VrStereo.TopBottom
        stereoMode == C.STEREO_MODE_STEREO_MESH || stereoMode == C.STEREO_MODE_INTERLEAVED_LEFT_PRIMARY ||
            stereoMode == C.STEREO_MODE_INTERLEAVED_RIGHT_PRIMARY -> VrStereo.Mono
        sbsMatches.isNotEmpty() && ouMatches.isEmpty() -> VrStereo.SideBySide
        ouMatches.isNotEmpty() && sbsMatches.isEmpty() -> VrStereo.TopBottom
        else -> VrStereo.Mono
    }
    val sphereMarker = vr360Marker.containsMatchIn(filename)
    val hemisphereMarker = vr180Marker.containsMatchIn(filename)
    val projection = when {
        stereoMode == C.STEREO_MODE_STEREO_MESH -> VrProjection.Flat
        projectionHint != null && projectionHint != VrProjection.Auto -> projectionHint
        unsupportedProjectionMarker.containsMatchIn(filename) -> VrProjection.Flat
        sphereMarker && !hemisphereMarker -> VrProjection.Sphere
        hemisphereMarker && !sphereMarker -> VrProjection.HalfSphere
        else -> VrProjection.Flat
    }
    val packingMarkers = when (stereo) {
        VrStereo.SideBySide -> sbsMatches
        VrStereo.TopBottom -> ouMatches
        else -> emptyList()
    }
    val explicitPacking = packingMarkers.mapNotNull { match ->
        when (match.groups[1]?.value?.lowercase()) {
            "h", "half" -> VrPacking.Half
            "f", "full" -> VrPacking.Full
            else -> null
        }
    }.distinct().singleOrNull()
    val reversed = when (stereo) {
        VrStereo.SideBySide -> rightLeftMarker.containsMatchIn(filename) || swapEyesMarker.containsMatchIn(filename)
        VrStereo.TopBottom -> bottomTopMarker.containsMatchIn(filename) || swapEyesMarker.containsMatchIn(filename)
        else -> false
    }
    return VrFormat(projection, stereo, explicitPacking ?: inferPacking(projection, stereo, width, height), reversed)
}

private fun inferPacking(projection: VrProjection, stereo: VrStereo, width: Int, height: Int): VrPacking {
    if (stereo == VrStereo.Mono) return VrPacking.Full
    if (width <= 0 || height <= 0) return VrPacking.Half
    val aspect = width.toDouble() / height
    // Compare the frame against the usual per-eye aspect for the selected projection.
    // The thresholds sit between a squeezed pair and a pair at full aspect.
    val eyeAspect = when (projection) {
        VrProjection.HalfSphere -> 1.0
        VrProjection.Sphere -> 2.0
        else -> 16.0 / 9.0
    }
    val thresholdScale = sqrt(2.0)
    val full = when (stereo) {
        VrStereo.SideBySide -> aspect > eyeAspect * thresholdScale
        VrStereo.TopBottom -> aspect < eyeAspect / thresholdScale
        else -> false
    }
    return if (full) VrPacking.Full else VrPacking.Half
}
