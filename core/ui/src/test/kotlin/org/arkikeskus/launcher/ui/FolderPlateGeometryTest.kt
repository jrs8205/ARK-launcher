package org.arkikeskus.launcher.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.model.IconShape
import org.arkikeskus.launcher.ui.component.LocalIconShape
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-mdpi")
class FolderPlateGeometryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun homeSlots() = slots(52, 8, 17)
    @Test fun drawerSlots() = slots(56, 9, 18)

    private fun slots(size: Int, inset: Int, mini: Int) {
        compose.setContent {
            FolderPlate(size.dp, Color.Black, "plate", drawer = size == 56) { index, side ->
                Box(Modifier.size(side).testTag("slot$index"))
            }
        }
        val origin = compose.onNodeWithContentDescription("plate").fetchSemanticsNode().boundsInRoot.topLeft
        repeat(4) { i ->
            val rect = compose.onNodeWithTag("slot$i", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertThat(rect.width).isEqualTo(mini.toFloat())
            assertThat(rect.height).isEqualTo(mini.toFloat())
            assertThat(rect.left - origin.x).isEqualTo((inset + (i % 2) * (mini + 2)).toFloat())
            assertThat(rect.top - origin.y).isEqualTo((inset + (i / 2) * (mini + 2)).toFloat())
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun buttonClipsThePreviewToTheSelectedShape() {
        compose.setContent {
            CompositionLocalProvider(LocalIconShape provides IconShape.CIRCLE) {
                Box(Modifier.testTag("button").background(Color.Black)) {
                    FolderIconButton(null, { _, size -> Box(Modifier.size(size).background(Color.Magenta)) }, {})
                }
            }
        }
        val pixels = compose.onNodeWithTag("button").captureToImage().toPixelMap()
        assertThat(pixels[28, 5]).isEqualTo(Color.Magenta)
        assertThat(pixels[7, 5]).isEqualTo(Color.Black)
    }
}
