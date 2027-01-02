package app.torsher.androidtv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex

/** Leave layout and scroll positions fixed while the poster comes forward. */
@Composable
internal fun Modifier.posterFeedback(interaction: MutableInteractionSource): Modifier {
    val hover by interaction.collectIsHoveredAsState()
    val focus by interaction.collectIsFocusedAsState()
    val press by interaction.collectIsPressedAsState()
    return posterScale(hover || focus, press)
}

@Composable
internal fun Modifier.posterScale(highlighted: Boolean, pressed: Boolean): Modifier {
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 1.025f
            highlighted -> 1.055f
            else -> 1f
        },
        animationSpec = tween(if (pressed) 85 else 165), label = "Poster focus",
    )
    return zIndex(if (highlighted || pressed) 1f else 0f)
        .graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
internal fun Modifier.posterAction(shape: Shape, open: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return posterFeedback(interaction).clip(shape)
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = open)
}

/** The center keeps the theme's original accent and text contrast. */
internal fun Modifier.actionFill(color: Color): Modifier = background(
    Brush.linearGradient(listOf(
        lerp(color, Color.White.copy(alpha = color.alpha), .18f),
        color,
        lerp(color, Color(0xFFFF792D).copy(alpha = color.alpha), .28f),
    ))
)
