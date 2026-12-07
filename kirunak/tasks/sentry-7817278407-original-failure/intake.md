# Intake: vinto/sentry-7817278407-original-failure

### Q-1 goal
Asked 2026-12-07: Found today: fixed web builds went out on 11-10, 11-15, 11-24 and 12-01, and Sentry 7817278407 has had no event since 10-28; no web-app event of any kind has come in since 11-09 (the two JS issues of 11-30 are the room worker). Proposed: (1) goal: find the failure behind 7817278407 from a new event and fix it; (2) the same events confirm the web symbols pipeline (wasm frames with Kotlin file and line, the debug file under Debug Files); (3) drop the bug four weeks after the deploy with no new event, which is 12-08, tomorrow. Agree to all three?

#### Q-1 answer, 2026-12-07
> Agree to all three

Ruling: → Goal, AC, D (all three proposals)

### Q-2 other
Asked 2026-12-07: Anything else you want to mention for this task? Note: with no web event since 11-09, proposal (2), the web symbols pipeline, stays unproven when the bug is dropped. I could write a kirunak draft for a web proof crash (as iOS has VintoProofCrash) so the symbols get checked without waiting on a real failure.

#### Q-2 answer, 2026-12-07
> Make crash and create test

Ruling: → follow-up Q-3 (scope and shape of the proof crash)

### Q-3 other
Asked 2026-12-07: Q-2 said "Make crash and create test". Is the deliberate web crash part of THIS task, so the task proves the web symbols pipeline while the original failure is still dropped on 12-08 if nothing recurs, or its own separate task through a kirunak draft?

#### Q-3 answer, 2026-12-07
> Part of this task

Ruling: → Goal, AC (web proof crash in this task)

### Q-4 other
Asked 2026-12-07: Which test? (a) an end-to-end check in Node: a proof web build in headless Chrome throws the deliberate crash, then the check reads the event back from Sentry and fails unless the wasm frames carry a Kotlin file and line and the debug file is listed; (b) a unit test only, no Sentry: the crash's shape (a coroutine failure whose handler throws too) yields a report with both halves; or both. The envelope's unit tests already exist (AWebCrashReadsBackToALineTest, AFailureIsNotHiddenByItsReportTest).

#### Q-4 answer, 2026-12-07
> Unit test only

Ruling: → AC (unit test; no end-to-end check)

### Q-5 other
Asked 2026-12-07: With the test a unit test, where does the deliberate crash happen: (a) once, from a proof web build in Chrome on this Mac, sending a real event that this session reads back with sentry-readable.mjs for the Kotlin file and line (no repeatable check kept); or (b) only inside the unit test, sending nothing, so the symbols pipeline stays unproven until a real event?

#### Q-5 answer, 2026-12-07
> Once, real event (Recommended)

Ruling: → AC (one real event from a proof web build, read back)

### Q-6 other
Asked 2026-12-07: Proposed for the proof crash: (1) its trigger is built only into the proof bundle served on this Mac, never into what deploy-web.yml or preview-web.yml publishes, and a test fails if the deployed bundle carries it; (2) the crash takes the original's shape, a coroutine failure whose CoroutineExceptionHandler throws too, so the event must show both halves, each with a Kotlin file and line; (3) the proof build's debug file goes up through tools/wasm-symbols.mjs as a deploy's does, under its own dist so it is not confused with 1.5's; (4) the unit test is written first and seen red where the code lacks what it checks. Agree to all four?

#### Q-6 answer, 2026-12-07
> Agree to all four

Ruling: → D-1..D-4 / AC

### Q-7 aspects
Asked 2026-12-07: Aspects. Proposed: platforms in, the web (wasmJs) only; release-gates in, the symbols half (the proof's debug file uploaded) and nothing shipping that carries the trigger; offline in, nothing new reaches the network beyond the crash report; every other aspect (themes, large-text, rtl, locales-voice, low-end, foldables, mac, large-screens, reduce-motion, screen-readers, purchases, data-kept, games-core-pin, music-research) n/a: no screen, word, store, storage or music changes. Agree?

#### Q-7 answer, 2026-12-07
> Agree

Ruling: → Aspects

### Q-8 other
Asked 2026-12-07: Anything else you want to mention for this task?

#### Q-8 answer, 2026-12-07
> Nothing else

Ruling: nothing to add

### Q-9 other
Asked 2026-12-07: The Sentry read for the original failure waits for 2026-12-08 (D-1). Look now instead of waiting?

#### Q-9 answer, 2026-12-07
> Let's look now, don't want to wait

Ruling: → A-1: D-1, AC-1, AC-3 move to 2026-12-07
