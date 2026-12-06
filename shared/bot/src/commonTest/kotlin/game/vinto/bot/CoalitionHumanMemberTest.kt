package game.vinto.bot

import game.vinto.shapes.Claim
import game.vinto.shapes.Difficulty
import game.vinto.shapes.FailedTossInAttempt
import game.vinto.shapes.GameAction
import game.vinto.shapes.GamePhase
import game.vinto.shapes.GameState
import game.vinto.shapes.GameSubPhase
import game.vinto.shapes.PlayerIdPayload
import game.vinto.shapes.PlayerState
import game.vinto.shapes.Rank
import game.vinto.shapes.SerializedOpponentKnowledge
import game.vinto.shapes.TableTalk
import game.vinto.shapes.actorId
import game.vinto.shapes.believedAt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The coalition with a person in it, and the declaration model that makes that fair.
 *
 * For the bots' moves the planner knows what the coalition has shared: every card any **bot**
 * member has seen (its own read cards, and what it saw of anybody else's), and what the table
 * has declared. The human member's record is never read: a person shares by declaring, right
 * or wrong, so a card only they have seen waits for their word (owner, 2026-12-06). Anything
 * sent to a person (talk, answers, the board) reads only the claims and the speaker's own hand.
 * A card no bot has seen and nobody has named is as opaque to the bots as to everyone else;
 * those are the rules these tests pin.
 */
class CoalitionHumanMemberTest {

    // ------------------------------------------------------------ what the plan may know

    @Test
    fun thePlanDoesNotSeeAHumanMembersUnreadCards() {
        // The human teammate holds a Joker and has declared nothing. The plan must hold that
        // card as an unknown with an expected value — not as the -1 it really is — and the
        // Joker must still count as un-seen in the draw distribution.
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE)),
                seat("human-2", isHuman = true, ranks = listOf(Rank.JOKER, Rank.NINE)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TWO), declared = mapOf(0 to Rank.TWO)),
            ),
            callerId = "caller",
        )

        val input = buildCoalitionPlanInput(state, "bot-1")!!
        val human = input.members.first { it.id == "human-2" }

        assertTrue(human.cards.none { it.rankKnown }, "an undeclared hand leaked into the plan")
        assertTrue(human.cards.all { it.value >= 0 }, "the hidden Joker's value leaked")
        assertEquals(2, input.unseenCounts[Rank.JOKER], "the hidden Joker was counted as seen")
    }

    @Test
    fun aDeclaredClaimEntersThePlanAtFaceValueEvenWhenItIsWrong() {
        // The human declared position 0 a TWO; it is really a NINE. The plan believes the
        // table talk — that is the whole model — and the claim's value is the claimed one.
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE)),
                seat("human-2", isHuman = true, ranks = listOf(Rank.NINE), declared = mapOf(0 to Rank.TWO)),
            ),
            callerId = "caller",
        )

        val input = buildCoalitionPlanInput(state, "bot-1")!!
        val claimed = input.members.first { it.id == "human-2" }.cards[0]

        assertTrue(claimed.rankKnown)
        assertEquals(Rank.TWO, claimed.rank)
        assertEquals(2, claimed.value)
    }

    @Test
    fun aTeammatesPeekIsKnownToTheWholeCoalition() {
        // bot-1 peeked the human's card, so its opponentKnowledge holds the truth. In the final
        // round what one member sees with a Nine or a Queen is the coalition's (owner,
        // 2026-12-06): it used to travel only if bot-1 declared it, and bot-1 may have forgotten.
        val human = seat("human-2", isHuman = true, ranks = listOf(Rank.JOKER))
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE))
                    .copy(
                        opponentKnowledge = mapOf(
                            "human-2" to SerializedOpponentKnowledge(mapOf(0 to human.cards[0])),
                        ),
                    ),
                human,
            ),
            callerId = "caller",
        )

        val joker = buildCoalitionPlanInput(state, "bot-1", PlanSight.POOLED)!!
            .members
            .first { it.id == "human-2" }
            .cards[0]
        assertTrue(joker.rankKnown, "the Joker bot-1 peeked stayed unknown to the plan")
        assertEquals(Rank.JOKER, joker.rank)
    }

    @Test
    fun aPeekABotMadeStaysOutOfThePictureItSpeaksFrom() {
        // The same peek, read for words instead of moves. The engine's record cannot tell a
        // public draw from a Nine peeked before the call, and that peek must never reach another
        // person's socket (owner, 2026-12-06): talk, answers and the board read this picture.
        val human = seat("human-2", isHuman = true, ranks = listOf(Rank.JOKER))
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE)).copy(
                    opponentKnowledge = mapOf("human-2" to SerializedOpponentKnowledge(mapOf(0 to human.cards[0]))),
                ),
                human,
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "caller",
        )

        for (speaker in listOf("bot-1", "bot-3")) {
            val input = buildCoalitionPlanInput(state, speaker)!!
            val joker = input.members.first { it.id == "human-2" }.cards[0]
            assertTrue(!joker.rankKnown, "$speaker would speak from the Joker bot-1 saw privately")
            assertEquals(2, input.unseenCounts[Rank.JOKER], "$speaker counted the private Joker as seen")
            val own = input.members.first { it.id == speaker }.cards[0]
            assertTrue(own.rankKnown, "$speaker lost its own read card from what it may say")
        }
    }

    // ------------------------------------- what the table watched, and what the human has said
    //
    // Reported 2026-12-06: the owner drew a Joker in front of the whole table and swapped it
    // into their row, and the coalition planned as if the card were unknown, so Ember never set
    // up the finish on that Joker and Tide peeked it three times. The owner's rule: a drawn card
    // is public, so every bot's own record holds it; once Vinto is called the bots share what
    // they saw with each other; and the human shares what they know, or think they know, by
    // declaring it. A card only the human has seen waits for their word.

    // Every bot's record of the draw the whole table watched land at human-2's position 1.
    private fun PlayerState.watched(owner: PlayerState, position: Int): PlayerState = copy(
        opponentKnowledge = mapOf(owner.id to SerializedOpponentKnowledge(mapOf(position to owner.cards[position]))),
    )

    @Test
    fun aCardOnlyTheHumanMemberHasReadWaitsForTheirWord() {
        // The human peeked their own Joker, privately. Until they declare it, it is theirs: the
        // bots' moves may not read it out of the human's record (owner, 2026-12-06).
        fun human(declared: Map<Int, Rank>?) = seat(
            "human-2",
            isHuman = true,
            ranks = listOf(Rank.SIX, Rank.JOKER),
            declared = declared,
            knownPositions = listOf(1),
        )
        fun inputWith(declared: Map<Int, Rank>?) = buildCoalitionPlanInput(
            finalRound(
                players = listOf(
                    seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                    seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE)),
                    human(declared),
                ),
                callerId = "caller",
            ),
            "bot-1",
            PlanSight.POOLED,
        )!!

        val unsaid = inputWith(declared = null)
        val kept = unsaid.members.first { it.id == "human-2" }.cards[1]
        assertTrue(!kept.rankKnown, "the bots read the Joker the human never declared")
        assertEquals(2, unsaid.unseenCounts[Rank.JOKER], "the human's private Joker was counted as seen")

        val said = inputWith(declared = mapOf(1 to Rank.JOKER)).members.first { it.id == "human-2" }.cards[1]
        assertTrue(said.rankKnown, "the Joker the human declared stayed unknown")
        assertEquals(-1, said.value)
    }

    @Test
    fun aCallersCardIsSharedWhenABotSawItAndNotWhenOnlyTheHumanDid() {
        // The human's Nine on the caller's King and bot-3's Nine on the caller's Ten. Once Vinto
        // is called the bots share with each other, so bot-1 plans on the Ten; the King is the
        // human's until they say it.
        val caller = seat("caller", isHuman = false, ranks = listOf(Rank.KING, Rank.TEN))
        val state = finalRound(
            players = listOf(
                caller,
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE)),
                seat("human-2", isHuman = true, ranks = listOf(Rank.NINE)).watched(caller, 0),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TWO)).watched(caller, 1),
            ),
            callerId = "caller",
        )

        val input = buildCoalitionPlanInput(state, "bot-1", PlanSight.POOLED)!!

        assertEquals(listOf(10), input.callerKnownValues, "bot-3's Ten was not shared, or the human's King was")
        assertEquals(1, input.callerUnknownCount)
    }

    @Test
    fun aBotDoesNotPeekACardItsHumanTeammateKnows() {
        // The report's three peeks: the human drew the Joker in front of the table and swapped it
        // in, so every bot watched it land, and the table has named their other card. With nothing in the coalition left
        // to look at, bot-1's Nine must not be spent on the Joker.
        val human = seat(
            "human-2",
            isHuman = true,
            ranks = listOf(Rank.SIX, Rank.JOKER),
            knownPositions = listOf(1),
        ).copy(claims = listOf(Claim("bot-1", listOf(0), listOf(Rank.SIX))))
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.TWO, Rank.TWO, Rank.ACE)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE))
                    .watched(human, 1),
                human,
            ),
            callerId = "caller",
        )

        val input = buildCoalitionPlanInput(state, "bot-1", PlanSight.POOLED)!!
        val decision = planCoalitionActionTargets(input, card(Rank.NINE))

        assertTrue(
            decision.targets.none { it.playerId == "human-2" && it.position == 1 },
            "the bot peeked the Joker its teammate holds and knows: $decision",
        )
    }

    @Test
    fun aQueenTakesTheJokerTheHumanDrewInFrontOfTheTable() {
        // The report's last turn: Tide's Queen took Ember's Ace and finished on 1, when the Joker
        // the whole table watched the owner draw would have finished it on -1. Both beat the
        // caller's 5; the lower hand is the safer win and the one the plan should take.
        val human = seat(
            "human-2",
            isHuman = true,
            ranks = listOf(Rank.SIX, Rank.JOKER),
            knownPositions = listOf(1),
        ).copy(claims = listOf(Claim("bot-1", listOf(0), listOf(Rank.SIX))))
        val state = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.TWO, Rank.TWO, Rank.ACE)).copy(
                    claims = listOf(Rank.TWO, Rank.TWO, Rank.ACE).mapIndexed { at, rank ->
                        Claim("bot-1", listOf(at), listOf(rank))
                    },
                ),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.ACE), declared = mapOf(0 to Rank.ACE))
                    .watched(human, 1),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.FIVE), declared = mapOf(0 to Rank.FIVE))
                    .watched(human, 1),
                human,
            ),
            callerId = "caller",
            leaderId = "bot-2",
        )

        val input = buildCoalitionPlanInput(state, "bot-2", PlanSight.POOLED)!!
        val decision = planCoalitionActionTargets(input, card(Rank.QUEEN))

        assertTrue(
            decision.targets.any { it.playerId == "human-2" && it.position == 1 } &&
                decision.shouldSwap == true,
            "the Queen left the Joker where it was: $decision",
        )
    }

    // ------------------------------------------------------------ what the plan may count on

    /**
     * Reported 2026-12-06 (the bug vinto/coalition-ignores-human-toss-in): the person held a
     * six the table had named and a Joker, five against the caller's five, and the bot to move
     * would not put a six on the pile for them to match. Here that discard is the only line
     * that wins: the caller's 2, 2, A are named, the person's Joker is named and with the six
     * they only tie, nobody is left to play after bot-1, and its own hand cannot get under five
     * with the three it drew. [namedToTheTable] says whether the six was named as well; the
     * Joker always is, so the plan reads the person's hand at five either way and the six is
     * the only thing that differs.
     */
    private fun aSixTheHumanCanMatch(namedToTheTable: Boolean): GameState {
        val caller = seat("caller", isHuman = false, ranks = listOf(Rank.TWO, Rank.TWO, Rank.ACE))
            .let { it.copy(claims = it.cards.mapIndexed { position, card -> said(position, card.rank) }) }
        val human = seat("human-2", isHuman = true, ranks = listOf(Rank.SIX, Rank.JOKER))
            .copy(claims = listOfNotNull(said(0, Rank.SIX).takeIf { namedToTheTable }, said(1, Rank.JOKER)))
        return finalRound(
            // bot-1 first and the caller next: bot-1 is the last coalition member to play.
            players = listOf(
                seat("bot-1", isHuman = false, ranks = listOf(Rank.SEVEN, Rank.EIGHT, Rank.SIX)),
                caller,
                human,
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TEN, Rank.TEN)),
            ),
            callerId = "caller",
        )
    }

    private fun said(position: Int, rank: Rank) = Claim("bot-1", listOf(position), listOf(rank))

    @Test
    fun aBotDiscardsTheRankItsHumanTeammateWasToldTheyHold() {
        val state = aSixTheHumanCanMatch(namedToTheTable = true)

        val decision = planCoalitionDrawnCard(buildCoalitionPlanInput(state, "bot-1")!!, card(Rank.THREE))

        assertEquals(
            CoalitionDrawnCardDecision.Swap(position = 2),
            decision,
            "the three should go in over bot-1's six, so the person can throw theirs and finish on the Joker",
        )
    }

    @Test
    fun aBotDoesNotCountOnAHumanTossingACardNobodyNamed() {
        // The same hands, but nobody has said what the person's six is, only their Joker: the
        // plan cannot know the person would match it, so the six earns nothing over the other
        // lines.
        val state = aSixTheHumanCanMatch(namedToTheTable = false)

        val decision = planCoalitionDrawnCard(buildCoalitionPlanInput(state, "bot-1")!!, card(Rank.THREE))

        assertTrue(
            decision != CoalitionDrawnCardDecision.Swap(position = 2),
            "the plan counted on a toss-in of a card nobody had named: $decision",
        )
    }

    @Test
    fun aBotDoesNotCountOnABarredHumanTossingIn() {
        // The six is named, but the person already guessed wrong in this final round, and the
        // engine bars them from every window until scoring. They cannot match the six, so
        // putting it down for them wins nothing.
        val state = aSixTheHumanCanMatch(namedToTheTable = true).copy(
            roundFailedAttempts = listOf(
                FailedTossInAttempt(
                    playerId = "human-2",
                    cardRank = Rank.FIVE,
                    position = 0,
                    expectedRanks = listOf(Rank.FOUR),
                ),
            ),
        )

        val input = buildCoalitionPlanInput(state, "bot-1")!!
        val decision = planCoalitionDrawnCard(input, card(Rank.THREE))

        assertFalse(input.members.first { it.id == "human-2" }.canTossIn, "the bar did not reach the plan")
        assertTrue(
            decision != CoalitionDrawnCardDecision.Swap(position = 2),
            "the plan counted on a barred person tossing in: $decision",
        )
    }

    /**
     * The same table with a bot where the person sat: bot-2 has said it holds a six and a
     * Joker, so a six from bot-1 lets it throw and finish on the Joker, under the caller's 5.
     */
    private fun aSixATeammateBotCanMatch(barred: Boolean): GameState {
        val caller = seat("caller", isHuman = false, ranks = listOf(Rank.TWO, Rank.TWO, Rank.ACE))
            .let { it.copy(claims = it.cards.mapIndexed { position, card -> said(position, card.rank) }) }
        val bot2 = seat("bot-2", isHuman = false, ranks = listOf(Rank.SIX, Rank.JOKER))
            .copy(claims = listOf(said(0, Rank.SIX), said(1, Rank.JOKER)))
        val state = finalRound(
            players = listOf(
                seat("bot-1", isHuman = false, ranks = listOf(Rank.SEVEN, Rank.EIGHT, Rank.SIX)),
                caller,
                bot2,
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TEN, Rank.TEN)),
            ),
            callerId = "caller",
        )
        val failed = FailedTossInAttempt(
            playerId = "bot-2",
            cardRank = Rank.FIVE,
            position = 0,
            expectedRanks = listOf(Rank.FOUR),
        )
        return state.copy(roundFailedAttempts = if (barred) listOf(failed) else emptyList())
    }

    @Test
    fun aBotDiscardsTheRankATeammateBotHolds() {
        val state = aSixATeammateBotCanMatch(barred = false)

        val decision = planCoalitionDrawnCard(buildCoalitionPlanInput(state, "bot-1")!!, card(Rank.THREE))

        assertEquals(
            CoalitionDrawnCardDecision.Swap(position = 2),
            decision,
            "the three should go in over bot-1's six, so bot-2 can throw its six and finish on the Joker",
        )
    }

    @Test
    fun aBotDoesNotCountOnABarredTeammateBotTossingIn() {
        // bot-2 guessed wrong in this final round, so the engine bars it until scoring, and
        // BotRunner never throws for it: a six put down for it to match wins nothing.
        val state = aSixATeammateBotCanMatch(barred = true)

        val input = buildCoalitionPlanInput(state, "bot-1")!!
        val decision = planCoalitionDrawnCard(input, card(Rank.THREE))

        assertFalse(input.members.first { it.id == "bot-2" }.canTossIn, "the bar did not reach the plan")
        assertTrue(
            decision != CoalitionDrawnCardDecision.Swap(position = 2),
            "the plan counted on a barred bot tossing in: $decision",
        )
    }

    @Test
    fun aBotDoesNotCountOnAHumanTossingACardOnlyItsOwnPeekRevealed() {
        // A nine played at the person's unnamed six would show it to bot-1, and in the search
        // the peeked card becomes a rank the plan can name. Only bot-1 would have seen it,
        // though: the person has not been told the nine on the pile matches anything, so in
        // no branch of that peek may the plan have them throw the card it revealed.
        val state = aSixTheHumanCanMatch(namedToTheTable = false)
        val search = CoalitionSearch(buildCoalitionPlanInput(state, "bot-1")!!)
        val human = 1

        val peek = search.enumerateActionUse(search.rootHands, card(Rank.NINE).toPlanCard(), SearchMode.FULL)
            .first { it.plan.targets == listOf(CoalitionActionTarget("human-2", 0)) }

        assertTrue(
            peek.alternatives.any { (_, hands) -> hands[human][0].rank == Rank.NINE },
            "no branch of the peek revealed a nine, so this test asserts nothing",
        )
        assertTrue(
            peek.alternatives.all { (_, hands) -> hands[human].size == 2 },
            "the plan had the person throw a card only bot-1's peek revealed",
        )
    }

    /**
     * The review of the first fix (review-1.md): a Queen bot-1 can play to hand the person its
     * two outright, leaving them on 2 and a Joker for certain, against twenty lines that each
     * win only if the person throws. The shortlist read the throw branch as if it were sure,
     * kept sixteen of the twenty, and cut every certain line before the lookahead could weigh
     * them; it played a discard worth 0.8 over a swap worth 1.
     */
    @Test
    fun aCertainLineBeatsOneThatNeedsTheHumanToThrow() {
        val caller = seat("caller", isHuman = false, ranks = listOf(Rank.TWO, Rank.TWO, Rank.ACE))
            .let { it.copy(claims = it.cards.mapIndexed { position, card -> said(position, card.rank) }) }
        val state = finalRound(
            players = listOf(
                seat("bot-1", isHuman = false, ranks = listOf(Rank.TWO, Rank.THREE, Rank.FOUR, Rank.EIGHT, Rank.NINE)),
                caller,
                seat("human-2", isHuman = true, ranks = listOf(Rank.QUEEN, Rank.JOKER))
                    .copy(claims = listOf(said(0, Rank.QUEEN), said(1, Rank.JOKER))),
                seat(
                    "bot-3",
                    isHuman = false,
                    ranks = listOf(Rank.FIVE, Rank.SIX, Rank.SEVEN, Rank.TEN),
                    declared = mapOf(0 to Rank.FIVE, 1 to Rank.SIX, 2 to Rank.SEVEN, 3 to Rank.TEN),
                ),
            ),
            callerId = "caller",
        )

        val decision = planCoalitionDrawnCard(buildCoalitionPlanInput(state, "bot-1")!!, card(Rank.QUEEN))

        assertEquals(
            CoalitionDrawnCardDecision.UseAction(
                CoalitionActionPlan(
                    targets = listOf(CoalitionActionTarget("bot-1", 0), CoalitionActionTarget("human-2", 0)),
                    shouldSwap = true,
                ),
            ),
            decision,
            "the Queen should hand the person bot-1's two for certain, not bet on their throw",
        )
    }
}

