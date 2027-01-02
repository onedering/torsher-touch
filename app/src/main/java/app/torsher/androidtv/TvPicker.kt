package app.torsher.androidtv

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

internal val tvInset = 48.dp
internal val TvBackdrop = Color(0xFF0B0D12)
private val tvStorefrontBackground get() = Palette.bg

private const val TvPickHistoryLimit = 15
private val tvPickFormats = listOf(
    "movies" to R.string.nav_movies, "series" to R.string.nav_series,
    "cartoons" to R.string.pick_cartoons, "cartoonSeries" to R.string.pick_cartoon_series,
    "anime" to R.string.pick_anime,
)
private val tvPickSnapshotFields = listOf("title", "backdrop", "image", "poster", "overview",
    "year", "runtime", "certification", "genres")

// Store bounded hero data for title visits. Do not retain the full title or any playback data.
private val tvPickHistorySaver = listSaver<List<DiscoveryPick>, String>(
    save = { history -> history.map { pick ->
        JSONObject().apply {
            put("id", pick.id)
            for (field in tvPickSnapshotFields) {
                val value = pick.field(field)
                if (value.isNotBlank()) put(field, value.take(if (field == "overview") 1024 else 512))
            }
        }.toString()
    } },
    restore = { history -> history.map { DiscoveryPick(JSONObject(it), null) } },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvPicker(api: NativeCatalog, open: (String) -> Unit, close: () -> Unit) {
    var retry by remember(api) { mutableIntStateOf(0) }
    var viewer by remember(api, retry) { mutableStateOf<NativeCatalog.Viewer?>(null) }
    var blocked by remember(api, retry) { mutableStateOf(false) }
    val active = viewer.takeUnless { blocked }
    var shelves by remember(api, active) { mutableStateOf(emptyList<DiscoveryShelf>()) }
    var feedFailed by remember(api, active) { mutableStateOf(false) }
    var type by rememberSaveable(api.base) { mutableStateOf("movies") }
    var genre by rememberSaveable(api.base) { mutableStateOf("") }
    var decade by rememberSaveable(api.base) { mutableStateOf("") }
    var rating by rememberSaveable(api.base) { mutableStateOf("") }
    var history by rememberSaveable(api.base, stateSaver = tvPickHistorySaver) {
        mutableStateOf(emptyList<DiscoveryPick>())
    }
    var cursor by rememberSaveable(api.base) { mutableIntStateOf(-1) }
    var historyOwner by rememberSaveable(api.base) { mutableStateOf(emptyList<String>()) }
    val owner = active?.let {
        listOf(it.id, it.language, it.epoch.toString(), type, genre, decade, rating)
    }
    val current = if (owner == historyOwner) history.getOrNull(cursor) else null
    var round by remember(api, owner) { mutableIntStateOf(0) }
    var loading by remember(api, owner, round) { mutableStateOf(true) }
    var message by remember(api, owner, round) { mutableStateOf<Int?>(null) }
    var filtersOpen by remember { mutableStateOf(false) }
    var selected by rememberSaveable(api.base) { mutableStateOf("") }
    var selectedShelf by rememberSaveable(api.base) { mutableIntStateOf(0) }
    var restoreWatch by rememberSaveable(api.base) { mutableStateOf(false) }
    var returning by remember(api) { mutableStateOf(selected) }

    LaunchedEffect(api, retry) {
        try {
            viewer = MineReads().read { api.viewer() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            blocked = true
        }
    }
    LaunchedEffect(blocked) {
        if (blocked) {
            history = emptyList()
            cursor = -1
            historyOwner = emptyList()
            selected = ""
            returning = ""
            restoreWatch = false
            filtersOpen = false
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
    LaunchedEffect(api, owner, round) {
        if (active == null || owner == null) return@LaunchedEffect
        try {
            if (historyOwner != owner) {
                if (historyOwner.take(3) != owner.take(3)) {
                    selected = ""
                    returning = ""
                    restoreWatch = false
                }
                history = emptyList()
                cursor = -1
                historyOwner = owner
            } else if (round == 0 && current != null) {
                return@LaunchedEffect
            }
            val filters = mapOf("type" to type, "language" to active.language,
                "genre" to genre, "decade" to decade, "rating" to rating).filterValues { it.isNotBlank() }
            val next = api.randomPick(filters, current?.id.orEmpty())
            api.checkEpoch(active.epoch)
            when {
                next == null -> message = R.string.pick_no_results
                next.id == current?.id -> message = R.string.pick_no_more_results
                else -> {
                    history = history.takeLast(TvPickHistoryLimit - 1) + next
                    cursor = history.lastIndex
                    loading = false
                    val info = optionalData { api.title(next.id, active) }
                    if (info != null) history = history.dropLast(1) + next.copy(info = info)
                }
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

    fun next() {
        when {
            blocked -> retry++
            active == null || loading -> Unit
            cursor < history.lastIndex -> {
                cursor++
                message = null
            }
            else -> {
                loading = true
                round++
            }
        }
    }

    val scroll = rememberScrollState()
    val first = remember { FocusRequester() }
    val watch = remember { FocusRequester() }
    val filters = remember { FocusRequester() }
    var atTop by remember { mutableStateOf(false) }
    val canWatch = current != null
    LaunchedEffect(api, blocked) { first.requestFocus() }
    LaunchedEffect(canWatch) {
        if (canWatch && restoreWatch) {
            watch.requestFocus()
            restoreWatch = false
        }
    }
    LaunchedEffect(atTop) { if (atTop) scroll.animateScrollTo(0) }

    BoxWithConstraints(Modifier.fillMaxSize().background(tvStorefrontBackground)) {
        val scale = (maxWidth / 960.dp).coerceIn(.75f, 1.35f)
        val inset = 32.dp * scale
        val compact = maxWidth < 650.dp
        val posterWidth = if (compact) 112.dp else (maxWidth - inset * 2 - 30.dp) / 6
        Column(
            Modifier.fillMaxSize().onPreviewKeyEvent { returning = ""; false }
                .verticalScroll(scroll).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val label = when {
                blocked || (!loading && current == null) -> R.string.pick_retry
                current == null -> R.string.tv_pick_searching
                type == "movies" -> R.string.tv_pick_another_movie
                else -> R.string.pick_another
            }
            TvPickHero(api, current, message, blocked, compact, scale, inset) {
                FlowRow(
                    Modifier.fillMaxWidth().onFocusChanged { atTop = it.hasFocus }
                        .focusRestorer().focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPickerAction(stringResource(label), Modifier.focusRequester(first),
                        primary = true, glyph = TvPickGlyph.Shuffle, action = ::next)
                    if (current != null) {
                        TvPickerAction(stringResource(R.string.tv_pick_watch), Modifier.focusRequester(watch),
                            glyph = TvPickGlyph.Play) {
                            selected = ""
                            restoreWatch = true
                            open(current.id)
                        }
                    }
                    if (active != null) {
                        TvPickerAction(stringResource(R.string.tv_pick_filters), Modifier.focusRequester(filters),
                            glyph = TvPickGlyph.Filters) { filtersOpen = true }
                    }
                    if (current != null) {
                        val nextArrow = remember { FocusRequester() }
                        if (!compact) Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvPickArrow(TvPickGlyph.Previous, R.string.pick_previous,
                                enabled = cursor > 0) {
                                if (!loading) {
                                    cursor--
                                    message = null
                                    if (cursor == 0) nextArrow.requestFocus()
                                }
                            }
                            Label(stringResource(R.string.tv_pick_position, cursor + 1, history.size), 14,
                                color = Palette.text, lines = 1)
                            TvPickArrow(TvPickGlyph.Next, R.string.pick_next,
                                Modifier.focusRequester(nextArrow), true, ::next)
                        }
                    }
                }
            }
            for (shelf in shelves) key(shelf.label) {
                TvShelf(api, stringResource(shelf.label), shelf.items,
                    context = shelf.context?.let { stringResource(it, shelf.sourceCount) },
                    returning = returning.takeIf { selectedShelf == shelf.label }.orEmpty(),
                    discoveryWidth = posterWidth, discoveryInset = inset) { id ->
                    selected = id
                    selectedShelf = shelf.label
                    restoreWatch = false
                    open(id)
                }
            }
            FlowRow(Modifier.padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (feedFailed) TvPickerAction(stringResource(R.string.tv_pick_refresh_feed)) { retry++ }
                TvPickerAction(stringResource(R.string.tv_pick_back_to_server), action = close)
            }
        }
    }

    if (filtersOpen && active != null) {
        val dismiss = {
            filtersOpen = false
            filters.requestFocus()
            Unit
        }
        TvPickFilters(api, active, type, genre, decade, rating, dismiss,
            sessionChanged = { blocked = true }) { format, category, year, score ->
            type = format
            genre = category
            decade = year
            rating = score
            dismiss()
        }
    }
}

@Composable
private fun TvPickHero(
    api: NativeCatalog,
    pick: DiscoveryPick?,
    @StringRes message: Int?,
    blocked: Boolean,
    compact: Boolean,
    scale: Float,
    inset: Dp,
    controls: @Composable () -> Unit,
) {
    val background = tvStorefrontBackground
    val image = pick?.field("backdrop").orEmpty().ifBlank { pick?.field("image").orEmpty() }
        .ifBlank { pick?.field("poster").orEmpty() }
    val notice = message?.let { stringResource(it) }
    Box(Modifier.fillMaxWidth().heightIn(min = 275.dp * scale).clipToBounds(),
        contentAlignment = Alignment.BottomStart) {
        if (image.isNotBlank()) {
            Art(api, image, Modifier.matchParentSize().enterContent(image))
        } else {
            val tint = Palette.accentFill.copy(alpha = .14f)
            Box(Modifier.matchParentSize().drawBehind {
                drawRect(Brush.radialGradient(listOf(tint, background),
                    center = Offset(size.width * .76f, size.height * .18f), radius = size.width * .65f))
            })
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to background.copy(alpha = .98f), .22f to background.copy(alpha = .87f),
            .56f to background.copy(alpha = .41f), 1f to Color.Transparent,
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            .35f to Color.Transparent, .76f to background.copy(alpha = .53f), 1f to background,
        )))
        Column(Modifier.fillMaxWidth().padding(start = inset, end = inset, top = 14.dp, bottom = 10.dp)) {
            Column(
                Modifier.fillMaxWidth(if (compact) 1f else .62f)
                    .heightIn(min = 187.dp * scale).padding(bottom = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvPickIcon(TvPickGlyph.Dice, Palette.text, Modifier.size(24.dp * scale))
                    BasicText(stringResource(R.string.tv_pick_evening), Modifier.semantics { heading() },
                        style = TextStyle(color = Palette.text, fontSize = (13 * scale).sp,
                            fontFamily = Onest, fontWeight = FontWeight.Bold, letterSpacing = 3.sp))
                }
                val title = when {
                    blocked -> stringResource(R.string.pick_check_profile)
                    pick != null -> pick.field("title")
                    notice != null -> notice
                    else -> stringResource(R.string.tv_pick_choosing)
                }
                Label(title, if (pick == null) 28 else (62 * scale).toInt(),
                    Modifier.padding(top = 3.dp), bold = true, lines = 2)
                if (pick != null) {
                    val meta = tvPickMeta(pick)
                    if (meta.isNotBlank()) Label(meta, (15 * scale).toInt(), lines = 1)
                    val overview = notice ?: pick.field("overview")
                    if (overview.isNotBlank()) Label(overview, (16 * scale).toInt(),
                        Modifier.padding(top = 9.dp), color = if (notice == null) Palette.text else Palette.bad,
                        lines = 2)
                }
            }
            controls()
        }
    }
}

@Composable
private fun tvPickMeta(pick: DiscoveryPick): String {
    val genres = remember(pick) {
        val value = pick.field("genres")
        if (value.isBlank()) "" else runCatching { JSONArray(value).optString(0) }.getOrDefault("")
    }
    val minutes = pick.field("runtime").toIntOrNull() ?: 0
    val length = when {
        minutes <= 0 -> ""
        minutes < 60 -> stringResource(R.string.stats_minutes, minutes)
        minutes % 60 == 0 -> stringResource(R.string.catalog_runtime_hours, minutes / 60)
        else -> stringResource(R.string.stats_hours, minutes / 60, minutes % 60)
    }
    return listOf(pick.field("year"), genres, length, pick.field("certification"))
        .filter(String::isNotBlank).joinToString("  •  ")
}

@Composable
private fun TvPickerAction(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    glyph: TvPickGlyph? = null,
    action: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val fill = when {
        primary -> Palette.accentFill
        focused -> Palette.focus
        else -> Palette.surface.copy(alpha = .85f)
    }
    val ink = when {
        primary -> Palette.accentInk
        focused -> tvStorefrontBackground
        else -> Palette.text
    }
    Row(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).then(if (primary) Modifier.actionFill(fill) else Modifier.background(fill))
        .border(if (focused) 2.dp else 1.dp,
            if (focused) Palette.focus else Color.White.copy(alpha = .18f), shape)
        .clickable(role = Role.Button, onClick = action)
        .heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        glyph?.let { TvPickIcon(it, ink, Modifier.size(22.dp)) }
        Label(text, 16, color = ink, bold = true, lines = 1)
    }
}

@Composable
private fun TvPickArrow(
    glyph: TvPickGlyph, @StringRes label: Int, modifier: Modifier = Modifier,
    enabled: Boolean, action: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val description = stringResource(label)
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .size(42.dp).clip(RoundedCornerShape(8.dp))
        .background(if (focused) Palette.focus else Color.Transparent)
        .semantics { contentDescription = description }
        .clickable(enabled = enabled, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        val ink = when {
            focused -> tvStorefrontBackground
            enabled -> Palette.text
            else -> Palette.muted
        }
        TvPickIcon(glyph, ink, Modifier.size(19.dp))
    }
}

private enum class TvPickGlyph { Dice, Shuffle, Play, Filters, Previous, Next }

@Composable
private fun TvPickIcon(glyph: TvPickGlyph, ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        fun point(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(x1: Int, y1: Int, x2: Int, y2: Int) =
            drawLine(ink, point(x1, y1), point(x2, y2), 2 * unit, StrokeCap.Round)
        when (glyph) {
            TvPickGlyph.Dice -> rotate(-24f) {
                drawRoundRect(ink, point(3, 3), Size(18 * unit, 18 * unit),
                    CornerRadius(4 * unit), style = Stroke(2 * unit))
                for (y in listOf(8, 16)) for (x in listOf(8, 16)) drawCircle(ink, 1.5f * unit, point(x, y))
            }
            TvPickGlyph.Shuffle -> {
                drawPath(Path().apply {
                    moveTo(2 * unit, 6 * unit)
                    cubicTo(10 * unit, 6 * unit, 12 * unit, 18 * unit, 21 * unit, 18 * unit)
                    moveTo(2 * unit, 18 * unit)
                    cubicTo(10 * unit, 18 * unit, 12 * unit, 6 * unit, 21 * unit, 6 * unit)
                }, ink, style = Stroke(2 * unit, cap = StrokeCap.Round))
                for (y in listOf(6, 18)) {
                    line(18, y - 3, 21, y)
                    line(21, y, 18, y + 3)
                }
            }
            TvPickGlyph.Play -> drawPath(Path().apply {
                moveTo(6 * unit, 3 * unit)
                lineTo(21 * unit, 12 * unit)
                lineTo(6 * unit, 21 * unit)
                close()
            }, ink)
            TvPickGlyph.Filters -> {
                for ((y, x) in listOf(7 to 15, 17 to 8)) {
                    line(2, y, x - 3, y)
                    line(x + 3, y, 22, y)
                    drawCircle(ink, 3 * unit, point(x, y), style = Stroke(2 * unit))
                }
            }
            TvPickGlyph.Previous -> {
                line(15, 5, 8, 12)
                line(8, 12, 15, 19)
            }
            TvPickGlyph.Next -> {
                line(9, 5, 16, 12)
                line(16, 12, 9, 19)
            }
        }
    }
}

@Composable
private fun TvPickFilters(
    api: NativeCatalog, viewer: NativeCatalog.Viewer,
    initialType: String, initialGenre: String, initialDecade: String, initialRating: String,
    dismiss: () -> Unit,
    sessionChanged: () -> Unit,
    apply: (type: String, genre: String, decade: String, rating: String) -> Unit,
) {
    var type by remember { mutableStateOf(initialType) }
    var genre by remember { mutableStateOf(initialGenre) }
    var decade by remember { mutableStateOf(initialDecade) }
    var rating by remember { mutableStateOf(initialRating) }
    var genres by remember(type) { mutableStateOf<List<Pair<String, String>>?>(null) }
    var unavailable by remember(type) { mutableStateOf(false) }
    LaunchedEffect(api, viewer, type) {
        try {
            genres = api.get("/api/catalog/genres", mapOf("type" to type, "language" to viewer.language))
                .objects().map { it.valueOfField("id") to it.valueOfField("name") }
                .filter { (id, name) -> id.isNotBlank() && name.isNotBlank() }
            if (genres?.none { it.first == genre } == true) genre = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NativeCatalog.Failure && e.sessionChanged) sessionChanged()
            else unavailable = true
        }
    }
    val first = remember { FocusRequester() }
    val any = stringResource(R.string.pick_any)
    val year = remember { Calendar.getInstance()[Calendar.YEAR] / 10 * 10 }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = 510.dp).fillMaxWidth(.9f).clip(RoundedCornerShape(16.dp))
            .background(Palette.panel).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(stringResource(R.string.tv_pick_filters), 23, bold = true,
                modifier = Modifier.semantics { heading() })
            TvPickFilter(stringResource(R.string.pick_format), type,
                tvPickFormats.map { (id, name) -> id to stringResource(name) },
                Modifier.focusRequester(first)) {
                if (it != type) {
                    type = it
                    genre = ""
                }
            }
            TvPickFilter(stringResource(R.string.pick_genre), genre,
                listOf("" to (if (genres == null && !unavailable) stringResource(R.string.pick_loading) else any))
                    + genres.orEmpty()) { genre = it }
            TvPickFilter(stringResource(R.string.pick_years), decade,
                listOf("" to stringResource(R.string.pick_all_years)) + List(8) {
                    val start = year - it * 10
                    start.toString() to stringResource(R.string.pick_decade, start)
                }) { decade = it }
            TvPickFilter(stringResource(R.string.pick_rating), rating, listOf("" to any) + (6..8).map {
                it.toString() to stringResource(R.string.pick_min_rating, it)
            }) { rating = it }
            if (unavailable) Label(stringResource(R.string.pick_genres_unavailable), 14, color = Palette.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvPickerAction(stringResource(R.string.tv_pick_apply), primary = true) {
                    apply(type, genre, decade, rating)
                }
                TvPickerAction(stringResource(R.string.pick_reset)) {
                    type = "movies"
                    genre = ""
                    decade = ""
                    rating = ""
                }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
}

@Composable
private fun TvPickFilter(
    label: String, value: String, options: List<Pair<String, String>>,
    modifier: Modifier = Modifier, select: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val button = remember { FocusRequester() }
    val option = remember { FocusRequester() }
    fun close() {
        expanded = false
        button.requestFocus()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Label(label, 15, Modifier.weight(1f), lines = 1)
        TvPickerAction(options.firstOrNull { it.first == value }?.second ?: options.first().second,
            modifier.focusRequester(button).semantics { contentDescription = label }) { expanded = true }
    }
    if (expanded) Dialog(onDismissRequest = ::close) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.panel)
            .verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Label(label, 18, bold = true)
            val index = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
            for ((i, entry) in options.withIndex()) {
                TvPickerAction(entry.second, Modifier.fillMaxWidth().then(
                    if (i == index) Modifier.focusRequester(option) else Modifier),
                    primary = entry.first == value) {
                    select(entry.first)
                    close()
                }
            }
            LaunchedEffect(Unit) { option.requestFocus() }
        }
    }
}

