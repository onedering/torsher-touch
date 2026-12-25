package app.torsher.androidtv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal val tvInset = 48.dp
internal val TvBackdrop = Color(0xFF0B0D12)
private val tvStorefrontBackground get() = if (TouchTheme.isLight) Palette.bg else TvBackdrop

@Composable
internal fun TvPicker(api: NativeCatalog, open: (String) -> Unit, close: () -> Unit) {
    var retry by remember(api) { mutableIntStateOf(0) }
    var round by remember(api) { mutableIntStateOf(0) }
    var viewer by remember(api, retry) { mutableStateOf<NativeCatalog.Viewer?>(null) }
    var blocked by remember(api, retry) { mutableStateOf(false) }
    val active = viewer.takeUnless { blocked }
    var shelves by remember(active) { mutableStateOf(emptyList<DiscoveryShelf>()) }
    var feedFailed by remember(active) { mutableStateOf(false) }
    var pick by remember(active) { mutableStateOf<DiscoveryPick?>(null) }
    var loading by remember(active, round) { mutableStateOf(true) }
    var message by remember(active, round) { mutableStateOf<Int?>(null) }

    LaunchedEffect(api, retry) {
        try {
            viewer = MineReads().read { api.viewer() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            blocked = true
        }
    }
    LaunchedEffect(api, active) {
        if (active == null) return@LaunchedEffect
        try {
            shelves = api.suggestions(active).filter { it.items.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NativeCatalog.Failure && e.sessionChanged) blocked = true
            else feedFailed = true
        }
    }
    LaunchedEffect(api, active, round) {
        if (active == null) return@LaunchedEffect
        try {
            val filters = mapOf("type" to "movies", "language" to active.language)
            val next = api.randomPick(filters, pick?.card?.getString("id").orEmpty())
            if (next == null) {
                message = R.string.tv_pick_no_movies
            } else {
                pick = next
                loading = false
                val info = optionalData { api.title(next.card.getString("id"), active) }
                if (info != null) pick = next.copy(info = info)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NativeCatalog.Failure && e.sessionChanged) blocked = true
            else message = R.string.tv_pick_failed
        } finally {
            loading = false
        }
    }

    val scroll = rememberScrollState()
    val first = remember { FocusRequester() }
    var atTop by remember { mutableStateOf(false) }
    // Only keep the selected ID. The next visit loads recommendations for the current viewer.
    var selected by rememberSaveable(api.base) { mutableStateOf("") }
    var returning by remember(api) { mutableStateOf(selected) }
    LaunchedEffect(api, blocked) { first.requestFocus() }
    LaunchedEffect(atTop) { if (atTop) scroll.animateScrollTo(0) }

    val background = tvStorefrontBackground
    Column(Modifier.fillMaxSize().background(background)
        .onPreviewKeyEvent { returning = ""; false }
        .verticalScroll(scroll).padding(bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        val current = pick.takeUnless { blocked }
        Box(Modifier.fillMaxWidth().heightIn(min = 210.dp).clipToBounds()) {
            val card = current?.card
            fun field(key: String) = current?.info?.valueOfField(key).orEmpty().ifBlank {
                card?.valueOfField(key).orEmpty()
            }
            val image = field("backdrop").ifBlank { field("image") }.ifBlank { field("poster") }
            if (image.isNotBlank()) {
                Art(api, image, Modifier.matchParentSize().wrapContentSize(Alignment.CenterEnd)
                    .fillMaxHeight().fillMaxWidth(.76f).enterContent(image))
            } else {
                Box(Modifier.matchParentSize().drawBehind {
                    drawRect(Brush.radialGradient(
                        listOf(Palette.accentFill.copy(alpha = .18f), Color.Transparent),
                        center = Offset(size.width * .78f, size.height * .18f),
                        radius = size.width * .4f,
                    ))
                })
            }
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to background, .24f to background, .44f to background.copy(alpha = .85f),
                .76f to Color.Transparent,
            )))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .36f to Color.Transparent, .75f to background.copy(alpha = .44f), 1f to background,
            )))
            Column(
                Modifier.fillMaxWidth().padding(start = tvInset, top = 27.dp, end = tvInset),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Label(stringResource(R.string.pick_heading), 13, color = Gold, bold = true, lines = 1)
                Column(Modifier.widthIn(max = 450.dp).heightIn(min = 98.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val notice = message?.let { stringResource(it) }
                    Label(when {
                        blocked -> stringResource(R.string.pick_check_profile)
                        card != null -> field("title").ifBlank { card.homeName() }
                        notice != null -> notice
                        else -> stringResource(R.string.tv_pick_choosing)
                    }, 28, bold = true)
                    if (card != null) {
                        val year = field("year")
                        if (year.isNotBlank()) Label(year, 12, color = Palette.muted, lines = 1)
                        val overview = field("overview")
                        if (notice != null) Label(notice, 14, color = Palette.bad)
                        else if (overview.isNotBlank()) Label(overview, 14, color = Palette.text)
                    }
                }
                Row(Modifier.onFocusChanged { atTop = it.hasFocus }.focusRestorer().focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val primary = when {
                        card != null -> R.string.tv_pick_open
                        blocked || !loading -> R.string.pick_retry
                        else -> R.string.tv_pick_searching
                    }
                    TvPickerAction(stringResource(primary), Modifier.focusRequester(first), primary = true) {
                        when {
                            card != null -> { selected = ""; open(card.getString("id")) }
                            blocked -> retry++
                            !loading -> round++
                        }
                    }
                    if (card != null) TvPickerAction(stringResource(if (loading) R.string.tv_pick_searching else R.string.pick_another)) {
                        if (!loading) round++
                    }
                    TvPickerAction(stringResource(R.string.tv_pick_back_to_server), action = close)
                }
            }
        }
        for (shelf in shelves) key(shelf.label) {
            TvShelf(api, shelf, returning) { id ->
                selected = id
                open(id)
            }
        }
        if (feedFailed) TvPickerAction(stringResource(R.string.tv_pick_refresh_feed), Modifier.padding(start = tvInset)) {
            retry++
        }
    }
}