/**
 * The coalition bots as the runner drives them with a person at the table: they never wait on
 * a nomination, declare once, say what their memory holds, toss only what they have read, and
 * weigh a suggestion with their own planner. A class of its own beside the plan's rules above,
 * on the same table.
 */
class CoalitionRunnerMannersTest {

    // ------------------------------------------------------------ the runner's manners

    @Test
    fun theRunnerNeverWaitsOnACoalitionNomination() {
        // This used to assert the opposite: with a person in the coalition the runner returned
        // null for *everything*, holding all bot play until a `SET_COALITION_LEADER` arrived
        // from the client. The nomination is gone — it decided nothing, since the round is
        // scored against the lowest coalition hand whoever holds it — so the only thing that
        // behaviour can still do is stall a final round.
        val withHumanMember = finalRound(
            players = listOf(
                seat("caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE)),
                seat("human-2", isHuman = true, ranks = listOf(Rank.NINE)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "caller",
            leaderId = null,
        )
        assertNotNull(
            BotRunner(Difficulty.HARD, Random(1)).nextAction(withHumanMember),
            "bot play was held waiting for a nomination nobody makes any more",
        )

        val botsOnly = finalRound(
            players = listOf(
                seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.NINE)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "human-caller",
            leaderId = null,
        )
        val action = BotRunner(Difficulty.HARD, Random(1)).nextAction(botsOnly)
        assertNotNull(action, "an all-bot coalition plays its final round")
        assertTrue(
            action !is GameAction.SetCoalitionLeader,
            "nobody proposes a move the doors refuse",
        )
    }

    @Test
    fun theRunnerDeclaresEachBotOnceAfterTheLeaderIsSet() {
        var state = finalRound(
            players = listOf(
                seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE, Rank.NINE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.SIX)),
            ),
            callerId = "human-caller",
        )
        val runner = BotRunner(Difficulty.HARD, Random(7))

        // Declarations come first, one per bot, in seat order.
        for (expected in listOf("bot-1", "bot-2", "bot-3")) {
            val action = runner.nextAction(state)
            assertTrue(action is GameAction.DeclareCards, "expected $expected to declare, got $action")
            assertEquals(expected, action.payload.playerId)
            state = GameEngineFacade.reduce(state, action)
        }

        // Everybody has spoken; the next action is play, not more talk.
        assertTrue(runner.nextAction(state) !is GameAction.DeclareCards)
    }

    @Test
    fun aBotCallerSaysNothing() {
        // The caller's register can only be information or a bluff, and a bot has no model of
        // when to bluff (design D12). Its hand is the lowest here, so it is exactly the seat
        // that would otherwise say "mine is low".
        val state = finalRound(
            players = listOf(
                seat("bot-caller", isHuman = false, ranks = listOf(Rank.JOKER)),
                seat("human-1", isHuman = true, ranks = listOf(Rank.NINE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.KING, Rank.TWO)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.FIVE)),
            ),
            callerId = "bot-caller",
        ).copy(turnNumber = 3)

        val runner = BotRunner(Difficulty.HARD, Random(1))
        val said = generateSequence { runner.nextTalk(state) }.take(6).toList()

        assertTrue(said.isNotEmpty(), "the coalition's bots had nothing to say at all")
        assertTrue(said.none { it.by == "bot-caller" }, "the caller spoke: $said")
    }

