package app.torsher.androidtv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore

private val catalogBg = Color(0xFF0D1017)
private val catalogSurface = Color(0xFF191E29)
private val catalogBorder = Color(0xFF343C4A)
private val catalogText = Color(0xFFF4F4F8)
private val catalogMuted = Color(0xFFB7BFCD)
private val catalogMatch = Color(0xFF8EE6C4)
private val catalogCard = RoundedCornerShape(16.dp)
private val catalogButton = RoundedCornerShape(14.dp)

private enum class VrCatalogTab(val label: Int, val projection: VrProjection? = null) {
    Cinema(R.string.vr_catalog_cinema),
    Hemisphere(R.string.vr_catalog_180, VrProjection.HalfSphere),
    Sphere(R.string.vr_catalog_360, VrProjection.Sphere),
}

@Composable
internal fun VrCatalogPage(
    api: NativeCatalog,
    store: VrStereoStore,
    feed: VrCinemaFeed,
    open: (String) -> Unit,
    searchStereo: (String) -> Unit,
    canProbe: () -> Boolean,
    openLibrary: (VrCatalogFile?) -> Unit,
) {
    var tab by rememberSaveable(api) { mutableStateOf(VrCatalogTab.Cinema) }
    val scroll = rememberSaveableStateHolder()
    val requests = remember(api) { Semaphore(2) }
    var enteredCinema by remember(api) { mutableStateOf(tab == VrCatalogTab.Cinema) }
    var enteredPanoramas by remember(api) { mutableStateOf(tab != VrCatalogTab.Cinema) }
    var viewerAttempt by remember(api) { mutableIntStateOf(0) }
    var movieAttempt by remember(api) { mutableIntStateOf(0) }
    var libraryAttempt by remember(api) { mutableIntStateOf(0) }
    var selectedMovie by rememberSaveable(api, viewerAttempt) { mutableStateOf<String?>(null) }
    var viewer by remember(api, viewerAttempt) { mutableStateOf<NativeCatalog.Viewer?>(null) }
    var viewerUnavailable by remember(api, viewerAttempt) { mutableStateOf(false) }
    val active = viewer.takeUnless { viewerUnavailable }
    var cinema by remember(api, active, movieAttempt) { mutableStateOf(VrCatalogShelf<VrCatalogMovie>()) }
    var panoramas by remember(api, active, libraryAttempt) { mutableStateOf(VrCatalogShelf<VrCatalogFile>()) }
    val viewerFailed = { viewerUnavailable = true }

    LaunchedEffect(api, viewerAttempt) {
        loadVrCatalogSection(viewerFailed, viewerFailed) { viewer = api.viewer(keepGuest = true).also(store::bind) }
    }
    LaunchedEffect(api, active, enteredCinema, movieAttempt) {
        if (!enteredCinema || active == null) return@LaunchedEffect
        loadVrCatalogSection(viewerFailed, { cinema = VrCatalogShelf(loading = false, incomplete = true) }) {
            feed.load(active, requests, refresh = movieAttempt > 0) { cinema = it }
        }
    }
    LaunchedEffect(api, active, enteredPanoramas, libraryAttempt) {
        if (!enteredPanoramas || active == null) return@LaunchedEffect
        loadVrCatalogSection(viewerFailed, { panoramas = VrCatalogShelf(loading = false, incomplete = true) }) {
            panoramas = api.loadVrPanoramas(active, requests)
        }
    }

    val visible = remember(api, active) { mutableStateMapOf<Any, String>() }
    val foreground by rememberUpdatedState(canProbe)
    val panel = LocalView.current
    val inCinema = active != null && tab == VrCatalogTab.Cinema && !cinema.loading
    val lastTagged = cinema.items.lastOrNull { it.tagged }?.id
    val nearEnd = lastTagged != null && lastTagged in visible.values
    LaunchedEffect(active, inCinema, lastTagged, nearEnd) {
        if (!inCinema || !nearEnd || !feed.hasMore || active == null) return@LaunchedEffect
        delay(700)
        if (panel.isShown && panel.hasWindowFocus()) {
            loadVrCatalogSection(viewerFailed, { cinema = cinema.copy(incomplete = true) }) {
                feed.more(active, requests) { cinema = it }
            }
        }
    }
    LaunchedEffect(active, inCinema, selectedMovie) {
        if (!inCinema || active == null || active.guest) return@LaunchedEffect
        delay(4_000)
        while (isActive) {
            if (panel.isShown && panel.hasWindowFocus() && foreground()) {
                val priority = selectedMovie ?: cinema.items.firstOrNull()?.id
                val candidates = visible.values.distinct().sortedByDescending { it == priority }
                loadVrCatalogSection(viewerFailed, {}) { store.checkNext(api, active, candidates) }
            }
            delay(5_000)
        }
    }

    val title = stringResource(R.string.vr_catalog_title)
    BoxWithConstraints(Modifier.fillMaxSize().background(catalogBg).semantics { paneTitle = title }) {
        val compact = maxHeight < 460.dp
        val wide = maxWidth >= 740.dp || (compact && maxWidth >= 620.dp)
        val inset = if (wide) 32.dp else 16.dp
        val poster = when {
            maxWidth >= 1000.dp -> 170.dp
            wide -> 150.dp
            else -> 124.dp
        }
        Column(Modifier.fillMaxSize()) {
            VrCatalogHeader(title, tab, wide, compact, inset) { next ->
                tab = next
                if (next == VrCatalogTab.Cinema) enteredCinema = true else enteredPanoramas = true
            }
            scroll.SaveableStateProvider(tab.name) {
                val list = rememberLazyListState()
                val input = LocalInputModeManager.current
                var focusHero by remember { mutableStateOf(false) }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).testTag("vr-sections"),
                    state = list,
                    contentPadding = PaddingValues(top = if (compact) 4.dp else 12.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (viewerUnavailable) {
                        item("viewer-status") {
                            VrCatalogMessage(
                                stringResource(R.string.vr_catalog_viewer_failed), inset, retry = { viewerAttempt++ },
                            )
                        }
                    } else if (tab == VrCatalogTab.Cinema) {
                        cinemaRows(
                            api, cinema, store, visible, wide, compact, inset, poster, open, searchStereo,
                            selectedMovie, focusHero, heroFocused = { focusHero = false },
                            choose = { id ->
                                selectedMovie = id
                                focusHero = input.inputMode == InputMode.Keyboard
                                list.requestScrollToItem(0)
                            },
                            retry = { movieAttempt++ },
                        )
                    } else {
                        val width = if (compact) 176.dp else if (wide) 286.dp else 220.dp
                        panoramaRows(api, panoramas, tab, width, inset, openLibrary) { libraryAttempt++ }
                    }
                }
            }
        }
    }
}

