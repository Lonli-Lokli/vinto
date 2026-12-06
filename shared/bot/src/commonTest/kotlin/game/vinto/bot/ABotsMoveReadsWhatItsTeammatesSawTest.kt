package game.vinto.bot

import game.vinto.engine.GameEngine
import game.vinto.engine.ReduceResult
import game.vinto.shapes.Claim
import game.vinto.shapes.Difficulty
import game.vinto.shapes.GameAction
import game.vinto.shapes.GamePhase
import game.vinto.shapes.GameState
import game.vinto.shapes.Pile
import game.vinto.shapes.PlayerIdPayload
import game.vinto.shapes.Rank
import game.vinto.shapes.SelectActionTargetPayload
import game.vinto.shapes.SerializedOpponentKnowledge
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The bots' moves read the coalition's pooled picture, driven through [BotRunner] itself.
 *
 * The owner's game of 2026-12-06: the owner drew a Joker in front of the table and swapped it
 * in, a teammate peeked it, another spent its Nines on it, and that one's Queen took an Ace
 * instead. Once Vinto is called the bots share what they saw with each other (owner,
 * 2026-12-06), so a Joker one bot watched land is known to every bot's move. The planner's own
 * tests (`CoalitionHumanMemberTest`) ask for the pooled picture by name; these hold that the
 * runner does, which nothing did, so dropping it brought the fault back with every test green.
 *
 * The acting bot, bot-3, has spoken about the person's hand already, and so has bot-4, so no
 * declaration runs first and names the Joker: it is known only from bot-4's record.
 */
class ABotsMoveReadsWhatItsTeammatesSawTest {

    private val person = "human-1"
    private val actor = "bot-3"
    private val witness = "bot-4"

    private fun seat(id: String, ranks: List<Rank>, known: List<Int> = ranks.indices.toList()) =
        testPlayer(
            id,
            id,
            isHuman = id == person,
            cards = ranks.mapIndexed { at, rank -> testCard(rank, "$id-c$at") },
            knownCardPositions = known,
        )

    private fun said(by: String, ranks: List<Rank>) =
        ranks.mapIndexed { at, rank -> Claim(by, listOf(at), listOf(rank)) }

    /** bot-3's turn in the final round bot-2 called, with every card in the pile a [drawn]. */
    private fun finalRound(drawn: Rank): GameState {
        val human = seat(person, listOf(Rank.SIX, Rank.JOKER), known = listOf(1))
        val sawTheSix = SerializedOpponentKnowledge(mapOf(0 to human.cards[0]))
        val players = listOf(
            // Both bots spoke about the Six; nobody has said the Joker bot-4 watched land since.
            human.copy(claims = listOf(actor, witness).map { Claim(it, listOf(0), listOf(Rank.SIX)) }),
            seat("bot-2", listOf(Rank.TWO, Rank.TWO, Rank.ACE)).copy(
                isVintoCaller = true,
                claims = said(witness, listOf(Rank.TWO, Rank.TWO, Rank.ACE)),
            ),
            seat(actor, listOf(Rank.FIVE)).copy(
                claims = said(actor, listOf(Rank.FIVE)),
                opponentKnowledge = mapOf(person to sawTheSix),
            ),
            seat(witness, listOf(Rank.ACE)).copy(
                claims = said(witness, listOf(Rank.ACE)),
                opponentKnowledge = mapOf(
                    person to SerializedOpponentKnowledge(mapOf(0 to human.cards[0], 1 to human.cards[1])),
                ),
            ),
        )
        val coalition = players.map { it.id } - "bot-2"
        return testState(
            players = players.map { seat ->
                if (seat.isVintoCaller) seat else seat.copy(coalitionWith = coalition - seat.id)
            },
            turnNumber = 12,
            phase = GamePhase.FINAL,
            vintoCallerId = "bot-2",
            drawPile = Pile((0..9).map { testCard(drawn, "draw-$it") }),
            discardPile = Pile(listOf(testCard(Rank.FOUR, "discard-seed"))),
            difficulty = Difficulty.MODERATE,
        ).copy(currentPlayerIndex = 2, finalTurnTriggered = true)
    }

    private fun GameState.then(action: GameAction): GameState {
        val result = GameEngine.reduce(this, action)
        assertIs<ReduceResult.Success>(result, "refused: $action")
        return result.state
    }

    /** bot-3 draws a [drawn] and plays it; the runner aims it. The aims, and the move that ends it. */
    private fun aimed(drawn: Rank): Pair<List<Pair<String, Int>>, GameAction> {
        var state = finalRound(drawn)
            .then(GameAction.DrawCard(PlayerIdPayload(actor)))
            .then(GameAction.UseCardAction(PlayerIdPayload(actor)))
        val aims = mutableListOf<Pair<String, Int>>()
        val runner = BotRunner(Difficulty.MODERATE, Random(1))
        repeat(MOVES) {
            val next = runner.nextAction(state) ?: error("the bots had nothing to do")
            val endsIt = next is GameAction.ConfirmPeek ||
                next is GameAction.ExecuteQueenSwap ||
                next is GameAction.SkipQueenSwap
            if (endsIt) return aims to next
            val aim = (next as? GameAction.SelectActionTarget)?.payload
            if (aim is SelectActionTargetPayload.Positional) aims += aim.targetPlayerId to aim.position
            state = state.then(next)
        }
        error("the card was never played out")
    }

    @Test
    fun aQueenTakesTheJokerOnlyATeammateSaw() {
        val (aims, end) = aimed(Rank.QUEEN)

        assertTrue(person to 1 in aims, "the Queen left the Joker bot-4 watched land: $aims")
        assertIs<GameAction.ExecuteQueenSwap>(end, "the Queen looked and did not swap: $aims")
    }

    @Test
    fun aNineIsNotSpentOnTheJokerATeammateSaw() {
        val (aims, _) = aimed(Rank.NINE)

        assertTrue(person to 1 !in aims, "the Nine peeked the Joker bot-4 already knows: $aims")
    }

    private companion object {
        const val MOVES = 30
    }
}