    /**
     * A runner whose bots remember exactly what a test says they do.
     *
     * The real memory re-reads a bot's own known cards every time it thinks, so its grade
     * cannot be pinned by turn number alone; these tests are about what a bot *does* with a
     * grade, and the grade is the input.
     */
    private fun runnerRemembering(graded: Map<Int, Pair<Rank, Double>>): BotRunner = BotRunner(
        Difficulty.HARD,
        Random(3),
        serviceFactory = { difficulty, random ->
            val real = BotDecisionServiceFactory.create(difficulty, random)
            object : BotDecisionService by real {
                override fun gradedOwnCards(context: BotDecisionContext) = graded
            }
        },
    )

    @Test
    fun aContradictedBotStandsWhereItsMemoryHoldsAndLetsGoWhereItHasDecayed() {
        // A bot that still holds the card above the trusted line stands by its King, and the
        // dispute stays on the table for the reveal to settle. One whose memory of it has
        // faded takes the claim back rather than defend a memory it no longer trusts — by
        // saying the card could be any rank, which replaces its word and disputes nothing.
        fun disputed(turn: Int): GameState {
            val bot = seat("bot-1", isHuman = false, ranks = listOf(Rank.KING, Rank.TWO)).let { player ->
                player.copy(
                    claims = listOf(
                        Claim("bot-1", listOf(0), listOf(Rank.KING)),
                        Claim("bot-1", listOf(1), listOf(Rank.TWO)),
                        Claim("human-1", listOf(0), listOf(Rank.SEVEN)),
                    ),
                )
            }
            return finalRound(
                players = listOf(
                    seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                    seat("human-1", isHuman = true, ranks = listOf(Rank.NINE)),
                    bot,
                ),
                callerId = "human-caller",
            ).copy(turnNumber = turn)
        }

        // Standing is saying the same thing again: the King is repeated, not withdrawn, and the
        // dispute stays for the reveal. Repeating it moves the bot's word after the human's, so
        // the exchange is closed and the bot is not asked again.
        val sure = runnerRemembering(mapOf(0 to (Rank.KING to 0.9), 1 to (Rank.TWO to 0.9)))
        val stands = assertIs<GameAction.DeclareCards>(sure.nextAction(disputed(turn = 5)))
        assertEquals("bot-1", stands.payload.playerId)
        assertEquals(listOf(Claim("bot-1", listOf(0), listOf(Rank.KING))), stands.payload.claims)
        val stood = GameEngineFacade.reduce(disputed(turn = 5), stands)
        assertTrue(believedAt(stood.players.first { it.id == "bot-1" }, 0).disputed, "standing ended the dispute")
        val onceMore = sure.nextAction(stood)
        assertTrue(
            onceMore !is GameAction.DeclareCards || onceMore.payload.playerId != "bot-1",
            "the bot answered the same contradiction twice: $onceMore",
        )

        val letGo = runnerRemembering(mapOf(0 to (Rank.KING to 0.3), 1 to (Rank.TWO to 0.9)))
            .nextAction(disputed(turn = 5))
        val takenBack = assertIs<GameAction.DeclareCards>(letGo, "a faded card was defended")
        assertEquals("bot-1", takenBack.payload.playerId)
        assertEquals("bot-1", takenBack.payload.about)
        val claim = takenBack.payload.claims.single()
        assertEquals(listOf(0), claim.positions, "the wrong card was let go")
        assertTrue(claim.vacuous, "letting go said something: ${claim.ranks}")

        // And once let go, the dispute is over: the human's word stands alone and the bot is
        // not asked again — which is what makes this an answer rather than a loop.
        val after = GameEngineFacade.reduce(disputed(turn = 5), takenBack)
        val believed = believedAt(after.players.first { it.id == "bot-1" }, 0)
        assertEquals(setOf(Rank.SEVEN), believed.candidates)
        assertTrue(!believed.disputed)
        val again = runnerRemembering(mapOf(0 to (Rank.KING to 0.3), 1 to (Rank.TWO to 0.9))).nextAction(after)
        assertTrue(
            again !is GameAction.DeclareCards || again.payload.playerId != "bot-1",
            "the bot answered the same contradiction twice: $again",
        )
    }

