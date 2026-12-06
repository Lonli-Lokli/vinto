---
id: vinto/coalition-counts-barred-bot-toss
title: The coalition plan counts on a barred bot tossing in
written: 2026-12-06
quad-damage: no
---

## Who raised it
found by the agent: the builder fixing review 1 of vinto/coalition-ignores-human-toss-in saw that the plan's
toss-in window checks the bar for a human member and not for a bot.

## Why
In the final round a wrong toss-in bars that seat from throwing for the rest of the round, and when a bot acts,
`BotRunner` respects that. The coalition planner does not: in its simulated toss-in windows every bot member sheds
each matching card it would toss, barred or not. So a bot can make its discard or swap for a throw a barred teammate
bot will never make, over a line that would really have won. To see it: a final-round position where one coalition
bot holds a named card of the discard's rank and has a failed attempt in `roundFailedAttempts`; the plan values the
discard as if that card leaves its hand.

## What was found
- `resolveTossIn` filters a bot's hand with `shouldTossCard` alone; only a human member goes through `humanThrows`, which reads `memberCanToss` [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionSearch.kt]
- `BotRunner` checks `isBarredFromTossIn(state, player.id)` before a bot throws, "this window outside the final round, the whole round in it", so the plan and the real turn disagree [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BotRunner.kt]
- `CoalitionMember.canTossIn` already carries the bar for every member, bots included, merged into master with vinto/coalition-ignores-human-toss-in, so the fix is one skip in the window [commit 51ba141c]
- red on master: aBotDoesNotCountOnABarredTeammateBotTossingIn failed, the plan still swapping the three in over bot-1's six for a barred bot-2 to match; its unbarred twin aBotDiscardsTheRankATeammateBotHolds passed [file /private/tmp/claude-501/s/703872683481/scratchpad/barred-red.log]
- green on the fix: the bot suites 223 of 223 and SelfPlayGateDeepTest 2 of 2 [file /private/tmp/claude-501/s/703872683481/scratchpad/barred-deep.log]; after detekt's complexity limit moved the member's throw into throwsFrom, detekt clean and the bot suites 223 of 223 again [file /private/tmp/claude-501/s/703872683481/scratchpad/barred-green2.log]

## Fix written
- resolveTossIn skips a barred seat, bot or person, through throwsFrom; two tests in CoalitionHumanMemberTest, and the bar for bots noted in MCTS-REVIEW.md [commit 1eb7c87f]

## Questions
1. Should the plan leave a barred bot's cards in its hand, as it now does for a barred human?
   Proposed: yes: in `resolveTossIn` a barred seat sheds nothing, bot or person (done on the branch); one `CoalitionHumanMemberTest`-style test where the only winning line needs a barred bot's throw, red first, and the coalition suites plus `SelfPlayGateDeepTest` green.
2. When?
   Proposed: now: vinto/coalition-ignores-human-toss-in merged as 51ba141c, and the fix waits on bug/coalition-counts-barred-bot-toss for Review & merge.
