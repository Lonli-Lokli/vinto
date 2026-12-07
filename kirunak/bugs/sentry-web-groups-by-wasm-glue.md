---
id: vinto/sentry-web-groups-by-wasm-glue
title: Web crashes group by the Kotlin/Wasm glue frame, not the Kotlin frame that threw
written: 2026-12-07
quad-damage: no
---

## Who raised it
found by the agent: the S-7d read-back of vinto/sentry-7817278407-original-failure (2026-12-07, session
30c5f629-380c-46ff-8da2-dfef89b83b12). The second web proof crash, the same crash as the first, opened a new issue
instead of joining the first one's, titled after the Kotlin/Wasm import-object glue.

## Why
Now that web source maps resolve (the upload carries the dist since S-7a), Sentry resolves the JavaScript frames of a
web crash to `webpack://composeApp/./kotlin/vinto-kmp-composeApp.import-object.mjs` and marks them in-app, although
the envelope sends them with `in_app: false`. The topmost one, `kotlin.createJsError` at line 37, becomes the culprit,
`importObject.js_code(kotlin/vinto-kmp-composeApp.import-object)`. Every Kotlin/Wasm crash passes through that glue,
so unrelated web crashes can fold into one issue, named after a line that tells nobody anything. To see it, GET
issues 7886759466 and 7886794613 and compare their culprits and the in-app marks on the event's JS frames.

## What was found
- Event 000001a250a19aa58869e9803146e915 (issue 7886794613, VINTO-3H): its five JS frames resolve to the import-object file, lines 37 and 116, and are marked in-app; the culprit is the glue frame [file kirunak/tasks/sentry-7817278407-original-failure/evidence/S-7d-events.txt]
- The first proof, the same crash with the source map unresolved, grouped as issue 7886759466; the second did not join it [file kirunak/tasks/sentry-7817278407-original-failure/steps/S-7d/report.md]
- The envelope already sends `in_app` false for every script frame (`CrashFrame.Script -> false`), so the in-app mark is Sentry's own after resolution, not the app's [file composeApp/src/commonMain/kotlin/game/vinto/app/crash/CrashFrame.kt]
- `Crash.kt` says why `in_app` is set on every frame: so Sentry names the issue after our own topmost frame, which is what this undoes on the web [file composeApp/src/commonMain/kotlin/game/vinto/app/crash/Crash.kt]

## Questions
1. Where should the fix go?
   Proposed: a stack-trace rule in the vinto project's Sentry settings, `stack.abs_path:**/*.import-object.mjs -app` (and the same for the glue's `.uninstantiated.mjs` if it appears), since the envelope's own `false` is already overridden. That is an account change only the owner makes, which is why this bug is not marked for Quad Damage. What is missing is the owner's yes to change the project's grouping settings.
2. Should existing issues be merged or regrouped?
   Proposed: no. Only the two proof issues (7886759466, 7886794613) exist under the new grouping, both in development; resolve them once read.
3. The task, whole?
   Proposed: goal, a web crash groups and is named by the Kotlin frame that threw. AC-1 the project's stack-trace rules mark the import-object glue not in-app (GET the project). AC-2 one more proof crash, built as S-7b was, opens or joins an issue whose culprit is a `WebProof.kt` frame. Edge case: Skia's and Kotlin's runtime wasm frames stay as they are (vinto/wasm-frames-without-lines). Aspects: release-gates in, the rest n/a. Plan: S-1 the owner adds the rule; S-2 the proof build through the heavy lock; S-3 the crash once; S-4 the read-back, GET only.
