package app.torsher.androidtv

import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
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

    @Test fun timelineDragAndTapEachSendOneSeekClick() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val styles = listOf("mobile.css", "pixel.css").joinToString("\n") { asset(it) }
        val page = """
            <!doctype html>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              body { margin: 0 }
              .player, .osd { position: absolute; inset: 0 }
              .player { overflow: hidden }
              .player__video { width: 100%; height: 100% }
              .osd__bottom { position: absolute }
              .timeline { position: relative; display: block; padding: 0; border: 0 }
              .timeline__track, .timeline__marker { position: absolute; left: 0; top: 50%; width: 100% }
              .timeline__fill { position: absolute; inset: 0; transform-origin: left center }
              .timeline__thumb { position: absolute; top: 0 }
              $styles
            </style>
            <div id="app"><main class="player"><video class="player__video"></video>
              <div class="osd osd--visible"><div class="osd__bottom">
                <button class="timeline" type="button" data-focusable>
                  <span class="timeline__track">
                    <span class="timeline__fill timeline__fill--played" style="transform:scaleX(.25)"></span>
                  </span>
                  <span class="timeline__marker" style="transform:translateX(25%)">
                    <span class="timeline__thumb"></span>
                  </span>
                </button>
              </div></div>
            </main></div>
            <script>
              const player = document.querySelector('.player');
              const timeline = player.querySelector('button.timeline');
              const result = {clicks: [], pauses: 0, events: []};
              for (const type of ['pointerdown', 'pointerup', 'pointercancel']) {
                document.addEventListener(type, event => {
                  result.events.push([type,event.target.className,event.clientX,event.clientY]);
                }, true);
              }
              const video = player.querySelector('video');
              Object.defineProperties(video, {duration: {value: 120}, paused: {value: false}});

              // Mirror the stock timeline click and player pause entry points.
              timeline.addEventListener('click', event => {
                const bounds = timeline.getBoundingClientRect();
                result.clicks.push({detail: event.detail, fraction: (event.clientX - bounds.left) / bounds.width});
                if (!event.detail) result.pauses++;
              });
              player.addEventListener('click', event => {
                if (!event.target.closest('[data-focusable]')) result.pauses++;
              });
              window.addEventListener('keydown', event => {
                if (event.keyCode === 179) result.pauses++;
              });
            </script>
            <script>((ttText) => { ${asset("player.js")} })(${webLabels(context)});</script>
        """.trimIndent()

        withPlayerPage(page) { scenario, browser ->
            fun evaluate(script: String): JSONObject {
                val result = LinkedBlockingQueue<String>()
                scenario.onActivity { browser.evaluateJavascript(script) { result.add(it) } }
                return JSONObject(checkNotNull(result.poll(10, TimeUnit.SECONDS)))
            }

            val bounds = evaluate("""
                (() => {
                  const {left, top, width, height} = timeline.getBoundingClientRect();
                  // A translated full-width marker can enlarge innerWidth beyond the visible WebView.
                  const y = top + height / 2;
                  return {left, width, y, viewport: visualViewport.width,
                    reachable: timeline.contains(document.elementFromPoint(left + width / 4, y))};
                })()
            """.trimIndent())
            assertTrue(bounds.toString(), bounds.getBoolean("reachable"))
            val origin = IntArray(2)
            var scale = 0f
            scenario.onActivity {
                browser.getLocationOnScreen(origin)
                scale = browser.width / bounds.getDouble("viewport").toFloat()
            }
            val left = bounds.getDouble("left").toFloat()
            val width = bounds.getDouble("width").toFloat()
            val screenY = origin[1] + bounds.getDouble("y").toFloat() * scale

            fun gesture(start: Float, end: Float) {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val downTime = SystemClock.uptimeMillis()
                val finger = MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
                fun send(action: Int, fraction: Float) {
                    val point = MotionEvent.PointerCoords().apply {
                        x = origin[0] + (left + width * fraction) * scale
                        y = screenY
                        pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f
                        size = 1f
                    }
                    val event = MotionEvent.obtain(
                        downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(finger), arrayOf(point),
                        0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
                    )
                    try {
                        instrumentation.sendPointerSync(event)
                    } finally {
                        event.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN, start)
                if (start != end) {
                    // Give touch-up a different coordinate from the last move.
                    for (step in 1..4) {
                        SystemClock.sleep(24)
                        send(MotionEvent.ACTION_MOVE, start + (end - start) * step / 5)
                    }
                }
                SystemClock.sleep(24)
                send(MotionEvent.ACTION_UP, end)
                // Include any compatibility click emitted by WebView after touch-up.
                SystemClock.sleep(350)
            }

            fun checkClicks(vararg fractions: Double) {
                val result = evaluate("result")
                val clicks = result.getJSONArray("clicks")
                assertEquals(result.toString(), fractions.size, clicks.length())
                fractions.forEachIndexed { index, fraction ->
                    val click = clicks.getJSONObject(index)
                    assertTrue(click.toString(), click.getInt("detail") > 0)
                    assertEquals(fraction, click.getDouble("fraction"), .02)
                }
                assertEquals(result.toString(), 0, result.getInt("pauses"))
            }

            gesture(.25f, .8f)
            checkClicks(.8)
            gesture(.4f, .4f)
            checkClicks(.8, .4)
        }
    }

    @Test fun adjustmentsOnlyStartOnEmptyVideo() {
        val script = asset("player.js")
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
        val results = LinkedBlockingQueue<Boolean>()
        withPlayerPage(page) { scenario, browser ->
            lateinit var controls: PlayerAdjustments
            scenario.onActivity { activity ->
                controls = PlayerAdjustments(activity, browser.parent as FrameLayout)
            }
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
        }
    }

    private fun asset(name: String): String =
        InstrumentationRegistry.getInstrumentation().targetContext.assets.open(name).bufferedReader().use { it.readText() }

    private fun withPlayerPage(page: String, test: (ActivityScenario<ComponentActivity>, WebView) -> Unit) {
        val ready = CountDownLatch(1)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var browser: WebView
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
                browser.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
            try {
                assertTrue(ready.await(30, TimeUnit.SECONDS))
                test(scenario, browser)
            } finally {
                scenario.onActivity {
                    (browser.parent as FrameLayout).removeView(browser)
                    browser.destroy()
                }
            }
        }
    }
}