    @Test
    fun aDecayedMemoryDeclaresLessRatherThanWrongly() {
        // Five cards read, and a memory that has faded unevenly: what the bot says shrinks to
        // what it still holds — an exact claim where it is sure, one pair where it half
        // remembers two, and nothing for the rest. It never reaches for the engine's record of
        // what it once read to fill the gaps; that fallback made the bot with the worst memory
        // the one whose claims were always right.
        val hand = listOf(Rank.FIVE, Rank.JOKER, Rank.NINE, Rank.QUEEN, Rank.TWO)
        val state = finalRound(
            players = listOf(
                seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = hand),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "human-caller",
        )

        val faded = runnerRemembering(
            mapOf(
                0 to (Rank.FIVE to 0.9),
                1 to (Rank.JOKER to 0.3),
                2 to (Rank.NINE to 0.3),
                3 to (Rank.QUEEN to 0.1),
            ),
        ).nextAction(state)
        val said = assertIs<GameAction.DeclareCards>(faded)
        assertEquals("bot-1", said.payload.playerId)
        assertEquals(
            listOf(listOf(0), listOf(1, 2)),
            said.payload.claims.map { it.positions },
            "the bot spoke for cards it no longer holds: ${said.payload.claims}",
        )
        assertTrue(said.payload.claims.last().covering, "two half-remembered cards were not said as a pair")

        // Memory gone entirely: the bot still speaks for its hand, because whether it owes a
        // declaration is a fact about the state — but what it says is that every card it read
        // could be anything, which belief reads past. Nothing is claimed, and nothing is read
        // off the engine's record.
        val gone = assertIs<GameAction.DeclareCards>(runnerRemembering(emptyMap()).nextAction(state))
        assertEquals("bot-1", gone.payload.playerId)
        assertTrue(gone.payload.claims.all { it.vacuous }, "an empty memory claimed a rank: ${gone.payload.claims}")
        val spoken = GameEngineFacade.reduce(state, gone).players.first { it.id == "bot-1" }
        assertTrue(hand.indices.all { believedAt(spoken, it).sources.isEmpty() }, "a vacuous claim was believed")
    }

