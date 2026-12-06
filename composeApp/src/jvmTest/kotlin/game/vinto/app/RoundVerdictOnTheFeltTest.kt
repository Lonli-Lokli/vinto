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
import game.vinto.app.game.GameScreen
import game.vinto.app.game.RoundOver
import game.vinto.app.theme.VintoTheme
import game.vinto.client.LocalGame
import game.vinto.client.MemoryVault
import game.vinto.client.Pace
import game.vinto.client.RoundOutcome
import game.vinto.client.RoundVerdict
import game.vinto.client.loadGame
import game.vinto.client.saveGame
import game.vinto.client.verdictFor
import game.vinto.shapes.Difficulty
import game.vinto.shapes.GamePhase
import game.vinto.shapes.Rank
import game.vinto.shapes.getCardValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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

    /**
     * Through the table itself, not a `caller` handed in: the human's seat is named "You", so a
     * screen that looked the caller's name up whoever called told a player who had called and
     * won that the coalition had (review of this bug, 2026-12-06).
     */
    @Test
    fun aPlayerWhoCalledAndWonIsToldSoOnTheirOwnTable() = runComposeUiTest {
        tableAfterTheHumanCalled(holding = listOf(Rank.JOKER), callHeld = true)

        onNodeWithText("You won this round").assertIsDisplayed()
        onNodeWithText("The coalition won this round").assertDoesNotExist()
        onNodeWithText("You take +3, and the others take -1 each.").assertIsDisplayed()
    }

    @Test
    fun aPlayerWhoCalledAndWasBeatenIsToldSoOnTheirOwnTable() = runComposeUiTest {
        tableAfterTheHumanCalled(holding = List(HAND) { Rank.QUEEN }, callHeld = false)

        onNodeWithText("You lost this round").assertIsDisplayed()
        onNodeWithText("The coalition lost this round").assertDoesNotExist()
        onNodeWithText("You take -1, and the others take +3 each.").assertIsDisplayed()
    }

    /**
     * A round the human called, scored and saved, then picked up the way the app picks one up:
     * `LocalGame.resume` and `GameScreen`, so the strip is wired exactly as a player sees it.
     */
    private fun ComposeUiTest.tableAfterTheHumanCalled(holding: List<Rank>, callHeld: Boolean) {
        val vault = MemoryVault()
        val me = LocalGame.start(vault, SEED, Difficulty.EASY).playerId
        val saved = assertNotNull(vault.loadGame())
        val dealt = assertNotNull(saved.state)
        val mine = dealt.players.first { it.id == me }.cards
        val scored = dealt.copy(
            phase = GamePhase.SCORING,
            finalTurnTriggered = true,
            vintoCallerId = me,
            players = dealt.players.map { seat ->
                if (seat.id == me) {
                    seat.copy(
                        cards = holding.mapIndexed { index, rank ->
                            mine[index].copy(rank = rank, value = getCardValue(rank), actionText = null)
                        },
                        isVintoCaller = true,
                    )
                } else {
                    seat.copy(coalitionWith = dealt.players.map { it.id } - me - seat.id)
                }
            },
        )
        vault.saveGame(saved.copy(state = scored))
        val game = assertNotNull(LocalGame.resume(vault))
        val verdict = verdictFor(assertNotNull(game.result), me)
        assertEquals(callHeld, verdict.viewerWon, "the hands no longer decide the round this test needs")

        setContent { VintoTheme { GameScreen(game, pace = Pace.BRISK, onSettings = {}, onQuit = {}) } }
        waitForIdle()
    }

    private companion object {
        const val SEED = 20_261_206L
        const val HAND = 5
    }
}
