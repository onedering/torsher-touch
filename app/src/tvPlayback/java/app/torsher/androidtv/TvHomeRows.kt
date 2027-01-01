package app.torsher.androidtv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal val TvGutter = 32.dp
private val cardGap = 9.dp
private val cardShape = RoundedCornerShape(8.dp)

private fun JSONObject.artwork(wide: Boolean): String {
    val fields = if (wide) listOf("image", "still", "backdrop", "poster")
        else listOf("poster", "image", "backdrop", "still")
    return fields.firstNotNullOfOrNull { valueOfField(it).ifBlank { null } }.orEmpty()
}

@Composable
internal fun TvHomeRows(
    api: NativeCatalog, mix: HomeMix, open: (String) -> Unit, fallback: () -> Unit,
    playerOnly: Boolean = false, section: String = "all",
    resume: (String) -> Unit = open, sessionExpired: (() -> Unit)? = null,
    onLoaded: (NativeCatalog.Viewer) -> Unit = {}, header: @Composable () -> Unit = {},
) {
    val round = if (playerOnly) 0 else mix.round(section)
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    var retry by remember(api, section) { mutableIntStateOf(0) }
    key(api, section, round, retry, configuration, playerOnly) {
        var rows by remember { mutableStateOf(emptyList<HomeShelfData>()) }
        var viewer by remember { mutableStateOf<NativeCatalog.Viewer?>(null) }
        var loading by remember { mutableStateOf(true) }
        var notice by remember { mutableIntStateOf(0) }
        var savedRow by rememberSaveable { mutableIntStateOf(0) }
        var savedId by rememberSaveable { mutableStateOf("") }
        var restoring by remember { mutableStateOf(!playerOnly) }
        var selected by remember { mutableStateOf<JSONObject?>(null) }
        val shelfState = rememberLazyListState()
        LaunchedEffect(Unit) {
            try {
                if (playerOnly) {
                    val home = api.home("all", fresh = retry > 0)
                    viewer = home.viewer
                    onLoaded(home.viewer)
                    rows = home.payload.homeShelves(resources).filter { it.kind == "continue" }
                } else {
                    notice = loadTvFeed(api, resources, mix, section, retry > 0, onViewer = {
                        viewer = it
                        onLoaded(it)
                    }) { rows = it }
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                rows = emptyList()
                selected = null
                notice = R.string.catalog_section_failed
                if (e is NativeCatalog.Failure && e.sessionChanged) {
                    if (viewer == null) sessionExpired?.invoke()
                    viewer = null
                }
            } finally {
                loading = false
            }
        }

        // Restoring by id also handles a changed order or a completed episode disappearing.
        val targetRow = when {
            !restoring || rows.isEmpty() -> -1
            savedId.isBlank() -> 0
            rows.getOrNull(savedRow)?.cards?.any { it.homeId() == savedId } == true -> savedRow
            loading -> -1
            else -> rows.indexOfFirst { row -> row.cards.any { it.homeId() == savedId } }.coerceAtLeast(0)
        }
        LaunchedEffect(targetRow) {
            if (targetRow >= 0 && shelfState.layoutInfo.visibleItemsInfo.none { it.index == targetRow }) {
                shelfState.scrollToItem(targetRow)
            }
        }
        val hero = selected ?: rows.firstOrNull()?.cards?.firstOrNull()
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent {
                if (it.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) restoring = false
                false
            }) {
            val width = maxWidth - TvGutter * 2
            val heroHeight = (maxHeight * .265f).coerceIn(120.dp, 230.dp)
            if (hero != null) TvHero(api, viewer, hero, heroHeight)
            Column(Modifier.fillMaxSize()) {
                header()
                if (hero != null) Spacer(Modifier.height((heroHeight - 48.dp).coerceAtLeast(0.dp)))
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = shelfState,
                    contentPadding = PaddingValues(bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(rows, key = { index, row -> "$index:${row.label}" }) { index, row ->
                        val wide = row.kind == "continue"
                        val cards = row.cards.distinctBy { it.homeId() }
                        val columns = if (wide) 4 else 7
                        val cardWidth = ((width - cardGap * (columns - 1)) / columns)
                            .coerceIn(if (wide) 144.dp else 90.dp, if (wide) 324.dp else 184.dp)
                        val target = if (index == targetRow) cards.indexOfFirst { it.homeId() == savedId }.coerceAtLeast(0) else -1
                        TvHomeShelf(api, row.label, cards, wide, cardWidth, target, onFocus = { card ->
                            savedRow = index
                            savedId = card.homeId()
                            selected = card
                            restoring = false
                        }) { card ->
                            val route = if (wide) ShelfEntry(card, true).route() else ""
                            if (route.startsWith("/play/")) resume(route) else open(card.homeId())
                        }
                    }
                    if (loading || notice != 0 || rows.isEmpty()) item {
                        Column(Modifier.padding(horizontal = TvGutter, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val message = when {
                                loading -> R.string.catalog_loading_collections
                                notice != 0 -> notice
                                playerOnly -> R.string.catalog_resume_empty
                                else -> R.string.catalog_section_empty
                            }
                            Label(stringResource(message), 16, color = Palette.muted)
                            if (!loading) {
                                if (notice != 0 && notice != R.string.catalog_not_configured) {
                                    TvAction(stringResource(R.string.catalog_retry)) { retry++ }
                                }
                                TvAction(stringResource(R.string.catalog_open_showcase), action = fallback)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvHero(api: NativeCatalog, viewer: NativeCatalog.Viewer?, card: JSONObject, height: Dp) {
    val id = card.homeId()
    // Key repeat changes text immediately. Only request metadata once the selection settles.
    val cache = remember(api, viewer) { android.util.LruCache<String, NativeCatalog.Hero>(16) }
    var details by remember(viewer, id) { mutableStateOf(cache.get(id)) }
    LaunchedEffect(viewer, id) {
        if (viewer == null || details != null || !titleKey.matches(id)) return@LaunchedEffect
        if (card.valueOfField("backdrop").isNotEmpty() && card.valueOfField("overview").isNotEmpty()) return@LaunchedEffect
        delay(300)
        try {
            val data = api.title(id, viewer)
            val info = NativeCatalog.Hero(id, data.valueOfField("backdrop"), data.valueOfField("overview"))
            cache.put(id, info)
            details = info
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Missing optional metadata must not interrupt navigation.
        }
    }
    val image = details?.picture.orEmpty().ifBlank { card.valueOfField("backdrop") }.ifBlank { card.artwork(true) }
    val summary = details?.overview.orEmpty().ifBlank { card.valueOfField("overview") }
    Box(Modifier.fillMaxWidth().height(height + 64.dp).clip(RoundedCornerShape(0.dp))
        .clearAndSetSemantics { }) {
        if (image.isNotBlank()) Art(api, image, Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(.8f))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            .2f to Color.Black, .45f to Color.Black.copy(alpha = .8f), .85f to Color.Transparent)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .65f), .32f to Color.Transparent, .63f to Color.Transparent, 1f to Color.Black)))
        Column(Modifier.padding(start = TvGutter, top = 48.dp).fillMaxWidth(.62f),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(card.homeName(), if (height < 136.dp) 24 else 32, bold = true, lines = 1)
            val caption = card.captionHome()
            if (caption.isNotBlank()) Label(caption, 14, bold = true, lines = 1)
            if (summary.isNotBlank()) Label(summary, 13, color = Color(0xFFD4D7DC),
                lines = if (height > 174.dp) 2 else 1)
        }
    }
}

@Composable
private fun TvHomeShelf(
    api: NativeCatalog, label: String, cards: List<JSONObject>, wide: Boolean,
    width: Dp, target: Int, onFocus: (JSONObject) -> Unit, choose: (JSONObject) -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(target) {
        if (target >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == target }) list.scrollToItem(target)
    }
    Column {
        Row(Modifier.padding(horizontal = TvGutter), verticalAlignment = Alignment.CenterVertically) {
            Label(label, 18, bold = true, lines = 1)
            if (label == stringResource(R.string.tv_feed_for_you)) {
                Label(stringResource(R.string.tv_feed_history), 13, Modifier.padding(start = 12.dp), color = Palette.muted)
            }
        }
        LazyRow(Modifier.fillMaxWidth().focusGroup(), state = list,
            contentPadding = PaddingValues(start = TvGutter, end = TvGutter, top = 7.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(cardGap)) {
            itemsIndexed(cards, key = { _, card -> card.homeId() }) { index, card ->
                val request = remember { FocusRequester() }
                var focused by remember { mutableStateOf(false) }
                if (index == target) LaunchedEffect(request) { request.requestFocus() }
                Column(Modifier.width(width).testTag("tv-card-" + card.homeId()).focusRequester(request)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (focused) onFocus(card)
                    }.clickable(role = Role.Button) { choose(card) }) {
                    TvCover(api, card, wide, focused)
                    Label(card.homeName(), if (wide) 14 else 12, Modifier.padding(top = 3.dp), bold = true, lines = 1)
                }
            }
        }
    }
}

@Composable
private fun TvCover(api: NativeCatalog, card: JSONObject, wide: Boolean, focused: Boolean) {
    val scale by animateFloatAsState(if (focused) 1.025f else 1f, tween(EnterMillis), label = "Card focus")
    Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9 else 2f / 3)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(cardShape).background(Palette.surface)
        .then(if (focused) Modifier.border(3.dp, Gold, cardShape) else Modifier)) {
        val image = card.artwork(wide)
        if (image.isNotBlank()) Art(api, image, Modifier.matchParentSize())
        if (wide && focused) {
            Canvas(Modifier.align(Alignment.Center).size(44.dp).background(Color.Black.copy(.58f), CircleShape)) {
                drawPath(Path().apply {
                    moveTo(size.width * .4f, size.height * .27f)
                    lineTo(size.width * .75f, size.height * .5f)
                    lineTo(size.width * .4f, size.height * .73f)
                    close()
                }, Color.White)
            }
        }
        val duration = card.optDouble("duration", 0.0)
        if (wide && duration > 0 && !card.optBoolean("next")) {
            val share = (card.optDouble("position", 0.0) / duration).toFloat().coerceIn(0f, 1f)
            if (share > 0) Box(Modifier.align(Alignment.BottomCenter).padding(10.dp)
                .fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(.36f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(share).background(Gold))
            }
        }
    }
}
