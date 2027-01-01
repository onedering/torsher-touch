package app.torsher.androidtv

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private val titleText = Color(0xFFF2F4F8)
private val titleMuted = Color(0xFFBBC1CA)

private data class TvTitlePage(val viewer: NativeCatalog.Viewer, val data: JSONObject) {
    val canWatch = !viewer.guest && (data.optBoolean("hasSources", true) || data.optBoolean("hasAddonStreams"))
    val seasons = data.objects("seasons").map { it.optInt("number", -1) }.filter { it >= 0 }.distinct()
    val firstSeason = seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull()
}

private suspend fun NativeCatalog.verifyTitleViewer(active: NativeCatalog.Viewer) {
    if (viewer(keepGuest = true) != active) throw NativeCatalog.Failure(409)
    checkEpoch(active.epoch)
}

@Composable
internal fun TvTitle(
    api: NativeCatalog,
    id: String,
    watch: (String) -> Unit,
    details: () -> Unit,
    trailer: (() -> Unit)?,
    back: () -> Unit,
) = key(api, id) {
    BackHandler(onBack = back)
    var page by remember { mutableStateOf<TvTitlePage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        failed = false
        try {
            require(titleKey.matches(id))
            val active = api.viewer(keepGuest = true)
            val title = api.title(id, active)
            api.verifyTitleViewer(active)
            require(title.homeName().isNotBlank())
            page = TvTitlePage(active, title)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            page = null
            failed = true
        }
    }

    val loaded = page
    if (loaded == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(tvInset),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Label(stringResource(if (failed) R.string.catalog_title_failed else R.string.catalog_loading_title),
                    20, color = titleMuted)
                if (failed) {
                    val first = remember { FocusRequester() }
                    TvAction(stringResource(R.string.catalog_retry), Modifier.focusRequester(first)) { attempt++ }
                    TvAction(stringResource(R.string.catalog_open_showcase), action = details)
                    TvAction(stringResource(R.string.catalog_back), action = back)
                    LaunchedEffect(Unit) { first.requestFocus() }
                }
            }
        }
    } else {
        TvTitleBody(api, id, loaded, watch, details, trailer, back) {
            page = null
            failed = true
        }
    }
}

