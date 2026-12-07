---
id: vinto/sentry-7817278407-original-failure
title: The web failure behind Sentry 7817278407 is still unknown
created: 2026-12-07
from: kirunak/tasks/sentry-7817278407-original-failure/bug.md
---

## Goal
Find the web failure behind Sentry 7817278407 from a new event and fix it, or drop it once four weeks pass after the fixed deploy with no new event. In the same task, prove the web symbols pipeline with one deliberate crash, so that wasm frames are shown to read back to a Kotlin file and line. [owner 2026-12-07 Q-1] [owner 2026-12-07 Q-3] [from kirunak/tasks/sentry-7817278407-original-failure/bug.md]

## Acceptance criteria
- AC-1 On or after 2026-12-07, Sentry 7817278407 and every web-app event of the vinto project since 2026-11-10 are read, and what was found is written in notes.md. [owner 2026-12-07 Q-9]
- AC-2 If such an event shows the original failure, it is fixed, with a test named for the report and seen to fail before the fix. [owner 2026-12-07 Q-1]
- AC-3 If no such event exists by 2026-12-07, review.md records the original failure as dropped, with the dates read. [owner 2026-12-07 Q-9]
- AC-4 A unit test holds that a coroutine failure whose CoroutineExceptionHandler throws too yields one web report that carries both failures. It is written first and seen to fail before the code it checks exists. [owner 2026-12-07 Q-4] [owner 2026-12-07 Q-6]
- AC-5 A proof web build, served on this Mac and run in Chrome, throws that crash once, and its event reaches Sentry. [owner 2026-12-07 Q-3] [owner 2026-12-07 Q-5]
- AC-6 node ~/sources/gulnya/tools/sentry-readable.mjs reads that event back as readable, and the wasm frames of both halves carry a Kotlin file and line. [owner 2026-12-07 Q-1] [owner 2026-12-07 Q-6]
- AC-7 Sentry lists the proof build's debug file under Debug Files with its sources, uploaded through tools/wasm-symbols.mjs. [owner 2026-12-07 Q-1] [owner 2026-12-07 Q-6]
- AC-8 A test fails if the bundle that deploy-web.yml or preview-web.yml publishes carries the proof trigger. [owner 2026-12-07 Q-6]

## Edge cases
- E-1 The original failure may now arrive under a different issue title, because the report chains both failures; an event under that issue counts for AC-1 and AC-2. [owner 2026-12-07 Q-1] [from kirunak/tasks/sentry-7817278407-original-failure/bug.md Questions 1]
- E-2 The proof event is told apart from a 1.5 build's by its own dist. [owner 2026-12-07 Q-6]

## Out of scope
- O-1 A repeatable end-to-end check (headless Chrome, then a read from Sentry) kept in the repository: the proof runs once, and the kept test is a unit test. [owner 2026-12-07 Q-4] [owner 2026-12-07 Q-5]

## Decisions
- D-1 The drop date is 2026-12-07, 27 days after the first fixed web deploy on 2026-11-10, moved a day early at the owner's ask. [owner 2026-12-07 Q-9]
- D-2 The proof trigger is built only into a proof bundle served on this Mac, never into what deploy-web.yml or preview-web.yml publishes. [owner 2026-12-07 Q-6]
- D-3 The proof crash takes the original's shape: a coroutine failure whose CoroutineExceptionHandler throws too. [owner 2026-12-07 Q-6]
- D-4 The proof build's debug file goes up through tools/wasm-symbols.mjs as a deploy's does, under its own dist. [owner 2026-12-07 Q-6]

## Aspects
- platforms: in (AC-5, D-2): the web (wasmJs) only [owner 2026-12-07 Q-7]
- themes: n/a: no colour changes [owner 2026-12-07 Q-7]
- large-text: n/a: no screen changes [owner 2026-12-07 Q-7]
- rtl: n/a: no layout changes [owner 2026-12-07 Q-7]
- locales-voice: n/a: no words a player reads change [owner 2026-12-07 Q-7]
- offline: in (AC-5): nothing new reaches the network beyond the crash report [owner 2026-12-07 Q-7]
- low-end: n/a: nothing large is allocated or cached [owner 2026-12-07 Q-7]
- foldables: n/a: no screen changes [owner 2026-12-07 Q-7]
- mac: n/a: no screen changes [owner 2026-12-07 Q-7]
- large-screens: n/a: no screen changes [owner 2026-12-07 Q-7]
- reduce-motion: n/a: no animation changes [owner 2026-12-07 Q-7]
- screen-readers: n/a: nothing new to announce [owner 2026-12-07 Q-7]
- purchases: n/a: nothing paid for or unlocked [owner 2026-12-07 Q-7]
- data-kept: n/a: nothing stored changes [owner 2026-12-07 Q-7]
- games-core-pin: n/a: no games-core change [owner 2026-12-07 Q-7]
- music-research: n/a: no music [owner 2026-12-07 Q-7]
- release-gates: in (AC-7, AC-8): the proof's debug file is uploaded, and nothing that ships carries the trigger [owner 2026-12-07 Q-7]

## Open questions
