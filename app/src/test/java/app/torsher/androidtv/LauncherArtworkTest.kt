package app.torsher.androidtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherArtworkTest {
    @Test fun onlyAnonymousTmdbStillsUseTheSmallPreviewRoute() {
        val preview = "/api/img/w300/Tmdb_still-1.jpg"
        assertEquals(preview, launcherPreviewPath(preview))
        assertEquals(preview, launcherPreviewPath("/api/img/w780/Tmdb_still-1.jpg"))
        assertEquals(preview, launcherPreviewPath("/api/img/w1280/Tmdb_still-1.jpg"))
        assertEquals("/api/img/w185/poster.jpg", launcherPreviewPath("/api/img/w342/poster.jpg"))
        assertEquals("/api/img/w185/poster.jpg", launcherPreviewPath("/api/img/w185/poster.jpg"))
        assertEquals("/api/img/w500/backdrop.jpg", launcherPreviewPath("/api/img/w500/backdrop.jpg"))
        val unsafe = listOf(
            "https://example.test$preview",
            "//$preview",
            "$preview?token=sample",
            "$preview#sample",
            "/api/img/w300/%2e%2e.jpg",
            "/api/img/w300/../Tmdb_still-1.jpg",
            "/api/img/w300/extra/Tmdb_still-1.jpg",
            "/api/img/original/still.jpg",
            "/api/img/w780/still.svg",
            "/api/profiles/sample/artwork/still.jpg",
        )
        for (path in unsafe) assertNull(path, launcherPreviewPath(path))
    }

    @Test fun centerCropFillsTheTvProgramRectangleAtAnyBackdropAspectRatio() {
        val wide = launcherArtworkCrop(400, 180)
        assertEquals(-40f, wide.left, 0f)
        assertEquals(360f, wide.right, 0f)
        assertEquals(0f, wide.top, 0f)
        assertEquals(180f, wide.bottom, 0f)

        val tall = launcherArtworkCrop(320, 220)
        assertEquals(0f, tall.left, 0f)
        assertEquals(320f, tall.right, 0f)
        assertEquals(-20f, tall.top, 0f)
        assertEquals(200f, tall.bottom, 0f)

        val exact = launcherArtworkCrop(640, 360)
        assertEquals(320f, exact.width(), 0f)
        assertEquals(180f, exact.height(), 0f)
    }

    @Test fun portraitFitsAtFullHeightAndKeepsEqualRoomForTheDarkenedSides() {
        val poster = launcherPosterBounds(200, 300)
        assertEquals(100f, poster.left, 0f)
        assertEquals(220f, poster.right, 0f)
        assertEquals(0f, poster.top, 0f)
        assertEquals(180f, poster.bottom, 0f)
    }
}