private suspend fun loadVrCatalogSection(
    viewerFailed: () -> Unit,
    sectionFailed: () -> Unit,
    load: suspend () -> Unit,
) {
    try {
        load()
    } catch (e: CancellationException) {
        // NativeCatalog also uses cancellation to invalidate an old viewer.
        if (currentCoroutineContext().isActive) viewerFailed()
        throw e
    } catch (e: Exception) {
        if (e is NativeCatalog.Failure && e.sessionChanged) viewerFailed() else sectionFailed()
    }
}

@Composable
private fun VrCatalogHeader(
    title: String,
    tab: VrCatalogTab,
    wide: Boolean,
    compact: Boolean,
    inset: Dp,
    select: (VrCatalogTab) -> Unit,
) {
    val modifier = Modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (compact) 4.dp else 10.dp)
    val heading: @Composable () -> Unit = {
        Label(title, if (wide && !compact) 34 else 28, Modifier.semantics { heading() }, color = catalogText, bold = true)
    }
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            heading()
            VrCatalogTabs(tab, select, Modifier.width(378.dp))
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            heading()
            VrCatalogTabs(tab, select, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun VrCatalogTabs(tab: VrCatalogTab, select: (VrCatalogTab) -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.clip(shape).background(catalogSurface).border(1.dp, catalogBorder, shape).selectableGroup().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (option in VrCatalogTab.entries) {
            val interaction = remember { MutableInteractionSource() }
            val selected = tab == option
            Box(
                Modifier.weight(1f).defaultMinSize(minHeight = 52.dp)
                    .catalogTarget(interaction, selected = selected)
                    .selectable(
                        selected, interactionSource = interaction, indication = null, role = Role.Tab,
                        onClick = { select(option) },
                    ).padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Label(
                    stringResource(option.label), 16, color = if (selected) Palette.accentFill else catalogMuted,
                    bold = selected, lines = 1,
                )
            }
        }
    }
}

