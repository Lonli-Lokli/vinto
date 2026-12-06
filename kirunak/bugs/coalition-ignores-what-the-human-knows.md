---
id: vinto/coalition-ignores-what-the-human-knows
title: The coalition plan ignores cards the human teammate saw or knows
written: 2026-12-06
quad-damage: no
---

## Who raised it
> I drew joker and every bot saw it!  During coalition you should make sure that every action I am seeing - see or know  all coalition!

> Again drawn card is seeing by everyone, even outside the coalition! That's public visible Info / But also when one coalition member see for example via nine one card, or by using queen, this info becomes publicly available ! / Yes we should fix all finding in this bug as we have here full picture and logs and must fix it all here

> But remember that nine or queen outside of coalition must not be sent via network to other people

owner, 2026-12-06, session 56babde8-df4f-4090-ba6c-9e1436a9a373

## Why
In the final round the coalition plan knows only what the acting bot read itself or what somebody declared out
loud. So a card the human teammate saw or knows, a card drawn face up in front of the whole table, and a card a
teammate peeked with a Nine or a Queen all stay unknown to every bot until a bot happens to declare them, and a bot
declares from a memory that forgets. The owner's rules (2026-12-06): a drawn card is public, and in the coalition
whatever one member sees, the human included, every member knows; but a Nine or a Queen seen outside the coalition
is never sent over the network to other people. To see it: the owner's solo game (moderate, seed 1941468899), final
round after Dune's call. The owner drew a Joker, which the draw shows to every seat, and swapped it into their row.
Ember's plan still held that card as an unseen card worth about 5, Ember peeked it, Tide spent all three of its
Nine peeks on it, and Tide's Queen then took Ember's Ace instead of the Joker.

