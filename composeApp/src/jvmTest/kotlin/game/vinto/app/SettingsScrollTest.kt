package game.vinto.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import game.vinto.app.theme.VintoTheme
import game.vinto.client.MemoryVault
import kotlin.test.Test

/**
 * Where each settings page opens.
 *
 * The four pages shared one scroll position, so on a short phone a page opened as far down as its
 * door had been, its first settings above the screen: the Play release test could not find the
 * bots' strengths on an Android 7 phone (1.3, build 991).
 */
@OptIn(ExperimentalTestApi::class)
class SettingsScrollTest {

    @Test
    fun aSettingsPageOpensAtItsTopAndTheFrontPageKeepsItsPlace() = runComposeUiTest {
        setContent {
            VintoTheme {
                Box(Modifier.requiredSize(width = 360.dp, height = 480.dp)) {
                    App(seeds = { 1L }, vault = MemoryVault())
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        // The last door, so the front page is at its foot, its chevron well above the screen.
        onNodeWithText("ABOUT").performScrollTo()
        onNodeWithText("GAME").performClick()
        waitForIdle()

        // The chevron is the first thing on every page.
        onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        waitForIdle()

        // And the way back lands at the foot of the front page, where it was left.
        onNodeWithText("ABOUT").assertIsDisplayed()
    }
}
