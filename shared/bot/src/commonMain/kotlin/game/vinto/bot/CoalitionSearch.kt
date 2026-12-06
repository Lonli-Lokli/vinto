package game.vinto.bot

import game.vinto.shapes.ALL_RANKS
import game.vinto.shapes.Rank
import game.vinto.shapes.getCardValue

/**
 * The expectimax search behind [buildCoalitionPlanInput], ported from the `CoalitionSearch`
 * class in `legacy-web/packages/bot/src/lib/coalition-planner.ts`.
 *
 * Coalition hands are held as a plain `List<List<PlanCard>>` indexed by member, and **the
 * caller is not in it**. Every target the search can name is an index into that list, so the
 * rule against touching the caller's cards is enforced by there being no way to express it.
 *
 * Two things are integrated rather than sampled: the caller's unseen cards become a
 * distribution over totals, and the deck becomes a distribution over draws. That is what
 * makes this cheaper and sharper than MCTS here — with the coalition's hands shared, almost
 * nothing else is hidden.
 */
internal class CoalitionSearch(input: CoalitionPlanInput) {

    private val memberIds: List<String> = input.members.map { it.id }
    private val memberIsBot: List<Boolean> = input.members.map { it.isBot }
    private val memberCanToss: List<Boolean> = input.members.map { it.canTossIn }
    private val queue: List<Int>

    private val winProbCache = mutableMapOf<Int, Double>()
    private val memo = mutableMapOf<String, Double>()

    private val callerKnownSum: Int = input.callerKnownValues.sum()

    /** How many of each rank the plan believes are still unseen. */
    private val unseenCounts: Map<Rank, Int>

    /** Total → probability, over the caller's cards nobody has seen. */
    private val callerUnknownDistribution: Map<Int, Double>

    val drawDistribution: List<DrawOption>
    val rootHands: Hands = input.members.map { it.cards }
    val rootDiscardTop: PlanCard? = input.discardTop
    val actorIndex: Int

    init {
        val indexById = input.members.withIndex().associate { (index, m) -> m.id to index }
        actorIndex = indexById[input.actingPlayerId] ?: -1
        queue = input.turnQueue.mapNotNull { indexById[it] }

        // Fall back to a full deck when the coalition has somehow accounted for everything;
        // a zero-weight distribution would make every expectation NaN.
        val accountedFor = ALL_RANKS.sumOf { input.unseenCounts[it] ?: 0 }
        val counts = if (accountedFor > 0) input.unseenCounts else DECK_COUNTS
        val total = if (accountedFor > 0) accountedFor else FULL_DECK_SIZE
        unseenCounts = counts

        drawDistribution = ALL_RANKS.mapNotNull { rank ->
            val count = counts[rank] ?: 0
            if (count <= 0) {
                null
            } else {
                DrawOption(
                    card = PlanCard("draw-${rank.serialName}", rank, getCardValue(rank), played = false),
                    probability = count.toDouble() / total,
                )
            }
        }

        callerUnknownDistribution = buildUnknownSumDistribution(input.callerUnknownCount)
    }

    val hasActor: Boolean get() = actorIndex >= 0

    // ---------------------------------------------------------------- the caller

    /**
     * The distribution of the caller's hidden total: every way of choosing [unknownCount]
     * cards from what is unseen, without replacement, weighted by how many ways each choice
     * can be made.
     *
     * Exact rather than sampled: there are at most a handful of unseen cards and fourteen
     * ranks, so the whole distribution is cheaper than the samples it would take to estimate
     * it — and it does not wobble between two runs of the same position. Without replacement
     * because the caller's two unseen cards cannot both be the last Joker, which drawing
     * independently would allow.
     */
    private fun buildUnknownSumDistribution(unknownCount: Int): Map<Int, Double> {
        if (unknownCount == 0) return mapOf(0 to 1.0)

        // ways[taken][sum]: the number of ways to have taken that many cards with that total.
        var ways: List<Map<Int, Double>> = List(unknownCount + 1) { taken ->
            if (taken == 0) mapOf(0 to 1.0) else emptyMap()
        }
        for (rank in ALL_RANKS) {
            val copies = unseenCounts[rank] ?: 0
            if (copies > 0) ways = takingSomeOf(ways, copies, getCardValue(rank), unknownCount)
        }

        val complete = ways[unknownCount]
        val all = complete.values.sum()
        if (all <= 0.0) return mapOf(0 to 1.0)
        return complete.mapValues { it.value / all }
    }