private fun LazyListScope.cinemaRows(
    api: NativeCatalog,
    shelf: VrCatalogShelf<VrCatalogMovie>,
    store: VrStereoStore,
    visible: MutableMap<Any, String>,
    wide: Boolean,
    compact: Boolean,
    inset: Dp,
    poster: Dp,
    open: (String) -> Unit,
    searchStereo: (String) -> Unit,
    selectedMovie: String?,
    focusHero: Boolean,
    heroFocused: () -> Unit,
    choose: (String) -> Unit,
    retry: () -> Unit,
) {
    val hero = shelf.items.firstOrNull { it.id == selectedMovie } ?: shelf.items.firstOrNull()
    if (hero == null) {
        item("cinema-status") {
            VrCatalogMessage(
                stringResource(when {
                    shelf.loading -> R.string.vr_catalog_movies_loading
                    shelf.incomplete -> R.string.vr_catalog_movies_failed
                    else -> R.string.vr_catalog_movies_empty
                }),
                inset, retry = retry.takeIf { shelf.incomplete && !shelf.loading },
            )
        }
        return
    }
    item("cinema-hero") {
        VrCinemaHero(
            api, hero, store.matches[hero.id].orEmpty(), store.checking == hero.id, visible,
            wide, compact, inset, focusHero, heroFocused, { open(hero.id) }, { searchStereo(hero.id) },
        )
    }
    val found = shelf.items.filter { it.id in store.matches }
    if (found.isNotEmpty()) item("cinema-found") {
        VrMovieRow(api, R.string.vr_catalog_found, found, store, visible, inset, poster, hero.id, choose)
    }
    val tagged = shelf.items.filter { it.tagged }
    if (tagged.isNotEmpty()) item("cinema-tagged") {
        VrMovieRow(api, R.string.vr_catalog_tagged, tagged, store, visible, inset, poster, hero.id, choose)
    }
    val theatrical = shelf.items.filterNot { it.animated || it.tagged }
    if (theatrical.isNotEmpty()) item("cinema-theatrical") {
        VrMovieRow(api, R.string.vr_catalog_theatrical, theatrical, store, visible, inset, poster, hero.id, choose)
    }
    val animation = shelf.items.filter { it.animated }
    if (animation.isNotEmpty()) item("cinema-animated") {
        VrMovieRow(api, R.string.vr_catalog_animation, animation, store, visible, inset, poster, hero.id, choose)
    }
    if (shelf.incomplete && !shelf.loading) item("cinema-partial") {
        VrCatalogMessage(stringResource(R.string.vr_catalog_movies_partial), inset, retry = retry)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VrCinemaHero(
    api: NativeCatalog,
    movie: VrCatalogMovie,
    labels: Set<String>,
    checking: Boolean,
    visible: MutableMap<Any, String>,
    wide: Boolean,
    compact: Boolean,
    inset: Dp,
    focusHero: Boolean,
    heroFocused: () -> Unit,
    open: () -> Unit,
    search: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val matched = labels.isNotEmpty()
    val shade = Color(0xFF0D1420)
    val art = movie.backdrop.ifBlank { movie.poster }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusHero) {
        if (focusHero) {
            focus.requestFocus()
            heroFocused()
        }
    }
    val minHeight = if (compact) 160.dp else if (wide) 336.dp else 284.dp
    Box(
        Modifier.trackVisibleMovie(movie.id, visible).fillMaxWidth().padding(horizontal = inset).defaultMinSize(minHeight = minHeight)
            .clip(shape).background(Brush.linearGradient(listOf(shade, Color(0xFF25424B))))
            .border(1.dp, catalogBorder, shape),
    ) {
        if (art.isNotBlank()) Art(api, art, Modifier.matchParentSize())
        Box(
            Modifier.matchParentSize().background(
                if (wide) Brush.horizontalGradient(
                    0f to shade, .38f to shade.copy(alpha = .94f), 1f to shade.copy(alpha = .08f),
                ) else Brush.verticalGradient(
                    0f to shade.copy(alpha = .16f), .38f to shade.copy(alpha = .88f), 1f to shade,
                ),
            ),
        )
        val padding = if (compact) PaddingValues(horizontal = 18.dp, vertical = 12.dp)
            else PaddingValues(start = if (wide) 34.dp else 18.dp, end = 18.dp, top = 40.dp, bottom = if (wide) 30.dp else 18.dp)
        Column(
            Modifier.align(Alignment.BottomStart).widthIn(max = 570.dp).fillMaxWidth()
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 9.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                VrCatalogBadge(
                    when {
                        matched -> labels.joinToString(" · ")
                        checking -> stringResource(R.string.vr_catalog_checking)
                        movie.tagged -> stringResource(R.string.vr_catalog_tag)
                        else -> stringResource(R.string.vr_catalog_released)
                    },
                    matched && "3D" !in labels,
                )
                if (movie.year.isNotBlank()) Label(movie.year, 15, color = catalogMuted, lines = 1)
            }
            Label(
                movie.title, if (compact) 28 else if (wide) 46 else 32, Modifier.semantics { heading() },
                color = catalogText, bold = true, lines = if (compact) 1 else 2,
            )
            if (!compact && movie.overview.isNotBlank()) Label(movie.overview, 16, color = catalogMuted, lines = if (wide) 3 else 2)
            FlowRow(
                Modifier.padding(top = if (compact) 0.dp else 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (movie.canSearch) VrCatalogAction(
                    stringResource(if (matched) R.string.vr_catalog_view_sources else R.string.vr_catalog_find_sources),
                    primary = true, icon = R.drawable.nav_search, modifier = Modifier.focusRequester(focus), action = search,
                )
                VrCatalogAction(
                    stringResource(R.string.vr_catalog_details), primary = !movie.canSearch,
                    modifier = if (movie.canSearch) Modifier else Modifier.focusRequester(focus),
                    action = open,
                )
            }
        }
    }
}

@Composable
private fun VrMovieRow(
    api: NativeCatalog,
    label: Int,
    movies: List<VrCatalogMovie>,
    store: VrStereoStore,
    visible: MutableMap<Any, String>,
    inset: Dp,
    width: Dp,
    selected: String,
    choose: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(
            stringResource(label), 24, Modifier.padding(horizontal = inset).semantics { heading() },
            color = catalogText, bold = true,
        )
        LazyRow(
            Modifier.selectableGroup(),
            contentPadding = PaddingValues(horizontal = inset, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(movies, key = { it.id }) { movie ->
                val labels = store.matches[movie.id].orEmpty()
                val hasMatch = labels.isNotEmpty()
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier.trackVisibleMovie(movie.id, visible).width(width).posterFeedback(interaction).clip(catalogCard)
                        .selectable(
                            movie.id == selected, interactionSource = interaction, indication = null, role = Role.Button,
                            onClick = { choose(movie.id) },
                        ),
                ) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(catalogCard).background(catalogSurface)
                            .border(if (movie.id == selected) 2.dp else 1.dp,
                                if (movie.id == selected) Palette.accentFill else catalogBorder, catalogCard),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (movie.poster.isNotBlank()) Art(api, movie.poster, Modifier.matchParentSize())
                        else VrCatalogIcon(R.drawable.nav_movies, catalogMuted, Modifier.size(36.dp))
                        if (hasMatch || store.checking == movie.id) {
                            Box(Modifier.align(Alignment.TopStart).padding(7.dp)) {
                                VrCatalogBadge(
                                    if (hasMatch) labels.joinToString(" · ") else stringResource(R.string.vr_catalog_checking),
                                    hasMatch && "3D" !in labels,
                                )
                            }
                        }
                    }
                    Label(
                        movie.title, 16, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                        color = catalogText, bold = true,
                    )
                    val caption = if (hasMatch) stringResource(R.string.vr_catalog_matched) else movie.year
                    if (caption.isNotBlank()) Label(
                        caption, 13, Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 4.dp),
                        color = if (hasMatch) catalogMatch else catalogMuted, lines = 2,
                    )
                }
            }
        }
    }
}

