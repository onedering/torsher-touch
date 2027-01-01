package app.torsher.androidtv

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import android.widget.Toast
import org.json.JSONObject

private const val HOME_RENDERED =
    "['', '#', '#/'].includes(location.hash.split('?')[0]) && !!document.querySelector('main.home .rail')"

class TouchTvActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) =
        super.attachBaseContext(TouchLanguage.wrap(newBase))

    private val store by lazy { ServerStore(this) }

    // Декодеры и выход звука за время работы не меняются: профиль собираем раз
    private val profile by lazy { deviceProfile(this) }
    private val screen = mutableStateOf<ShellScreen>(ShellScreen.Address(""))

    private lateinit var root: FrameLayout
    private lateinit var shell: ComposeView
    private lateinit var player: NativePlayer
    private lateinit var lighting: HyperHdrSync
    private var showcase: Showcase? = null
    private var catalog by mutableStateOf<NativeCatalog?>(null)
    private val navigation = TvNavigation()
    private val layer get() = navigation.current
    private var playing = false
    private var revision = 0L
    private val shelves by lazy { LauncherShelves(this) }
    private var launcherKey: String? = null
    private var syncJob: Job? = null
    private var launcherRemoval: Job? = null
    private var dialogOptions by mutableStateOf<TvOptions?>(null)

    private fun openOptions(api: NativeCatalog) {
        lifecycleScope.launch {
            val current = shelves.forProfile(api)
            if (catalog === api && navigation.menuOpen) dialogOptions = current
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launcherKey = LauncherShelves.key(intent)
        // Android resumes singleTask activities after delivering this intent.
    }

    private fun syncLauncher(save: TvOptions? = null) {
        val api = catalog ?: return
        val opened = showcase ?: return
        if (!opened.connected || opened.inPanel || (playing && launcherKey == null)) return
        if (save == null && !shelves.options().enabled && !shelves.pendingRemoval && launcherKey == null) return
        syncJob?.cancel()
        syncJob = lifecycleScope.launch {
            try {
                val key = launcherKey
                if (key != null && save == null) {
                    val route = shelves.resolve(api, key)
                    if (api !== catalog || opened !== showcase || key != launcherKey || opened.inPanel) return@launch
                    launcherKey = null
                    if (route != null) {
                        dialogOptions = null
                        useServer()
                        opened.view.evaluateJavascript("location.hash = " + JSONObject.quote(route), null)
                    } else Toast.makeText(this@TouchTvActivity, R.string.tv_missing_card, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (save != null) {
                    val ok = shelves.saveShelfOptions(api, save)
                    if (!ok) Toast.makeText(this@TouchTvActivity, R.string.tv_unavailable, Toast.LENGTH_LONG).show()
                } else {
                    delay(1200)
                    shelves.update(api)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is NativeCatalog.Failure && e.status in listOf(401, 403, 409)) shelves.clear()
                if (save != null || launcherKey != null)
                    Toast.makeText(this@TouchTvActivity, R.string.tv_unavailable, Toast.LENGTH_LONG).show()
                launcherKey = null
            }
        }
    }

    private fun withdrawLauncher() {
        syncJob?.cancel()
        launcherKey = null
        if (shelves.options().enabled || shelves.pendingRemoval) removeLauncherCards()
    }

    private fun removeLauncherCards(): Job = launcherRemoval?.takeIf { it.isActive }
        ?: lifecycleScope.launch { shelves.clear() }.also { launcherRemoval = it }

    // Ответ прежней проверки, которую отменили «Сменить адрес», игнорируется
    private var attempt = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        launcherKey = if (savedInstanceState == null) LauncherShelves.key(intent) else null
        if (shelves.pendingRemoval) removeLauncherCards()
        ArtworkCache.install(applicationContext)
        shell = ComposeView(this).apply { setContent { TvContent() } }
        // Видео рисуется под витриной: поверхность — нижний слой окна
        val surface = VideoSurface(this).apply { visibility = View.GONE }
        val texture = LightingTexture(surface)
        lighting = HyperHdrSync(surface, lifecycleScope, texture.view, { player })
        player = NativePlayer(
            this,
            surface,
            send = { showcase?.send(it) },
            textureProvider = { texture.select(HyperHdrSettings.load(this)) },
            onPlaybackChanged = lighting::playback,
            holdForRebuffer = true,
            onActiveChanged = { active ->
                playing = active
                if (active) showLayer(TvLayer.SHOWCASE) else catalog?.invalidateRows()
                if (active && launcherKey == null) syncJob?.cancel()
                if (!active) {
                    texture.hideOutput()
                    syncLauncher()
                }
                // Поля вокруг кадра — чёрные, как фон плеера витрины
                root.setBackgroundColor(if (active) Color.BLACK else Color.TRANSPARENT)
                showcase?.setTransparent(active)
            },
        )
        root = FrameLayout(this).apply {
            addView(surface)
            addView(texture.view)
            addView(shell, MATCH_PARENT, MATCH_PARENT)
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, back)

        val webView = WebViewCompat.getCurrentWebViewPackage(this)?.versionName
        if (isWebViewOutdated(webView)) screen.value = ShellScreen.Outdated(webView.orEmpty())
        else start()
    }

    @Composable
    private fun TvContent() {
        val api = catalog
        if (api == null) {
            val current = screen.value
            ShellApp(current, ::connect, { showAddress() }, ::start)
            if (current is ShellScreen.Address) {
                val focus = LocalFocusManager.current
                LaunchedEffect(current.input) { focus.moveFocus(FocusDirection.Next) }
            }
            return
        }
        key(api) {
            val state = rememberSaveableStateHolder()
            val mix = remember { HomeMix(api) }
            val content = navigation.content
            if (content != TvLayer.SHOWCASE) {
                Column(Modifier.fillMaxSize().background(TvBackdrop).safeDrawingPadding()) {
                    TvTopTabs(content) { target ->
                        when {
                            target == TvLayer.SHOWCASE -> useServer()
                            target == TvLayer.MIX && content == TvLayer.MIX -> mix.shuffle("all")
                            target != layer -> showLayer(target)
                        }
                    }
                    state.SaveableStateProvider(content.name) {
                        if (content == TvLayer.MIX || content == TvLayer.PLAYER) {
                            TvHomeRows(api, mix, open = ::openTitle, fallback = ::useServer,
                                playerOnly = content == TvLayer.PLAYER)
                        } else {
                            TvPicker(api, open = ::openTitle, close = ::useServer)
                        }
                    }
                }
            }
            val initial = dialogOptions
            if (initial != null) {
                TvOptionsDialog(initial, close = { dialogOptions = null }) { next ->
                    dialogOptions = null
                    shelves.savePlayerOptions(next)
                    showcase?.view?.evaluateJavascript(next.script(), null)
                    if (next.canEditShelves && (next.resume != initial.resume || next.channel != initial.channel)) {
                        syncLauncher(next)
                    }
                }
            } else if (navigation.menuOpen) {
                // A separate window keeps D-pad input in the sheet while the storefront stays visible.
                Dialog(onDismissRequest = ::dismissMenu, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
                        val event = it.nativeKeyEvent
                        if (event.keyCode != KeyEvent.KEYCODE_MENU) return@onPreviewKeyEvent false
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) dismissMenu()
                        true
                    }) {
                        TvHub(
                            onShowcase = ::useServer,
                            onCollections = { showLayer(TvLayer.MIX) },
                            onPick = { showLayer(TvLayer.PICKER) },
                            onPlayer = { showLayer(TvLayer.PLAYER) },
                            onExit = ::finish,
                            onAccounts = if (supportsAccounts()) ::switchAccount else null,
                            onTrailers = { showTrailerSettings() },
                            onPrivacy = { showPrivacyNotice() },
                            onLanguage = { showLanguagePicker() },
                            onLighting = { showHyperHdrSettings() },
                            onOptions = { openOptions(api) },
                            onUpdate = { startActivity(Intent(this@TouchTvActivity, TouchUpdateActivity::class.java)) },
                        )
                    }
                }
            }
        }
    }

    override fun onPause() {
        lighting.foreground(false)
        super.onPause()
        player.pauseForBackground()
        showcase?.pause()
        // WebView пишет cookie на диск лениво: без этого сессия устройства
        // теряется, если систему выгрузит приложение из фона
        showcase?.cookies?.let(::flushSessionCookies)
    }

    override fun onResume() {
        super.onResume()
        lighting.foreground(true)
        showcase?.resume()
        player.resumeToForeground()
        if (launcherKey != null) syncLauncher()
    }

    override fun onDestroy() {
        closeShowcase()
        super.onDestroy()
    }

    /** Сохранённый адрес проверяем и открываем сразу */
    private fun start() {
        val saved = store.load()
        if (saved != null) selectAndConnect(saved, startup = true) else showAddress()
    }

    private fun switchAccount() {
        val saved = store.load() ?: return
        selectAndConnect(saved, startup = false)
    }

    private fun selectAndConnect(base: String, startup: Boolean) {
        val previousAccount = TouchAccounts(this, base).current.id
        selectAccount(base, startup) {
            if (shelves.onAccountSelected(base, previousAccount)) launcherKey = null
            closeShowcase()
            connect(base)
        }
    }

    private fun showAddress(input: String? = null, error: String? = null) {
        attempt++
        closeShowcase()
        screen.value = ShellScreen.Address(input ?: store.load()?.let(::displayAddress).orEmpty(), error, store.servers())
    }

    private fun connect(base: String) {
        val current = ++attempt
        screen.value = ShellScreen.Connecting(base)

        lifecycleScope.launch {
            // Withdraw the previous account's cards even if the server never answers.
            if (shelves.pendingRemoval) removeLauncherCards().join()
            if (current != attempt) return@launch
            val result = checkServer(base, reconnect = base == store.load())
            if (current != attempt) return@launch

            if (result == CheckResult.Ok) {
                if (store.load() != base) withdrawLauncher()
                store.save(base)
                openShowcase(base)
            } else {
                showAddress(displayAddress(base), errorText(result, base))
            }
        }
    }

    private fun errorText(result: CheckResult, base: String): String {
        val id = when (result) {
            CheckResult.Timeout -> R.string.shell_errors_timeout
            CheckResult.NotTorsher -> R.string.shell_errors_not_torsher
            else -> R.string.shell_errors_unreachable
        }
        return getString(id, displayAddress(base))
    }

    private fun catalogFor(base: String, opened: Showcase) = NativeCatalog(
        base, languageOverride = TouchLanguage.selected(this).metadata, cookieFor = opened.cookies::getCookie
    )

    private fun openShowcase(base: String) {
        navigation.reset()
        val opened = Showcase(this, base, BuildConfig.VERSION_NAME, profile, ShowcaseEvents(base), tv = true)
        catalog = catalogFor(base, opened)
        showcase = opened
        root.addView(opened.view, MATCH_PARENT, MATCH_PARENT)
        shell.visibility = View.GONE
        opened.load()
    }

    private fun closeShowcase() {
        val opened = showcase ?: return
        syncJob?.cancel()
        dialogOptions = null
        revision++
        navigation.reset()
        catalog?.clear()
        catalog = null
        showcase = null
        player.release()
        keepScreenOn(false)
        root.removeView(opened.view)
        opened.destroy()
        shell.visibility = View.VISIBLE
    }

    private fun showLayer(next: TvLayer) {
        val opened = showcase ?: return
        if (next != TvLayer.SHOWCASE && (playing || !opened.connected || opened.inPanel)) return
        navigation.show(next)
        renderLayer(opened)
    }

    private fun renderLayer(opened: Showcase) {
        revision++
        shell.visibility = if (layer == TvLayer.SHOWCASE) View.GONE else View.VISIBLE
        opened.view.visibility = if (navigation.content == TvLayer.SHOWCASE) View.VISIBLE else View.INVISIBLE
        if (layer == TvLayer.SHOWCASE) opened.view.requestFocus()
    }

    private fun dismissMenu() {
        if (navigation.menuOpen) showLayer(navigation.content)
    }

    private fun useServer() {
        navigation.reset()
        showcase?.let(::renderLayer)
    }

    // Only a title opened from Touch can restore its shelf. On launch the server owns Home.
    private fun restoreAfterTitle() {
        val opened = showcase ?: return
        val target = navigation.returnTo ?: return
        val ticket = revision
        fun valid() = showcase === opened && ticket == revision && !playing && !isFinishing &&
            opened.connected && !opened.inPanel && layer == TvLayer.SHOWCASE && navigation.returnTo == target
        fun checkHome(attempt: Int) {
            if (!valid()) return
            opened.view.evaluateJavascript(HOME_RENDERED) { home ->
                if (!valid()) return@evaluateJavascript
                if (home == "true") {
                    navigation.resume(target)
                    renderLayer(opened)
                } else if (attempt < 20) {
                    opened.view.postDelayed({ checkHome(attempt + 1) }, 400L)
                }
            }
        }
        val route = opened.view.url?.substringAfter('#', "")?.substringBefore('?')
        if (route == "" || route == "/") checkHome(0)
    }

    // Back is also unhandled on the pairing and profile screens. Only the server's
    // rendered Home may open the menu. Ignore a late reply after navigation.
    private fun requestHub(exitIfUnavailable: Boolean, target: TvLayer = TvLayer.HUB) {
        val opened = showcase ?: return
        if (playing || layer != TvLayer.SHOWCASE) return
        val route = opened.view.url?.substringAfter('#', "")?.substringBefore('?')
        if (target == TvLayer.HUB && !exitIfUnavailable && supportsAccounts() &&
            (route == "/connect" || route == "/profiles" || route?.startsWith("/guest/") == true)) {
            switchAccount()
            return
        }
        if (!opened.connected || opened.inPanel) {
            if (exitIfUnavailable) finish()
            return
        }
        val ticket = ++revision
        opened.view.evaluateJavascript(HOME_RENDERED) { home ->
            if (showcase !== opened || ticket != revision || playing || isFinishing) return@evaluateJavascript
            if (home == "true") showLayer(target)
            else if (exitIfUnavailable) finish()
        }
    }

    private fun openTitle(id: String) {
        val opened = showcase ?: return
        if ((layer != TvLayer.PICKER && layer != TvLayer.MIX && layer != TvLayer.PLAYER) ||
            playing || !opened.connected || opened.inPanel || id.isBlank()) return
        navigation.openTitle()
        val route = JSONObject.quote("/title/" + Uri.encode(id, ":"))
        renderLayer(opened)
        opened.view.evaluateJavascript("location.hash = $route", null)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_MENU || playing || showcase == null) {
            return super.onKeyDown(keyCode, event)
        }
        if (event.repeatCount == 0) {
            when (layer) {
                TvLayer.SHOWCASE -> if (showcase?.openTrailer() != true) requestHub(exitIfUnavailable = false)
                TvLayer.HUB -> dismissMenu()
                TvLayer.MIX, TvLayer.PICKER, TvLayer.PLAYER -> showLayer(TvLayer.HUB)
            }
        }
        return true
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private inner class ShowcaseEvents(private val base: String) : Showcase.Events {
        override fun onMessage(message: ShowcaseMessage) {
            when (message) {
                ShowcaseMessage.Ready -> {
                    restoreAfterTitle()
                    syncLauncher()
                }
                ShowcaseMessage.NetworkOnline -> Unit
                ShowcaseMessage.BackUnhandled -> requestHub(exitIfUnavailable = true)
                ShowcaseMessage.PlayerMenu -> Unit
                ShowcaseMessage.TvShortcut.PICKER -> requestHub(false, TvLayer.PICKER)
                ShowcaseMessage.TvShortcut.PLAYER -> requestHub(false, TvLayer.PLAYER)
                ShowcaseMessage.ChangeServer -> showAddress()
                is ShowcaseMessage.KeepScreenOn -> keepScreenOn(message.on)
                is ShowcaseMessage.Player -> player.handle(message.command)
            }
        }

        override fun onTouchReady(source: Showcase) {
            if (source === showcase) source.view.evaluateJavascript(shelves.options().script(), null)
        }

        override fun onRoute(route: String) {
            revision++
            val path = route.substringBefore('?')
            val home = path == "/" || path.isEmpty()
            if (home || path == "/about") {
                showcase?.view?.evaluateJavascript("window.dispatchEvent(new Event('tt-tv-route'))", null)
            }
            if (home) {
                restoreAfterTitle()
                syncLauncher()
                return
            }
            if (layer != TvLayer.SHOWCASE) showLayer(TvLayer.SHOWCASE)
            if (path == "/profiles" || path == "/connect" || path.startsWith("/guest/")) {
                withdrawLauncher()
                resetCatalog()
            }
        }

        private fun resetCatalog() {
            navigation.reset()
            catalog?.clear()
            val opened = showcase ?: return
            catalog = catalogFor(base, opened)
        }

        override fun onPageStarted() {
            showLayer(TvLayer.SHOWCASE)
            resetCatalog()
            player.release()
        }

        // Система убила рендер WebView (обычно нехватка памяти на слабой
        // приставке): витрина открывается заново с проверкой сервера
        override fun onRenderProcessGone() {
            closeShowcase()
            connect(base)
        }

        override fun onLoadFailed() {
            showAddress(displayAddress(base), errorText(CheckResult.Unreachable, base))
        }
    }

    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val opened = showcase
            when {
                layer == TvLayer.PICKER || layer == TvLayer.MIX || layer == TvLayer.PLAYER -> useServer()
                layer == TvLayer.HUB -> dismissMenu()
                opened != null -> if (!opened.back()) finish()
                // Back на экране подключения возвращает к адресу, как на webOS
                screen.value is ShellScreen.Connecting -> showAddress()
                else -> finish()
            }
        }
    }
}
