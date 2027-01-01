package app.torsher.androidtv

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class VrFormatTest {
    @Test fun ordinaryTitlesAndDimensionsDoNotSelectVr() {
        val flat = VrFormat(VrProjection.Flat, VrStereo.Mono, VrPacking.Full)
        for (name in listOf(
            "360 (2011).mkv", "180.mp4", "Movie.2018.2160p.mp4", "Film.1920x1080.mkv",
            "Busbsub.sbsrip.mkv", "Rain ou Soleil.mkv", "Movie.3D.mkv", "Movie.mk3d",
            "https://server/VR180/Foo.mp4?variant=HSBS", "C:\\VR360\\Movie.mkv",
        )) {
            assertEquals(name, flat, detectVrFormat(name, Format.NO_VALUE, 3840, 1920))
        }
    }

    @Test fun projectionRequiresExplicitFilenameEvidence() {
        val examples = mapOf(
            "Nature_VR180.mp4" to VrProjection.HalfSphere,
            "Nature.180° [4K].mp4" to VrProjection.HalfSphere,
            "Nature_180_SBS.mp4" to VrProjection.HalfSphere,
            "Nature_HOU_180.mp4" to VrProjection.HalfSphere,
            "Nature.360x180.8K.mp4" to VrProjection.Sphere,
            "Nature [360 VR].mp4" to VrProjection.Sphere,
            "Nature [360deg].mp4" to VrProjection.Sphere,
            "Nature VR180 VR360.mp4" to VrProjection.Flat,
        )
        for ((filename, expected) in examples) {
            assertEquals(filename, expected, detectVrFormat(filename, Format.NO_VALUE, 1920, 1080).projection)
        }
    }

    @Test fun unsupportedMeshAndProjectionMarkersStayFlat() {
        val flat = VrFormat(VrProjection.Flat, VrStereo.Mono, VrPacking.Full)
        assertEquals(flat, detectVrFormat("untagged.mp4", C.STEREO_MODE_STEREO_MESH, 3840, 1920))
        assertEquals(flat, detectVrFormat("VR180_SBS.mp4", C.STEREO_MODE_STEREO_MESH, 3840, 1920))
        for (name in listOf("Fisheye_VR180.mp4", "Cubemap_360°.mp4", "EAC_VR360.mp4")) {
            assertEquals(name, flat, detectVrFormat(name, Format.NO_VALUE, 3840, 1920))
        }
    }

    @Test fun containerLayoutTakesPriorityAndNameCanSupplyMatchingPacking() {
        val topBottom = detectVrFormat("Clip_FSBS_RL.mkv", C.STEREO_MODE_TOP_BOTTOM, 1920, 1080)
        assertEquals(VrFormat(VrProjection.Flat, VrStereo.TopBottom, VrPacking.Half), topBottom)
        val halfSbs = detectVrFormat("Clip_HSBS.mkv", C.STEREO_MODE_LEFT_RIGHT, 3840, 1080)
        assertEquals(VrFormat(VrProjection.Flat, VrStereo.SideBySide, VrPacking.Half), halfSbs)
        val fullOu = detectVrFormat("Clip_FOU.mkv", C.STEREO_MODE_MONO, 1920, 1080)
        assertEquals(VrFormat(VrProjection.Flat, VrStereo.TopBottom, VrPacking.Full), fullOu)
    }

    @Test fun filenamePackingAndEyeOrderAreIndependent() {
        val examples = mapOf(
            "Clip_hsbs_rl.mp4" to VrFormat(VrProjection.Flat, VrStereo.SideBySide, VrPacking.Half, true),
            "Clip_FSBS.mp4" to VrFormat(VrProjection.Flat, VrStereo.SideBySide, VrPacking.Full),
            "Clip_HOU_BT.mp4" to VrFormat(VrProjection.Flat, VrStereo.TopBottom, VrPacking.Half, true),
            "Clip.full-over-under.reverse-eyes.mp4" to VrFormat(VrProjection.Flat, VrStereo.TopBottom, VrPacking.Full, true),
            "Clip.Half.Side.By.Side.Right.Eye.First.mp4" to VrFormat(VrProjection.Flat, VrStereo.SideBySide, VrPacking.Half, true),
            "Clip.SBS.OU.mp4" to VrFormat(VrProjection.Flat, VrStereo.Mono, VrPacking.Full),
        )
        for ((filename, expected) in examples) {
            assertEquals(filename, expected, detectVrFormat(filename, Format.NO_VALUE, -1, -1))
        }
    }

    @Test fun dimensionsRefineKnownStereoForTheDetectedProjection() {
        assertEquals(VrPacking.Full, detectVrFormat("Movie.SBS", Format.NO_VALUE, 3840, 1080).packing)
        assertEquals(VrPacking.Half, detectVrFormat("Movie.SBS", Format.NO_VALUE, 1920, 1080).packing)
        assertEquals(VrPacking.Full, detectVrFormat("Movie", C.STEREO_MODE_TOP_BOTTOM, 1920, 2160).packing)
        assertEquals(VrPacking.Half, detectVrFormat("Movie", C.STEREO_MODE_TOP_BOTTOM, 1920, 1080).packing)
        assertEquals(VrPacking.Full, detectVrFormat("VR180.SBS", Format.NO_VALUE, 3840, 1920).packing)
        assertEquals(VrPacking.Half, detectVrFormat("VR180.SBS", Format.NO_VALUE, 1920, 1920).packing)
        assertEquals(VrPacking.Full, detectVrFormat("VR360.OU", Format.NO_VALUE, 3840, 3840).packing)
        assertEquals(VrPacking.Half, detectVrFormat("VR360.OU", Format.NO_VALUE, 3840, 1920).packing)
    }

    @Test fun supportedProjectionMetadataTakesPriorityAndGuidesPacking() {
        assertEquals(
            VrFormat(VrProjection.HalfSphere, VrStereo.SideBySide, VrPacking.Full),
            detectVrFormat("VR360.mp4", C.STEREO_MODE_LEFT_RIGHT, 3840, 1920, VrProjection.HalfSphere),
        )
    }

    @Test fun manualValuesOverrideDetectionAndSwapEyesRelatively() {
        val detected = VrFormat(VrProjection.Sphere, VrStereo.TopBottom, VrPacking.Full, true)
        assertEquals(detected, VrFormat().resolve(detected))
        assertEquals(
            VrFormat(VrProjection.Curved, VrStereo.TopBottom, VrPacking.Half, false),
            VrFormat(projection = VrProjection.Curved, packing = VrPacking.Half, swapEyes = true).resolve(detected),
        )
        assertEquals(
            VrFormat(VrProjection.Sphere, VrStereo.SideBySide, VrPacking.Half, false),
            VrFormat(stereo = VrStereo.SideBySide).resolve(detected),
        )
        assertTrue(VrFormat(stereo = VrStereo.SideBySide, swapEyes = true).resolve(detected).swapEyes)
        val mono = VrFormat(stereo = VrStereo.Mono, packing = VrPacking.Half, swapEyes = true).resolve(detected)
        assertEquals(VrPacking.Full, mono.packing)
        assertFalse(mono.swapEyes)
        assertEquals(VrFormat(VrProjection.Flat, VrStereo.Mono, VrPacking.Full), VrFormat().resolve(VrFormat()))
    }

    @Test fun settingsHaveStableKeysAndSafeFallbacks() {
        val format = VrFormat(VrProjection.HalfSphere, VrStereo.TopBottom, VrPacking.Full, true)
        assertEquals("1|180|tb|full|1", format.encode())
        for (projection in VrProjection.entries) {
            for (stereo in VrStereo.entries) {
                for (packing in VrPacking.entries) {
                    for (swap in listOf(false, true)) {
                        val setting = VrFormat(projection, stereo, packing, swap)
                        assertEquals(setting, VrFormat.decode(setting.encode()))
                    }
                }
            }
        }
        assertEquals(VrFormat(stereo = VrStereo.SideBySide), VrFormat.decode("1|unknown|sbs|unknown|yes"))
        for (raw in listOf(null, "", "2|180|tb|full|1", "1|180|tb", "1|180|tb|full|1|extra")) {
            assertEquals(VrFormat(), VrFormat.decode(raw))
        }
    }
}
