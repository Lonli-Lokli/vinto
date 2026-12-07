# S-1 report: the tests first

Built by the `builder` agent; written here by the session from its hand-back (the builder was refused a write into the
task folder).

## Committed (Node, test first)
- a9c82f41 `tools/web-proof-check.test.mjs` (14 tests) and fixtures under `tools/fixtures/web-proof/`. The wasm cases
  are built inside the test, after the first commit was refused for four binary fixtures and its size.
- 0c6a97ea `tools/web-proof-check.mjs`: searches every file of a dist, as bytes, for `vinto-web-proof-5c1e`.
- None of the fixtures is git-ignored.
- Evidence: `evidence/S-1-node-tests.txt`. Red: 9 of 14 failing; the other 5 passed only because the missing module
  also exits non-zero. Green: 14 of 14.

## Written, not committed (Kotlin, for S-4 to commit after detekt)
- `composeApp/src/webProofMain/kotlin/game/vinto/app/proof/WebProof.kt`: the stub, `MARKER` and
  `coroutineHandlerThrows(context = EmptyCoroutineContext): Job`, returning a finished job and launching nothing.
- `composeApp/build.gradle.kts`: `jvmTest { kotlin.srcDir("src/webProofMain/kotlin") }`, with why. Not in wasmJsMain.
- `composeApp/src/jvmTest/kotlin/game/vinto/app/TheWebProofNeverShipsTest.kt`: for both workflows, the `--absent`
  check comes after the wasm build, before the first of wasm-symbols, upload-web-sourcemaps or the wrangler publish,
  in a step with no `if:`; neither workflow names `vinto.webProof`; commented lines are ignored.
- `composeApp/src/jvmTest/kotlin/game/vinto/app/ACoroutineWhoseHandlerThrowsIsReportedWholeTest.kt`: a loopback
  HTTP server stands in for Sentry; `Crashes.install` (`emulated = false`) points at it through the app's real JVM
  path. The trigger runs on `Dispatchers.Default`, its job is joined, and exactly one report must arrive, holding
  "vinto web proof: the job fell over" and "vinto web proof: the handler fell over", each with frames from
  WebProof.kt. Against the stub it fails on the count (expected 1, got 0). It cannot pass unless the handler throws:
  only then does the failure reach the uncaught path, wrapped as "Exception while trying to handle coroutine
  exception".

## What S-3 must keep to
- The two messages exactly as above.
- The handler is a class or object declared in WebProof.kt, not the inline `CoroutineExceptionHandler { }` builder.
- `MARKER` is read at run time (e.g. `CoroutineName(MARKER)`) so the build keeps it.
- The trigger does not also call `Crashes.report`, or two reports arrive.

## Risks for the red run
- The first jvmTest to install `Crashes` for real (`emulated = false`): a setup failure would hide the intended red.
- It assumes `com.sun.net.httpserver` is on the test classpath.

## The red run (S-2)
`./gradlew :composeApp:jvmTest --tests '*TheWebProofNeverShipsTest*' --tests '*ACoroutineWhoseHandlerThrowsIsReportedWholeTest*'`

Expected: `eachPublisherSearchesItsDistForTheTriggerBeforeAnythingLeaves` fails on deploy-web.yml;
`aHandlerThatThrowsSendsOneReportCarryingBothFailures` fails with 0 reports where 1 is expected; the other two pass.
