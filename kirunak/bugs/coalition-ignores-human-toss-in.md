---
id: vinto/coalition-ignores-human-toss-in
title: Coalition bots never set up a human teammate's toss-in
written: 2026-12-06
quad-damage: no
---

## Who raised it
> Coalition with mods is stupid, bots were making wrong things if no plan specified. For example after I got joker the best outcome was to swap for 6 so I can toss in and leave only joker. Or next could use queen and steel my joker again

owner, 2026-12-06, session 56babde8-df4f-4090-ba6c-9e1436a9a373

## Why
In the final round a coalition bot will not discard a card whose rank a human teammate holds and can toss in, even
when that toss-in wins the round outright, because the planner models a human member as never tossing anything. To
see it: the owner's solo game (moderate, seed 1941468899, reported from the settings on 2026-12-06), final round
after Dune called on 2+2+A = 5. The owner drew a Joker and kept it, holding 6 + Joker = 5. Ember drew a 3 holding
6, 6, A, 9, all four ranks known to it, and the owner's 6 known to every seat. Swapping the 3 over a 6 lets the
owner toss in their 6 and finish on −1, a certain win. Ember swapped over the 9 instead and spent the peek on the
owner's Joker, which it already knew. The coalition still won, only because Tide's Queen then took Ember's Ace.

