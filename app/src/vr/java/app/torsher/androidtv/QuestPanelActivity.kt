package app.torsher.androidtv

import android.content.Intent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import java.lang.ref.WeakReference

class QuestPanelActivity : MainActivity() {
    internal override val headset = QuestHeadset(this)
    override fun onPostResume() {
        super.onPostResume()
        headset.tryAutoEntry()
    }
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) headset.interaction()
        return super.dispatchTouchEvent(ev)
    }
}

internal class QuestHeadset(private val panel: QuestPanelActivity) : Headset {
    companion object {
        // A killed process has no media session to resume. Never recreate the user or copy cookies.
        private var pending = WeakReference<QuestHeadset>(null)
        fun take(): QuestHeadset? = pending.get()?.also { pending.clear() }
    }

    private var route by mutableStateOf("/")
    private var size by mutableIntStateOf(100)
    private var interactionCount by mutableIntStateOf(0)
    fun interaction() { if (active) interactionCount++ }
    private var visible = false
    private var aspect = 16f / 9f
    private var cinema: CinemaActivity? = null
    private val overrides by lazy { VrOverrides(panel) }
    private var server = ""
    private var account = ""
    private var key: String? = null
    private var generation = 0L
    private var sourceView: android.webkit.WebView? = null
    private var filename = ""
    private var librarySelection: VrCatalogFile? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var stereoMode = -1
    private var metadataProjection: VrProjection? = null
    private var selected by mutableStateOf(VrFormat())
    private var detected by mutableStateOf(VrFormat())
    private var canStereo by mutableStateOf(false)
    private var canPanorama by mutableStateOf(false)
    private var canCurve by mutableStateOf(false)
    private var canFlip by mutableStateOf(false)
    private var surfaceFlip by mutableStateOf(false)
    private var manual = false
    private var entry = VrAutoEntry()
    private var resolvingFile = false
    private var shelf by mutableStateOf(false)
    private var active by mutableStateOf(false)
    private var immersive by mutableStateOf(false)
    private var layer: FrameLayout? = null
    private var original: ViewGroup? = null
    private var tools: ComposeView? = null
    private var browser: ComposeView? = null
    private var pendingTitle: (() -> Unit)? = null
    override val presenting get() = cinema != null || pending.get() === this

    override fun navigation(select: (TouchAction) -> Unit) =
        ComposeView(panel).apply { setContent { VrPanel(route, select) } }

    override fun highlight(route: String) { this.route = route }

    override fun bind(layer: FrameLayout, catalog: NativeCatalog, open: (String) -> Unit) {
        server = catalog.base
        account = TouchAccounts(panel, server).current.id
        this.layer = layer
        original = layer.parent as ViewGroup
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        tools = ComposeView(panel).apply {
            setContent {
                if (active && !shelf) VrCinemaControls(
                    immersive = immersive, scalePercent = size, canShrink = size > 65,
                    canEnlarge = size < 145, onEnter = ::enter, onShrink = { resize(-10) },
                    onEnlarge = { resize(10) }, onRecenter = { configure(true) },
                    onBrowse = { browse(true) }, onExit = { cinema?.leave() }, interactionCount = interactionCount,
                    format = selected, detected = detected, canStereo = canStereo,
                    canPanorama = canPanorama, canCurve = canCurve, canFlip = canFlip, onFormat = ::choose,
                    surfaceFlip = surfaceFlip, onSurfaceFlip = {
                        surfaceFlip = !surfaceFlip
                        overrides.setSurfaceFlip(surfaceFlip)
                    },
                )
            }
            layer.addView(this, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.END).apply {
                topMargin = (68 * resources.displayMetrics.density).toInt()
            })
        }
        browser = ComposeView(panel).apply {
            setContent {
                if (active && shelf) CinemaShelf(catalog, { browse(false) }) { id ->
                    browse(false)
                    val current = cinema
                    if (current == null) open(id) else {
                        pendingTitle = { open(id) }
                        current.leave()
                    }
                }
            }
            layer.addView(this, FrameLayout.LayoutParams(wrap, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        }
    }

    private fun browse(show: Boolean) {
        shelf = show
        configure()
    }

    override fun consumeBack(): Boolean {
        if (!shelf) return false
        browse(false)
        return true
    }

    private fun resize(delta: Int) {
        size = (size + delta).coerceIn(65,145)
        configure()
    }

    private fun enter() {
        if (presenting || !active) return
        entry.opened()
        pending = WeakReference(this)
        try {
            panel.startActivity(Intent(panel, CinemaActivity::class.java))
        } catch (_: android.content.ActivityNotFoundException) {
            pending.clear()
            unavailable()
        }
    }

    fun unavailable() {
        android.widget.Toast.makeText(panel, R.string.vr_unavailable, android.widget.Toast.LENGTH_LONG).show()
    }

    fun attach(activity: CinemaActivity, view: FrameLayout): Boolean {
        val controls = layer ?: return false
        if (!active || panel.isDestroyed || cinema != null) return false
        canStereo = false
        canPanorama = false
        canCurve = false
        canFlip = false
        cinema = activity
        original?.removeView(controls)
        view.addView(controls)
        immersive = true
        return true
    }

    fun output(surface: android.view.Surface?) {
        panel.player.setImmersiveVideoSurface(surface)
        configure()
    }

    fun detach(activity: CinemaActivity) {
        if (cinema !== activity) return
        output(null)
        cinema = null
        immersive = false
        shelf = false
        layer?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            if (!panel.isDestroyed) original?.addView(it)
        }
        val next = pendingTitle
        pendingTitle = null
        if (active && !panel.isDestroyed && !panel.isFinishing) next?.invoke()
    }

