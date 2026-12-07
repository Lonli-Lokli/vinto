---
id: vinto/settings-marks-dark-in-light
title: Two Settings buttons have dark icons on a dark face in the light theme
written: 2026-12-07
quad-damage: yes
---

## Who raised it
found by the agent: the settings golden in the light theme, looked at while preparing 1.6 and 1.3 (2026-12-07, session
1143e5e1-f8ed-485a-b006-d50a876be4d3), shows a black star on the charcoal "Rate this game" button.

## Why
The star on "Rate this game" and the bug on "Report a problem" are drawn in the page's ink, which the light theme makes
nearly black, on a button that is charcoal in both themes. They measure 1.2 to 1.7 to 1 against it, where WCAG asks 3 to 1 of
a graphic. The words beside them are right. To see it: Settings in the light theme, or the golden settings-light.png.

## What was found
- `ReportRow` and `RateRow` both take `val ink = Rail.ink` for the mark, while the button is `ButtonTone.NEUTRAL`, whose own ink is `ButtonTone.NEUTRAL.ink` [file composeApp/src/commonMain/kotlin/game/vinto/app/SettingsScreen.kt]
- `Rail.ink` is dark on the light theme's paper; the NEUTRAL face runs from 0xFF3B4038 to 0xFF272B24 in both themes [file composeApp/src/commonMain/kotlin/game/vinto/app/theme/Buttons.kt]
- `ScreenContrastTest` measures text, so it cannot see a drawn mark and passes with the fault [file composeApp/src/jvmTest/kotlin/game/vinto/app/ScreenContrastTest.kt]
- `SettingsMarksTest` fails without the fix ("Rate this game: pixels in the page's ink, on a charcoal button expected:<0> but was:<66>") and passes with it [command heavy-lock run: :composeApp:jvmTest --tests '*SettingsMarksTest', 2026-12-07]

## Fix written
- Both marks take the button's own ink, the colour of the words beside them; `SettingsMarksTest` holds it, and the light golden shows the star [commit c882436351ed]

## Questions
1. Should the check cover every drawn mark rather than these two?
   Proposed: not here. These two are the marks on a button whose face does not follow the theme; a general check would have to know each drawing's ground, which is its own piece of work.
2. The task, whole?
   Proposed: goal, the star and the bug read as clearly as the words beside them in both themes. AC-1 `SettingsMarksTest` passes. AC-2 `ScreenContrastTest`, the settings goldens and detekt pass. Edge case: the dark theme, where the marks were already light. Aspects: accessibility in (WCAG 1.4.11); no strings. Plan: S-1 merge the fix on `bug/settings-marks-dark-in-light`.
