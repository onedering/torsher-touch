package app.torsher.androidtv

import android.graphics.Color
import android.net.Uri
import java.io.File
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercise the actual WebView coordinate conversion on an inset, scaled page. */
class PlayerTouchDeviceTest {
    @Test fun slowCaptureFallbackPreservesPlaybackAndFrames() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.cacheDir, "fallback.mkv")
        instrumentation.context.assets.open("playback/fixture.mkv").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var video: VideoSurface
            lateinit var texture: LightingTexture
            lateinit var player: NativePlayer
            scenario.onActivity { activity ->
                video = VideoSurface(activity)
                texture = LightingTexture(video)
                activity.setContentView(FrameLayout(activity).apply {
                    addView(video)
                    addView(texture.view)
                })
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                player = NativePlayer(activity, video, send = {}, onActiveChanged = {},
                    textureProvider = { texture.select(HyperHdrSettings(true, "192.168.1.1", true)) })
                player.handle(PlayerCommand.Load(Uri.fromFile(file).toString()))
                player.handle(PlayerCommand.Play)
            }
            fun framesAfter(position: Long, frames: Int): VideoProgress = runBlocking {
                withTimeout(12_000) {
                    var value: VideoProgress? = null
                    do {
                        delay(100)
                        scenario.onActivity { value = player.videoProgress() }
                    } while ((value?.positionMs ?: 0) <= position || (value?.renderedFrames ?: 0) <= frames)
                    requireNotNull(value)
                }
            }
            try {
                val before = framesAfter(400, 2)
                scenario.onActivity {
                    assertTrue(texture.view.isShown)
                    player.useDirectSurface()
                    player.useDirectSurface()
                    assertEquals(View.GONE, texture.view.visibility)
                    assertTrue(video.isShown)
                }
                framesAfter(before.positionMs + 500, before.renderedFrames + 2)
                lateinit var clock: () -> NativeFrame?
                scenario.onActivity {
                    assertTrue(video.holder.surface.isValid)
                    clock = player.frameClock()
                }
                val sample = createBitmap(HDR_WIDTH, HDR_HEIGHT)
                val gate = VideoSampleGate()
                runBlocking {
                    withTimeout(5_000) {
                        var copies = 0
                        while (copies < 3) {
                            val wait = gate.next(clock(), System.nanoTime())
                            if (wait != null) {
                                delay(wait)
                                if (copyVideoSample(video, sample)) copies++
                            }
                            delay(100)
                        }
                    }
                }
                framesAfter(before.positionMs + 700, before.renderedFrames + 4)
            } finally {
                scenario.onActivity { player.release() }
            }
        }
    }

    @Test fun textureSamplesOnlyVideoAndSwitchesBackToSurface() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var video: VideoSurface
            lateinit var texture: LightingTexture
            val settings = HyperHdrSettings(true, "192.168.1.1", true)
            scenario.onActivity { activity ->
                video = VideoSurface(activity)
                texture = LightingTexture(video)
                activity.setContentView(FrameLayout(activity).apply {
                    addView(video)
                    addView(texture.view)
                    addView(View(activity).apply { setBackgroundColor(Color.RED) })
                })
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { assertTrue(texture.select(settings) === texture.view) }
            val bitmap = createBitmap(HDR_WIDTH, HDR_HEIGHT)
            runBlocking {
                withTimeout(8000) {
                    while (true) {
                        var drawn = false
                        scenario.onActivity {
                            if (texture.view.isAvailable) texture.view.lockCanvas()?.let { canvas ->
                                try { canvas.drawColor(Color.BLUE) } finally { texture.view.unlockCanvasAndPost(canvas) }
                                drawn = true
                            }
                        }
                        delay(50)
                        if (drawn && copyTextureSample(texture.view, bitmap) &&
                            bitmap.getPixel(HDR_WIDTH / 2, HDR_HEIGHT / 2) == Color.BLUE) break
                    }
                }
            }
            scenario.onActivity {
                assertTrue(texture.select(settings.copy(enabled = false)) == null)
                assertEquals(View.VISIBLE, video.visibility)
                assertEquals(View.GONE, texture.view.visibility)
                texture.hideOutput()
                assertEquals(View.GONE, video.visibility)
            }
            assertTrue(runBlocking { !copyTextureSample(texture.view, bitmap) })
        }
    }

    @Test fun lightingSamplesOnlyVideoBehindControls() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var video: VideoSurface
            scenario.onActivity { activity ->
                video = VideoSurface(activity)
                activity.setContentView(FrameLayout(activity).apply {
                    addView(video)
                    addView(View(activity).apply { setBackgroundColor(0xCCFF0000.toInt()) })
                })
            }
            val bitmap = createBitmap(HDR_WIDTH, HDR_HEIGHT)
            runBlocking {
                withTimeout(8000) {
                    while (!video.holder.surface.isValid) delay(50)
                    val canvas = checkNotNull(video.holder.lockCanvas())
                    try {
                        canvas.drawColor(Color.BLUE)
                    } finally {
                        video.holder.unlockCanvasAndPost(canvas)
                    }
                    while (!copyVideoSample(video, bitmap)) delay(50)
                }
            }
            assertEquals(Color.BLUE, bitmap.getPixel(HDR_WIDTH / 2, HDR_HEIGHT / 2))
            scenario.onActivity { video.visibility = View.GONE }
            assertTrue(runBlocking { !copyVideoSample(video, bitmap) })
        }
    }

    @Test fun transparentTvOverlayKeepsRemoteFocusWithoutAWindowHighlight() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var showcase: Showcase
            scenario.onActivity { activity ->
                val events = object : Showcase.Events {
                    override fun onMessage(message: ShowcaseMessage) = Unit
                    override fun onLoadFailed() = Unit
                    override fun onRoute(route: String) = Unit
                    override fun onTouchReady(source: Showcase) = Unit
                    override fun onPageStarted() = Unit
                    override fun onRenderProcessGone() = Unit
                }
                showcase = Showcase(activity, "https://example.invalid", "test", org.json.JSONObject(), events, tv = true)
                activity.setContentView(showcase.view)
                showcase.setTransparent(true)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                val browser = showcase.view
                try {
                    assertTrue(browser.requestFocus())
                    assertTrue(browser.hasFocus())
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        assertEquals(false, browser.defaultFocusHighlightEnabled)
                    }
                } finally {
                    (browser.parent as android.view.ViewGroup).removeView(browser)
                    showcase.destroy()
                }
            }
        }
    }

    @Test fun adjustmentsOnlyStartOnEmptyVideo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val script = context.assets.open("player.js").bufferedReader().use { it.readText() }
        val page = """
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              body { margin: 0 }
              .player, .osd { position: absolute; inset: 0 }
              .timeline { position: absolute; bottom: 0; width: 100%; height: 25% }
              .tt-transport { display: none }
            </style>
            <div id="app"><main class="player"><video class="player__video"></video>
              <div class="osd osd--visible"><button class="timeline"></button></div>
            </main></div>
            <script>$script</script>
        """.trimIndent()
        val ready = CountDownLatch(1)
        val results = LinkedBlockingQueue<Boolean>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var browser: WebView
            lateinit var controls: PlayerAdjustments
            scenario.onActivity { activity ->
                val root = FrameLayout(activity).apply { setPadding(48, 96, 32, 96) }
                browser = WebView(activity).apply {
                    settings.configureServerPage()
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) = ready.countDown()
                    }
                }
                root.addView(browser, -1, -1)
                activity.setContentView(root)
                controls = PlayerAdjustments(activity, root)
                browser.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
            try {
                assertTrue(ready.await(30, TimeUnit.SECONDS))
                fun check(fraction: Float, expected: Boolean) {
                    scenario.onActivity {
                        val offset = IntArray(2)
                        browser.getLocationInWindow(offset)
                        controls.checkVideoPoint(browser, offset[0] + browser.width * .7f,
                            offset[1] + browser.height * fraction) { results.add(it) }
                    }
                    assertEquals(expected, results.poll(10, TimeUnit.SECONDS))
                }
                check(.45f, true)
                check(.9f, false)
                scenario.onActivity {
                    browser.evaluateJavascript(
                        "document.querySelector('#app').insertAdjacentHTML('beforeend','<div role=dialog></div>')",
                        null,
                    )
                }
                check(.45f, false)
            } finally {
                scenario.onActivity {
                    (browser.parent as FrameLayout).removeView(browser)
                    browser.destroy()
                }
            }
        }
    }
}
