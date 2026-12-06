---
id: vinto/round-strip-hides-deciding-hand
title: The round-over strip says You won without whose hand won it
written: 2026-12-06
quad-damage: no
---

## Who raised it
> Scores wrong as I have 5 same as vinto caller but was named as winner

owner, 2026-12-06, session 56babde8-df4f-4090-ba6c-9e1436a9a373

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
- `score_versus` is translated already in every locale, so the strip can reuse it without new strings [file composeApp/src/commonMain/composeResources/values/strings.xml]

## Questions
1. What should the strip add?
   Proposed: the totals line the sheet already has, under the points line: "Vinto 5 against their best 1". It needs no new string, so no translation round. The other choice is a new sentence naming the seat ("Tide's 1 beat Dune's 5"), which reads better and needs a string in every locale.
2. Should the headline say "Your side won" when the viewer's own hand did not decide it?
   Proposed: no; keep "You won this round", which is true under the rules, and let the totals line explain it. Only the owner can weigh the wording.
3. Done when?
   Proposed: a Compose test (`:composeApp:jvmTest`) renders the strip for this round, CoalitionWon(5, 1) seen by a member on 5, and finds the totals line, red on master first; `ScreenContrastTest` and the large-text checks stay green; the strip still fits in landscape on a phone.
