package app.torsher.androidtv

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun TvOptionsDialog(initial: TvOptions, close: () -> Unit, save: (TvOptions) -> Unit) {
    var options by remember { mutableStateOf(initial) }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(ScreenInset), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()
                .background(Palette.panel, RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState()).padding(ScreenInset),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Label(stringResource(R.string.tv_options), 23, bold = true)
                val hasChannels = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                val canEditShelves = hasChannels && initial.canEditShelves
                if (hasChannels) {
                    val notice = if (canEditShelves) R.string.tv_privacy_home else R.string.tv_shelves_unverified
                    Label(stringResource(notice), 15, color = Palette.muted, lines = Int.MAX_VALUE)
                    TvSettingToggle(stringResource(R.string.tv_watch_next), options.resume,
                        if (canEditShelves) Modifier.focusRequester(first) else Modifier, available = canEditShelves) {
                        options = options.copy(resume = it)
                    }
                    TvSettingToggle(stringResource(R.string.tv_own_channel), options.channel, available = canEditShelves) {
                        options = options.copy(channel = it)
                    }
                }
                Label(stringResource(R.string.tv_skip_notice), 15, color = Palette.muted, lines = Int.MAX_VALUE)
                TvSettingToggle(stringResource(R.string.tv_auto_intro), options.intro,
                    if (!canEditShelves) Modifier.focusRequester(first) else Modifier) { options = options.copy(intro = it) }
                TvSettingToggle(stringResource(R.string.tv_auto_credits), options.credits) {
                    options = options.copy(credits = it)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvAction(stringResource(R.string.tv_hyperhdr_save), Modifier.weight(1f)) { save(options) }
                    TvAction(stringResource(R.string.tv_hyperhdr_cancel), Modifier.weight(1f), close)
                }
            }
        }
        LaunchedEffect(first) { first.requestFocus() }
    }
}