// Lazy layouts can precompose cards. Only count a card once it is in the viewport.
@Composable
private fun Modifier.trackVisibleMovie(id: String, visible: MutableMap<Any, String>): Modifier {
    val token = remember(id) { Any() }
    DisposableEffect(token, visible) { onDispose { visible.remove(token) } }
    return onGloballyPositioned {
        val bounds = it.boundsInWindow()
        if (bounds.width > it.size.width / 2f && bounds.height > it.size.height / 3f) {
            visible[token] = id
        } else {
            visible.remove(token)
        }
    }
}

private fun LazyListScope.panoramaRows(
    api: NativeCatalog,
    shelf: VrCatalogShelf<VrCatalogFile>,
    tab: VrCatalogTab,
    width: Dp,
    inset: Dp,
    openLibrary: (VrCatalogFile?) -> Unit,
    retry: () -> Unit,
) {
    val browse = { openLibrary(null) }
    val files = shelf.items.filter { it.projection == tab.projection }
    if (files.isEmpty()) {
        item("library-status") {
            val label = when {
                shelf.loading -> R.string.vr_catalog_library_loading
                shelf.incomplete -> R.string.vr_catalog_library_failed
                tab == VrCatalogTab.Hemisphere -> R.string.vr_catalog_empty_180
                else -> R.string.vr_catalog_empty_360
            }
            VrCatalogMessage(
                stringResource(label), inset,
                retry = retry.takeIf { shelf.incomplete },
                library = browse.takeUnless { shelf.loading },
            )
        }
        return
    }
    item("library-files") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(
                stringResource(R.string.vr_catalog_library_videos), 24,
                Modifier.padding(horizontal = inset).semantics { heading() },
                color = catalogText, bold = true,
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = inset, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(files, key = { it.id }) { file ->
                    VrPanoramaCard(api, file, tab, width) { openLibrary(file) }
                }
            }
        }
    }
    if (shelf.incomplete) item("library-partial") {
        VrCatalogMessage(stringResource(R.string.vr_catalog_library_failed), inset, retry, browse)
    }
}

