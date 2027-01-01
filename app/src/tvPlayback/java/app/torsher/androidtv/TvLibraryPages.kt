@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.torsher.androidtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

@Composable
internal fun TvSearch(api: NativeCatalog, open: (String) -> Unit, fallback: () -> Unit) {
    val configuration = LocalConfiguration.current
    var query by rememberSaveable { mutableStateOf("") }
    var retry by remember(api, query) { mutableIntStateOf(0) }
    var cards by remember(api, configuration, query, retry) { mutableStateOf<List<JSONObject>?>(null) }
    var failed by remember(api, configuration, query, retry) { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }

    LaunchedEffect(api, configuration, query, retry) {
        try {
            val items = if (query.isEmpty()) api.grid("").items else api.search(query)
            cards = items.filter { it.homeId().isNotBlank() }.distinctBy { it.homeId() }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            failed = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        TvSearchControls(query, searchFocus, fallback) { query = it }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp)) {
            val items = cards
            when {
                failed -> item {
                    TvLibraryStatus(R.string.catalog_load_failed) {
                        searchFocus.requestFocus()
                        retry++
                    }
                }
                items == null -> item {
                    TvLibraryStatus(if (query.isEmpty()) R.string.catalog_loading else R.string.catalog_searching)
                }
                items.isEmpty() -> item { TvLibraryStatus(R.string.catalog_no_results) }
                else -> item(key = query) {
                    val title = stringResource(if (query.isEmpty()) R.string.catalog_trending else R.string.tv_search_results)
                    TvShelf(api, title, items, cardId = { it.homeId() }, open = open)
                }
            }
        }
    }
}

@Composable
private fun TvSearchControls(
    query: String,
    searchFocus: FocusRequester,
    fallback: () -> Unit,
    search: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val placeholder = stringResource(R.string.catalog_movies_and_series)

    fun stopEditing() {
        keyboard?.hide()
        restoreFocus = true
        editing = false
    }

    fun submit() {
        search(draft.trim())
        stopEditing()
    }

    BackHandler(enabled = editing) { stopEditing() }
    LaunchedEffect(editing) {
        if (editing) {
            searchFocus.requestFocus()
            keyboard?.show()
        } else if (restoreFocus) {
            searchFocus.requestFocus()
            restoreFocus = false
        }
    }

    if (editing) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = tvInset, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var focused by remember { mutableStateOf(false) }
            val shape = RoundedCornerShape(24.dp)
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).focusRequester(searchFocus)
                    .onFocusChanged { focused = it.isFocused }
                    .heightIn(min = 52.dp).background(Palette.surface, shape)
                    .border(if (focused) 3.dp else 1.dp, if (focused) Palette.focus else Palette.muted, shape)
                    .padding(horizontal = 16.dp),
                textStyle = TextStyle(color = Palette.text, fontSize = 18.sp),
                cursorBrush = SolidColor(Palette.accent),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (draft.isBlank()) Label(placeholder, 18, color = Palette.muted, lines = 1)
                        field()
                    }
                },
            )
            TvAction(stringResource(R.string.touch_search)) { submit() }
        }
    } else {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = tvInset, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvAction(query.ifEmpty { placeholder }, Modifier.widthIn(max = 320.dp).focusRequester(searchFocus)) {
                draft = query
                editing = true
            }
            if (query.isNotEmpty()) {
                TvAction(stringResource(R.string.catalog_clear_search)) {
                    searchFocus.requestFocus()
                    search("")
                }
            }
            TvAction(stringResource(R.string.catalog_open_showcase), action = fallback)
        }
    }
}

private enum class TvMineSection(val title: Int, val empty: Int) {
    WATCHLIST(R.string.stats_watchlist, R.string.catalog_watchlist_empty),
    WATCHED(R.string.stats_watched, R.string.catalog_watched_empty),
}

@Composable
internal fun TvMine(api: NativeCatalog, open: (String) -> Unit, fallback: () -> Unit, library: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(TvMineSection.WATCHLIST) }

    Column(Modifier.fillMaxSize()) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = tvInset, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (list in TvMineSection.entries) {
                TvAction(stringResource(list.title), Modifier.semantics { selected = section == list }) {
                    section = list
                }
            }
            TvAction(stringResource(R.string.catalog_all_sections), action = fallback)
            TvAction(stringResource(R.string.nav_library), action = library)
        }
        key(api, section, LocalConfiguration.current) {
            TvMineShelf(api, section, open, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TvMineShelf(api: NativeCatalog, section: TvMineSection, open: (String) -> Unit, modifier: Modifier) {
    val watched = section == TvMineSection.WATCHED
    var viewer by remember { mutableStateOf<NativeCatalog.Viewer?>(null) }
    var cards by remember { mutableStateOf(emptyList<JSONObject>()) }
    var offset by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }

    LaunchedEffect(request) {
        try {
            val reads = MineReads()
            val active = reads.read { api.viewer() }
            if (viewer != active) {
                cards = emptyList()
                offset = 0
                more = false
                viewer = active
            }
            val query = mapOf("offset" to offset.toString(), "language" to active.language, "sort" to "added")
            val data = reads.read {
                if (watched) {
                    api.get("/api/mine/v1/watched", query + mapOf("expectedProfileId" to active.id, "limit" to "40"))
                } else {
                    api.get("/api/mine/items", query + mapOf("section" to "watchlist", "kind" to "all", "rating" to "any"))
                }
            }
            if ((watched || data.has("profileId")) && data.optString("profileId") != active.id) {
                throw NativeCatalog.Failure(409)
            }
            if (reads.read { api.viewer() } != active) throw NativeCatalog.Failure(409)
            val items = data.getJSONArray("items")
            val batch = List(items.length()) { index ->
                val item = items.getJSONObject(index)
                val id = item.valueOfField(if (watched) "titleId" else "id")
                require(id.isNotBlank())
                if (watched) {
                    val metadata = item.optJSONObject("metadata")
                    JSONObject().put("id", id).put("title", metadata?.homeName().orEmpty().ifEmpty { id })
                        .put("poster", metadata?.opt("poster")).put("year", metadata?.opt("year"))
                } else item
            }
            cards = (cards + batch).distinctBy { it.getString("id") }
            offset += batch.size
            more = batch.isNotEmpty() && offset < data.optInt("total", offset)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            cards = emptyList()
            offset = 0
            more = false
            failed = true
        } finally {
            loading = false
        }
    }

    fun load() {
        loading = true
        failed = false
        request++
    }

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cards.isNotEmpty()) item {
            TvShelf(api, stringResource(section.title), cards, open = open)
        }
        if (loading || failed || cards.isEmpty() || more) item {
            when {
                failed -> TvLibraryStatus(R.string.catalog_list_failed) { load() }
                loading -> TvLibraryStatus(R.string.catalog_loading)
                cards.isEmpty() -> TvLibraryStatus(section.empty)
                more -> Box(Modifier.padding(horizontal = tvInset)) {
                    TvAction(stringResource(R.string.catalog_show_more)) { load() }
                }
            }
        }
    }
}

@Composable
private fun TvLibraryStatus(message: Int, retry: (() -> Unit)? = null) {
    Column(
        Modifier.padding(horizontal = tvInset),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label(stringResource(message), 18, color = Palette.muted, lines = 3)
        if (retry != null) TvAction(stringResource(R.string.catalog_retry), action = retry)
    }
}
