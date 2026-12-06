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
- `CoalitionMember.canTossIn` already carries the bar for every member, bots included, on the unmerged branch of vinto/coalition-ignores-human-toss-in, so the fix there is one condition [commit 3e4d6b4b]

## Questions
1. Should the plan leave a barred bot's cards in its hand, as it now does for a barred human?
   Proposed: yes: in `resolveTossIn` a bot sheds a card only when `memberCanToss[member] && shouldTossCard(it)`; one `CoalitionHumanMemberTest`-style test where the only winning line needs a barred bot's throw, red first, and the coalition suites plus `SelfPlayGateDeepTest` green.
2. When?
   Proposed: after vinto/coalition-ignores-human-toss-in merges, since the fix builds on its `canTossIn`; then this can be marked for Quad Damage, which is why it is marked no for now.