    /** Extends the ways table by taking zero or more of one rank's [copies], each worth [value]. */
    private fun takingSomeOf(
        ways: List<Map<Int, Double>>,
        copies: Int,
        value: Int,
        unknownCount: Int,
    ): List<Map<Int, Double>> {
        val next = List(unknownCount + 1) { mutableMapOf<Int, Double>() }
        for (taken in 0..unknownCount) {
            for ((sum, count) in ways[taken]) {
                for (extra in 0..minOf(copies, unknownCount - taken)) {
                    val total = sum + extra * value
                    val target = next[taken + extra]
                    target[total] = (target[total] ?: 0.0) + count * choose(copies, extra)
                }
            }
        }
        return next
    }

    private fun choose(n: Int, k: Int): Double {
        var result = 1.0
        for (i in 1..k) result = result * (n - k + i) / i
        return result
    }

    /** P(the caller's total beats [target]) — the coalition needs to be strictly lower. */
    fun winProb(target: Int): Double = winProbCache.getOrPut(target) {
        callerUnknownDistribution.entries
            .filter { callerKnownSum + it.key > target }
            .sumOf { it.value }
    }

    /**
     * How good a coalition position is: the chance its best hand wins, nudged towards lower
     * scores so that two positions with equal odds are separated by the safer one.
     */
    fun evaluate(hands: Hands): Double {
        val best = minScore(hands)
        return winProb(best) - SCORE_TIE_EPS * best
    }

    // ---------------------------------------------------------------- primitives

    private fun swapCards(hands: Hands, memberA: Int, posA: Int, memberB: Int, posB: Int): Hands {
        val next = hands.toMutableList()
        val handA = next[memberA].toMutableList()
        val handB = next[memberB].toMutableList()
        val cardA = handA[posA]
        handA[posA] = handB[posB]
        handB[posB] = cardA
        next[memberA] = handA
        next[memberB] = handB
        return next
    }

    private fun removeCard(hands: Hands, member: Int, position: Int): Hands {
        val next = hands.toMutableList()
        next[member] = next[member].filterIndexed { index, _ -> index != position }
        return next
    }

    private fun replaceCard(hands: Hands, member: Int, position: Int, card: PlanCard): Hands {
        val next = hands.toMutableList()
        next[member] = next[member].mapIndexed { index, existing ->
            if (index == position) card else existing
        }
        return next
    }

    /**
     * Every Jack or Queen swap: two cards from two *different* coalition members, plus the
     * option of not swapping at all.
     *
     * The pairing loop starts at `i + 1`, which is both the rule (two different players) and
     * the reason a member can never be made to swap with themselves.
     */
    private fun enumerateSwaps(hands: Hands, mode: SearchMode): List<ActionOutcome> {
        val noSwap = ActionOutcome(
            hands = hands,
            discardTop = null,
            plan = CoalitionActionPlan(shouldSwap = false),
        )
        val swaps = hands.indices.flatMap { i ->
            (i + 1 until hands.size).flatMap { j -> swapsBetween(hands, i, j) }
        }

        if (mode == SearchMode.FULL) return listOf(noSwap) + swaps

        val best = Best<ActionOutcome>()
        best.offer(noSwap, evaluate(hands))
        swaps.forEach { best.offer(it, evaluate(it.hands)) }
        return listOfNotNull(best.item)
    }

    /** Every swap between these two members' hands, skipping the ones that move no points. */
    private fun swapsBetween(hands: Hands, memberA: Int, memberB: Int): List<ActionOutcome> {
        val outcomes = mutableListOf<ActionOutcome>()

        for (a in hands[memberA].indices) {
            for (b in hands[memberB].indices) {
                if (hands[memberA][a].value == hands[memberB][b].value) continue

                outcomes += ActionOutcome(
                    hands = swapCards(hands, memberA, a, memberB, b),
                    discardTop = null,
                    plan = CoalitionActionPlan(
                        targets = listOf(
                            CoalitionActionTarget(memberIds[memberA], a),
                            CoalitionActionTarget(memberIds[memberB], b),
                        ),
                        shouldSwap = true,
                    ),
                )
            }
        }

        return outcomes
    }