    @Test
    fun aHardBotDeclaresExactlyWhatItHolds() {
        val state = finalRound(
            players = listOf(
                seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE, Rank.JOKER)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "human-caller",
        )

        val action = BotRunner(Difficulty.HARD, Random(3)).nextAction(state)
        assertTrue(action is GameAction.DeclareCards)
        assertEquals(
            listOf(listOf(Rank.FIVE), listOf(Rank.JOKER)),
            action.payload.claims.sortedBy { it.positions.first() }.map { it.ranks },
        )
    }

    @Test
    fun anEasyBotsDeclarationsCanBeWrongButAreSeedStable() {
        val state = finalRound(
            players = listOf(
                seat("human-caller", isHuman = true, ranks = listOf(Rank.KING)),
                seat(
                    "bot-1",
                    isHuman = false,
                    ranks = listOf(Rank.FIVE, Rank.JOKER, Rank.NINE, Rank.QUEEN, Rank.TWO),
                ),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
            ),
            callerId = "human-caller",
        )
        val truth = mapOf(
            0 to Rank.FIVE,
            1 to Rank.JOKER,
            2 to Rank.NINE,
            3 to Rank.QUEEN,
            4 to Rank.TWO,
        )

        fun declaredWithSeed(seed: Int): List<Claim>? {
            var current = state
            val runner = BotRunner(Difficulty.EASY, Random(seed))
            repeat(4) {
                val action = runner.nextAction(current) ?: return null
                if (action is GameAction.DeclareCards && action.payload.playerId == "bot-1") {
                    return action.payload.claims
                }
                current = GameEngineFacade.reduce(current, action)
            }
            return null
        }

        // Same seed, same claims — wrongness must be reproducible.
        assertEquals(declaredWithSeed(11), declaredWithSeed(11))

        // And with a 0.4 observation accuracy, *some* seed misremembers a five-card hand.
        val anyWrong = (1..20).any { declaredWithSeed(it) != truth }
        assertTrue(anyWrong, "an easy bot never misdeclared across twenty seeds")
    }

