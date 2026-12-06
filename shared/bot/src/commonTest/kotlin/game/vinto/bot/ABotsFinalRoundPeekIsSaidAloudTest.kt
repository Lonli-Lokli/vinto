package game.vinto.bot

import game.vinto.engine.GameEngine
import game.vinto.engine.ReduceResult
import game.vinto.engine.projectView
import game.vinto.shapes.Card
import game.vinto.shapes.Claim
import game.vinto.shapes.Difficulty
import game.vinto.shapes.GameAction
import game.vinto.shapes.GamePhase
import game.vinto.shapes.GameState
import game.vinto.shapes.GameSubPhase
import game.vinto.shapes.Pile
import game.vinto.shapes.PlayerIdPayload
import game.vinto.shapes.PlayerState
import game.vinto.shapes.Rank
import game.vinto.shapes.SelectActionTargetPayload
import game.vinto.shapes.getCardShortDescription
import game.vinto.shapes.getCardValue
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A card a coalition bot peeks in the final round is said aloud before the move that ends the
 * peek, exactly as a person's peek is, so every teammate knows it whoever looked and whoever is
 * listening.
 *
 * The owner, 2026-12-06: "make sure that every nine or queen during coalition is shared between
 * all teammates regardless of who made the call, human or bot, and who is listening, human or
 * bot ... They might use different mechanisms but outcome should be same". A bot used to say what
 * it saw of a seat once, the first time it spoke about that seat, so a Nine aimed later at a hand
 * it had already talked about reached its bot teammates (they pool what bots saw) and never the
 * person beside them.
 */
class ABotsFinalRoundPeekIsSaidAloudTest {

    private val peeker = "bot-3"

    private fun card(rank: Rank, id: String) = Card(
        id = id,
        rank = rank,
        value = getCardValue(rank),
        played = false,
        actionText = getCardShortDescription(rank).takeIf { it.isNotEmpty() },
    )

    private fun seat(id: String, callerId: String?, ranks: List<Rank>) = PlayerState(
        id = id,
        name = id,
        nickname = id,
        isHuman = id == "human-1",
        isBot = id != "human-1",
        cards = ranks.mapIndexed { index, rank -> card(rank, "$id-c$index") },
        knownCardPositions = if (id == "human-1") emptyList() else ranks.indices.toList(),
        isVintoCaller = id == callerId,
        coalitionWith = when (callerId) {
            null, id -> emptyList()
            else -> listOf("human-1", "bot-2", "bot-3", "bot-4") - id - callerId
        },
        // bot-3 has already said something about the second card of each hand it will look at:
        // that used to be the end of what it would ever say about those hands.
        claims = when (id) {
            "human-1" -> listOf(Claim(peeker, listOf(1), listOf(Rank.THREE)))
            "bot-4" -> listOf(Claim(peeker, listOf(1), listOf(Rank.JACK)))
            else -> null
        },
    )

    /** bot-3's turn with every card in the pile a [drawn]; bot-2 has called unless [called] is false. */
    private fun botsTurn(drawn: Rank, called: Boolean = true): GameState {
        val callerId = "bot-2".takeIf { called }
        return GameState(
            gameId = "bot-peek-said-aloud",
            roundNumber = 1,
            turnNumber = 12,
            phase = if (called) GamePhase.FINAL else GamePhase.PLAYING,
            subPhase = GameSubPhase.IDLE,
            finalTurnTriggered = called,
            players = listOf(
                seat("human-1", callerId, listOf(Rank.EIGHT, Rank.THREE)),
                seat("bot-2", callerId, listOf(Rank.KING, Rank.TWO)),
                seat("bot-3", callerId, listOf(Rank.FIVE, Rank.TEN)),
                seat("bot-4", callerId, listOf(Rank.SIX, Rank.JACK)),
            ),
            currentPlayerIndex = 2,
            vintoCallerId = callerId,
            coalitionLeaderId = null,
            drawPile = Pile((0..9).map { card(drawn, "draw-$it") }),
            discardPile = Pile(listOf(card(Rank.FOUR, "discard-seed"))),
            pendingAction = null,
            activeTossIn = null,
            turnActions = emptyList(),
            roundActions = emptyList(),
            roundFailedAttempts = emptyList(),
            difficulty = Difficulty.MODERATE,
            rngState = 0,
        )
    }

    private fun GameState.then(action: GameAction): GameState {
        val result = GameEngine.reduce(this, action)
        assertTrue(result is ReduceResult.Success, "refused: $action")
        return result.state
    }

    private fun aimAt(owner: String, position: Int) = GameAction.SelectActionTarget(
        SelectActionTargetPayload.Positional(peeker, owner, position),
    )

    /** bot-3 draws a [drawn], plays it at [targets], and the runner carries on until the peek ends. */
    private fun peekUntilItEnds(drawn: Rank, targets: List<Pair<String, Int>>, called: Boolean = true): GameState {
        var state = botsTurn(drawn, called)
            .then(GameAction.DrawCard(PlayerIdPayload(peeker)))
            .then(GameAction.UseCardAction(PlayerIdPayload(peeker)))
        for ((owner, position) in targets) state = state.then(aimAt(owner, position))

        val runner = BotRunner(Difficulty.MODERATE, Random(1))
        repeat(MOVES) {
            val next = runner.nextAction(state) ?: error("the bots had nothing to do")
            val endsThePeek = next is GameAction.ConfirmPeek ||
                next is GameAction.ExecuteQueenSwap ||
                next is GameAction.SkipQueenSwap
            if (endsThePeek) return state
            state = state.then(next)
        }
        error("the peek never ended")
    }

    private fun GameState.claimsOn(owner: String) = players.first { it.id == owner }.claims.orEmpty()

    /** What the person in the coalition is shown of [owner]'s hand. */
    private fun GameState.personHears(owner: String) =
        projectView(this, "human-1").players.first { it.id == owner }.claims

    @Test
    fun aNineABotAimsAtAHandItAlreadySpokeAboutIsStillSaid() {
        val state = peekUntilItEnds(Rank.NINE, listOf("bot-4" to 0))

        val said = Claim(peeker, listOf(0), listOf(Rank.SIX))
        assertTrue(said in state.claimsOn("bot-4"), "the Nine's card was never said: ${state.claimsOn("bot-4")}")
        assertTrue(said in state.personHears("bot-4"), "the person was not told: ${state.personHears("bot-4")}")
    }

    @Test
    fun bothCardsABotsQueenLookedAtAreSaidBeforeItDecides() {
        val state = peekUntilItEnds(Rank.QUEEN, listOf("human-1" to 0, "bot-4" to 0))

        val onThePerson = state.claimsOn("human-1")
        val onTheBot = state.claimsOn("bot-4")
        assertTrue(Claim(peeker, listOf(0), listOf(Rank.EIGHT)) in onThePerson, "$onThePerson")
        assertTrue(Claim(peeker, listOf(0), listOf(Rank.SIX)) in onTheBot, "$onTheBot")
    }

    @Test
    fun aBotsPeekBeforeTheCallIsItsAlone() {
        val state = peekUntilItEnds(Rank.NINE, listOf("bot-4" to 0), called = false)

        assertEquals(listOf(Claim(peeker, listOf(1), listOf(Rank.JACK))), state.claimsOn("bot-4"))
    }

    private companion object {
        const val MOVES = 30
    }
}
