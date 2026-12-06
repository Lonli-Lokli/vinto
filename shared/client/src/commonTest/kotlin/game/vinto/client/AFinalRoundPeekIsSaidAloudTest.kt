package game.vinto.client

import game.vinto.engine.GameEngine
import game.vinto.engine.ReduceResult
import game.vinto.engine.projectView
import game.vinto.protocol.ClientMessage
import game.vinto.protocol.ProtocolJson
import game.vinto.shapes.Card
import game.vinto.shapes.Claim
import game.vinto.shapes.DeclareCardsPayload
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
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A card the person peeks in the final round is said aloud at once, to every seat, and wears
 * the claim's mark on the card from then on.
 *
 * Reported by the owner (2026-12-06): a coalition member had no way to tell anybody what their
 * Nine showed them. The window for talk is before the first move, a peek is a move, and the
 * next bot played the moment the person closed it. Asked what should happen: "make those cards
 * visible for everyone and not only for player? And also keep mark with card on the card, like
 * we see during coalition play". So the person's client declares what the peek showed, before
 * the move that ends it, through the same `DECLARE_CARDS` a tap would send, and the bots read
 * it on their very next move. Before the call nothing is said: a peek is the peeker's alone.
 */
class AFinalRoundPeekIsSaidAloudTest {

    private val me = "human-1"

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
        isHuman = id == me,
        isBot = id != me,
        cards = ranks.mapIndexed { index, rank -> card(rank, "$id-c$index") },
        knownCardPositions = if (id == me) emptyList() else ranks.indices.toList(),
        isVintoCaller = id == callerId,
        coalitionWith = when (callerId) {
            null, id -> emptyList()
            else -> listOf(me, "bot-2", "bot-3", "bot-4") - id - callerId
        },
    )

    /** The person's turn, with every card in the pile a [drawn]; bot-2 has called unless [called] is false. */
    private fun myTurn(drawn: Rank, called: Boolean = true): GameState {
        val callerId = "bot-2".takeIf { called }
        return GameState(
            gameId = "peek-said-aloud",
            roundNumber = 1,
            turnNumber = 12,
            phase = if (called) GamePhase.FINAL else GamePhase.PLAYING,
            subPhase = GameSubPhase.IDLE,
            finalTurnTriggered = called,
            players = listOf(
                seat(me, callerId, listOf(Rank.EIGHT, Rank.THREE)),
                seat("bot-2", callerId, listOf(Rank.KING, Rank.TWO)),
                seat("bot-3", callerId, listOf(Rank.FIVE, Rank.TEN)),
                seat("bot-4", callerId, listOf(Rank.SIX, Rank.JACK)),
            ),
            currentPlayerIndex = 0,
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

    private fun mine(action: (PlayerIdPayload) -> GameAction) = action(PlayerIdPayload(me))

    private fun aimAt(owner: String, position: Int) = GameAction.SelectActionTarget(
        SelectActionTargetPayload.Positional(me, owner, position),
    )

    private fun said(about: String, position: Int, rank: Rank) = GameAction.DeclareCards(
        DeclareCardsPayload(me, about, listOf(Claim(me, listOf(position), listOf(rank)))),
    )

    private fun LocalGameSession.actions() = report("test", "test").actions.map { it.action }

    @Test
    fun aNinePeekedInTheFinalRoundIsSaidBeforeTheTurnEnds() = runTest {
        val session = LocalGameSession(seed = 5L, difficulty = Difficulty.MODERATE, resuming = myTurn(Rank.NINE))
        val confirm = mine(GameAction::ConfirmPeek)
        val moves = listOf(
            mine(GameAction::DrawCard),
            mine(GameAction::UseCardAction),
            aimAt("bot-3", 0),
            confirm,
        )
        for (action in moves) assertEquals(null, session.dispatch(action), "refused: $action")

        val actions = session.actions()
        val at = actions.indexOf(confirm)
        assertEquals(
            said("bot-3", 0, Rank.FIVE),
            actions.getOrNull(at - 1),
            "the Nine's card was not said aloud before the turn ended; the moves were $actions",
        )
    }

    @Test
    fun bothCardsAQueenLookedAtAreSaidBeforeItDecides() = runTest {
        val session = LocalGameSession(seed = 5L, difficulty = Difficulty.MODERATE, resuming = myTurn(Rank.QUEEN))
        val swap = mine(GameAction::ExecuteQueenSwap)
        val moves = listOf(
            mine(GameAction::DrawCard),
            mine(GameAction::UseCardAction),
            aimAt("bot-3", 0),
            aimAt("bot-4", 1),
            swap,
        )
        for (action in moves) assertEquals(null, session.dispatch(action), "refused: $action")

        val actions = session.actions()
        val at = actions.indexOf(swap)
        assertEquals(
            setOf(said("bot-3", 0, Rank.FIVE), said("bot-4", 1, Rank.JACK)),
            actions.subList(at - 2, at).toSet(),
            "the Queen's two cards were not both said before the swap; the moves were $actions",
        )
    }

    @Test
    fun aPeekBeforeTheCallIsThePeekersAlone() = runTest {
        val session = LocalGameSession(
            seed = 5L,
            difficulty = Difficulty.MODERATE,
            resuming = myTurn(Rank.NINE, called = false),
        )
        val moves = listOf(
            mine(GameAction::DrawCard),
            mine(GameAction::UseCardAction),
            aimAt("bot-3", 0),
            mine(GameAction::ConfirmPeek),
        )
        for (action in moves) assertEquals(null, session.dispatch(action), "refused: $action")

        val talk = session.actions().filterIsInstance<GameAction.DeclareCards>()
        assertTrue(talk.isEmpty(), "a peek before the call was said aloud: $talk")
    }

    @Test
    fun onlineTheClaimLeavesThePhoneBeforeTheMoveThatEndsThePeek() = runTest {
        var state = myTurn(Rank.TEN)
        for (action in listOf(mine(GameAction::DrawCard), mine(GameAction::UseCardAction), aimAt("bot-4", 0))) {
            state = (GameEngine.reduce(state, action) as ReduceResult.Success).state
        }
        val sent = mutableListOf<GameAction>()
        val session = RemoteGameSession(
            initialView = projectView(state, me),
            initialNextIndex = 0,
            token = { "token" },
            sendText = { text ->
                val message = ProtocolJson.decodeFromString(ClientMessage.serializer(), text)
                if (message is ClientMessage.Action) sent += message.action
                SendOutcome.Sent
            },
        )

        session.dispatch(mine(GameAction::ConfirmPeek))

        assertEquals(listOf(said("bot-4", 0, Rank.SIX), mine(GameAction::ConfirmPeek)), sent)
    }
}
