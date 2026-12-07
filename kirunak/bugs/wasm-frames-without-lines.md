---
id: vinto/wasm-frames-without-lines
title: Skia's and Kotlin's runtime wasm frames still have no line
written: 2026-11-01
quad-damage: no
---

## Who raised it
> First fix . Then All leftovers must be created as kirunak bug so I can run them eg on iOS.

owner, 2026-11-01, session session_01NYecnhWG2GNpDqMrxQwRSJ

## Why
Since the web symbolication work, a wasm frame in our code or in a library resolves to a Kotlin file and line. Two
kinds still do not. Skia's module, `skiko.wasm`, ships with no custom section at all, so its frames are
`wasm-function[N]` with neither a name nor a line. And Kotlin's own runtime built-ins (`kotlin.Throwable.<init>`, the
coroutine intrinsics) are named but have no line, because the compiler writes no mapping for them even with library
mappings switched on. To see it: `tools/check-wasm-names.mjs` on the dist's Skia module finds no names; Sentry's
`symbolic` resolves `kotlin.Throwable.<init>` to a name with no file.

A third fault sits under the first, and it is ours: V8 writes a frame it has no name for with no paren, and the crash
reporter's patterns matched none of it, so a Skia frame from Chrome reached Sentry as one raw line in `filename`, with
no module and no offset. To see it: `parseFrame("at https://h/a.wasm:wasm-function[812]:0x1f0a2")` on master is
`Unparsed`.

## What was found
- `skiko.wasm` has no custom sections: no name section, no debug info [command node tools/check-wasm-names.mjs on a dist holding only skiko.wasm]
- library mappings are kept with `-Xwasm-source-map-include-mappings-from-unavailable-sources`, which leaves the runtime built-ins unmapped [file composeApp/build.gradle.kts]
- Sentry's `symbolic` 13.9 resolved real V8 offsets from a local production build: our frames and coroutines' to file and line, `kotlin.Throwable.<init>` and `startCoroutineUninterceptedOrReturn` to a name and line 0 [commit 0db0d3f]
- the debug file is built from the map `wasm-opt` keeps [file tools/wasm-symbols.mjs]
- still so on 2026-12-07: skiko 0.150.2's `skiko.wasm` (8,648,883 bytes) has no custom section [file build/wasm/packages_imported/skiko-js-wasm-runtime/0.150.2/skiko.wasm]
- still so on 2026-12-07: in a proof crash read back from Sentry, `kotlin.Throwable`, `CoroutineImpl.resumeWith` and the coroutine intrinsics have a name and no line, and our own frames resolve to `WebProof.kt` 57 and 71 [file kirunak/tasks/sentry-7817278407-original-failure/evidence/S-7d-events.txt]
- V8 13.6 writes a nameless frame as `at http://h/a.wasm:wasm-function[0]:0x22`, measured in Node on a module with no name section fetched over HTTP; not measured in Chrome with Skia itself [command node, WebAssembly.instantiateStreaming on a module that traps]
- the test's Skia frame was an invented shape with a name and a paren, which is why it passed [file composeApp/src/jvmTest/kotlin/game/vinto/app/AWebCrashReadsBackToALineTest.kt]
- before the fix, 1 of 19 tests failed, `aFrameWithNoNameSaysItsModuleAndItsOffset`: expected `wasm-function[812]` but was null; with it, 19 of 19 pass [command ./gradlew :composeApp:jvmTest --tests '*AWebCrashReadsBackToALineTest*' --tests '*CrashFramesTest*']

## Fix written
- a wasm frame with no name is read as one: its module, its offset, and its index as the name, as Firefox gives it; the test's Skia frame is V8's own shape [commit ec452f08]

## Questions
1. Skia: accept name-less frames, or ask JetBrains for a `skiko.wasm` with a name section or DWARF?
   Proposed: accept for now. With the fix a Skia frame says its module and offset, and the Compose frames that called it resolve; ask upstream only if a Skia frame ever heads an issue.
2. Kotlin's runtime built-ins: accept name-only frames, or report the missing mappings to Kotlin?
   Proposed: accept; they are named, and they are where every exception begins rather than where it was thrown.
3. Close this bug if both are accepted?
   Proposed: yes, by Review & merge of the fix, which closes it; the two gaps stay written in `CrashFrame.kt` and `Crash.kt` (Skia) and in this bug's history (Kotlin's runtime).
4. The task, whole, if it is started rather than merged?
   Proposed: goal, a crash inside Skia says in Sentry which module it was in and where. AC-1 a nameless V8 wasm frame is sent with its function index, module and offset (`aFrameWithNoNameSaysItsModuleAndItsOffset`). AC-2 it is never pointed at our own debug file (`aFrameInAnotherModuleIsLeftAlone`). Edge case: Safari's nameless frames stay with vinto/firefox-safari-frames-unmeasured. Aspects: all n/a, nothing a player sees changes. Plan: S-1 the review of the fix on `bug/wasm-frames-without-lines`; S-2 its merge.
