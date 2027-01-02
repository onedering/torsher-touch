package app.torsher.androidtv

import androidx.test.core.app.ApplicationProvider
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VrPlaybackTest {
    @Test fun delayedCompactHeadingOpensOneStereoSessionAndSurvivesPlainCaptions() {
        val file = "Ready Player One 2018 (1080p24fpsH264FullSBS3D).mkv"
        val entry = VrAutoEntry()
        fun detect(label: String) = detectVrFormat(label, -1, 3840, 1080).forHeadset()
        val initial = vrPlaybackName("playlist.m3u8", "")
        assertFalse(entry.claim(detect(initial), true))
        val recovered = vrPlaybackName(initial, file)
        assertEquals(file, vrPlaybackName(recovered, "Now playing"))
        val format = detect(recovered)
        assertEquals(VrFormat(VrProjection.Fill, VrStereo.SideBySide, VrPacking.Full, false), format)
        assertTrue(entry.claim(format, true))
        assertFalse(entry.claim(format, true))
    }

    @Test fun immersiveAutoEntryIsOncePerFileAndWaitsForForeground() {
        val stereo = detectVrFormat("movie.HSBS.mkv", -1, 1920, 1080).forHeadset()
        assertEquals(VrProjection.Fill, stereo.projection)
        assertEquals(VrStereo.SideBySide, stereo.stereo)
        assertEquals(VrProjection.Flat, detectVrFormat("movie.3D.mkv", -1, 1920, 1080).forHeadset().projection)
        val entry = VrAutoEntry()
        assertFalse(entry.claim(stereo, false))
        assertFalse(entry.claim(VrFormat(projection = VrProjection.Flat).resolve(stereo), true))
        assertTrue(entry.claim(stereo, true))
        assertFalse(entry.claim(stereo, true))
        for (projection in listOf(VrProjection.Sphere, VrProjection.HalfSphere, VrProjection.Fit)) {
            val source = VrFormat(projection = projection)
            assertEquals(source, source.forHeadset())
            assertTrue(VrAutoEntry().claim(source, true))
            val manual = VrAutoEntry().apply { opened() }
            assertFalse(manual.claim(source, true))
        }
        assertEquals(4, VrProjection.Fill.nativeCode)
        assertEquals(5, VrProjection.Fit.nativeCode)
    }

    @Test fun preferencesFollowTheFileAndNeverTheTransientPlayLink() {
        fun key(path: String, server: String = "https://server.invalid", account: String = "primary") =
            vrMediaKey(server, account, path)
        val route = "/play/abc-123/42"
        val id = checkNotNull(key(route))
        assertTrue(id.matches(Regex("[a-f0-9]{64}")))
        assertEquals(id, key("$route?pos=1&signature=temporary"))
        assertNotEquals(id, key("/play/abc-123/43"))
        assertNotEquals(id, key(route, account = "other"))
        assertNotEquals(id, key(route, server = "http://other.invalid"))
        assertNotNull(key("/play/library/abc-123"))
        for (path in listOf("/play/library/room", "/play/addon/12", "/", "/play/not/a/file", "/title/movie:1")) {
            assertNull(key(path))
        }
        val preferences = VrOverrides(ApplicationProvider.getApplicationContext())
        val manual = VrFormat(VrProjection.Curved, VrStereo.TopBottom, VrPacking.Half, true)
        preferences.write(id, manual)
        assertEquals(manual, VrOverrides(ApplicationProvider.getApplicationContext()).read(id))
        assertEquals(VrFormat(), preferences.read(key("/play/abc-123/43")))
        preferences.write(null, manual)
        assertEquals(VrFormat(), preferences.read(null))
        preferences.write(id, VrFormat())
        assertEquals(VrFormat(), preferences.read(id))
    }

    @Test fun deviceOriginOverrideSurvivesFileReset() {
        val prefs = VrOverrides(ApplicationProvider.getApplicationContext())
        assertTrue(prefs.surfaceFlip(true))
        assertFalse(prefs.surfaceFlip(false))
        prefs.setSurfaceFlip(false)
        prefs.write("test-item", VrFormat(orientation = VrOrientation.FlipY))
        assertEquals(VrOrientation.FlipY, prefs.read("test-item").orientation)
        prefs.write("test-item", VrFormat())
        assertFalse(VrOverrides(ApplicationProvider.getApplicationContext()).surfaceFlip(true))
    }

    @Test fun flippingTheImageNeverSwapsEyesOrChangesPacking() {
        val stereo = detectVrFormat("Film.H264FullSBS3D.mkv", -1, 3840, 1080).forHeadset()
        val flip = VrFormat(orientation = VrOrientation.FlipY).resolve(stereo)
        assertEquals(stereo.copy(orientation = VrOrientation.FlipY), flip)
        assertEquals(stereo, flip.supported(true, true, true, false))
        assertEquals(flip, flip.supported(true, true, true, true))
        val rotated = flip.copy(orientation = VrOrientation.Rotate180)
        assertEquals(rotated, rotated.supported(true, true, true, false))
        assertEquals(1, flip.orientation.nativeCode)
        assertEquals(2, rotated.orientation.nativeCode)
    }

    @Test fun deviceLimitsAffectPresentationOnly() {
        val request = VrFormat(VrProjection.Sphere, VrStereo.TopBottom, VrPacking.Half, true)
        val safe = request.supported(false, false, false)
        assertEquals(VrFormat(VrProjection.Flat, VrStereo.Mono, VrPacking.Full), safe)
        assertEquals(request, request.supported(true, true, false))
        val curve = request.copy(projection = VrProjection.Curved)
        assertEquals(VrProjection.Flat, curve.supported(true, true, false).projection)
        assertEquals(2, VrProjection.HalfSphere.nativeCode)
        assertEquals(3, VrProjection.Sphere.nativeCode)
        assertEquals(1, VrProjection.Curved.nativeCode)
        assertEquals(1, VrStereo.SideBySide.nativeCode)
        assertEquals(2, VrStereo.TopBottom.nativeCode)
    }

    @Test fun onlyRecognizedSphericalBoundsMayEnablePanoramas() {
        fun box(crop: Int = 0, top: Int = 0, size: Int = 28, type: Int = 0x65717569): ByteArray =
            ByteBuffer.allocate(44).putInt(44).putInt(0x70726f6a).putInt(8).putInt(0x70726f68)
                .putInt(size).putInt(type).putInt(0).putInt(top).putInt(0).putInt(crop).putInt(crop).array()
        assertNull(vrProjectionHint(null))
        assertEquals(VrProjection.Sphere, vrProjectionHint(box()))
        assertEquals(VrProjection.HalfSphere, vrProjectionHint(box(0x40000000)))
        for (data in listOf(box(0x20000000), box(top = 12), box(size = 0), box(size = Int.MAX_VALUE),
            box(type = 0x6d736870), box(type = 0x63626d70), box().copyOf(22), byteArrayOf(1))) {
            assertEquals(VrProjection.Flat, vrProjectionHint(data))
        }
    }
}