## What was found
- the recording: actions 168 (Dune calls) to 207; Ember's turn is 182-185 (`SWAP_CARD` position 3 declaring 9, then a peek at human-1 position 1); Tide tosses three 9s and peeks the same known Joker three times (187-195), then swaps its 5 for Ember's Ace with the Queen (199-205) [file /Users/volha/.claude/uploads/56babde8-df4f-4090-ba6c-9e1436a9a373/145d78a8-System_UI_shared_text.txt]
- Ember's own claims before its turn name its 6 at position 1, its A and its 9, the owner's 6 at position 0, and all three of Dune's cards (2, 2, A), so its plan had every number it needed [file /Users/volha/.claude/uploads/56babde8-df4f-4090-ba6c-9e1436a9a373/145d78a8-System_UI_shared_text.txt]
- `resolveTossIn` skips every member that is not a bot (`if (!memberIsBot[member]) continue`), documented as "Human members are left alone: the planner does not get to decide their turns for them", so a discard that only a human can match scores nothing in the search [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionSearch.kt]
- the planner is expectimax over the coalition's pooled hands, recomputed at every decision, not MCTS, so the change is local to how a toss-in window resolves [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionPlanner.kt]
- replaying the owner's game to Ember's turn (action 183, moderate, seeds 1 to 3) shows the planner rated Ember's own choice, the swap over its 9, a 0.9995 win: Tide throws its three named 9s into that window and its Queen then takes Ember's Ace, which is what happened. The swap over Ember's named 6 rated 0.16 on master and is about 0.83 with the fix (0.8 on the owner's throw), so this game's choice stands and was not the fault; the fault shows where the human's throw is the only winning line [file /private/tmp/claude-501/s/703872683481/scratchpad/red.log]
- the planner holds the owner's Joker as unknown (`?=5`), because nobody declared it, so Ember's peek at it had value to the plan; Tide peeking the same card three times after seeing it once is still the separate waste in question 4 [file /private/tmp/claude-501/s/703872683481/scratchpad/red.log]
- `CoalitionHumanMemberTest.aBotDiscardsTheRankItsHumanTeammateWasToldTheyHold` failed on master (`expected:<Swap(position=2)> but was:<Discard>`) and passes with the fix; `aBotDoesNotCountOnAHumanTossingACardNobodyNamed` passes on both; `:shared:bot:jvmTest` is 218 tests green and `:shared:bot:detekt` clean on the branch [file /private/tmp/claude-501/s/703872683481/scratchpad/green2.log]
- with no human member `afterDiscard` resolves the window exactly as before, so all-bot play (`SelfPlayGateDeepTest`, the tournament) cannot move [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionSearch.kt]
- the human's turn is the plan's to talk about, never to control (owner's earlier rule: the plan is information only and speaks only of known cards) [file /Users/volha/.claude/projects/-Users-volha-sources-vinto/memory/plan-is-talk-not-control.md]
- review 1 of d266d64d found four faults: the shortlist ranked each option by the branch where the human throws, so a sure line could be cut; a human barred from tossing in was still counted on; the six-and-Joker test passed only on a tie-break, the Joker being unclaimed; and a card a simulated peek or swap revealed counted as named [file kirunak/bugs/coalition-ignores-human-toss-in/review-1.md]
- the three new tests (the reviewer's Queen position, a barred human, a card only bot-1's own peek revealed) failed on d266d64d's code: the Queen bet on the throw over the sure swap, the plan counted on the barred person, and on the peeked card [file /private/tmp/claude-501/s/703872683481/scratchpad/tossin-red.log]
- with the review's fixes: `:shared:bot:detekt` clean and the four coalition suites green (CoalitionHumanMemberTest 19, CoalitionPlannerTest 15, CoalitionCooperationTest 8, BoardProposalsTest 12) [file /private/tmp/claude-501/s/703872683481/scratchpad/tossin-green.log]
- the whole `:shared:bot:jvmTest` on c357695c: 221 tests, none failed [file /private/tmp/claude-501/s/703872683481/scratchpad/tossin-full.log]
- left out, a separate fault: `resolveTossIn` still counts a barred bot's throws, though `BotRunner` skips a barred bot when it acts [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BotRunner.kt]

## Fix written
- a human teammate holding a matching card the table has named now throws it in the plan's toss-in window at `HUMAN_TOSS_PROBABILITY` 0.8, averaged with the window without it; their tossed action stays theirs; a two-way chance costs no lookahead turn; doc line in `docs/bot/MCTS-REVIEW.md` §4.4 [commit d266d64d]
- review 1: the shortlist averages the toss-in split; a barred human (`isBarredFromTossIn`) is never counted on; only a card named to the table (`PlanCard.named`: a claim, or the acting bot's own declared rank) counts [commit 3e4d6b4b]
- review 1: the six-and-Joker test claims the Joker too, and three new tests: a sure swap over an 80% throw, a barred human, a card only a peek revealed [commit c357695c]

## Questions
1. Should the planner count on a human teammate tossing in a card whose rank that human has seen and the coalition has been told?
   Proposed: yes, as likely rather than certain: in `resolveTossIn` a human member sheds a card whose rank is known both to the plan and to that human (peeked, or declared to the table), weighted by a probability below 1 (0.8) so a line that depends on the human is still preferred only when it wins clearly. It is still the human's choice; the bot only makes the discard.
2. Should the bot say so, so the human knows to throw?
   Proposed: yes, through the plan's existing talk: when a bot discards to set up a human's toss-in, the coalition's message names the rank ("discarding a 6 for your 6"), which is information and stays within the plan-is-talk rule. If the strings are new they go through the translate-game skill.
3. Every difficulty, or the stronger bots only?
   Proposed: every difficulty, using only what that bot remembers; forgetting stays the ladder, but a moderate bot that holds both facts and ignores them reads as a fault, not as weaker play.
4. Also fix the wasted peeks (a peek at a card every coalition member already knows, three times in a row by Tide)?
   Proposed: yes, in the same task: when no peek target is unknown to the coalition, the planner should prefer swapping or discarding the action card unused, and it should never peek the same known card twice in one window; one test each.
5. Done when?
   Proposed: the test built from this game cannot be it, since Ember's swap over the 9 was the stronger line there (What was found); instead a planner position where the human's throw is the only win picks the swap over the 6 (red on master, written on the branch), and a second where nobody named the human's card does not count on it; `SelfPlayGateDeepTest` and the coalition suites stay green; the bot-strength tournament (`-Ptournament`) shows no loss for the coalition side.