@Composable
internal fun TvAction(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).then(if (focused) Modifier.actionFill(Palette.accentFill) else Modifier.background(Palette.surface))
        .border(if (focused) 3.dp else 1.dp, if (focused) Palette.focus else Palette.muted, shape)
        .clickable(role = Role.Button, onClick = action)
        .heightIn(min = 52.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Label(text, 18, color = if (focused) Palette.accentInk else Palette.text, bold = true, lines = 1)
    }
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
    discoveryWidth: Dp? = null,
    discoveryInset: Dp = tvInset,
    open: (String) -> Unit,
) {
    val cinematic = discoveryWidth != null
    val index = if (returning.isEmpty()) -1 else cards.indexOfFirst { cardId(it) == returning }
    val list = rememberLazyListState()
    LaunchedEffect(index) { if (index >= 0) list.scrollToItem(index) }
    Column {
        Row(Modifier.padding(horizontal = discoveryInset), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(label, if (cinematic) 22 else 14, bold = true, modifier = Modifier.semantics { heading() })
            context?.takeUnless { cinematic }?.let { Label(it, 12, color = Palette.muted) }
        }
        LazyRow(Modifier.fillMaxWidth().focusRestorer(), state = list,
            contentPadding = PaddingValues(start = discoveryInset, end = discoveryInset, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(if (cinematic) 6.dp else 14.dp)) {
            items(cards, key = cardId) { card ->
                val id = cardId(card)
                val requester = remember { FocusRequester() }
                var focused by remember { mutableStateOf(false) }
                LaunchedEffect(returning) { if (id == returning) requester.requestFocus() }
                val width = discoveryWidth ?: if (wide) 200.dp else 120.dp
                val interaction = remember { MutableInteractionSource() }
                Column(Modifier.width(width).posterFeedback(interaction).focusRequester(requester)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) { open(id) }) {
                    TvShelfArtwork(api, card, wide, focused, cinematic)
                    if (!cinematic) {
                        Label(card.homeName(), if (wide) 13 else 12, Modifier.padding(top = 8.dp),
                            bold = true, lines = 1)
                        val caption = if (wide) card.captionHome() else card.valueOfField("year")
                        if (caption.isNotBlank()) Label(caption, 12, color = Palette.muted, lines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvShelfArtwork(
    api: NativeCatalog, card: JSONObject, wide: Boolean, focused: Boolean, cinematic: Boolean,
) {
    val poster = card.valueOfField("poster")
    val backdrop = card.valueOfField("backdrop")
    val image = card.valueOfField("image")
    val still = card.valueOfField("still")
    val path = if (wide) image.ifBlank { still }.ifBlank { backdrop }.ifBlank { poster }
        else poster.ifBlank { image }.ifBlank { backdrop }.ifBlank { still }
    val shape = RoundedCornerShape(if (cinematic) 8.dp else 6.dp)
    val focusColor = Palette.focus
    val surface = if (TouchTheme.isLight) Palette.surface else Color(0xFF1F2430)

    Box(
        Modifier.fillMaxWidth().aspectRatio(when { wide -> 16f / 9; cinematic -> 0.9f; else -> 2f / 3 })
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
        if (cinematic) {
            val name = card.homeName()
            Box(Modifier.matchParentSize().semantics { if (path.isNotBlank() && !focused) contentDescription = name }) {
                if (path.isBlank() || focused) {
                    Label(name, 14, Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(TvBackdrop.copy(alpha = .85f)).padding(8.dp),
                        color = Color.White, bold = true)
                }
            }
        }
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
