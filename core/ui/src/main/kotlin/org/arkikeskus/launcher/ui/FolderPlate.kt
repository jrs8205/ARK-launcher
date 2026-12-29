package org.arkikeskus.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.arkikeskus.launcher.model.IconShape
import org.arkikeskus.launcher.model.iconShapePath
import org.arkikeskus.launcher.ui.component.LocalIconShape

@Composable
fun folderPlateShape(systemRadius: Dp): Shape {
    val shape = LocalIconShape.current
    return remember(shape, systemRadius) {
        if (shape == IconShape.SYSTEM) RoundedCornerShape(systemRadius) else GenericShape { size, _ ->
            addPath(checkNotNull(iconShapePath(shape, size.minDimension)).asComposePath())
        }
    }
}

/** Keep the two original layouts for System. For other shapes leave a rounding margin inside
 * the central square that fits even the hexagon, including the space between the four slots. */
@Composable
fun FolderPlate(
    size: Dp,
    color: Color,
    description: String?,
    drawer: Boolean,
    slot: @Composable (Int, Dp) -> Unit,
) {
    val system = LocalIconShape.current == IconShape.SYSTEM
    val scale = size / (if (drawer) 56.dp else 52.dp)
    val gap = 2.dp * scale
    val mini = if (system) (if (drawer) 18.dp else 17.dp) * scale else (size * 0.59f - gap) / 2
    Box(
        modifier = Modifier.size(size)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
            .background(color, folderPlateShape(if (drawer) 16.dp else 15.dp))
            .padding((if (drawer) 7.dp else 6.dp) * scale),
        contentAlignment = Alignment.Center,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    slot(row * 2, mini)
                    slot(row * 2 + 1, mini)
                }
            }
        }
    }
}
