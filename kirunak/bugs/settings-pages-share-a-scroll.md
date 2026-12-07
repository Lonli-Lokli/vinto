---
id: vinto/settings-pages-share-a-scroll
title: Settings pages open partway down on a short phone
written: 2026-12-07
quad-damage: yes
---

## Who raised it
found by the agent: the Play release gate's journey for 1.3 (build 991, 2026-12-07, session
1143e5e1-f8ed-485a-b006-d50a876be4d3) could not find the bots' strengths on the Android 7 emulator, because the Game
page had opened below them.

## Why
The four settings pages share one scroll position. On a phone too short to show the whole front page, a player scrolls
down to reach Game, Privacy or About, and the page that opens is already scrolled by the same amount: its back arrow,
its title and its first settings are above the screen. To see it: a 360 by 480 window, Settings, scroll to the foot,
press Game.

## What was found
- `SettingsScreen` gives its one scrolling column a single `rememberScrollState()`, whichever page it draws, so the position outlives the page [file composeApp/src/commonMain/kotlin/game/vinto/app/SettingsScreen.kt]
- The release journey met it on pixel_legacy (API 24), where only the journey was changed, to scroll back up before it looks for a tier [commit f2cfb5ad]
- `SettingsScrollTest` fails without the fix and passes with it [command heavy-lock run: :composeApp:jvmTest --tests '*SettingsScrollTest', 2026-12-07]

## Fix written
- The front page has a scroll position of its own, kept for the way back, and each other page starts a fresh one at its top; `SettingsScrollTest` holds both, and the journey's comment says the fault is past [commit add8f81ef2d3]

## Questions
1. Should a page opened a second time start at its top again, or where it was left?
   Proposed: at its top. A page is opened to find a setting, and its title says which page it is; only the front page is returned to, so only it keeps its place.
2. The task, whole?
   Proposed: goal, every settings page opens at its top, and the front page comes back where it was left. AC-1 `SettingsScrollTest` passes. AC-2 the other Settings tests and detekt pass. Edge cases: a screen tall enough to show the front page whole, where nothing scrolls and nothing changes; Settings opened from the table. Aspects: none beyond the layout; no strings, no colours. Plan: S-1 merge the fix on `bug/settings-pages-share-a-scroll`.