## What was found
- actions 177-178: the owner draws and swaps the Joker into position 1; no `DECLARE_CARDS` names it afterwards, so the table talk the plan reads never carried it; Ember peeks it (184-185) and Tide peeks it three times (190-195); Tide's Queen swaps its 5 for Ember's Ace (199-205) [file /Users/volha/.claude/uploads/56babde8-df4f-4090-ba6c-9e1436a9a373/145d78a8-System_UI_shared_text.txt]
- the engine's own record has it: in the final state every seat's `opponentKnowledge` holds human-1 position 1 as the Joker, and human-1's `knownCardPositions` is [0, 1] [file /Users/volha/.claude/uploads/56babde8-df4f-4090-ba6c-9e1436a9a373/145d78a8-System_UI_shared_text.txt]
- a draw is shown to every seat and the swap's landing is watched by the table [file docs/game-engine/VISIBILITY.md]
- `buildCoalitionPlanInput` treated as known only the acting bot's own read cards and `DECLARE_CARDS` claims; "one channel, the same for people and for bots" was its documented choice [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionPlanner.kt]
- a peek is only aimed at a coalition card the plan does not know (`if (hands[member][position].rankKnown) continue`), so the repeated peeks follow from the Joker being unknown to the plan [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionSearch.kt]
- bots record sightings through `memoryAccuracy` (0.75 on moderate), the forgetting the owner kept as the difficulty on 2026-09-16; the engine's record does not forget, so reading it sets the forgetting aside in the final round only [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BotMemory.kt]
- the engine's record carries no provenance: a public draw, a swap landing and a Nine peeked before the call are the same entry in `opponentKnowledge` [file shared/shapes/src/commonMain/kotlin/game/vinto/shapes/GameState.kt]
- the plan input feeds words as well as moves: table talk (`whatItWouldSay`, `askForACard`, the answer to a suggestion) goes to every seated socket as `ServerMessage.Said`, and the board (`seedTheBoard`) and `answerForTurn` are read by every seat, the caller included; so a pooled picture there would send a private peek to other people [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BotRunner.kt] [file shared/room/src/commonMain/kotlin/game/vinto/room/Envelopes.kt] [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BoardProposals.kt]
- claims reach every seat's view, the caller's included (`claims = standingClaims(seat)`), so having bots re-declare what they saw was dropped as a fix [file shared/engine/src/commonMain/kotlin/game/vinto/engine/PlayerView.kt]
- red on master logic: `CoalitionHumanMemberTest` 5 of 18 failed: the Queen took bot-1:0 and bot-2:0 (the game's move), the Joker the human holds and knows stayed unknown, the bot peeked human-2:1, a teammate's peek stayed unknown, what the human saw of the caller was `[]` [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-red.log]
- red with the pooled picture everywhere, the default set to `POOLED`, 2 of 32 failed: `aPeekABotMadeStaysOutOfThePictureItSpeaksFrom` ("bot-1 would speak from the Joker bot-1 saw privately") and `BoardProposalsTest.theBestTradeConcentratesTheLowCards` (expected 7, was 2) [file /private/tmp/claude-501/s/703872683481/scratchpad/privacy-red.log]
- green with the fix: `:shared:bot:jvmTest` 221 tests, 0 failed, and `:shared:client:jvmTest` 464, 0 failed; detekt clean in both commits' hooks. The client task was marked failed only for `EverySeatsOwnHandTest.onlyTheSeatThatFinishedLowestBanksAWin` taking 10.1 s against the 10 s everyday limit under load; alone it plays the same one seed in 3.9 s with the fix and 4.2 s without [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-green.log]

## Fix written
- `buildCoalitionPlanInput` takes a `PlanSight`: `POOLED` reads every coalition seat's sightings from the engine's record (own read cards and `opponentKnowledge`, the human's included); `SPOKEN`, the default, reads claims and the acting seat's own hand, as before, for everything sent to a person (talk, answers, the board); docs in `docs/bot/MCTS-REVIEW.md` §4 [commit 11fc2777]
- the bots' own moves (turn start, drawn card, action targets, toss-ins) read `POOLED`; tests for the Joker known, the peek not wasted, the Queen taking the Joker, and a private peek kept out of the spoken picture, with `BoardProposalsTest.theBestTradeConcentratesTheLowCards` holding the board [commit ae53224a]

## Questions
1. Whose knowledge does the coalition share?
   Proposed: every coalition seat's, the human's included: their own read cards and what they saw of other seats, the caller included, as the engine recorded it; in the final round only, since `buildCoalitionPlanInput` exists only there.
2. What may reach another person's socket?
   Proposed: only what the table has been told (claims) and the speaker's own hand; the pooled picture chooses moves and never words, so a Nine or a Queen seen privately is never sent; the board and every answer read the spoken picture (owner, 2026-12-06).
3. The engine's record cannot tell a public draw from a peek made before the call; should the bots' moves pool a teammate's pre-call Nine as well?
   Proposed: yes, as written: the moves send nothing, a move is all the table sees, and telling the two apart needs a provenance field in `GameState`, which moves the canonical hash and the frozen corpus; leave provenance to its own draft if the owner wants pre-call peeks kept per seat.
4. A bot already declares what it saw of other hands (`seenElsewhereAction`), pre-call peeks included, to every seat; is that within the owner's rule?
   Proposed: yes, unchanged: a declaration is table talk, which the rules allow the coalition and which a real table hears aloud; it is not changed here, and it is the owner's to narrow if a peek made before the call should never be said.
5. Before the final round, and the forgetting?
   Proposed: unchanged: forgetting stays the difficulty outside the final round; in it the bots' moves no longer depend on a bot remembering.
6. The spec of record?
   Proposed: `openspec/specs/kmp-bot/spec.md` line 16 still says a claim is "the one channel a person can also speak on"; openspec is frozen, so this file and `docs/bot/MCTS-REVIEW.md` §4 carry the new rule until a kirunak task rewrites the spec.
7. Done when?
   Proposed: `CoalitionHumanMemberTest` and `BoardProposalsTest` hold every finding (the Joker known, no wasted peek, the Queen takes the Joker, a private peek out of everything said), red first; `:shared:bot:jvmTest`, `:shared:client:jvmTest` and `:shared:bot:detekt` green.
8. How does this meet vinto/coalition-ignores-human-toss-in?
   Proposed: they compose; with both, Ember's swap over its 6 in this game is a finish on the human's known Joker, and the toss-in fix counts on the human throwing the named 6.
