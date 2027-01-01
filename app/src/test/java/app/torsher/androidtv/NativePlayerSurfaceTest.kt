package app.torsher.androidtv

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.View
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativePlayerSurfaceTest {
    private lateinit var local: VideoSurface
    private lateinit var immersiveTexture: SurfaceTexture
    private lateinit var immersive: Surface
    private lateinit var player: NativePlayer
    private val activeChanges = mutableListOf<Boolean>()
    private val snapshots = mutableListOf<JSONObject>()

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        local = VideoSurface(context).apply { visibility = View.GONE }
        immersiveTexture = SurfaceTexture(0)
        immersive = Surface(immersiveTexture)
        player = NativePlayer(context, local, { snapshots.add(JSONObject(it)) }, { activeChanges.add(it) })
    }

    @After fun tearDown() {
        player.setImmersiveVideoSurface(null)
        player.release()
        immersive.release()
        immersiveTexture.release()
    }

    @Test fun surfaceChangesKeepTheLoadAndPlaybackRate() {
        load("first")
        player.handle(PlayerCommand.Rate(1.25f))
        val clock = player.frameClock()
        assertEquals(View.VISIBLE, local.visibility)

        player.setImmersiveVideoSurface(immersive)
        assertEquals(View.GONE, local.visibility)
        player.setImmersiveVideoSurface(null)
        assertEquals(View.VISIBLE, local.visibility)

        player.resumeToForeground()
        assertEquals(listOf(true), activeChanges)
        assertEquals(clock, player.frameClock())
        assertEquals("first", snapshots.last().getString("sourceId"))
        assertEquals(1.25, snapshots.last().getDouble("rate"), 0.0)
    }

    @Test fun newLoadsUseTheSelectedImmersiveSurfaceUntilItIsDetached() {
        player.setImmersiveVideoSurface(immersive)
        load("first")
        assertEquals(View.GONE, local.visibility)
        player.handle(PlayerCommand.Stop)
        assertEquals(View.GONE, local.visibility)

        load("second")
        assertEquals(View.GONE, local.visibility)
        assertEquals(listOf(true, false, true), activeChanges)
        player.setImmersiveVideoSurface(null)
        assertEquals(View.VISIBLE, local.visibility)
    }

    private fun load(id: String) {
        player.handle(PlayerCommand.Load("data:application/octet-stream;base64,AA==", sourceId = id))
    }
}
