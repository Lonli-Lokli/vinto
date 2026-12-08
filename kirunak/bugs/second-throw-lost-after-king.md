---
id: vinto/second-throw-lost-after-king
title: A thrown King's won card loses the next toss-in
written: 2026-12-07
quad-damage: no
---

## Who raised it
> Btw during last attached game I toss in two cards but played only one
> We must always have same number across all games right?
owner, 2026-12-07, session 1143e5e1-f8ed-485a-b006-d50a876be4d3

## Why
When a King is thrown in and rightly names an action card, the next throw waiting behind it is never played and its
card leaves the game, whoever threw it. The owner threw two Kings: the first named an Ace, the Ace was played, and the
second King was gone, with 53 cards left of 54. To see it: replay the owner's game (seed 1941468899) from action 135 to
141, or action 57 of `fixtures/recordings/selfplay-moderate-27.json` as master has it, where a bot's King is lost.

## What was found
- A thrown King leaves the toss-in queue when it declares, and the action card it wins then takes a second entry off the queue as it finishes [file shared/engine/src/commonMain/kotlin/game/vinto/engine/TossInUtils.kt]
- The King's own removal is where it sets up its window [file shared/engine/src/commonMain/kotlin/game/vinto/engine/cases/DeclareKingAction.kt]
- One of the fifty recordings holds the fault, so the engine it was recorded on had it too; correcting it replaces that game's last 272 moves with 81 of ours [file fixtures/recordings/selfplay-moderate-27.json]
- Without the fix the four new tests fail: the throw behind the King is never played, and the recording has three Kings of four after action 57 [command heavy-lock run: :shared:engine:jvmTest, 2026-12-07 23:32]
- With it, detekt and the 1,159 everyday tests of shapes, engine, bot, client and room pass [command heavy-lock run: detekt and jvmTest, 2026-12-07 23:46]
- The deep suites pass too, the bots' own twelve games counted card by card among them; the bots' baseline moved (moderate hand 6.68 to 5.91, hard moves 215.00 to 215.25, the same wins) and passes rewritten [command heavy-lock run: -Pgames.suite=deep, 2026-12-08]
- A fresh review of the diff found nothing against merging it, and the branch is merged into master as 80730a05 [command git log master, 2026-12-08]

## Fix written
- A throw queued behind a King is played, not lost [commit de130d47]
- Every move is checked to keep the same fifty-four cards [commit b9391f97]
- The recordings' new counts, and the tool that remade the tail [commit 322703e2]
- The CI comment counts the recordings' moves as they are [commit 88b6a15b]

## Questions
1. May recordings be left out of a commit's size, by the line `fixtures/recordings/*.json` in `.slapignore`?
   Proposed: yes. They are generated and nobody reads them line by line, and `CorpusIsFrozenTest` still fails on any recording changed without its manifest. Only the owner can add it; the fix is then committed in small parts.
2. May the recording's last 272 moves, the original engine's, be replaced by 81 of ours?
   Proposed: yes. They follow from a lost card, so no correct engine can replay them; its first 57 moves stay byte for byte, as do the other 49 games.
3. The task, whole?
   Proposed: goal, every card thrown in is played, and a game holds the same 54 cards after every move. AC-1 `AKingsWonCardDoesNotEatTheNextThrowTest` passes. AC-2 `EveryCardStaysInTheGameTest` finds 54 cards after every move of the fifty recordings, and `SelfPlayGateDeepTest` after every move of the bots' games. AC-3 the other everyday and deep suites and detekt pass. Edge cases: both Kings thrown by one seat; another seat's throw behind the King; a King that wins a King. Aspects: no strings and no screens; a game already in progress cannot get its lost card back, and the online room gets the fix only when its Worker is deployed. Plan: none left, the fix is merged.
