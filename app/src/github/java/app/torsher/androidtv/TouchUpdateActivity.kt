package app.torsher.androidtv

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

internal fun Context.touchUpdateIntent(): Intent? = Intent(this, TouchUpdateActivity::class.java)

internal fun Context.apkInstaller(file: File): Intent {
    val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private sealed interface UpdateState {
    data class Idle(val message: Int) : UpdateState
    data object Checking : UpdateState
    data class Offered(val update: TouchUpdate) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File, val message: Int = R.string.update_verified) : UpdateState
}

class TouchUpdateActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(TouchLanguage.wrap(newBase))

    private var state by mutableStateOf<UpdateState>(UpdateState.Idle(
        if (installedTouchRelease(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)?.prerelease != null)
            R.string.about_preview_hint else R.string.about_stable_hint,
    ))

    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val ready = state as? UpdateState.Ready ?: return@registerForActivityResult
        install(ready, ask = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TouchTheme.restore(this)
        setContentView(ComposeView(this).apply {
            setContent { UpdatePanel(state, ::advance, ::finish) }
        })
    }

    private fun advance() {
        when (val current = state) {
            is UpdateState.Idle -> {
                state = UpdateState.Checking
                lifecycleScope.launch {
                    state = try {
                        val update = availableUpdate(tv = BuildConfig.BUILD_TYPE == "tvPreview")
                        if (update == null) UpdateState.Idle(R.string.about_up_to_date)
                        else UpdateState.Offered(update)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        UpdateState.Idle(R.string.about_check_failed)
                    }
                }
            }
            is UpdateState.Offered -> {
                state = UpdateState.Downloading(0)
                lifecycleScope.launch {
                    state = try {
                        val file = downloadUpdate(applicationContext, current.update) { percent ->
                            runOnUiThread {
                                if (state is UpdateState.Downloading) state = UpdateState.Downloading(percent)
                            }
                        }
                        UpdateState.Ready(file)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        UpdateState.Idle(R.string.update_failed)
                    }
                }
            }
            is UpdateState.Ready -> install(current, ask = true)
            else -> Unit
        }
    }

    private fun install(ready: UpdateState.Ready, ask: Boolean) {
        if (!ready.file.isFile) {
            state = UpdateState.Idle(R.string.update_failed)
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                state = ready.copy(message = R.string.update_permission)
                if (ask) permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
            } else {
                state = ready.copy(message = R.string.update_verified)
                startActivity(apkInstaller(ready.file))
            }
        } catch (_: RuntimeException) {
            state = ready.copy(message = R.string.update_no_installer)
        }
    }
}

@Composable
private fun UpdatePanel(state: UpdateState, advance: () -> Unit, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    val message = when (state) {
        is UpdateState.Idle -> stringResource(state.message)
        is UpdateState.Checking -> stringResource(R.string.about_checking)
        is UpdateState.Offered -> stringResource(R.string.about_update_available, state.update.release.label)
        is UpdateState.Downloading -> stringResource(R.string.update_progress, state.percent)
        is UpdateState.Ready -> stringResource(state.message)
    }
    val action = when (state) {
        is UpdateState.Idle -> R.string.about_check_update
        is UpdateState.Offered -> R.string.update_download
        is UpdateState.Ready -> R.string.update_install
        else -> null
    }
    Box(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().padding(ScreenInset),
        contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()
            .background(Palette.panel, RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState())
            .padding(ScreenInset), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label(stringResource(R.string.touch_update_title), 24, bold = true)
            Label(BuildConfig.VERSION_NAME, 16, color = Palette.accent)
            Label(message, 16, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Palette.text, lines = 6)
            if (action != null) {
                TvAction(stringResource(action), Modifier.fillMaxWidth().focusRequester(focus), advance)
            }
            TvAction(stringResource(if (action == null) R.string.trailer_cancel else R.string.catalog_back),
                Modifier.fillMaxWidth().then(if (action == null) Modifier.focusRequester(focus) else Modifier), close)
        }
    }
    LaunchedEffect(action) { focus.requestFocus() }
}