@Composable
private fun TvPickerAction(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    action: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        focused -> Palette.focus
        primary -> Palette.accentFill
        else -> Palette.glass
    }
    val ink = when {
        focused -> tvStorefrontBackground
        primary -> Palette.accentInk
        else -> Palette.text
    }
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .clip(RoundedCornerShape(8.dp)).background(fill)
        .clickable(role = Role.Button, onClick = action)
        .heightIn(min = 42.dp).padding(horizontal = 15.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Label(text, 14, color = ink, bold = true, lines = 1)
    }
}

@Composable
internal fun TvAction(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).background(if (focused) Palette.accentFill else Palette.surface)
        .border(if (focused) 3.dp else 1.dp, if (focused) Palette.focus else Palette.muted, shape)
        .clickable(role = Role.Button, onClick = action)
        .heightIn(min = 52.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Label(text, 18, color = if (focused) Palette.accentInk else Palette.text, bold = true, lines = 1)
    }
}

@Composable
private fun TvShelf(api: NativeCatalog, shelf: DiscoveryShelf, returning: String, open: (String) -> Unit) {
    TvShelf(
        api, stringResource(shelf.label), shelf.items,
        context = shelf.context?.let { stringResource(it, shelf.sourceCount) },
        returning = returning, open = open,
    )
}

@Composable
internal fun TvShelf(
    api: NativeCatalog,
    label: String,
    cards: List<JSONObject>,
    context: String? = null,
    returning: String = "",
    cardId: (JSONObject) -> String = { it.getString("id") },
    wide: Boolean = false,
    open: (String) -> Unit,
) {
    val index = if (returning.isEmpty()) -1 else cards.indexOfFirst { cardId(it) == returning }
    val list = rememberLazyListState()
    LaunchedEffect(index) { if (index >= 0) list.scrollToItem(index) }
    Column {
        Row(Modifier.padding(horizontal = tvInset), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(label, 14, bold = true)
            context?.let { Label(it, 12, color = Palette.muted) }
        }
        LazyRow(Modifier.fillMaxWidth().focusRestorer(), state = list,
            contentPadding = PaddingValues(start = tvInset, end = tvInset, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(cards, key = cardId) { card ->
                val id = cardId(card)
                val requester = remember { FocusRequester() }
                var focused by remember { mutableStateOf(false) }
                LaunchedEffect(returning) { if (id == returning) requester.requestFocus() }
                val width = if (wide) 200.dp else 120.dp
                Column(Modifier.width(width).zIndex(if (focused) 1f else 0f).focusRequester(requester)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(role = Role.Button) { open(id) }) {
                    TvShelfArtwork(api, card, wide, focused)
                    Label(card.homeName(), if (wide) 13 else 12, Modifier.padding(top = 8.dp),
                        bold = true, lines = 1)
                    val caption = if (wide) card.captionHome() else card.valueOfField("year")
                    if (caption.isNotBlank()) Label(caption, 12, color = Palette.muted, lines = 1)
                }
            }
        }
    }
}

@Composable
private fun TvShelfArtwork(api: NativeCatalog, card: JSONObject, wide: Boolean, focused: Boolean) {
    val poster = card.valueOfField("poster")
    val backdrop = card.valueOfField("backdrop")
    val image = card.valueOfField("image")
    val still = card.valueOfField("still")
    val path = if (wide) image.ifBlank { still }.ifBlank { backdrop }.ifBlank { poster }
        else poster.ifBlank { image }.ifBlank { backdrop }.ifBlank { still }
    val shape = RoundedCornerShape(6.dp)
    val focusColor = Palette.focus
    val surface = if (TouchTheme.isLight) Palette.surface else Color(0xFF1F2430)

    Box(
        Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9 else 2f / 3)
            .graphicsLayer {
                scaleX = if (focused) 1.06f else 1f
                scaleY = scaleX
            }
            .drawBehind {
                if (focused) {
                    val inset = 3.dp.toPx()
                    drawRoundRect(
                        focusColor, topLeft = Offset(-inset, -inset),
                        size = Size(size.width + inset * 2, size.height + inset * 2),
                        cornerRadius = CornerRadius(9.dp.toPx()),
                        style = Stroke(2.dp.toPx()),
                    )
                }
            }
            .clip(shape).background(surface),
    ) {
        if (path.isNotBlank()) Art(api, path, Modifier.matchParentSize())
        val duration = card.optDouble("duration", 0.0)
        if (wide && duration > 0 && !card.optBoolean("next")) {
            val share = (card.optDouble("position", 0.0) / duration).toFloat().coerceIn(0f, 1f)
            if (share > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp)
                    .background(Palette.glass)) {
                    Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(Palette.accentFill))
                }
            }
        }
    }
}
