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

// Native codes are part of the VrSession JNI contract. The two corrections are independent of eye order.
internal enum class VrOrientation(val key: String, val nativeCode: Int) {
    Normal("normal", 0), FlipY("flip-y", 1), Rotate180("rotate-180", 2),
}

internal data class VrFormat(
    val projection: VrProjection = VrProjection.Auto,
    val stereo: VrStereo = VrStereo.Auto,
    val packing: VrPacking = VrPacking.Auto,
    val swapEyes: Boolean = false,
    val orientation: VrOrientation = VrOrientation.Normal,
) {
    fun encode(): String {
        val fields = listOf(projection.storageKey, stereo.storageKey, packing.storageKey, if (swapEyes) "1" else "0")
            .joinToString("|")
        return if (orientation == VrOrientation.Normal) "1|$fields" else "2|$fields|${orientation.key}"
    }

    companion object {
        fun decode(raw: String?): VrFormat {
            val fields = raw?.split('|', limit = 7) ?: return VrFormat()
            val orientation = when {
                fields.size == 5 && fields[0] == "1" -> VrOrientation.Normal
                fields.size == 6 && fields[0] == "2" ->
                    VrOrientation.entries.firstOrNull { it.key == fields[5] } ?: VrOrientation.Normal
                else -> return VrFormat()
            }
            return VrFormat(
                projection = VrProjection.entries.firstOrNull { it.storageKey == fields[1] } ?: VrProjection.Auto,
                stereo = VrStereo.entries.firstOrNull { it.storageKey == fields[2] } ?: VrStereo.Auto,
                packing = VrPacking.entries.firstOrNull { it.storageKey == fields[3] } ?: VrPacking.Auto,
                swapEyes = fields[4] == "1",
                orientation = orientation,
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
        orientation = orientation,
        swapEyes = selectedStereo != VrStereo.Mono && (swapEyes xor (matchingLayout && detected.swapEyes)),
    )
}

private const val MARKER_SEPARATOR = "[\\s._/-]"
private const val SBS_LAYOUT = "sbs|side${MARKER_SEPARATOR}*by${MARKER_SEPARATOR}*side"
private const val OU_LAYOUT = "over${MARKER_SEPARATOR}*under|top${MARKER_SEPARATOR}*bottom|bottom${MARKER_SEPARATOR}*top"
private const val PACKING_PREFIX = "(half|full|h|f)$MARKER_SEPARATOR*"
private const val SHORT_PACKED_LAYOUT = "[hf]?(?:sbs|ou|tab|tb)"
private const val SHORT_OU = "ou|tab|tb|bt"
private const val STEREO_PAIR = "стерео${MARKER_SEPARATOR}*пара"
private const val VIDEO_TAG = "[1-9][0-9]{2,3}[pi]|[248]k|[0-9]{2,3}fps|" +
    "bluray|bdremux|web[._-]?(?:dl|rip)|[hx][._-]?26[45]|hevc|avc|av1"
private const val COMPACT_LAYOUT = "sbs|sidebyside|overunder|topbottom|bottomtop|$SHORT_OU"
private const val COMPACT_PART = "(?:$VIDEO_TAG|[23][dд]|" +
    "(?:half|full|[hf])?(?:$COMPACT_LAYOUT)|左右(?:格式|分屏)?|上下(?:格式|分屏)?)"

// Keep the release-name rules in sync with vr-sources.js.
private fun filenameMarker(pattern: String) = Regex(
    "(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE,
)

private val compactRelease = filenameMarker("$COMPACT_PART{2,}")
private val compactPart = Regex(COMPACT_PART, RegexOption.IGNORE_CASE)
private val videoExtension = Regex(
    "\\.(?:mkv|mk3d|mp4|m4v|avi|mov|webm|wmv|ts|m2ts|mpg|mpeg)\\s*$", RegexOption.IGNORE_CASE,
)

// Split runs such as 1080p24fpsH264FullSBS3D only if every part is a release tag.
private fun expandReleaseTags(name: String): String = compactRelease.replace(name.replace(videoExtension, "")) { run ->
    compactPart.findAll(run.value).joinToString(" ") { it.value }
}

private val sbsMarkers = filenameMarker(
    "(?:$PACKING_PREFIX)?(?:$SBS_LAYOUT)|left${MARKER_SEPARATOR}*right|right${MARKER_SEPARATOR}*left" +
        "|(?-i:LR|RL)|(?:горизонтальная|гор)$MARKER_SEPARATOR+$STEREO_PAIR|左右(?:格式|分屏)",
)
private val ouMarkers = filenameMarker(
    "$PACKING_PREFIX(?:$SHORT_OU|$OU_LAYOUT)|$OU_LAYOUT" +
        "|(?:вертикальная|верт)$MARKER_SEPARATOR+$STEREO_PAIR|上下(?:格式|分屏)",
)
private val shortSbsMarker = contextualLayout("lr|rl|左右")
private val shortOuMarker = contextualLayout("$SHORT_OU|上下")
private val uppercaseOuSuffix = filenameMarker("(?-i:OU|TB|TAB|BT)(?=\\s*$)")
private val monoMarker = filenameMarker("2[dд]")
private val stereoMarker = filenameMarker("3[dд]|$STEREO_PAIR")
private val rightLeftMarker = filenameMarker("right${MARKER_SEPARATOR}*left|rl")
private val bottomTopMarker = filenameMarker("bottom${MARKER_SEPARATOR}*top|bt")
private val swapEyesMarker = filenameMarker(
    "(?:swap|reverse|invert)${MARKER_SEPARATOR}*eyes|right${MARKER_SEPARATOR}*(?:eye${MARKER_SEPARATOR}*)?first",
)
private val vr180Marker = panoramaMarker(180)
private val vr360Marker = panoramaMarker(360)
private val unsupportedProjectionMarker = filenameMarker("fisheye(?:190|180)?|vr190|cubemap|eac")

// Bare short tags can be words in a title. Require a release tag, brackets, or an underscored suffix.
private fun contextualLayout(layout: String): Regex {
    val context = "(?:$VIDEO_TAG|3[dд]|(?:$PACKING_PREFIX)?sbs)"
    val tag = "(?:$layout)"
    return filenameMarker(
        "$context$MARKER_SEPARATOR+$tag|$tag$MARKER_SEPARATOR+$context|(?<=_)$tag(?=\\s*$)" +
            "|(?<=\\[)\\s*$tag\\s*(?=\\])|(?<=\\()\\s*$tag\\s*(?=\\))",
    )
}

private fun panoramaMarker(degrees: Int) = filenameMarker(
    "vr$MARKER_SEPARATOR*$degrees|$degrees$MARKER_SEPARATOR*vr|$degrees°|${degrees}x180" +
        "|$degrees$MARKER_SEPARATOR*deg(?:rees)?" +
        "|$degrees$MARKER_SEPARATOR+(?:3d$MARKER_SEPARATOR+)?$SHORT_PACKED_LAYOUT" +
        "|$SHORT_PACKED_LAYOUT$MARKER_SEPARATOR+$degrees",
)

private fun filenameStereo(name: String): VrStereo {
    if (monoMarker.containsMatchIn(name)) return VrStereo.Mono
    val sbs = sbsMarkers.containsMatchIn(name) || shortSbsMarker.containsMatchIn(name)
    val ou = ouMarkers.containsMatchIn(name) || shortOuMarker.containsMatchIn(name) ||
        uppercaseOuSuffix.containsMatchIn(name)
    return when {
        sbs && !ou -> VrStereo.SideBySide
        ou && !sbs -> VrStereo.TopBottom
        else -> VrStereo.Mono
    }
}

internal fun vrSourceLabels(title: String): Set<String> {
    val name = expandReleaseTags(title)
    return when (filenameStereo(name)) {
        VrStereo.SideBySide -> setOf("SBS")
        VrStereo.TopBottom -> setOf("OU")
        else -> if (!monoMarker.containsMatchIn(name) && stereoMarker.containsMatchIn(name)) {
            setOf("3D")
        } else {
            emptySet()
        }
    }
}

@OptIn(UnstableApi::class)
internal fun detectVrFormat(
    name: String,
    stereoMode: Int,
    width: Int,
    height: Int,
    projectionHint: VrProjection? = null,
): VrFormat {
    val filename = expandReleaseTags(
        name.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('\\'),
    )
    val stereo = when {
        stereoMode == C.STEREO_MODE_LEFT_RIGHT -> VrStereo.SideBySide
        stereoMode == C.STEREO_MODE_TOP_BOTTOM -> VrStereo.TopBottom
        stereoMode == C.STEREO_MODE_STEREO_MESH || stereoMode == C.STEREO_MODE_INTERLEAVED_LEFT_PRIMARY ||
            stereoMode == C.STEREO_MODE_INTERLEAVED_RIGHT_PRIMARY -> VrStereo.Mono
        else -> filenameStereo(filename)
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
        VrStereo.SideBySide -> sbsMarkers.findAll(filename)
        VrStereo.TopBottom -> ouMarkers.findAll(filename)
        else -> emptySequence()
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
