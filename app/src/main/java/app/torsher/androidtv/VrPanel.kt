package app.torsher.androidtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val vrSurface = Color(0xF516181F)
private val vrBorder = Color(0xFF353741)
private val vrText = Color(0xFFF4F3F4)
private val vrMuted = Color(0xFFB7B6BF)
private val vrAccent get() = Palette.accentFill
private val vrPanelShape = RoundedCornerShape(24.dp)
private val vrTargetShape = RoundedCornerShape(16.dp)

private val vrDestinations = listOf(
    TouchAction.Home to R.drawable.nav_home,
    TouchAction.Discover to R.drawable.nav_discover,
    TouchAction.Search to R.drawable.nav_search,
    TouchAction.Library to R.drawable.nav_library,
    TouchAction.Profile to R.drawable.nav_profile,
)

@Composable
internal fun VrPanel(route: String, onSelect: (TouchAction) -> Unit) {
    val selected = when (route.substringBefore('?').trimEnd('/')) {
        "/library", "/mine", "/home-video" -> TouchAction.Library
        else -> tabFor(route)
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().background(
            Brush.verticalGradient(listOf(Color(0xFF0D0E13), Color(0xFF07080B)))
        ).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val wide = maxWidth >= 720.dp
        val showLabels = maxWidth >= 396.dp
        val inset = if (maxWidth >= 372.dp) 12.dp else 2.dp
        val scrollTabs = maxWidth < 320.dp
        Row(
            modifier = Modifier.padding(horizontal = inset).widthIn(max = 920.dp).fillMaxWidth()
                .clip(vrPanelShape).background(vrSurface).border(1.dp, vrBorder, vrPanelShape)
                .selectableGroup().padding(4.dp)
                .then(if (scrollTabs) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for ((action, icon) in vrDestinations) {
                val label = stringResource(action.label)
                val active = action == selected
                val interaction = remember { MutableInteractionSource() }
                val target = (if (scrollTabs) Modifier.width(60.dp) else Modifier.weight(1f))
                    .defaultMinSize(minHeight = 60.dp)
                    .vrTarget(interaction, active)
                    .selectable(
                        selected = active, role = Role.Tab, interactionSource = interaction,
                        indication = null, onClick = { onSelect(action) },
                    )
                    .padding(vertical = 6.dp)
                val ink = if (active) vrAccent else vrText
                if (wide) {
                    Row(
                        target, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VrIcon(icon, ink)
                        Label(label, 16, color = ink, bold = active, lines = 1)
                    }
                } else {
                    Column(
                        target.then(if (showLabels) Modifier else Modifier.semantics { contentDescription = label }),
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        VrIcon(icon, ink)
                        if (showLabels) Label(label, 13, color = ink, bold = active, lines = 1)
                    }
                }
            }
        }
    }
}

/** Host at a corner of the video with wrap-content bounds. The installed player owns transport. */
@Composable
internal fun VrCinemaControls(
    immersive: Boolean,
    scalePercent: Int,
    canShrink: Boolean,
    canEnlarge: Boolean,
    onEnter: () -> Unit,
    onShrink: () -> Unit,
    onEnlarge: () -> Unit,
    onRecenter: () -> Unit,
    onBrowse: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    interactionCount: Int = 0,
) {
    var expanded by remember(immersive) { mutableStateOf(false) }
    var visible by remember(immersive, interactionCount, expanded) { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(immersive, interactionCount, expanded) {
        if (!expanded) {
            kotlinx.coroutines.delay(5000L)
            visible = false
        }
    }
    if (!visible) return
    BackHandler(enabled = immersive && expanded) { expanded = false }

    val screen = stringResource(R.string.vr_screen)
    val browse = stringResource(R.string.vr_browse)
    val panel = modifier.clip(vrPanelShape).background(vrSurface).border(1.dp, vrBorder, vrPanelShape)
    if (!immersive) {
        Row(panel.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            VrControl(browse, onBrowse, icon = R.drawable.nav_catalog)
            VrControl(stringResource(R.string.vr_enter_cinema), onEnter, icon = R.drawable.nav_player, primary = true)
        }
    } else if (!expanded) {
        Box(panel.padding(4.dp)) {
            VrControl(screen, { expanded = true }, icon = R.drawable.nav_panel)
        }
    } else {
        Column(
            panel.widthIn(max = 300.dp).semantics { paneTitle = screen }
                .verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(screen, 17, color = vrText, bold = true)
                VrControl("×", { expanded = false }, name = stringResource(R.string.vr_close_controls))
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(vrTargetShape).background(Color(0xFF20222B)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VrControl("−", onShrink, enabled = canShrink, name = stringResource(R.string.vr_screen_shrink))
                Label(stringResource(R.string.vr_scale_percent, scalePercent), 18, color = vrText, bold = true)
                VrControl("+", onEnlarge, enabled = canEnlarge, name = stringResource(R.string.vr_screen_enlarge))
            }
            VrControl(stringResource(R.string.vr_recenter), onRecenter, Modifier.fillMaxWidth(), primary = true)
            VrControl(browse, {
                expanded = false
                onBrowse()
            }, Modifier.fillMaxWidth())
            VrControl(stringResource(R.string.vr_exit_cinema), onExit, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun VrControl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    name: String? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val ink = when {
        !enabled -> vrMuted.copy(alpha = .52f)
        primary -> Palette.accentInk
        else -> vrText
    }
    Row(
        modifier.defaultMinSize(minWidth = 60.dp, minHeight = 60.dp).vrTarget(interaction, primary = primary)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (name == null) Modifier else Modifier.semantics { contentDescription = name })
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) VrIcon(icon, ink)
        Label(label, if (name == null) 15 else 24, color = ink, bold = true)
    }
}

@Composable
private fun VrIcon(icon: Int, ink: Color) {
    Image(painterResource(icon), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(ink))
}

@Composable
private fun Modifier.vrTarget(
    interaction: MutableInteractionSource,
    selected: Boolean = false,
    primary: Boolean = false,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val fill = when {
        primary && pressed -> Color(0xFFCFA141)
        primary && (focused || hovered) -> Color(0xFFF5CE74)
        primary -> vrAccent
        pressed -> Color(0xFF3D3323)
        selected -> Color(0xFF2C281F)
        focused || hovered -> Color(0xFF2C303A)
        else -> Color.Transparent
    }
    val stroke = when {
        focused -> vrText
        hovered -> vrAccent
        selected -> Color(0xFF675333)
        else -> Color.Transparent
    }
    return clip(vrTargetShape).background(fill).border(1.dp, stroke, vrTargetShape)
}