    private fun configure(recenter: Boolean = false) {
        val format = selected.resolve(detected).supported(canStereo, canPanorama, canCurve, canFlip)
        cinema?.adjust(aspect, size / 100f, recenter, visible, format, frameWidth, frameHeight, shelf, surfaceFlip)
    }

    fun capabilities(stereo: Boolean, panorama: Boolean, curve: Boolean, flip: Boolean, defaultFlip: Boolean) {
        canStereo = stereo
        canPanorama = panorama
        canCurve = curve
        canFlip = flip
        surfaceFlip = flip && overrides.surfaceFlip(defaultFlip)
        configure()
    }

    private fun choose(format: VrFormat) {
        manual = true
        selected = format
        overrides.write(key, format)
        configure()
    }

    override fun beginSource(web: android.webkit.WebView?, fileName: String, catalogFile: VrCatalogFile?) {
        generation++
        entry = VrAutoEntry().also { if (presenting) it.opened() }
        resolvingFile = web != null
        manual = false
        sourceView = web
        filename = fileName.takeLast(512)
        librarySelection = catalogFile
        frameWidth = 0
        frameHeight = 0
        stereoMode = -1
        metadataProjection = null
        key = null
        selected = VrFormat()
        detected = VrFormat()
    }

    override fun videoFormat(width: Int, height: Int, stereoMode: Int, projectionData: ByteArray?) {
        frameWidth = width
        frameHeight = height
        this.stereoMode = stereoMode
        metadataProjection = vrProjectionHint(projectionData)
        updateDetection()
        val web = sourceView ?: return
        sourceView = null
        readSource(web, generation, 0)
    }

    private fun readSource(web: android.webkit.WebView, current: Long, attempt: Int) {
        if (current != generation || !active || panel.isDestroyed) return
        // The player heading can arrive after the first video format on opaque HLS routes.
        web.evaluateJavascript(
            """[location.hash.slice(1).split('?')[0].slice(0,256),
               (document.querySelector('.player .osd__file')?.textContent || '').trim().slice(-512)]"""
        ) { result ->
            if (current != generation || !active) return@evaluateJavascript
            resolvingFile = false
            val info = runCatching { org.json.JSONArray(result) }.getOrNull() ?: org.json.JSONArray()
            val path = info.optString(0)
            val resolved = vrMediaKey(server, account, path)
            if (key != null && resolved != key) return@evaluateJavascript
            if (resolved != null && key == null) {
                key = resolved
                if (manual) overrides.write(key, selected) else selected = overrides.read(key)
            }
            // Home-video captions can be descriptive titles. Use the original
            // filename only when the actual player route still matches the card.
            val label = librarySelection?.takeIf { it.path == path }?.name ?: info.optString(1)
            filename = vrPlaybackName(filename, label)
            updateDetection()
            if (!manual && !presenting && label.isBlank() && attempt < 3 &&
                detected.projection == VrProjection.Flat && detected.stereo == VrStereo.Mono) {
                web.postDelayed({ readSource(web, current, attempt + 1) }, 250L shl attempt)
            } else {
                librarySelection = null
            }
        }
    }

    private fun updateDetection() {
        detected = detectVrFormat(filename, stereoMode, frameWidth, frameHeight, metadataProjection).forHeadset()
        configure()
        tryAutoEntry()
    }

    fun tryAutoEntry() {
        if (resolvingFile || !active || presenting || panel.isFinishing || panel.isDestroyed) return
        val foreground = panel.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        if (entry.claim(selected.resolve(detected), foreground)) enter()
    }

    override fun frameVisible(visible: Boolean) { this.visible = visible; configure() }
    override fun aspectChanged(aspect: Float?) { this.aspect = aspect ?: (16f/9f); configure() }

    override fun videoChanged(active: Boolean) {
        this.active = active
        if (!active) {
            generation++
            sourceView = null
            librarySelection = null
            key = null
            if (pending.get() === this) pending.clear()
            shelf = false
            cinema?.leave()
        }
    }

    fun background() { panel.player.pauseForBackground() }
    fun foreground() { panel.player.resumeToForeground() }
    fun scaleChanged(value: Float) { size = Math.round(value * 100).coerceIn(65,145) }

    override fun unbind() {
        videoChanged(false)
        pendingTitle = null
        cinema?.let { detach(it) }
        layer?.apply { removeView(tools); removeView(browser) }
        tools = null
        browser = null
        layer = null
        original = null
    }
}