@Composable
private fun TvTitleBody(
    api: NativeCatalog,
    id: String,
    page: TvTitlePage,
    watch: (String) -> Unit,
    details: () -> Unit,
    trailer: (() -> Unit)?,
    back: () -> Unit,
    onViewerChanged: () -> Unit,
) {
    val title = page.data
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val first = remember(page) { FocusRequester() }
    var focusOnEntry by remember(page) { mutableStateOf(true) }
    val pathId = remember(id) { Uri.encode(id, ":") }
    val sourcePath = "/title/$pathId/sources"
    val facts = remember(title, configuration) { title.facts(null, resources) }
    var season by remember(page) { mutableStateOf(page.firstSeason) }
    var attempt by remember(season) { mutableIntStateOf(0) }
    var seasonFailed by remember(season) { mutableStateOf(false) }
    val episodesBySeason = remember(page) { mutableStateMapOf<Int, List<JSONObject>>() }
    val selectedSeason = season

    LaunchedEffect(page, selectedSeason, attempt) {
        val number = selectedSeason ?: return@LaunchedEffect
        if (number in episodesBySeason) return@LaunchedEffect
        seasonFailed = false
        try {
            api.checkEpoch(page.viewer.epoch)
            val data = api.get("/api/catalog/titles/$pathId/seasons/$number", mapOf("language" to page.viewer.language))
            api.verifyTitleViewer(page.viewer)
            require(data.optInt("number", -1) == number && data.optJSONArray("episodes") != null)
            episodesBySeason[number] = data.objects("episodes")
                .filter { it.optInt("number") > 0 }.distinctBy { it.optInt("number") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NativeCatalog.Failure && e.sessionChanged) onViewerChanged() else seasonFailed = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val heroHeight = maxHeight * .74f
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            item("hero") {
                val addonSeason = page.firstSeason?.takeIf { title.optBoolean("hasAddonStreams") }
                val defaultSource = if (addonSeason != null) "$sourcePath?addonSeason=$addonSeason&addonEpisode=1"
                    else sourcePath
                TvTitleHero(api, title, heroHeight, first, if (page.canWatch) ({ watch(defaultSource) }) else null,
                    details, trailer)
                // The hero lives in a lazy list. Request focus only after its actions exist.
                LaunchedEffect(first) {
                    if (focusOnEntry) {
                        first.requestFocus()
                        focusOnEntry = false
                    }
                }
            }
            if (selectedSeason != null) {
                item("seasons") {
                    LazyRow(
                        Modifier.fillMaxWidth().focusGroup(),
                        contentPadding = PaddingValues(horizontal = tvInset),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(page.seasons, key = { it }) { number ->
                            val label = if (number == 0) stringResource(R.string.catalog_specials)
                                else stringResource(R.string.catalog_season, number)
                            TvAction(label, Modifier.semantics { selected = selectedSeason == number }) { season = number }
                        }
                    }
                }
                item("episode-heading") {
                    val seasonName = if (selectedSeason == 0) stringResource(R.string.catalog_specials)
                        else stringResource(R.string.catalog_season, selectedSeason)
                    Label(stringResource(R.string.tv_title_season_episodes, seasonName), 22,
                        Modifier.padding(horizontal = tvInset), color = titleText, bold = true)
                }
                val episodes = episodesBySeason[selectedSeason]
                if (episodes.isNullOrEmpty()) {
                    item("episode-status") {
                        Column(Modifier.padding(horizontal = tvInset), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val message = when {
                                seasonFailed -> R.string.tv_title_episodes_failed
                                episodes == null -> R.string.tv_title_episodes_loading
                                else -> R.string.tv_title_episodes_empty
                            }
                            Label(stringResource(message), 18, color = titleMuted)
                            if (seasonFailed) TvAction(stringResource(R.string.catalog_retry)) { attempt++ }
                        }
                    }
                } else {
                    items(episodes, key = { "$selectedSeason:${it.optInt("number")}" }) { episode ->
                        val number = episode.optInt("number")
                        val code = stringResource(R.string.catalog_episode_code, selectedSeason, number)
                        val name = episode.homeName()
                        val label = if (name.isBlank()) code else "$code  ·  $name"
                        if (page.canWatch) {
                            TvAction(label, Modifier.padding(horizontal = tvInset)) {
                                watch("$sourcePath?season=$selectedSeason&episode=$number")
                            }
                        } else {
                            Label(label, 18, Modifier.padding(horizontal = tvInset), color = titleText)
                        }
                    }
                }
            }
            if (facts.isNotEmpty()) item("facts") {
                Column(Modifier.padding(horizontal = tvInset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((name, value) in facts) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Label(name, 14, color = titleMuted)
                            Label(value, 16, color = titleText, lines = Int.MAX_VALUE)
                        }
                    }
                }
            }
            item("back") {
                TvAction(stringResource(R.string.catalog_back), Modifier.padding(horizontal = tvInset), action = back)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvTitleHero(
    api: NativeCatalog,
    title: JSONObject,
    height: Dp,
    first: FocusRequester,
    watch: (() -> Unit)?,
    details: () -> Unit,
    trailer: (() -> Unit)?,
) {
    val art = title.valueOfField("backdrop").ifBlank { title.valueOfField("poster") }
    Box(Modifier.fillMaxWidth().heightIn(min = height), contentAlignment = Alignment.BottomStart) {
        if (art.isNotEmpty()) {
            Art(api, art, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = .94f), .46f to Color.Black.copy(alpha = .77f), 1f to Color.Transparent,
            )))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = .14f), .46f to Color.Transparent, 1f to Color.Black,
            )))
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = tvInset, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Label(title.homeName(), 44, Modifier.fillMaxWidth(.77f), color = titleText, bold = true, lines = 3)
            val meta = title.titleMeta(LocalResources.current)
            val genres = title.optJSONArray("genres")
            val genreNames = (0 until (genres?.length() ?: 0)).mapNotNull { genres?.opt(it) as? String }
                .filter(String::isNotBlank).take(3)
            val line = (listOf(meta).filter(String::isNotBlank) + genreNames).joinToString("  ·  ")
            if (line.isNotEmpty()) Label(line, 17, color = titleMuted, lines = 2)
            val scores = title.scoreLine()
            if (scores.isNotEmpty()) Label(scores, 17, color = Palette.accentFill, bold = true)
            val synopsis = title.valueOfField("overview")
            if (synopsis.isNotBlank()) Label(synopsis, 18, Modifier.fillMaxWidth(.72f), color = titleText, lines = 6)
            FlowRow(
                Modifier.padding(top = 8.dp).focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (watch != null) {
                    TvAction(stringResource(R.string.catalog_watch), Modifier.focusRequester(first), action = watch)
                    if (trailer != null) TvAction(stringResource(R.string.catalog_open_trailer), action = trailer)
                    TvAction(stringResource(R.string.tv_title_details), action = details)
                } else {
                    TvAction(stringResource(R.string.tv_title_details), Modifier.focusRequester(first), action = details)
                    if (trailer != null) TvAction(stringResource(R.string.catalog_open_trailer), action = trailer)
                }
            }
        }
    }
}
