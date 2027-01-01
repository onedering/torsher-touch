package app.torsher.androidtv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

internal enum class TvLayer(val label: Int, val section: String? = null) {
    MIX(R.string.tv_home, "all"), MOVIES(R.string.nav_movies, "movies"),
    SERIES(R.string.nav_series, "series"), PICKER(R.string.pick_heading),
    MINE(R.string.touch_mine), SEARCH(R.string.touch_search), HUB(R.string.nav_settings),
    LIBRARY(R.string.touch_library, "library"), PLAYER(R.string.nav_player),
    SHOWCASE(R.string.tv_showcase),
}

internal class TvNavigation {
    var content by mutableStateOf(TvLayer.MIX)
        private set
    var menuOpen by mutableStateOf(false)
        private set
    val current get() = if (menuOpen) TvLayer.HUB else content
    var title by mutableStateOf<String?>(null)
        private set
    var returnTo: TvLayer? = null
        private set
    private val history = mutableListOf<TvLayer>()

    fun show(next: TvLayer) {
        menuOpen = next == TvLayer.HUB
        if (menuOpen) return
        if (next != content && next != TvLayer.SHOWCASE) {
            title = null
            val previous = returnTo ?: content
            returnTo = null
            history.remove(next)
            if (next == TvLayer.MIX) history.clear()
            else if (previous != TvLayer.SHOWCASE && previous != next) {
                history.remove(previous)
                history.add(previous)
            }
        }
        content = next
    }

    fun openTitle(id: String) {
        if (titleKey.matches(id)) title = id
    }

    fun openServer() {
        if (content != TvLayer.SHOWCASE) returnTo = content
        show(TvLayer.SHOWCASE)
    }

    fun reset() {
        returnTo = null
        history.clear()
        title = null
        menuOpen = false
        content = TvLayer.MIX
    }

    fun resume() {
        if (content != TvLayer.SHOWCASE) return
        content = returnTo ?: TvLayer.MIX
        returnTo = null
        menuOpen = false
    }

    fun back(): Boolean {
        when {
            menuOpen -> menuOpen = false
            title != null -> title = null
            history.isNotEmpty() -> content = history.removeAt(history.lastIndex)
            content != TvLayer.MIX -> reset()
            else -> return false
        }
        return true
    }
}

private val mainTabs = listOf(TvLayer.MIX, TvLayer.MOVIES, TvLayer.SERIES, TvLayer.PICKER,
    TvLayer.MINE, TvLayer.SEARCH, TvLayer.HUB)

@Composable
internal fun TvTopTabs(active: TvLayer, profileName: String = "", select: (TvLayer) -> Unit) {
    val first = remember { FocusRequester() }
    val current = if (active == TvLayer.LIBRARY) TvLayer.MINE else active
    val tabs = if (current == TvLayer.PLAYER) mainTabs + TvLayer.PLAYER else mainTabs
    LaunchedEffect(current) {
        if (current in tabs && current != TvLayer.PICKER) first.requestFocus()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = TvGutter).height(48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.brand_mark), null, Modifier.size(26.dp))
        Label("Torsher Touch", 17, Modifier.padding(start = 4.dp, end = 24.dp), bold = true, lines = 1)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup()
            .focusRestorer().focusGroup(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (page in tabs) {
                var focused by remember(page) { mutableStateOf(false) }
                val chosen = current == page
                val modifier = if (chosen) Modifier.focusRequester(first) else Modifier
                val label = stringResource(page.label)
                val color = if (focused) Palette.accentInk else Palette.text
                Box(modifier.onFocusChanged { focused = it.isFocused }
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (focused) Palette.accentFill else Color.Transparent)
                    .selectable(selected = chosen, role = Role.Tab) { select(page) }
                    .height(36.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    if (page == TvLayer.HUB && profileName.isNotBlank()) {
                        val initial = profileName.trim().let { it.substring(0, Character.offsetByCodePoints(it, 0, 1)) }
                        Box(Modifier.size(28.dp).border(1.5.dp, color, CircleShape)
                            .clearAndSetSemantics { contentDescription = "$label · $profileName" },
                            contentAlignment = Alignment.Center) {
                            Label(initial.uppercase(), 14, color = color, bold = true, lines = 1)
                        }
                    } else if (page == TvLayer.SEARCH || page == TvLayer.HUB) {
                        val icon = if (page == TvLayer.SEARCH) R.drawable.nav_search else R.drawable.nav_settings
                        Image(painterResource(icon), label, Modifier.size(21.dp), colorFilter = ColorFilter.tint(color))
                    } else {
                        Label(label, 15, bold = true, lines = 1, color = color)
                    }
                    if (chosen && !focused) {
                        Box(Modifier.align(Alignment.BottomCenter).height(3.dp).width(28.dp)
                            .background(Gold, RoundedCornerShape(2.dp)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvHub(onShowcase: () -> Unit, onCollections: () -> Unit, onPick: () -> Unit, onPlayer: () -> Unit,
                   onExit: () -> Unit, onTrailers: () -> Unit, onPrivacy: () -> Unit,
                   onAccounts: (() -> Unit)?, onLanguage: () -> Unit, onLighting: () -> Unit,
                   onUpdate: () -> Unit, onOptions: () -> Unit, onProfiles: (() -> Unit)? = null) {
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.fillMaxHeight().fillMaxWidth(.396f).background(Palette.surface)
                .padding(start = 28.dp, end = 44.dp, top = 26.dp),
        ) {
            Label("Torsher Touch TV", 20, Modifier.padding(bottom = 14.dp), bold = true)
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TvOption(R.string.pick_heading, onPick, Modifier.focusRequester(first))
                TvOption(R.string.tv_home, onCollections)
                TvOption(R.string.nav_player, onPlayer)
                TvOption(R.string.tv_showcase, onShowcase)
                Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(Palette.glass))
                if (onAccounts != null) TvOption(R.string.account_switch, onAccounts)
                TvOption(R.string.touch_language, onLanguage)
                TvOption(R.string.tv_hyperhdr, onLighting)
                TvOption(R.string.touch_update_title, onUpdate)
                TvOption(R.string.tv_options, onOptions)
                TvOption(R.string.touch_trailers, onTrailers)
                TvOption(R.string.tv_privacy, onPrivacy)
                if (onProfiles != null) TvOption(R.string.nav_switch, onProfiles)
                TvOption(R.string.tv_exit, onExit)
            }
        }
    }
    LaunchedEffect(first) { first.requestFocus() }
}

@Composable
private fun TvOption(label: Int, action: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.02f else 1f, tween(EnterMillis), label = "row")
    Box(
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Palette.focus else Color.Transparent)
            .clickable(role = Role.Button, onClick = action)
            .heightIn(min = 42.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Label(stringResource(label), 16, bold = true, color = if (focused) TvBackdrop else Palette.text)
    }
}
