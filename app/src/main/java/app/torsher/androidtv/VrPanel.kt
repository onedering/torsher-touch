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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val vrSurface = Color(0xF516181F)
private val vrBorder = Color(0xFF353741)
private val vrText = Color(0xFFF4F3F4)
private val vrMuted = Color(0xFFB7B6BF)
private val vrControlSurface = Color(0xFF20222B)
private val vrAccent get() = Palette.accentFill
private val vrPanelShape = RoundedCornerShape(24.dp)
private val vrTargetShape = RoundedCornerShape(16.dp)

private val vrDestinations = listOf(
    TouchAction.Home to R.drawable.nav_home,
    TouchAction.VrCatalog to R.drawable.nav_vr,
    TouchAction.Discover to R.drawable.nav_discover,
    TouchAction.Search to R.drawable.nav_search,
    TouchAction.Library to R.drawable.nav_library,
    TouchAction.Profile to R.drawable.nav_profile,
)

@Composable
internal fun VrPanel(route: String, onSelect: (TouchAction) -> Unit) {
    val selected = when (route.substringBefore('?').trimEnd('/')) {
        "/vr" -> TouchAction.VrCatalog
        "/library", "/mine", "/home-video" -> TouchAction.Library
        else -> tabFor(route)
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().background(
            Brush.verticalGradient(listOf(Color(0xFF0D0E13), Color(0xFF07080B)))
        ).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val wide = maxWidth >= 840.dp
        val showLabels = maxWidth >= 468.dp
        val inset = if (maxWidth >= 372.dp) 12.dp else 2.dp
        val scrollTabs = maxWidth < 336.dp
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
    format: VrFormat = VrFormat(),
    detected: VrFormat = VrFormat(),
    canStereo: Boolean = true,
    canPanorama: Boolean = true,
    canCurve: Boolean = true,
    canFlip: Boolean = false,
    surfaceFlip: Boolean = false,
    onSurfaceFlip: () -> Unit = {},
    onFormat: (VrFormat) -> Unit = {},
) {
    var expanded by remember(immersive) { mutableStateOf(false) }
    var showFormat by remember(immersive, expanded) { mutableStateOf(false) }
    var visible by remember(immersive, interactionCount, expanded) { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(immersive, interactionCount, expanded) {
        if (!expanded) {
            kotlinx.coroutines.delay(5000L)
            visible = false
        }
    }
    if (!visible) return
    BackHandler(enabled = immersive && expanded) {
        if (showFormat) showFormat = false else expanded = false
    }

    val screen = stringResource(R.string.vr_screen)
    val browse = stringResource(R.string.vr_browse)
    val panel = modifier.clip(vrPanelShape).background(vrSurface).border(1.dp, vrBorder, vrPanelShape)
    if (!immersive) {
        Column(panel.padding(4.dp), horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                VrControl(browse, onBrowse, icon = R.drawable.nav_catalog)
                VrControl(stringResource(R.string.vr_enter_cinema), onEnter, icon = R.drawable.nav_player, primary = true)
            }
            // Keep the recovery switch outside OpenXR so it stays readable even with a wrong origin.
            if (canFlip) {
                val state = stringResource(if (surfaceFlip) R.string.vr_swap_on else R.string.vr_swap_off)
                VrControl(stringResource(R.string.vr_surface_flip, state), onSurfaceFlip)
            }
        }
    } else if (!expanded) {
        Box(panel.padding(4.dp)) {
            VrControl(screen, { expanded = true }, icon = R.drawable.nav_panel)
        }
    } else {
        val formatTitle = stringResource(R.string.vr_video_format)
        val title = if (showFormat) formatTitle else screen
        val effective = format.resolve(detected).supported(canStereo, canPanorama, canCurve, canFlip)
        Column(
            panel.widthIn(max = 300.dp).fillMaxWidth().semantics { paneTitle = title },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(title, 17, Modifier.weight(1f).semantics { heading() }, color = vrText, bold = true)
                if (showFormat) {
                    VrControl("‹", { showFormat = false }, name = stringResource(R.string.vr_back_to_screen))
                } else {
                    VrControl("×", { expanded = false }, name = stringResource(R.string.vr_close_controls))
                }
            }
            key(showFormat) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (showFormat) {
                        VrFormatControls(format, detected, effective, canStereo, canPanorama, canCurve, canFlip, onFormat)
                    } else {
                        if (effective.projection == VrProjection.Flat || effective.projection == VrProjection.Curved) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(vrTargetShape).background(vrControlSurface),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                VrControl("−", onShrink, enabled = canShrink, name = stringResource(R.string.vr_screen_shrink))
                                Label(stringResource(R.string.vr_scale_percent, scalePercent), 18, color = vrText, bold = true)
                                VrControl("+", onEnlarge, enabled = canEnlarge, name = stringResource(R.string.vr_screen_enlarge))
                            }
                        }
                        VrControl(
                            formatTitle, { showFormat = true }, Modifier.fillMaxWidth(), icon = R.drawable.nav_settings,
                            detail = stringResource(
                                R.string.vr_format_summary,
                                stringResource(effective.projection.label),
                                stringResource(effective.stereo.label),
                            ),
                        )
                        VrControl(stringResource(R.string.vr_recenter), onRecenter, Modifier.fillMaxWidth(), primary = true)
                        VrControl(browse, {
                            expanded = false
                            onBrowse()
                        }, Modifier.fillMaxWidth())
                        VrControl(stringResource(R.string.vr_exit_cinema), onExit, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

private val VrProjection.label: Int get() = when (this) {
    VrProjection.Auto -> R.string.vr_format_auto
    VrProjection.Flat -> R.string.vr_projection_flat
    VrProjection.Fill -> R.string.vr_projection_fill
    VrProjection.Fit -> R.string.vr_projection_fit
    VrProjection.Curved -> R.string.vr_projection_curved
    VrProjection.HalfSphere -> R.string.vr_projection_180
    VrProjection.Sphere -> R.string.vr_projection_360
}

private val VrStereo.label: Int get() = when (this) {
    VrStereo.Auto -> R.string.vr_format_auto
    VrStereo.Mono -> R.string.vr_stereo_mono
    VrStereo.SideBySide -> R.string.vr_stereo_sbs
    VrStereo.TopBottom -> R.string.vr_stereo_ou
}

private val VrPacking.label: Int get() = when (this) {
    VrPacking.Auto -> R.string.vr_format_auto
    VrPacking.Half -> R.string.vr_packing_half
    VrPacking.Full -> R.string.vr_packing_full
}

@Composable
private fun VrFormatControls(
    format: VrFormat,
    detected: VrFormat,
    effective: VrFormat,
    canStereo: Boolean,
    canPanorama: Boolean,
    canCurve: Boolean,
    canFlip: Boolean,
    onFormat: (VrFormat) -> Unit,
) {
    val projectionOptions = VrProjection.entries.filter { option ->
        VrFormat(projection = option).supported(canStereo, canPanorama, canCurve).projection == option
    }
    val autoProjection = format.copy(projection = VrProjection.Auto).resolve(detected)
        .supported(canStereo, canPanorama, canCurve).projection
    VrFormatOptions(
        title = stringResource(R.string.vr_projection),
        options = projectionOptions,
        selected = if (format.projection == VrProjection.Auto) VrProjection.Auto else effective.projection,
        label = { it.label },
        automatic = VrProjection.Auto,
        autoDetail = autoProjection.label,
        onSelect = { onFormat(format.copy(projection = it)) },
    )
    if (canStereo) {
        val autoStereo = format.copy(stereo = VrStereo.Auto).resolve(detected).stereo
        VrFormatOptions(
            title = stringResource(R.string.vr_stereo),
            options = VrStereo.entries,
            selected = format.stereo,
            label = { it.label },
            automatic = VrStereo.Auto,
            autoDetail = autoStereo.label,
            onSelect = { onFormat(format.copy(stereo = it)) },
        )
    }
    if (effective.stereo != VrStereo.Mono) {
        val autoPacking = format.copy(packing = VrPacking.Auto).resolve(detected).packing
        VrFormatOptions(
            title = stringResource(R.string.vr_packing),
            options = VrPacking.entries,
            selected = format.packing,
            label = { it.label },
            automatic = VrPacking.Auto,
            autoDetail = autoPacking.label,
            onSelect = { onFormat(format.copy(packing = it)) },
        )
        val swapped = effective.swapEyes
        val interaction = remember { MutableInteractionSource() }
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp).vrTarget(interaction, selected = swapped)
                .toggleable(value = swapped, interactionSource = interaction, indication = null,
                    role = Role.Switch, onValueChange = { onFormat(format.copy(swapEyes = !format.swapEyes)) })
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(stringResource(R.string.vr_swap_eyes), 15, Modifier.weight(1f), color = vrText, bold = true)
            Label(stringResource(if (swapped) R.string.vr_swap_on else R.string.vr_swap_off), 14,
                Modifier.clearAndSetSemantics {}, color = if (swapped) vrAccent else vrMuted)
        }
    }
    VrFormatOptions(
        title = stringResource(R.string.vr_orientation),
        options = VrOrientation.entries.filter { it != VrOrientation.FlipY || canFlip },
        selected = effective.orientation,
        label = {
            when (it) {
                VrOrientation.Normal -> R.string.vr_orientation_normal
                VrOrientation.FlipY -> R.string.vr_orientation_flip
                VrOrientation.Rotate180 -> R.string.vr_orientation_rotate
            }
        },
        onSelect = { onFormat(format.copy(orientation = it)) },
    )
    VrControl(stringResource(R.string.vr_format_reset), { onFormat(VrFormat()) }, Modifier.fillMaxWidth(),
        enabled = format != VrFormat())
}

@Composable
private fun <T> VrFormatOptions(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    automatic: T? = null,
    autoDetail: Int? = null,
    onSelect: (T) -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(vrTargetShape).background(vrControlSurface)
            .selectableGroup().padding(6.dp),
    ) {
        val rows = when {
            maxWidth < 220.dp -> options.chunked(1)
            options.size % 2 == 0 -> options.chunked(2)
            else -> listOf(options.take(1)) + options.drop(1).chunked(2)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(title, 14, Modifier.padding(start = 6.dp, top = 4.dp).semantics { heading() },
                color = vrMuted, bold = true)
            for (row in rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (option in row) {
                        val interaction = remember { MutableInteractionSource() }
                        val active = option == selected
                        Column(
                            Modifier.weight(1f).defaultMinSize(minHeight = 54.dp)
                                .vrTarget(interaction, selected = active)
                                .selectable(selected = active, role = Role.RadioButton, interactionSource = interaction,
                                    indication = null, onClick = { onSelect(option) })
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Label(stringResource(label(option)), 15, color = if (active) vrAccent else vrText, bold = true)
                            if (option == automatic && autoDetail != null) {
                                Label(stringResource(autoDetail), 13, color = vrMuted)
                            }
                        }
                    }
                }
            }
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
    detail: String? = null,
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
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(label, if (name == null) 15 else 24, color = ink, bold = true)
            if (detail != null) Label(detail, 13, color = vrMuted)
        }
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
    return clip(vrTargetShape)
        .then(if (primary) Modifier.actionFill(fill) else Modifier.background(fill))
        .border(1.dp, stroke, vrTargetShape)
}
