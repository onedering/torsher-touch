package app.torsher.androidtv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** Browsing is read-only until the viewer confirms leaving the current title. */
@Composable
internal fun CinemaShelf(api: NativeCatalog, close: () -> Unit, open: (String) -> Unit) {
    val res = LocalResources.current
    var retry by remember { mutableIntStateOf(0) }
    var rows by remember(api) { mutableStateOf<List<HomeShelfData>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(api, retry) {
        failed = false
        try {
            rows = api.home("all", fresh = retry > 0).payload.homeShelves(res)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.width(372.dp).fillMaxHeight().background(Color(0xFA11141A)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(stringResource(R.string.vr_catalog), 24, Modifier.weight(1f), Color.White, true)
            ShelfAction(R.string.vr_close, close)
        }
        val selected = choice
        if (selected != null) {
            Spacer(Modifier.height(16.dp))
            Label(selected.homeName(), 23, color = Color.White, bold = true)
            Label(stringResource(R.string.vr_confirm), 16, Modifier.padding(vertical = 14.dp), Color.LightGray, lines = 5)
            ShelfAction(R.string.vr_open) { open(selected.homeId()) }
            ShelfAction(R.string.vr_back) { choice = null }
        } else if (failed || rows?.isEmpty() == true) {
            ShelfAction(R.string.vr_retry) { retry++ }
        } else if (rows == null) {
            Label(stringResource(R.string.vr_loading), 18, color = Color.LightGray)
        } else LazyColumn {
            rows.orEmpty().forEach { section ->
                item { Label(section.label, 19, Modifier.padding(vertical = 12.dp), Color.White, true) }
                items(section.cards) { card ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).posterAction(RoundedCornerShape(8.dp)) {
                        choice = card
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val art = listOf("backdrop","image","poster").map { card.optString(it) }
                            .firstOrNull { it.isNotBlank() && it != "null" }
                        if (art != null) Art(api, art, Modifier.size(100.dp,64.dp).clip(RoundedCornerShape(8.dp)))
                        Column(Modifier.padding(start = 10.dp)) {
                            Label(card.homeName(), 17, color = Color.White)
                            Label(card.captionHome(), 14, color = Color.LightGray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfAction(label: Int, click: () -> Unit) {
    Box(Modifier.heightIn(min = 60.dp).clickable(role = Role.Button, onClick = click)
        .padding(12.dp), contentAlignment = Alignment.Center) {
        Label(stringResource(label), 17, color = Color(0xFFFFCB55), bold = true)
    }
}