@Composable
private fun VrPanoramaCard(api: NativeCatalog, file: VrCatalogFile, tab: VrCatalogTab, width: Dp, play: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier.width(width).posterFeedback(interaction).clip(catalogCard).background(catalogSurface)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = play),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9).background(
                Brush.linearGradient(listOf(Color(0xFF2D4650), Color(0xFF181F30))),
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (file.thumb.isNotBlank()) Art(api, file.thumb, Modifier.matchParentSize())
            VrCatalogIcon(
                R.drawable.nav_player, catalogText,
                Modifier.size(48.dp).background(Color(0xC0181E2A), RoundedCornerShape(24.dp)).padding(12.dp),
            )
            Box(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                VrCatalogBadge(stringResource(tab.label))
            }
        }
        Label(file.name, 16, Modifier.padding(12.dp), color = catalogText, bold = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VrCatalogMessage(
    text: String,
    inset: Dp,
    retry: (() -> Unit)? = null,
    library: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = inset).clip(catalogCard).background(catalogSurface)
            .border(1.dp, catalogBorder, catalogCard).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label(text, 16, color = catalogMuted, lines = Int.MAX_VALUE)
        if (retry != null || library != null) FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (library != null) VrCatalogAction(
                stringResource(R.string.vr_catalog_open_library), primary = true, icon = R.drawable.nav_library, action = library,
            )
            if (retry != null) VrCatalogAction(stringResource(R.string.catalog_retry), primary = library == null, action = retry)
        }
    }
}

@Composable
private fun VrCatalogBadge(label: String, matched: Boolean = false) {
    Label(
        label, 13, Modifier.background(Color(0xE2222A36), RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
        color = if (matched) catalogMatch else Palette.accentFill, bold = true, lines = 1,
    )
}

@Composable
private fun VrCatalogAction(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    action: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val ink = if (primary) Palette.accentInk else catalogText
    Row(
        modifier.defaultMinSize(minHeight = 56.dp).catalogTarget(interaction, primary = primary)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) VrCatalogIcon(icon, ink, Modifier.size(20.dp))
        Label(label, 16, color = ink, bold = true)
    }
}

@Composable
private fun Modifier.catalogTarget(
    interaction: MutableInteractionSource,
    selected: Boolean = false,
    primary: Boolean = false,
): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val edge = when {
        focused -> catalogText
        hovered -> Palette.accentFill
        selected -> Color(0xFF6D5831)
        else -> catalogBorder
    }
    val shape = catalogButton
    val clipped = clip(shape)
    val filled = if (primary) clipped.actionFill(Palette.accentFill) else {
        val fill = when {
            pressed -> Color(0xFF414B60)
            selected -> Color(0xFF393125)
            focused || hovered -> Color(0xFF2F394A)
            else -> Color(0xEF202735)
        }
        clipped.background(fill)
    }
    return filled.border(if (focused) 2.dp else 1.dp, edge, shape)
}

@Composable
private fun VrCatalogIcon(drawable: Int, tint: Color, modifier: Modifier) {
    Image(painterResource(drawable), null, modifier, colorFilter = ColorFilter.tint(tint))
}
