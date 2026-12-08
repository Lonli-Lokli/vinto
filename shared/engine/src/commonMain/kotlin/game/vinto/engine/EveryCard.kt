package game.vinto.engine

import game.vinto.shapes.GameState
import game.vinto.shapes.Rank

/**
 * Every card in the game, counted by rank, wherever it is lying.
 *
 * A game is dealt fifty-four cards and no move makes or loses one, so this answers the same after
 * every action. It did not always: a throw dropped from the toss-in queue takes its card with it,
 * because a queued action card is in no hand and on no pile (`startFirstQueuedTossInAction`), and
 * that has been a real fault twice. Nothing else would notice. The hands still add up and the game
 * still ends.
 *
 * The card in play is counted once. While a throw is being played it is both the head of the queue
 * and the card in play, and [queuedTossInCardId] is what says so.
 */
fun everyCardByRank(state: GameState): Map<Rank, Int> {
    val queue = state.activeTossIn?.queuedActions.orEmpty()
    val headInPlay = queue.firstOrNull()?.let {
        queuedTossInCardId(state.turnNumber, it.playerId, it.rank, queue.size)
    }
    val inPlay = state.pendingAction?.card?.takeIf { it.id != headInPlay }

    val cards = state.players.flatMap { it.cards } + state.drawPile.cards + state.discardPile.cards
    val ranks = cards.map { it.rank } + queue.map { it.rank } + listOfNotNull(inPlay?.rank)
    return ranks.groupingBy { it }.eachCount()
}