    /**
     * Every King play: name a coalition card, declare its rank, and that card leaves the
     * hand. If what left was a Jack or Queen, its swap is played too.
     *
     * The resulting toss-in window covers both the King and the declared rank, which is where
     * a King's real value in the final round comes from — it can empty two hands at once.
     */
    private fun enumerateKingTargets(hands: Hands, mode: SearchMode): List<KingOutcome> {
        if (mode == SearchMode.GREEDY) return greedyKingTarget(hands)

        val results = mutableListOf<KingOutcome>()
        for (member in hands.indices) {
            for (position in hands[member].indices) {
                val target = hands[member][position]
                // A King cannot name a rank the plan does not know.
                if (!target.rankKnown) continue
                val removed = removeCard(hands, member, position)
                val plan = CoalitionActionPlan(
                    targets = listOf(CoalitionActionTarget(memberIds[member], position)),
                    declaredRank = target.rank,
                )
                val tossRanks = listOf(Rank.KING, target.rank)

                val variants =
                    if (target.rank == Rank.JACK || target.rank == Rank.QUEEN) {
                        enumerateSwaps(removed, SearchMode.FULL).map { it.hands }
                    } else {
                        listOf(removed)
                    }

                variants.forEach { results += KingOutcome(it, plan, tossRanks) }
            }
        }
        return results
    }

    /** Two stages: pick the card worth removing, then play its action if it had one. */
    private fun greedyKingTarget(hands: Hands): List<KingOutcome> {
        val best = Best<Triple<Int, Int, Hands>>()

        for (member in hands.indices) {
            for (position in hands[member].indices) {
                val target = hands[member][position]
                if (!target.rankKnown) continue
                val removed = removeCard(hands, member, position)
                val value = evaluate(resolveTossIn(removed, listOf(Rank.KING, target.rank)).hands)
                best.offer(Triple(member, position, removed), value)
            }
        }

        val (member, position, removed) = best.item ?: return emptyList()
        val target = hands[member][position]

        val finalHands =
            if (target.rank == Rank.JACK || target.rank == Rank.QUEEN) {
                enumerateSwaps(removed, SearchMode.GREEDY).firstOrNull()?.hands ?: removed
            } else {
                removed
            }

        return listOf(
            KingOutcome(
                hands = finalHands,
                plan = CoalitionActionPlan(
                    targets = listOf(CoalitionActionTarget(memberIds[member], position)),
                    declaredRank = target.rank,
                ),
                tossRanks = listOf(Rank.KING, target.rank),
            ),
        )
    }

    /**
     * The toss-in window after cards of these ranks hit the pile.
     *
     * Every coalition *bot* sheds what matches, and a tossed Jack, Queen or King plays its
     * action on the way out — which can open a further window. With [humansToss], a human
     * member sheds too, by [humanThrows]: only a card the table has named. Whatever action it
     * carries is theirs to play, so the plan does not play it for them. [afterDiscard] decides
     * how far to count on that. A seat the engine has barred sheds nothing, bot or person:
     * BotRunner never throws for a barred bot, and the person cannot throw at all.
     */
    private fun resolveTossIn(hands: Hands, ranks: List<Rank>, humansToss: Boolean = false): TossInOutcome {
        val active = ranks.toMutableSet()
        var current = hands
        var tossedAny = false

        var round = 0
        while (round < MAX_TOSS_IN_ROUNDS) {
            round++
            val tossedActions = mutableListOf<Rank>()
            val afterRound = current.toMutableList()
            var changed = false

            for (member in current.indices) {
                val hand = current[member]
                val tossed = throwsFrom(member, hand, active, humansToss)
                if (tossed.isEmpty()) continue

                if (memberIsBot[member]) {
                    tossedActions += tossed.map { it.rank }.filter { it in COALITION_ACTION_RANKS }
                }
                afterRound[member] = hand - tossed.toSet()
                changed = true
            }

            if (!changed) break
            tossedAny = true
            current = afterRound

            // A tossed action card still gets played, and a King's declaration can widen the
            // window — which is what makes this a cascade rather than a single sweep.
            for (rank in tossedActions) {
                if (rank == Rank.KING) {
                    val king = enumerateKingTargets(current, SearchMode.GREEDY).firstOrNull() ?: continue
                    current = king.hands
                    active += king.tossRanks
                } else {
                    enumerateSwaps(current, SearchMode.GREEDY).firstOrNull()?.let { current = it.hands }
                }
            }
        }

        return TossInOutcome(current, tossedAny)
    }