    @Test
    fun aCoalitionBotOnlyTossesCardsItHasRead() {
        // bot-1 holds a matching FIVE it has never read (position 1 not in
        // knownCardPositions, not declared). Tossing it would be a guess; the runner must
        // pass instead.
        val base = finalRound(
            players = listOf(
                seat("human-caller", isHuman = false, ranks = listOf(Rank.KING)),
                seat(
                    "bot-1",
                    isHuman = false,
                    ranks = listOf(Rank.TWO, Rank.FIVE),
                    declared = mapOf(0 to Rank.TWO),
                    knownPositions = listOf(0),
                ),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.SIX), declared = mapOf(0 to Rank.SIX)),
            ),
            callerId = "human-caller",
            subPhase = GameSubPhase.TOSS_QUEUE_ACTIVE,
        ).copy(
            activeTossIn = game.vinto.shapes.ActiveTossIn(
                ranks = listOf(Rank.FIVE),
                initiatorId = "bot-2",
                originalPlayerIndex = 2,
                participants = emptyList(),
                queuedActions = emptyList(),
                waitingForInput = true,
                playersReadyForNextTurn = listOf("human-caller"),
            ),
        )

        val blind = BotRunner(Difficulty.HARD, Random(5)).nextAction(base)
        assertTrue(blind is GameAction.PlayerTossInFinished, "the bot guessed at an unread card: $blind")

        // The same card, read and declared, is shed.
        val read = base.copy(
            players = base.players.map { player ->
                if (player.id == "bot-1") {
                    player.copy(
                        knownCardPositions = listOf(0, 1),
                        claims = listOf(
                            Claim(player.id, listOf(0), listOf(Rank.TWO)),
                            Claim(player.id, listOf(1), listOf(Rank.FIVE)),
                        ),
                    )
                } else {
                    player
                }
            },
        )
        val informed = BotRunner(Difficulty.HARD, Random(5)).nextAction(read)
        assertTrue(informed is GameAction.ParticipateInTossIn, "a read matching card was not tossed")
        assertEquals(listOf(1), informed.payload.positions)
    }

    // ------------------------------------------------------------ answering a suggestion

    @Test
    fun aBotWeighsASuggestionWithItsOwnPlannerAndSaysWhichWay() {
        // Propose, never command. A bot runs the move through its own planner and answers —
        // and either way, the move it makes when it agrees is *its own*, not the proposer's.
        val state = finalRound(
            players = listOf(
                seat("human-1", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE, Rank.NINE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.SIX)),
            ),
            callerId = "human-1",
        )
        val runner = BotRunner(Difficulty.HARD, Random(7))

        val (move, answer) = runner.answerTo(
            state,
            TableTalk.Proposal("human-1", "bot-1", GameAction.DrawCard(PlayerIdPayload("bot-1"))),
        )

        assertEquals("bot-1", answer.by, "the answer is the answerer's own words")
        assertEquals("human-1", (answer as TableTalk.Answer).to)
        if (move != null) {
            assertEquals("bot-1", move.actorId, "an accepted suggestion is the accepter's move")
            assertEquals(TableTalk.Answer.Says.YES, answer.says)
        } else {
            assertTrue(answer.says != TableTalk.Answer.Says.YES, "declined but said yes")
        }
    }

    @Test
    fun aBotWillNotBeUsedToDriveAThirdSeat() {
        // `Proposal(to = B, move = DrawCard(C))` would have B agree and the room play C's move
        // — one seat driving another through a third's consent. The room does not seat-check
        // its own bots, so nothing downstream would have caught it.
        val state = finalRound(
            players = listOf(
                seat("human-1", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.SIX)),
            ),
            callerId = "human-1",
        )

        val (move, _) = BotRunner(Difficulty.HARD, Random(7)).answerTo(
            state,
            TableTalk.Proposal("human-1", "bot-1", GameAction.DrawCard(PlayerIdPayload("bot-2"))),
        )

        assertNull(move, "a bot agreed to make somebody else's move")
    }

    @Test
    fun aBotRefusesASuggestionTheRulesWouldRefuseAnyway() {
        val state = finalRound(
            players = listOf(
                seat("human-1", isHuman = true, ranks = listOf(Rank.KING)),
                seat("bot-1", isHuman = false, ranks = listOf(Rank.FIVE)),
                seat("bot-2", isHuman = false, ranks = listOf(Rank.TWO)),
                seat("bot-3", isHuman = false, ranks = listOf(Rank.SIX)),
            ),
            callerId = "human-1",
        )

        // Not bot-1's turn, so the move is illegal for it whoever suggested it.
        val (move, answer) = BotRunner(Difficulty.HARD, Random(7)).answerTo(
            state,
            TableTalk.Proposal("human-1", "bot-3", GameAction.DrawCard(PlayerIdPayload("bot-3"))),
        )

        assertNull(move, "a bot agreed to a move the validator would refuse")
        assertEquals(TableTalk.Answer.Says.THAT_LEAVES_US_WORSE, (answer as TableTalk.Answer).says)
    }
}

