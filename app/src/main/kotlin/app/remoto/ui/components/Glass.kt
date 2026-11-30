package app.remoto.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass

/** A frosted-glass container (see [glass]). */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RemotoShapes.Card,
    fill: Color = Remoto.colors.glass,
    border: Color = Remoto.colors.glassBorder,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.glass(shape, Remoto.colors, fill, border), content = content)
}