    /**
     * What [member] throws from [hand] into a window open to [active] ranks: nothing at all
     * from a barred seat, and from a person only when [humansToss].
     */
    private fun throwsFrom(
        member: Int,
        hand: List<PlanCard>,
        active: Set<Rank>,
        humansToss: Boolean,
    ): List<PlanCard> {
        val isBot = memberIsBot[member]
        if (!memberCanToss[member]) return emptyList()
        if (!isBot && !humansToss) return emptyList()
        return hand.filter { it.rank in active && if (isBot) shouldTossCard(it) else humanThrows(it) }
    }

    /**
     * Whether the plan may count on a human member throwing [card] into a window it matches.
     *
     * Only a card named to the table: the plan knows the cards a simulated peek turns up, and
     * a bot's own card a simulated swap hands over, and the person knows neither. A barred
     * seat never gets this far: [resolveTossIn] skips it.
     */
    private fun humanThrows(card: PlanCard): Boolean = card.named && shouldTossCard(card)

    /**
     * A card lands on the pile, the window opens, and this is what is left afterwards.
     *
     * If anything was tossed on top, the discarded card is buried and the next member can no
     * longer take it — which is why [SimpleOutcome.discardTop] goes to null.
     *
     * A human teammate who holds a card of the rank, named to the table, can match it unless
     * the engine has barred them for the round, and a discard that sets that up is often the
     * best play in the round (reported 2026-12-06: a bot would not put a six down for a person
     * holding a named six and a Joker). It is still their choice, so it is a chance rather
     * than a certainty: the window ends with their throw at [HUMAN_TOSS_PROBABILITY] and
     * without it otherwise, and both the shortlist ([SimpleOutcome.tossSplit]) and the
     * lookahead ([SimpleOutcome.alternatives]) average the two. Where the human's throw is the
     * likely branch the card is buried, so the outcome's [SimpleOutcome.hands] and its discard
     * top are that branch's.
     */
    private fun afterDiscard(
        hands: Hands,
        discarded: PlanCard,
        played: Boolean,
        tossRanks: List<Rank>,
    ): SimpleOutcome {
        val bots = resolveTossIn(hands, tossRanks)
        val withHumans =
            if (memberIsBot.all { it }) bots else resolveTossIn(hands, tossRanks, humansToss = true)
        if (withHumans.hands == bots.hands) {
            return SimpleOutcome(
                hands = bots.hands,
                discardTop = if (bots.tossed) null else discarded.copy(played = played),
            )
        }
        val split = listOf(
            HUMAN_TOSS_PROBABILITY to withHumans.hands,
            1.0 - HUMAN_TOSS_PROBABILITY to bots.hands,
        )
        return SimpleOutcome(
            hands = withHumans.hands,
            discardTop = null,
            alternatives = split,
            tossSplit = split,
        )
    }

    /** Ways to play an action card: a swap, a King, or a look at a card the plan cannot name. */
    fun enumerateActionUse(
        hands: Hands,
        card: PlanCard,
        mode: SearchMode,
    ): List<ActionOutcome> = when (card.rank) {
        Rank.KING -> enumerateKingTargets(hands, mode).map { king ->
            val after = afterDiscard(king.hands, card, played = true, tossRanks = king.tossRanks)
            ActionOutcome(after.hands, after.discardTop, king.plan, after.alternatives, after.tossSplit)
        }

        Rank.JACK, Rank.QUEEN -> enumerateSwaps(hands, mode).map { swap ->
            val after = afterDiscard(swap.hands, card, played = true, tossRanks = listOf(card.rank))
            ActionOutcome(after.hands, after.discardTop, swap.plan, after.alternatives, after.tossSplit)
        }

        Rank.SEVEN, Rank.EIGHT -> enumeratePeeks(hands, card, mode, ownHand = true)
        Rank.NINE, Rank.TEN -> enumeratePeeks(hands, card, mode, ownHand = false)

        else -> emptyList()
    }

