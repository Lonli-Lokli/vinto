---
id: vinto/round-strip-hides-deciding-hand
title: The round-over strip says You won without whose hand won it
written: 2026-12-06
quad-damage: no
---

## Who raised it
> Scores wrong as I have 5 same as vinto caller but was named as winner

owner, 2026-12-06, session 56babde8-df4f-4090-ba6c-9e1436a9a373

> No sides won! It's a tie! And scoring is different as per rules iirx

> Can we use word Coalition instead of you?

owner, 2026-12-06, the same session, on being shown that Tide's 1 beat Dune's 5

## Why
The scoring is right and the screen does not say why. In the owner's game Dune called on 5, the owner finished on 5
and Tide on 1, so the coalition beat the call and every member, the owner included, takes +3 (VINTO_RULES.md,
Scoring a Round). The strip at the end of the round says only "You won this round" and "Dune takes −1, and everyone
else takes +3 each". It never names Tide's 1, so a player who tied the caller reads it as being called the winner
on a tie, and reports a scoring fault. To see it: finish a solo round where another coalition member beats the
caller and you tie the caller; the strip names no hand and no total.

## What was found
- final hands in the recording: human-1 6 + Joker = 5, Dune (caller) 2 + 2 + A = 5, Tide A = 1, Ember 20; the round's last actions are toss-in finishes, so these are the scored hands [file /Users/volha/.claude/uploads/56babde8-df4f-4090-ba6c-9e1436a9a373/145d78a8-System_UI_shared_text.txt]
- `outcomeOf` gives CoalitionWon(5, 1) and `verdictFor` sets `viewerWon` from the side, not the seat, on purpose ("a member whose own hand was nowhere near the best still won") [file shared/client/src/commonMain/kotlin/game/vinto/client/OnlineScore.kt]
- `Won` in the strip shows `table_round_you_won` and the points line only; the totals line `score_versus` ("Vinto %1$d against their best %2$d") and the "best of the others" mark appear only in the score sheet, one tap away [file composeApp/src/commonMain/kotlin/game/vinto/app/game/GameScreen.kt]
- `score_versus` is translated already in every locale, so the totals line needs no new string; the side-named headlines the owner chose do [file composeApp/src/commonMain/composeResources/values/strings.xml]
- red on master's strip: RoundVerdictOnTheFeltTest 4 of 5 failed, no "The coalition won this round" and no "Vinto 12 against their best 2" on the felt [file /private/tmp/claude-501/s/703872683481/scratchpad/strip-red.log]
- green on the fix: RoundVerdictOnTheFeltTest 5/5, ScreenContrastTest 10/10, LargeTextTest 11/11, TranslationShapeTest 2/2, detekt clean, check-translations 21 locales ok [file /private/tmp/claude-501/s/703872683481/scratchpad/strip-green.log]
- the two new strings pass voice-lint in all 19 locales with no new warning; only these two keys are stamped, so keys stale on master stay stale [file l10n.lock.json]
- review-1 found three things: the strip told a player who called the opposite of their result, because the screen passed the caller's name whoever called; both release journeys read only "You won/lost this round"; a comment gave the owner's hand as 12, not 5 [file kirunak/bugs/round-strip-hides-deciding-hand/review-1.md]
- red on the old screen: the two new tests, a saved round the person called and won and one they called and lost, opened through LocalGame.resume, both failed [file /private/tmp/claude-501/s/703872683481/scratchpad/strip2-red.log]
- green on the fix: RoundVerdictOnTheFeltTest 7/7 [file /private/tmp/claude-501/s/703872683481/scratchpad/strip2-green.log], and detekt clean on composeApp once the seed literal took underscores [file /private/tmp/claude-501/s/703872683481/scratchpad/strip2-detekt.log]
- smoke.journey.screen.test.mjs passes 13/13 with the coalition headlines and fails 2 on the old script; SoloRound.swift passes swiftc -parse [file smoke.journey.screen.test.mjs]

## Fix written
- a coalition member reads "The coalition won/lost this round" (level counts as lost: the call held), the caller keeps "You won/lost this round", and everyone sees the score_versus totals line under the points [commit c4e44574]
- the two headlines in ar be bn de es fr he id, with the iw and in copies regenerated [commit cce1a1a5]
- the two headlines in hi it ja ko pl pt ru tr uk [commit 577fccf0]
- the two headlines in ur and zh, and both keys stamped in l10n.lock.json [commit a9e4ce1a]
- the caller is matched by id, so a player who called reads "You won/lost this round", and the comment names the owner's 5 [commit 9bd189b3]
- both release journeys, Android and iOS, read the coalition's headlines as the round won or lost [commit 9b853fdd]

## Questions
1. What should the strip add?
   Proposed: decided by the owner's answers: the totals line the sheet already has ("Vinto 5 against their best 1"), under the points line, for every reader.
2. Should the headline name the side rather than the reader?
   Proposed: decided by the owner, "Can we use word Coalition instead of you?": a member reads "The coalition won this round" or "The coalition lost this round"; the caller keeps "You won/lost this round". Two new strings, translated into all 19 locales.
3. Done when?
   Proposed: a Compose test (`:composeApp:jvmTest`) renders the strip for this round, CoalitionWon(5, 1) seen by a member on 5, and finds the totals line, red on master first; `ScreenContrastTest` and the large-text checks stay green; the strip still fits in landscape on a phone. Met but for landscape on a phone, which the green run did not render.
