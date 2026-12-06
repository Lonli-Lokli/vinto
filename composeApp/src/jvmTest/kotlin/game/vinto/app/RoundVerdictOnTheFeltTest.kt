package game.vinto.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import game.vinto.app.game.RoundOver
import game.vinto.app.theme.VintoTheme
import game.vinto.client.RoundOutcome
import game.vinto.client.RoundVerdict
import kotlin.test.Test

/**
 * The felt says who won, before anybody opens anything.
 *
 * Reported 2026-09-16: *"we must clearly show and write who won and why after coalition last
 * turn (without opening scores)"*. The round ended on a chime and a button reading "See the
 * score", so the one question a player has at that moment was answered only inside a table of
 * numbers.
 *
 * The same split the score sheet's own test uses: `VerdictTest` decides *which* verdict without
 * a renderer, and this checks the words reach the screen.
 *
 * **A coalition member is told the coalition's result, not their own.** Reported 2026-12-06: the
 * owner finished on 5, level with Dune's call, and the strip said "You won this round" while
 * Tide's 1 had beaten the call for the whole coalition. It read as a tie scored as a win. The
 * owner: "Can we use word Coalition instead of you?" So the headline names the side, and the
 * totals the round was decided on sit under the points, as the score sheet has them.
 */
@OptIn(ExperimentalTestApi::class)
class RoundVerdictOnTheFeltTest {

    private fun ComposeUiTest.feltFor(verdict: RoundVerdict?, caller: String?) {
        setContent {
            VintoTheme {
                Box(modifier = Modifier.size(width = 411.dp, height = 740.dp)) {
                    RoundOver(verdict = verdict, caller = caller, onSee = {})
                }
            }
        }
    }

    @Test
    fun aCoalitionMemberWhoWonIsToldSoOnTheFelt() = runComposeUiTest {
        feltFor(
            RoundVerdict(
                outcome = RoundOutcome.CoalitionWon(caller = 12, best = 2),
                callerPoints = -1,
                coalitionPoints = 3,
                viewerWon = true,
            ),
            caller = "Ember",
        )

        onNodeWithText("The coalition won this round", substring = true).assertIsDisplayed()
        onNodeWithText("You won this round", substring = true).assertDoesNotExist()
        // And what it paid, both sides, without the sheet: the caller is named because it was
        // not this seat, and the numbers carry their own signs.
        onNodeWithText("Ember takes -1, and everyone else takes +3 each.").assertIsDisplayed()
        onNodeWithText("See the score", ignoreCase = true).assertIsDisplayed()
    }

    @Test
    fun theBeatenCallerIsToldSoInTheirOwnWords() = runComposeUiTest {
        feltFor(
            RoundVerdict(
                outcome = RoundOutcome.CoalitionWon(caller = 12, best = 2),
                callerPoints = -1,
                coalitionPoints = 3,
                viewerWon = false,
            ),
            caller = null,
        )

        onNodeWithText("You lost this round", substring = true).assertIsDisplayed()
        onNodeWithText("You take -1, and the others take +3 each.").assertIsDisplayed()
        onNodeWithText("Vinto 12 against their best 2").assertIsDisplayed()
    }

    /** The owner's round: Dune called on 5, they finished on 5, and Tide's 1 won it. */
    @Test
    fun aMemberLevelWithTheCallerSeesTheCoalitionWonAndOnWhatHand() = runComposeUiTest {
        feltFor(
            RoundVerdict(
                outcome = RoundOutcome.CoalitionWon(caller = 5, best = 1),
                callerPoints = -1,
                coalitionPoints = 3,
                viewerWon = true,
            ),
            caller = "Dune",
        )

        onNodeWithText("The coalition won this round", substring = true).assertIsDisplayed()
        onNodeWithText("Dune takes -1, and everyone else takes +3 each.").assertIsDisplayed()
        onNodeWithText("Vinto 5 against their best 1").assertIsDisplayed()
    }

    /** A level round is the call holding, so the coalition lost it, and its members are told so. */
    @Test
    fun aMemberWhenTheCallHeldIsToldTheCoalitionLost() = runComposeUiTest {
        feltFor(
            RoundVerdict(
                outcome = RoundOutcome.Level(caller = 4, best = 4),
                callerPoints = 2,
                coalitionPoints = 0,
                viewerWon = false,
            ),
            caller = "Dune",
        )

        onNodeWithText("The coalition lost this round", substring = true).assertIsDisplayed()
        onNodeWithText("Vinto 4 against their best 4").assertIsDisplayed()
    }

    /** Nobody called, so there were no sides: a sign either way would be a lie. */
    @Test
    fun aRoundNobodyCalledClaimsNoWinner() = runComposeUiTest {
        feltFor(
            RoundVerdict(
                outcome = RoundOutcome.DeckRanOut,
                callerPoints = 0,
                coalitionPoints = 0,
                viewerWon = null,
            ),
            caller = null,
        )

        onNodeWithText("won this round", substring = true).assertDoesNotExist()
        onNodeWithText("lost this round", substring = true).assertDoesNotExist()
        onNodeWithText("See the score", ignoreCase = true).assertIsDisplayed()
    }
}
