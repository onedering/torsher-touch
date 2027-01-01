package app.torsher.androidtv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class TvLayer(val label: Int) {
    MIX(R.string.tv_collections), PICKER(R.string.pick_heading), PLAYER(R.string.nav_player),
    SHOWCASE(R.string.tv_showcase), HUB(R.string.nav_settings),
}

/** The server owns Home. Touch may resume a shelf only after opening a title from it. */
internal class TvNavigation {
    var content by mutableStateOf(TvLayer.SHOWCASE)
        private set
    var menuOpen by mutableStateOf(false)
        private set
    val current get() = if (menuOpen) TvLayer.HUB else content
    var returnTo: TvLayer? = null
        private set

    fun show(next: TvLayer) {
        menuOpen = next == TvLayer.HUB
        if (!menuOpen) content = next
    }

    fun openTitle() {
        check(content == TvLayer.MIX || content == TvLayer.PICKER || content == TvLayer.PLAYER)
        returnTo = content
        show(TvLayer.SHOWCASE)
    }

    fun reset() {
        returnTo = null
        show(TvLayer.SHOWCASE)
    }

    fun resume(target: TvLayer) {
        if (target != returnTo || current != TvLayer.SHOWCASE) return
        returnTo = null
        show(target)
    }
}

/** The server rail stays in the WebView. The switcher belongs to native pages. */
@Composable
internal fun TvTopTabs(active: TvLayer, select: (TvLayer) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(active) { if (active != TvLayer.PICKER) first.requestFocus() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = tvInset, vertical = 10.dp)
            .selectableGroup().focusRestorer().focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (page in TvLayer.entries) {
            var focused by remember { mutableStateOf(false) }
            val chosen = active == page
            val modifier = if (page == active) Modifier.focusRequester(first) else Modifier
            Box(
                modifier.onFocusChanged { focused = it.isFocused }
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (focused) Palette.focus else Color.Transparent)
                    .selectable(selected = chosen, role = Role.Tab) { select(page) }
                    .heightIn(min = 40.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Label(stringResource(page.label), 16, bold = true, lines = 1, color = when {
                    focused -> TvBackdrop
                    chosen -> Palette.accent
                    else -> Palette.text
                })
            }
        }
    }
}

@Composable
internal fun TvHub(onShowcase: () -> Unit, onCollections: () -> Unit, onPick: () -> Unit, onPlayer: () -> Unit,
                   onExit: () -> Unit, onTrailers: () -> Unit, onPrivacy: () -> Unit,
                   onAccounts: (() -> Unit)?, onLanguage: () -> Unit, onLighting: () -> Unit,
                   onUpdate: () -> Unit, onOptions: () -> Unit) {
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
                TvOption(R.string.tv_collections, onCollections)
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