    /**
     * Every placeholder a peek could turn into a card: the actor's own for a 7 or 8, a
     * teammate's for a 9 or 10 (the caller's are off limits, and are not in [rootHands] to be
     * named). What the card turns out to be is a chance the lookahead averages over — each
     * rank still unseen, with its probability — so a peek is worth exactly what the coalition
     * can then do with a card it can name.
     */
    private fun enumeratePeeks(
        hands: Hands,
        card: PlanCard,
        mode: SearchMode,
        ownHand: Boolean,
    ): List<ActionOutcome> {
        if (!hasActor) return emptyList()
        val members = if (ownHand) listOf(actorIndex) else hands.indices.filter { it != actorIndex }
        val outcomes = mutableListOf<ActionOutcome>()
        // The position as far as it is known before the card is read: the same for every
        // placeholder, and the only thing the shortlist can rank a peek by. Lazy, because most
        // positions deep in the lookahead have no placeholder left to read.
        val unrevealed by lazy { afterDiscard(hands, card, played = true, tossRanks = listOf(card.rank)) }

        for (member in members) {
            for (position in hands[member].indices) {
                if (hands[member][position].rankKnown) continue
                val alternatives = drawDistribution.flatMap { draw ->
                    val revealed = PlanCard(
                        id = "peeked-$member-$position-${draw.card.rank.serialName}",
                        rank = draw.card.rank,
                        value = draw.card.value,
                        played = false,
                    )
                    val after = afterDiscard(
                        replaceCard(hands, member, position, revealed),
                        card,
                        played = true,
                        tossRanks = listOf(card.rank),
                    )
                    after.alternatives.map { (chance, branch) -> draw.probability * chance to branch }
                }
                outcomes += ActionOutcome(
                    hands = unrevealed.hands,
                    discardTop = card.copy(played = true),
                    plan = CoalitionActionPlan(
                        targets = listOf(CoalitionActionTarget(memberIds[member], position)),
                    ),
                    alternatives = alternatives,
                    tossSplit = unrevealed.tossSplit,
                )
                if (mode == SearchMode.GREEDY) return outcomes
            }
        }
        return outcomes
    }

    /** Every way the acting member can finish a turn after drawing [card]. */
    fun enumerateDrawnOptions(
        hands: Hands,
        actor: Int,
        card: PlanCard,
        mode: SearchMode,
    ): List<DrawnOutcome> {
        val options = mutableListOf<DrawnOutcome>()

        // 1. Discard it. Unplayed, so the next member could still take it.
        afterDiscard(hands, card, played = false, tossRanks = listOf(card.rank)).let {
            options += DrawnOutcome(
                it.hands,
                it.discardTop,
                CoalitionDrawnCardDecision.Discard,
                it.alternatives,
                it.tossSplit,
            )
        }

        // 2. Play its action, if it has one worth playing.
        if (card.rank.helpsTheCoalition()) {
            enumerateActionUse(hands, card, mode).forEach {
                options += DrawnOutcome(
                    it.hands,
                    it.discardTop,
                    CoalitionDrawnCardDecision.UseAction(it.plan),
                    it.alternatives,
                    it.tossSplit,
                )
            }
        }

        // 3. Swap it in. Whatever it displaces is discarded, and if that was an action card
        //    it can be declared on the way out so its action plays immediately.
        for (position in hands[actor].indices) {
            val displaced = hands[actor][position]
            val swapped = replaceCard(hands, actor, position, card)

            if (!displaced.rankKnown) {
                // Displacing a card the plan cannot name: no declaration to offer, and the
                // toss-in window its real rank opens cannot be modelled — so the swap is
                // valued as-is, with the discard treated as buried.
                options += DrawnOutcome(swapped, null, CoalitionDrawnCardDecision.Swap(position))
                continue
            }

            if (displaced.rank.helpsTheCoalition()) {
                enumerateActionUse(swapped, displaced, mode).forEach {
                    options += DrawnOutcome(
                        it.hands,
                        it.discardTop,
                        CoalitionDrawnCardDecision.Swap(position, displaced.rank),
                        it.alternatives,
                        it.tossSplit,
                    )
                }
            }

            afterDiscard(swapped, displaced, played = false, tossRanks = listOf(displaced.rank)).let {
                options += DrawnOutcome(
                    it.hands,
                    it.discardTop,
                    CoalitionDrawnCardDecision.Swap(position),
                    it.alternatives,
                    it.tossSplit,
                )
            }
        }

        return options
    }

