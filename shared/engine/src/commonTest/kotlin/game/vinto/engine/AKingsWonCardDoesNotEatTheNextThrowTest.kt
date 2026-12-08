package game.vinto.engine

import game.vinto.shapes.GameState
import game.vinto.shapes.GameSubPhase
import game.vinto.shapes.Rank
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A throw queued behind a King is still owed its action, whatever the King goes on to win.
 *
 * Reported 2026-12-07 from a phone: *"during last attached game I toss in two cards but played
 * only one"*. Both were Kings. The first named an Ace rightly and the Ace was played; the second
 * never was, and its card was gone from the deck with it.
 *
 * A King thrown in leaves the queue when it **declares**, and the card it wins is played after
 * that. The card that finishes is then not the throw at the head of the queue, so finishing it
 * must not take that throw away.
 */
class AKingsWonCardDoesNotEatTheNextThrowTest {

    private val seats = listOf("p1", "p2", "p3", "p4")

    /** A King is face up and the window on it is open; the seats hold what each test gives them. */
    private fun kingOnThePile(vararg hands: List<Rank>): GameState = testState(
        subPhase = GameSubPhase.TOSS_QUEUE_ACTIVE,
        turnNumber = 1,
        players = hands.mapIndexed { seat, ranks ->
            testPlayer(
                seats[seat],
                "Player ${seat + 1}",
                isHuman = seat == 0,
                cards = ranks.mapIndexed { index, rank -> testCard(rank, "${seats[seat]}c$index") },
            )
        },
        drawPile = pileOf(testCard(Rank.FOUR, "d1"), testCard(Rank.FOUR, "d2"), testCard(Rank.FOUR, "d3")),
        discardPile = pileOf(testCard(Rank.KING, "pile")),
        activeTossIn = tossIn(ranks = listOf(Rank.KING), initiatorId = "p1", waitingForInput = true),
    )

    private fun cardsOnTheTable(state: GameState): Int =
        state.players.sumOf { it.cards.size } + state.drawPile.size + state.discardPile.size

    private fun assertAKingIsInPlayFor(playerId: String, state: GameState) {
        val owed = assertNotNull(state.pendingAction, "the throw behind the King was never played")
        assertEquals(playerId, owed.playerId)
        assertEquals(Rank.KING, owed.card.rank)
    }

    /** The King in play names [targetPlayerId]'s first card, which has no action, and is done. */
    private fun nameAPlainCard(state: GameState, playerId: String, targetPlayerId: String, rank: Rank): GameState {
        val aimed = unsafeReduce(state, selectTarget(playerId, targetPlayerId, 0))
        return unsafeReduce(aimed, declareKing(playerId, rank))
    }

    @Test
    fun bothKingsOneSeatThrowsInArePlayed() {
        val start = kingOnThePile(
            listOf(Rank.KING, Rank.KING, Rank.ACE, Rank.TWO),
            listOf(Rank.FIVE),
            listOf(Rank.SIX),
            listOf(Rank.NINE),
        )
        var state = unsafeReduce(start, participateInTossIn("p1", listOf(0)))
        state = unsafeReduce(state, participateInTossIn("p1", listOf(0)))
        assertEquals(2, state.activeTossIn?.queuedActions?.size, "two throws were not queued")
        state = markPlayersReady(state, seats)

        state = unsafeReduce(state, selectTarget("p1", "p1", 0))
        state = unsafeReduce(state, declareKing("p1", Rank.ACE))
        assertEquals(Rank.ACE, state.pendingAction?.card?.rank, "the King did not win the Ace")
        state = unsafeReduce(state, selectPlayerTarget("p1", "p4"))

        assertAKingIsInPlayFor("p1", state)
        state = nameAPlainCard(state, "p1", "p2", Rank.FIVE)

        assertEquals(emptyList(), state.activeTossIn?.queuedActions)
        assertNull(state.pendingAction)
        assertEquals(cardsOnTheTable(start), cardsOnTheTable(state), "a card left the deck")
    }

    @Test
    fun anotherSeatsThrowBehindTheKingIsPlayed() {
        val start = kingOnThePile(
            listOf(Rank.KING, Rank.SEVEN, Rank.TWO),
            listOf(Rank.FIVE),
            listOf(Rank.KING, Rank.SIX),
            listOf(Rank.NINE),
        )
        var state = unsafeReduce(start, participateInTossIn("p1", listOf(0)))
        state = unsafeReduce(state, participateInTossIn("p3", listOf(0)))
        state = markPlayersReady(state, seats)

        state = unsafeReduce(state, selectTarget("p1", "p1", 0))
        state = unsafeReduce(state, declareKing("p1", Rank.SEVEN))
        state = unsafeReduce(state, selectTarget("p1", "p1", 0))
        state = unsafeReduce(state, confirmPeek("p1"))

        assertAKingIsInPlayFor("p3", state)
        state = nameAPlainCard(state, "p3", "p2", Rank.FIVE)

        assertEquals(emptyList(), state.activeTossIn?.queuedActions)
        assertEquals(cardsOnTheTable(start), cardsOnTheTable(state), "a card left the deck")
    }

    /** The card won is itself a King, which a seat and a rank cannot tell from the throw behind it. */
    @Test
    fun aKingThatWinsAKingLeavesTheKingBehindItQueued() {
        val start = kingOnThePile(
            listOf(Rank.KING, Rank.KING, Rank.TWO),
            listOf(Rank.KING, Rank.FIVE),
            listOf(Rank.SIX),
            listOf(Rank.NINE),
        )
        var state = unsafeReduce(start, participateInTossIn("p1", listOf(0)))
        state = unsafeReduce(state, participateInTossIn("p1", listOf(0)))
        state = markPlayersReady(state, seats)

        state = unsafeReduce(state, selectTarget("p1", "p2", 0))
        state = unsafeReduce(state, declareKing("p1", Rank.KING))
        assertEquals("p2c0", state.pendingAction?.card?.id, "the King did not win the King")
        state = nameAPlainCard(state, "p1", "p3", Rank.SIX)

        // A King with nothing to play after it goes back to the window, and the throw with it.
        assertEquals(1, state.activeTossIn?.queuedActions?.size, "the throw behind the King was dropped")
        state = markPlayersReady(state, seats)

        assertAKingIsInPlayFor("p1", state)
        state = nameAPlainCard(state, "p1", "p2", Rank.FIVE)

        assertEquals(emptyList(), state.activeTossIn?.queuedActions)
        assertEquals(cardsOnTheTable(start), cardsOnTheTable(state), "a card left the deck")
    }
}
