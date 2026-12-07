package game.vinto.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import game.vinto.app.theme.Rail
import game.vinto.app.theme.VintoTheme
import game.vinto.client.Settings
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The marks on the settings' two action buttons, in the light theme.
 *
 * They were drawn in the page's ink, which the light theme makes nearly black, on a button that is
 * charcoal in both themes. A text contrast check cannot see a drawn mark, so this one counts the
 * page's ink on the button, where none belongs.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsMarksTest {

    @Test
    fun theStarAndTheBugAreNotDrawnInThePagesDarkInk() = runComposeUiTest {
        var page = Color.Unspecified
        setContent {
            VintoTheme(dark = false) {
                page = Rail.ink
                SettingsScreen(
                    settings = Settings(),
                    canForget = false,
                    page = SettingsPage.ROOT,
                    onOpen = {},
                    onChange = {},
                    onForget = {},
                    onBack = {},
                    report = { error("nothing is reported here") },
                )
            }
        }
        waitForIdle()

        for (label in listOf("Rate this game", "Report a problem")) {
            val image = onNodeWithContentDescription(label).performScrollTo().captureToImage().toPixelMap()
            val dark = (0 until image.height).sumOf { y ->
                (0 until image.width).count { x -> image[x, y] == page }
            }
            assertEquals(0, dark, "$label: pixels in the page's ink, on a charcoal button")
        }
    }
}