/** The real engine, behind a name the tests can read. */
private object GameEngineFacade {
    fun reduce(state: GameState, action: GameAction): GameState =
        when (val result = game.vinto.engine.GameEngine.reduce(state, action)) {
            is game.vinto.engine.ReduceResult.Success -> result.state
            is game.vinto.engine.ReduceResult.Failure -> error("engine refused ${action.type}: ${result.reason}")
        }
}

// The table both classes deal: a card is named for its rank and a running number, so every
// card dealt in this file is unique.
private var cardCounter = 0

private fun card(rank: Rank) = testCard(rank, "${rank.serialName}-${cardCounter++}")

private fun seat(
    id: String,
    isHuman: Boolean,
    ranks: List<Rank>,
    declared: Map<Int, Rank>? = null,
    knownPositions: List<Int>? = null,
): PlayerState = testPlayer(
    id,
    id,
    isHuman = isHuman,
    cards = ranks.map(::card),
    knownCardPositions = knownPositions ?: if (isHuman) emptyList() else ranks.indices.toList(),
).copy(claims = declared?.map { Claim(id, listOf(it.key), listOf(it.value)) })

private fun finalRound(
    players: List<PlayerState>,
    callerId: String,
    leaderId: String? = players.firstOrNull { it.isBot && it.id != callerId }?.id,
    subPhase: GameSubPhase = GameSubPhase.IDLE,
): GameState {
    val marked = players.map { player ->
        if (player.id == callerId) {
            player.copy(isVintoCaller = true)
        } else {
            player.copy(coalitionWith = players.map { it.id } - player.id)
        }
    }
    return testState(
        players = marked,
        phase = GamePhase.FINAL,
        subPhase = subPhase,
        vintoCallerId = callerId,
        coalitionLeaderId = leaderId,
    )
}