    /** Taking the top of the discard, which by rule must be an unplayed action card. */
    fun enumerateTakeDiscard(
        hands: Hands,
        discardTop: PlanCard?,
        mode: SearchMode,
    ): List<ActionOutcome> =
        if (!isTakeableAction(discardTop) || discardTop == null) {
            emptyList()
        } else {
            enumerateActionUse(hands, discardTop, mode)
        }

    // ---------------------------------------------------------------- lookahead

    /**
     * Positions that differ only in card *identity* play out identically, so the key is the
     * multiset of ranks per hand. Ranks are ordered by the enum rather than by name — any
     * consistent order canonicalises a hand, and this one does not depend on how a rank
     * happens to spell itself.
     *
     * The depth is in the key because the value is not a property of the position alone: a
     * position reached deep in the tree is searched narrowly and cut off sooner, and handing
     * that number to a shallower visit made the answer depend on which branch got there
     * first.
     */
    private fun memoKey(
        hands: Hands,
        discardTop: PlanCard?,
        queueIndex: Int,
        depth: Int,
    ): String = buildString {
        append(queueIndex)
        append('@')
        append(depth)
        append('#')
        appendHands(hands)
        append(if (isTakeableAction(discardTop)) discardTop?.rank?.serialName else "-")
    }

    private fun StringBuilder.appendHands(hands: Hands) {
        for (hand in hands) {
            // An unknown card keys as "?" — its placeholder rank is not information.
            hand.map { if (it.rankKnown) it.rank.serialName else "?" }.sorted().joinTo(this, ",")
            append('|')
        }
    }

    /**
     * Everything the lookahead can tell two outcomes apart by. Two options with the same key
     * are worth the same by construction — a peek at one of a hand's unread cards and a peek
     * at another, a swap into either of two placeholders — so the lookahead is spent on one
     * of them. A five-card table with three unread hands would otherwise search the same
     * position several times over, each time through every card the reveal could be.
     */
    private fun outcomeKey(outcome: CoalitionOutcome): String = buildString {
        append(if (isTakeableAction(outcome.discardTop)) outcome.discardTop?.rank?.serialName else "-")
        for ((probability, hands) in outcome.alternatives) {
            append('#')
            append(probability)
            append(':')
            appendHands(hands)
        }
    }

    /** What the coalition position is worth at the start of the queued member's turn. */
    private fun valueAtTurnStart(hands: Hands, discardTop: PlanCard?, queueIndex: Int, depth: Int): Double {
        if (queueIndex >= queue.size || depth > MAX_LOOKAHEAD_TURNS) return evaluate(hands)

        val member = queue[queueIndex]
        // Human members decide for themselves; assuming they improve would be planning with
        // somebody else's hand.
        if (!memberIsBot[member]) return valueAtTurnStart(hands, discardTop, queueIndex + 1, depth)

        val key = memoKey(hands, discardTop, queueIndex, depth)
        memo[key]?.let { return it }

        val width = pruneWidthAt(depth)
        var best = Double.NEGATIVE_INFINITY

        for (outcome in enumerateTakeDiscard(hands, discardTop, SearchMode.GREEDY)) {
            best = maxOf(best, valueAfter(outcome, queueIndex + 1, depth + 1))
        }

        // Drawing is an expectation over what could come up, not a choice.
        var drawValue = 0.0
        for (draw in drawDistribution) {
            val options = pruneOptions(
                enumerateDrawnOptions(hands, member, draw.card, SearchMode.GREEDY),
                width,
            )
            var bestOption = Double.NEGATIVE_INFINITY
            for (option in options) {
                bestOption = maxOf(bestOption, valueAfter(option, queueIndex + 1, depth + 1))
            }
            drawValue += draw.probability * bestOption
        }
        best = maxOf(best, drawValue)

        memo[key] = best
        return best
    }

    fun <T : CoalitionOutcome> pruneOptions(options: List<T>, width: Int): List<T> {
        val distinct = options.distinctBy(::outcomeKey)
        return if (distinct.size <= width) {
            distinct
        } else {
            distinct.sortedByDescending(::shortlistValue).take(width)
        }
    }

    /**
     * What the shortlist ranks an outcome by: its position, with a human teammate's throw
     * weighed at its chance rather than taken as done. A single branch is evaluated as it
     * stands, so an all-bot coalition ranks exactly as it did before humans were counted on.
     */
    private fun shortlistValue(outcome: CoalitionOutcome): Double {
        val split = outcome.tossSplit
        return if (split.size == 1) {
            evaluate(split.single().second)
        } else {
            split.sumOf { (chance, branch) -> chance * evaluate(branch) }
        }
    }

