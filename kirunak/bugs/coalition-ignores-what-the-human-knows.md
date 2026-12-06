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

> Before vinto all private actions like nine seven or queen stays private, vsble only for those who call it. When vintomcaled those becomes available via actions, eg bots sharing what they know with teammates and human can share his knowledge via specifying what he knows or think he knows

> Thata correct and that what human do online or offline - share their knowledge on current game state

> Currently there is no way of me saying what I saw with nine to other people, bots or humans. We delre our knowledge once before first move

> Maybe the easiest approach is to make those cards visible for everyone and not only for player? And also keep mark with card on the card, like we see during coalition play?

> Can we make sure that every none or queen during coalition is shared between all.teammates regardless of who made the call, human or bot, and who is listening, human or bot? They might use different mechanisms but outcome should be same

owner, 2026-12-06, session 56babde8-df4f-4090-ba6c-9e1436a9a373

## Why
In the final round the coalition plan knows only what the acting bot read itself or what somebody declared out
loud. So a card the human teammate saw or knows, a card drawn face up in front of the whole table, and a card a
teammate peeked with a Nine or a Queen all stay unknown to every bot until a bot happens to declare them, and a bot
declares from a memory that forgets. The owner's rules (2026-12-06): a drawn card is public; before Vinto a 7, 8, 9 or Queen
peek stays with whoever made it; once Vinto is called the bots share what they know with their teammates, and the
human shares by declaring what they know or think they know; and a Nine or a Queen seen privately is never sent over
the network to other people. To see it: the owner's solo game (moderate, seed 1941468899), final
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
- a person in the coalition had no way to say what a final-round peek showed them: the claim taps are offered on the turn's idle table, a peek is a move, and the next bot played as soon as the peek closed [file shared/client/src/commonMain/kotlin/game/vinto/client/TableModel.kt]
- a Nine or a Ten shows its card in the owner's hand in the actor's view (`revealedByCurrentAction`), not on the pending target, so a claim built from the view reads the hand first [file shared/engine/src/commonMain/kotlin/game/vinto/engine/PlayerView.kt]
- red before the peek fix: `AFinalRoundPeekIsSaidAloudTest` 3 of 4 failed (the Nine, the Queen's two cards, the online claim leaving first), the pre-call peek staying private passed, `HumanCoalitionMemberTest` 23 of 23 [file /private/tmp/claude-501/s/703872683481/scratchpad/peek-red.log]
- green after it: `:shared:client:jvmTest` 468 tests, 0 failed, 77 suites; detekt clean in the hooks of both commits [file /private/tmp/claude-501/s/703872683481/scratchpad/peek-green.log]
- of the four pairs (a person or a bot looking, a person or a bot listening) one was missing: a bot's look reached its bot teammates through the pool, but a person hears only claims, and `seenElsewhereAction` skips every seat the bot has already said something about, so a later Nine or Queen at that hand was never said to the person [file shared/bot/src/commonMain/kotlin/game/vinto/bot/BotRunner.kt]
- red before the bot fix: `ABotsFinalRoundPeekIsSaidAloudTest` 2 of 3 failed (a Nine at a hand bot-3 had spoken about, a Queen's two cards: neither claimed), the pre-call peek staying private passed; `CoalitionHumanMemberTest` 19 of 19 [file /private/tmp/claude-501/s/703872683481/scratchpad/botpeek-red.log]
- green after it: `:shared:bot:jvmTest` 224, `:shared:client:jvmTest` 468, `:shared:room:jvmTest` 152, 0 failed, `:shared:bot:detekt` clean; the client task was marked failed only for `EverySeatsOwnHandTest.onlyTheSeatThatFinishedLowestBanksAWin` at 10.0 s against the 10 s limit under three suites' load, 2.84 s alone [file /private/tmp/claude-501/s/703872683481/scratchpad/botpeek-green.log] [file /private/tmp/claude-501/s/703872683481/scratchpad/botpeek-slow.log]

- review 1 of 5081e53f: nothing tested that the bots' moves read the pooled picture, every pooled test passed POOLED to buildCoalitionPlanInput by hand and none ran BotRunner, so dropping the argument at the four sites would bring the fault back silently; and the test file's comment stated the owner's rule backwards [file kirunak/bugs/coalition-ignores-what-the-human-knows/review-1.md]
- red with planForAMove on SPOKEN: ABotsMoveReadsWhatItsTeammatesSawTest 2 of 2 failed, the Nine peeked the Joker bot-4 already knew, the Queen left it [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-red.log]
- green with the fix: `:shared:bot:jvmTest` 226 tests, 0 failed, `:shared:bot:detekt` clean [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-green.log]
- review 2 of e3f33608: no review ran; the branch no longer merged onto master at 15804777, a conflict in CoalitionPlanner.kt where master's coalition-ignores-human-toss-in marked a card `named` only when the table's account of it is that rank [file kirunak/bugs/coalition-ignores-what-the-human-knows/review-2.md]
- rebased onto 15804777, the clash settled by keeping the pooled `seen` card and naming it to the table only where the claims say that same rank, so a bot still never counts on a person throwing a card nobody said aloud; the eight commits are the same changes with new shas [file shared/bot/src/commonMain/kotlin/game/vinto/bot/CoalitionPlanner.kt]
- after the rebase: `:shared:bot:jvmTest` 231 and `:shared:client:jvmTest` 468, 0 failed, `SelfPlayGateDeepTest` 2 of 2; `:shared:bot:detekt` refused `CoalitionHumanMemberTest` as a LargeClass (647 lines of code against 600) with master's tests and the branch's in it [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-rebased.log] [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-rebased-deep.log]
- with the class split in two: `:shared:bot:detekt` clean, `:shared:bot:jvmTest` 231, 0 failed [file /private/tmp/claude-501/s/703872683481/scratchpad/knows-split.log]

## Fix written
- `buildCoalitionPlanInput` takes a `PlanSight`: `POOLED` reads every coalition seat's sightings from the engine's record (own read cards and `opponentKnowledge`, the human's included); `SPOKEN`, the default, reads claims and the acting seat's own hand, as before, for everything sent to a person (talk, answers, the board); docs in `docs/bot/MCTS-REVIEW.md` §4 [commit 609eb9a3]
- the bots' own moves (turn start, drawn card, action targets, toss-ins) read `POOLED`; tests for the Joker known, the peek not wasted, the Queen taking the Joker, and a private peek kept out of the spoken picture, with `BoardProposalsTest.theBestTradeConcentratesTheLowCards` holding the board [commit bf183820]
- the pool is the bot members' records only: the human's record is never read, the human shares by declaring (owner, 2026-12-06) [commit 11c9d894]
- in the final round a person's client says aloud what a 7, 8, 9, 10 or Queen look showed them, a `DECLARE_CARDS` sent before the move that ends the look (`peekSaidAloud` in `LocalGameSession` and `RemoteGameSession`), so the card wears the claim badge for every seat and the next bot plans on it; never before the call, never from the caller, nothing on a skipped peek; no engine or hash change; docs in `docs/game-engine/VISIBILITY.md` [commit 201179cd]
- `AFinalRoundPeekIsSaidAloudTest`: a Nine, a Queen's two cards, a pre-call peek saying nothing, and the claim leaving the phone before the move online [commit b1cc8f00]
- a coalition bot ending a final-round look declares the card it looked at first, one `DECLARE_CARDS` per hand, before the move that ends it (`BotRunner.peekSaidAloud`), so local games and rooms alike give every teammate the same claim whoever looked; nothing said twice; `docs/game-engine/VISIBILITY.md` names both mechanisms [commit 34f81fe5]
- `ABotsFinalRoundPeekIsSaidAloudTest`: a Nine at a hand already spoken about, a Queen's two cards, a bot's pre-call peek saying nothing [commit 1f8c4ccb]
- review 1: the toss-in, turn-start, drawn-card and action-target sites share `planForAMove`, the one place that pools, and `ABotsMoveReadsWhatItsTeammatesSawTest` drives `BotRunner` through a final round where only another bot saw the person's Joker; the test file's comment states the owner's rule [commit d478b934]
- review 2: rebased onto master; `CoalitionHumanMemberTest` is two classes in one file, the runner's manners and the suggestion answers as `CoalitionRunnerMannersTest`, so detekt's LargeClass holds; the baseline entry the old class name carried is fixed and its line deleted [commit fe924fab]

## Questions
1. Whose knowledge does the coalition share?
   Proposed: decided (owner, 2026-12-06): before the call nobody's; once Vinto is called every bot member's, as the engine recorded it, their own read cards and what they saw of other seats, the caller included; the human's only through what they declare, right or wrong, so the human's record is never read. A public card is in every bot's record already. `buildCoalitionPlanInput` exists only in the final round.
2. What may reach another person's socket?
   Proposed: only what the table has been told (claims) and the speaker's own hand; the pooled picture chooses moves and never words, so a Nine or a Queen seen privately is never sent; the board and every answer read the spoken picture (owner, 2026-12-06).
3. Should the bots' moves pool a teammate's pre-call Nine?
   Proposed: decided (owner, 2026-12-06): a bot's, yes, since once Vinto is called the bots share what they know with their teammates; the human's, no, since a person shares by declaring. So no provenance field is needed: the line is whose record it is, not when the card was seen.
4. A bot already declares what it saw of other hands (`seenElsewhereAction`), pre-call peeks included, to every seat; is that within the owner's rule?
   Proposed: decided (owner, 2026-12-06): yes, unchanged; sharing what you know of the current game is what people do too, online or at a table.
5. Before the final round, and the forgetting?
   Proposed: unchanged: forgetting stays the difficulty outside the final round; in it the bots' moves no longer depend on a bot remembering.
6. The spec of record?
   Proposed: `openspec/specs/kmp-bot/spec.md` line 15 says a bot "reads only what its own seat has been shown", no longer true in the final round, where it reads its bot teammates' records; line 16, that it speaks through the one channel a person can also speak on, still holds. openspec is frozen, so this file and `docs/bot/MCTS-REVIEW.md` §4 carry the new rule until a kirunak task rewrites the spec.
7. Done when?
   Proposed: `CoalitionHumanMemberTest`, `CoalitionRunnerMannersTest`, `BoardProposalsTest`, `AFinalRoundPeekIsSaidAloudTest` and `ABotsFinalRoundPeekIsSaidAloudTest` hold every finding (the Joker known, no wasted peek, the Queen takes the Joker, a private peek out of everything said, the human's own sightings only through their word, a final-round peek said aloud, a person's or a bot's), red first; `:shared:bot:jvmTest`, `:shared:client:jvmTest` and `:shared:bot:detekt` green.
8. How does this meet vinto/coalition-ignores-human-toss-in?
   Proposed: they compose; with both, Ember's swap over its 6 in this game is a finish on the human's known Joker, and the toss-in fix counts on the human throwing the named 6.
9. Should a bot's own final-round peek be said aloud the same way?
   Proposed: decided (owner, 2026-12-06): yes, "every nine or queen during coalition is shared between all teammates regardless of who made the call, human or bot, and who is listening, human or bot"; the person's client and the bot's runner are two mechanisms with one outcome, a claim every seat sees.
