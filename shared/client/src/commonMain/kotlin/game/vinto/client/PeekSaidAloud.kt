package game.vinto.client

import game.vinto.engine.CardView
import game.vinto.engine.PlayerView
import game.vinto.shapes.Claim
import game.vinto.shapes.DeclareCardsPayload
import game.vinto.shapes.GameAction
import game.vinto.shapes.GamePhase
import game.vinto.shapes.actorId

/**
 * What a peek in the final round showed this seat, said aloud to the table before the move that
 * ends it.
 *
 * The owner, 2026-12-06: a coalition member had no way to say what their Nine had shown them.
 * The window for talk is before the first move, a peek *is* a move, and the next bot played the
 * moment the person closed it. Asked what should happen: "make those cards visible for everyone
 * and not only for player? And also keep mark with card on the card, like we see during
 * coalition play". So the claim goes out first, as the same `DECLARE_CARDS` a tap sends, and
 * it rides on the card from then on, following it through a swap as every claim does.
 *
 * Only what the view shows this seat right now, so nothing leaves the phone that the room had
 * not already sent it. Only in the final round and only from the coalition: before the call a
 * peek is the peeker's alone, and the caller has nobody to tell. A Seven or Eight on your own
 * card is said too, since knowing your own hand is what the coalition plans from. Declining to
 * look (`SKIP_PEEK`) says nothing, because nothing was looked at.
 */
internal fun peekSaidAloud(view: PlayerView, action: GameAction): List<GameAction.DeclareCards> {
    val me = view.viewerId
    val pending = view.pendingAction
    if (!endsTheLook(action) || !inTheCoalition(view) || action.actorId != me) return emptyList()
    if (pending == null || pending.playerId != me) return emptyList()
    return pending.targets
        .mapNotNull { target ->
            // A Nine or a Ten shows its card in the owner's hand; a Queen on the target too.
            val owner = view.players.firstOrNull { it.id == target.playerId }
            val inTheHand = owner?.cards?.getOrNull(target.position)
            val seen = inTheHand as? CardView.Visible ?: target.card as? CardView.Visible
            seen?.let { target.playerId to Claim(me, listOf(target.position), listOf(it.card.rank)) }
        }
        .groupBy({ it.first }, { it.second })
        .map { (owner, claims) -> GameAction.DeclareCards(DeclareCardsPayload(me, owner, claims)) }
}

private fun endsTheLook(action: GameAction) = action is GameAction.ConfirmPeek ||
    action is GameAction.ExecuteQueenSwap ||
    action is GameAction.SkipQueenSwap

/** The final round, and this seat is not the one who called it. */
private fun inTheCoalition(view: PlayerView) = view.phase == GamePhase.FINAL &&
    view.vintoCallerId != null &&
    view.vintoCallerId != view.viewerId