    /** The value of one outcome of the acting bot's own turn; lookahead starts after it. */
    fun valueOfOutcome(outcome: CoalitionOutcome): Double = valueAfter(outcome, queueIndex = 0, depth = 1)

    /** What an outcome is worth once the queued member plays: an expectation over what it revealed. */
    private fun valueAfter(outcome: CoalitionOutcome, queueIndex: Int, depth: Int): Double {
        val alternatives = outcome.alternatives
        // A reveal is a chance node as wide as a draw — one branch per rank still unseen — so
        // it is charged the lookahead turn a draw costs. Left free, a peek at every level
        // multiplied the tree by the deck's width a second time per turn, and one turn-start
        // decision searched half a million positions. A human teammate's throw, or not, is a
        // two-way chance and goes free: charging it would cut the lookahead short on exactly
        // the lines that count on the human.
        val after = if (alternatives.size > HUMAN_TOSS_BRANCHES) depth + 1 else depth
        return alternatives.sumOf { (probability, hands) ->
            probability * valueAtTurnStart(hands, outcome.discardTop, queueIndex, after)
        }
    }

    data class Ranked<T>(val option: T, val value: Double)

    /** Pre-rank cheaply, then spend the full lookahead on the shortlist. */
    fun <T : CoalitionOutcome> pickBest(options: List<T>, width: Int = ROOT_WIDTH): Ranked<T>? {
        val best = Best<T>()
        for (option in pruneOptions(options, width)) {
            best.offer(option, valueOfOutcome(option))
        }
        return best.item?.let { Ranked(it, best.value) }
    }
}

internal typealias Hands = List<List<PlanCard>>

/**
 * Where a play leaves the coalition. [hands] is the position as far as it is known; a play
 * that *reveals* something — a peek at a placeholder — leaves one of several positions
 * instead, and [alternatives] carries them with their probabilities. Anything that looks ahead
 * averages over [alternatives].
 *
 * [tossSplit] is the same position split only by whether a human teammate throws what the
 * play let them: [hands] is the branch where they do, so a shortlist that read [hands] alone
 * would rank an 80% line above a certain one and cut the certain one before the lookahead
 * ever weighed it. The shortlist reads [tossSplit]; with no human throw in play it is just
 * [hands].
 */
internal interface CoalitionOutcome {
    val hands: Hands
    val discardTop: PlanCard?
    val alternatives: List<Pair<Double, Hands>> get() = listOf(1.0 to hands)
    val tossSplit: List<Pair<Double, Hands>> get() = listOf(1.0 to hands)
}

internal data class SimpleOutcome(
    override val hands: Hands,
    override val discardTop: PlanCard?,
    override val alternatives: List<Pair<Double, Hands>> = listOf(1.0 to hands),
    override val tossSplit: List<Pair<Double, Hands>> = listOf(1.0 to hands),
) : CoalitionOutcome

internal data class ActionOutcome(
    override val hands: Hands,
    override val discardTop: PlanCard?,
    val plan: CoalitionActionPlan,
    override val alternatives: List<Pair<Double, Hands>> = listOf(1.0 to hands),
    override val tossSplit: List<Pair<Double, Hands>> = listOf(1.0 to hands),
) : CoalitionOutcome

internal data class DrawnOutcome(
    override val hands: Hands,
    override val discardTop: PlanCard?,
    val decision: CoalitionDrawnCardDecision,
    override val alternatives: List<Pair<Double, Hands>> = listOf(1.0 to hands),
    override val tossSplit: List<Pair<Double, Hands>> = listOf(1.0 to hands),
) : CoalitionOutcome

internal data class KingOutcome(
    val hands: Hands,
    val plan: CoalitionActionPlan,
    val tossRanks: List<Rank>,
)

internal data class TossInOutcome(val hands: Hands, val tossed: Boolean)

internal data class DrawOption(val card: PlanCard, val probability: Double)

/** Keeps the best thing offered so far. First offer wins a tie, which keeps runs stable. */
internal class Best<T> {
    var item: T? = null
        private set
    var value: Double = Double.NEGATIVE_INFINITY
        private set

    fun offer(item: T, value: Double) {
        if (value > this.value) {
            this.value = value
            this.item = item
        }
    }
}
