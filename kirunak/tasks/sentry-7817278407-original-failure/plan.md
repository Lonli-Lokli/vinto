---
task: vinto/sentry-7817278407-original-failure
blocked-by: []
---

Base: vinto master 127a9a18 (2026-12-07). Steps run from the task's session (`k step start` with the session's id,
`k step finish` once the outputs are in). A `builder` never runs Gradle itself: it returns the exact command, and this
session queues it through `node ~/sources/gulnya/tools/heavy-lock.mjs run --session <session> ...` in the background,
one at a time. A commit touching Kotlin runs detekt in its hook, so it goes through the heavy lock too. Commits are
small (the SLAP hook), name `(vinto/sentry-7817278407-original-failure S-n)`, and nothing is pushed.

Reading of the task (this plan's, for the review to judge):
- **Where the web reports come from.** `Crashes.handler()` (`composeApp/src/commonMain/.../crash/Crashes.kt:178`) is
  the app's one `CoroutineExceptionHandler`; `report` can no longer throw (`runCatching`, commit a63037b). On the web a
  failure no handler takes reaches `window`'s `error` listener (`CrashHandler.wasmJs.kt:56-61`), which relays the
  browser's whole trace as a chain. `AFailureIsNotHiddenByItsReportTest.theBrowsersCoroutineReportNamesBothFailures`
  already holds that chain, but from a recorded trace string, not from a real coroutine failure.
- **AC-4's unit test is new in what it runs**: a real kotlinx.coroutines job whose `CoroutineExceptionHandler` throws
  while handling, driven through the proof trigger's own code, must yield one report carrying both failures. Run on
  the JVM (`composeApp` jvmTest), where the rest of the crash suite runs. It is written against the trigger's
  signature before the trigger exists, and seen failing (an assertion, not only a compile error: a stub that
  launches nothing stands in for it, and the red run goes through the lock before the trigger is written).
- **The proof trigger is a source directory only a proof build compiles (D-2).** `composeApp/src/webProofMain/kotlin`,
  added to `wasmJsMain` only when the Gradle property `vinto.webProof=true` is set, as the capture scenes are kept out
  of every store build. It reads `?proof=coroutine` from the page's address once the app has installed its reporter,
  and launches the D-3 crash. The JVM test compiles the same file through `jvmTest`'s own source directories.
  A marker string, `vinto-web-proof-5c1e`, sits in the trigger so a built bundle can be searched for it (AC-8).
- **AC-8's test** is `tools/web-proof-check.mjs <dist> --absent|--present`, with a `node --test` file over two small
  fixture folders, run in deploy-web.yml and preview-web.yml straight after the wasm build, so a publishing build
  that carries the marker fails before anything uploads. A JVM test beside `WebSourceMapsStayUnpublishedTest` fails
  if either workflow builds the wasm bundle without running the check, or passes `vinto.webProof`.
- **The proof build's identity (D-4, E-2).** Built on this Mac with `-PversionCode=<Scripts/build-number.sh + 100000>`,
  so its dist can never equal a real build's, and with the DSN from `local.properties`. Its debug file goes up with
  `node tools/wasm-symbols.mjs` then `node tools/upload-web-sourcemaps.mjs`, as a deploy's does. It is served from
  `localhost`, so `isReleaseBuild()` is false and the event's environment is not `production`.
- **AC-6 and `sentry-readable.mjs`.** The tool judges only `production` events, so it skips the proof event by design.
  S-7 runs it as the AC says (its output into the evidence), and judges the proof event itself with the tool's own
  exported `judge()` on the event JSON, then reads each half's frames for a Kotlin file and line. Neither half of
  AC-6 is met by the tool's silence.
- **Chrome.** The proof page is opened in this Mac's Chrome through the browser tools, by this session (a step that
  needs a browser stays out of the builder).
- **AC-1 to AC-3 were moved to 2026-12-07 by A-1.** S-8 reads after the proof, so its event is told apart. If it finds the original failure, it
  adds a step for the fix (test first, named for the report) and the review follows that step; if not, review.md
  records the drop (AC-3).
- **Sentry writes**: the proof build's debug file and source map upload, and the one proof event. Nothing else.
- **Red, then green, through the lock.** The builders write tests and code but run no Gradle and commit no Kotlin.
  S-2 runs the two JVM tests red against a stub, before the trigger and the workflow lines exist; S-4 runs them green
  with the shipping bundle's check, then commits (detekt in the hook, inside the same hold).

### S-1 The tests first: the bundle check, the workflow test, the coroutine test [agent, opus, high]
covers: AC-4, AC-8, D-2
inputs: task, plan.md, .github/workflows/deploy-web.yml, .github/workflows/preview-web.yml, composeApp/build.gradle.kts, composeApp/src/commonMain/kotlin/game/vinto/app/crash/Crashes.kt, composeApp/src/jvmTest/kotlin/game/vinto/app/WebSourceMapsStayUnpublishedTest.kt, composeApp/src/jvmTest/kotlin/game/vinto/app/AFailureIsNotHiddenByItsReportTest.kt, tools/wasm-symbols.mjs
outputs: steps/S-1/report.md, evidence/S-1-node-tests.txt
what: the `builder` agent, in vinto's main checkout. Node half, test first and seen failing, then the code, committed (no Kotlin, so no detekt): `tools/web-proof-check.mjs <dist> --absent|--present` searches every file of a built web dist for `vinto-web-proof-5c1e` and exits non-zero when the answer is not the one asked for, or the dist is missing or empty; `tools/web-proof-check.test.mjs` over fixture folders under `tools/fixtures/web-proof/`; `node --test tools/web-proof-check.test.mjs` red and green into the evidence. Kotlin half, written and left uncommitted, the workflows untouched: `TheWebProofNeverShipsTest` (fails unless each of deploy-web.yml and preview-web.yml runs the check `--absent` after `wasmJsBrowserDistribution` and before any upload, and neither names `vinto.webProof`); a stub `WebProof.coroutineHandlerThrows()` in `composeApp/src/webProofMain/kotlin/game/vinto/app/proof/` that launches nothing and carries the marker, that directory added to jvmTest's sources; `ACoroutineWhoseHandlerThrowsIsReportedWholeTest`: with a recording reporter installed through `Crashes`, running the trigger yields exactly one report whose chain holds the job's own failure and the handler's, each with frames from the trigger's file. The report lists the uncommitted files

### S-2 The two JVM tests, red [heavy]
needs: S-1
covers: AC-4, AC-8
command: T=~/sources/vinto/kirunak/tasks/sentry-7817278407-original-failure; mkdir -p $T/evidence; cd ~/sources/vinto && { git status --short; ./gradlew :composeApp:jvmTest --tests '*TheWebProofNeverShipsTest*' --tests '*ACoroutineWhoseHandlerThrowsIsReportedWholeTest*'; echo "gradle exit $?"; } 2>&1 | tee $T/evidence/S-2-red.txt
what: both tests against the stub and the untouched workflows; the evidence must show each failing by an assertion (not a compile error) and the gradle exit non-zero. A compile error sends the step back to S-1's builder
expect-minutes: 15
max-minutes: 30
outputs: evidence/S-2-red.txt

### S-3 The proof trigger, its Gradle switch and the workflow lines [agent, opus, high]
needs: S-2
covers: AC-4, AC-8, D-2, D-3
inputs: task, plan.md, steps/S-1/report.md, evidence/S-2-red.txt, composeApp/build.gradle.kts, composeApp/src/commonMain/kotlin/game/vinto/app/crash/Crashes.kt, composeApp/src/wasmJsMain/kotlin/game/vinto/app/Main.kt, composeApp/src/wasmJsMain/kotlin/game/vinto/app/crash/CrashHandler.wasmJs.kt
outputs: steps/S-3/report.md
what: the `builder` agent, in vinto's main checkout, nothing committed and no Gradle run. The trigger in place of the stub: a `SupervisorJob` scope whose `CoroutineExceptionHandler` throws `IllegalStateException("vinto web proof: the handler fell over")` while handling the job's `IllegalStateException("vinto web proof: the job fell over")`, the outcome reaching the platform's uncaught path as a real failure would. In `composeApp/build.gradle.kts` the directory joins `wasmJsMain` only under `-Pvinto.webProof=true`; `Main.kt` calls a hook that is a no-op unless that directory is compiled (a `webProofMain` file that registers itself, so the shipped Main carries no proof code or string), reading `?proof=coroutine` once, after the reporter is installed. Both workflows gain `node tools/web-proof-check.mjs "$DIST" --absent` straight after the wasm build. The report checks that `upload-web-sourcemaps.mjs` takes the dist from the dist folder's own files (so the proof's dist goes up as its own), and lists the files for S-4's two commits

### S-4 Green, the shipping bundle checked, and the commits [heavy]
needs: S-3
covers: AC-4, AC-8, D-2
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/sentry-7817278407-original-failure; cd ~/sources/vinto && { ./gradlew :composeApp:jvmTest --tests '*TheWebProofNeverShipsTest*' --tests '*ACoroutineWhoseHandlerThrowsIsReportedWholeTest*' --tests '*AFailureIsNotHiddenByItsReportTest*' --tests '*WebSourceMapsStayUnpublishedTest*' && ./gradlew :composeApp:wasmJsBrowserDistribution && node tools/web-proof-check.mjs composeApp/build/dist/wasmJs/productionExecutable --absent && ./gradlew :composeApp:compileProductionExecutableKotlinWasmJs -Pvinto.webProof=true && git add .github/workflows/deploy-web.yml .github/workflows/preview-web.yml composeApp/src/jvmTest/kotlin/game/vinto/app/TheWebProofNeverShipsTest.kt && git commit -m "Run the web proof check before any web upload (vinto/sentry-7817278407-original-failure S-4)" && git add composeApp/build.gradle.kts composeApp/src/webProofMain composeApp/src/webProofWasmJs composeApp/src/webShipWasmJs composeApp/src/wasmJsMain composeApp/src/jvmTest && git commit -m "A web proof trigger for a coroutine whose handler throws, built only on request (vinto/sentry-7817278407-original-failure S-4)" && git log --oneline -3 && git status --short; } 2>&1 | tee $T/evidence/S-4-green.txt
what: the four crash and workflow tests green, the shipping bundle built without the property and checked `--absent`, then the two commits, each running detekt in its hook. A file S-3's report lists outside these paths is added to the command before it runs
expect-minutes: 25
max-minutes: 50
outputs: evidence/S-4-green.txt

### S-5 Build the proof bundle and upload its symbols [heavy]
needs: S-4
covers: AC-5, AC-7, D-4, E-2
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/sentry-7817278407-original-failure; D=composeApp/build/dist/wasmJs/productionExecutable; cd ~/sources/vinto && { V=$(( $(Scripts/build-number.sh) + 100000 )); echo "proof at $(git rev-parse HEAD), dist $V"; ./gradlew :composeApp:wasmJsBrowserDistribution -Pvinto.webProof=true -PversionCode=$V && node tools/web-proof-check.mjs $D --present && node tools/wasm-symbols.mjs $D && node tools/upload-web-sourcemaps.mjs $D && rm -rf composeApp/build/web-proof && cp -R $D composeApp/build/web-proof && rm -rf $D && date -u +%FT%TZ; } 2>&1 | tee $T/evidence/S-5-proof-build.txt
what: the proof bundle, its marker found, its debug file (with sources) and source map uploaded under its own dist as a deploy's are, then moved to `composeApp/build/web-proof` so no later shipping build can pick it up from the dist folder
expect-minutes: 20
max-minutes: 40
outputs: evidence/S-5-proof-build.txt

### S-6 Crash the proof once in Chrome [agent, opus, medium]
needs: S-5
covers: AC-5, E-2
inputs: task, plan.md, evidence/S-5-proof-build.txt
outputs: steps/S-6/report.md, evidence/S-6-chrome.txt
what: this session itself (a step that needs a browser stays out of the builder). `composeApp/build/web-proof` served from `localhost` by a few lines of Node static serving (wasm as `application/wasm`), opened once in Chrome at `/?proof=coroutine` through the browser tools; the console's crash lines, the envelope request to Sentry and its answer, and the time, into the evidence. Then the server stopped and `composeApp/build/web-proof` deleted. The report gives the dist, the build id, the release and the time of the crash

### S-7 Read the proof back from Sentry [agent, opus, medium]
needs: S-6
covers: AC-5, AC-6, AC-7, E-2
inputs: task, plan.md, steps/S-6/report.md, evidence/S-5-proof-build.txt, evidence/S-6-chrome.txt
outputs: steps/S-7/report.md, evidence/S-7-events.txt
what: a general-purpose agent, GET only, the token from `~/.sentryclirc`, never written into a file. `node ~/sources/gulnya/tools/sentry-readable.mjs vinto` into the evidence. The vinto events from S-6's time on with the proof's dist, each read in full; the proof event judged with `judge()` imported from that tool; for each half of the chain, its type, its value, and its in-app frames with their file and line, into the evidence. Sentry's debug files for the proof's build id, with their features (sources among them). The report is a table, one row per AC and edge case it covers, met or not and why. A criterion not met is a new step, not a note

### S-7a The source map goes up under the build's own dist (AC-6, found by S-7) [agent, opus, high]
needs: S-7
covers: AC-6
inputs: task, plan.md, steps/S-7/report.md, tools/upload-web-sourcemaps.mjs, composeApp/build.gradle.kts, composeApp/src/commonMain/kotlin/game/vinto/app/crash/Crashes.kt
outputs: steps/S-7a/report.md
what: the `builder` agent, in vinto's main checkout, no Gradle run. S-7 found the proof event's JavaScript frames refused as `wrong-dist`: `Crashes` sends `dist = BUILD_NUMBER`, and `upload-web-sourcemaps.mjs` uploads the source map with no `--dist`, so its artifact bundle is dist null and matches no event with a dist, shipped ones included. Test first: a `node --test` file beside the script, over a small fixture, that fails because the `sourcemaps upload` arguments carry no `--dist`, seen failing. Then the fix: the script reads the dist from the build's own generated `BuildInfo.kt` (`BUILD_NUMBER`, composeApp/build/generated/build-info), refuses with a clear message when it is missing or empty, and passes `--dist` to `sourcemaps upload` (the debug file stays matched by build id). The test then green, the script's header and RELIABILITY.md made true, committed with no Kotlin in it, named `(vinto/sentry-7817278407-original-failure S-7a)`. If a CI job should run the new test, the report names where

### S-7b Build the second proof under a new dist and upload its symbols [heavy]
needs: S-7a, S-8
covers: AC-6, AC-7, D-4, E-2
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/sentry-7817278407-original-failure; D=composeApp/build/dist/wasmJs/productionExecutable; cd ~/sources/vinto && { V=$(( $(Scripts/build-number.sh) + 200000 )); echo "second proof at $(git rev-parse HEAD), dist $V"; ./gradlew :composeApp:wasmJsBrowserDistribution -Pvinto.webProof=true -PversionCode=$V && node tools/web-proof-check.mjs $D --present && node tools/wasm-symbols.mjs $D && node tools/upload-web-sourcemaps.mjs $D && rm -rf composeApp/build/web-proof && cp -R $D composeApp/build/web-proof && rm -rf $D && date -u +%FT%TZ; } 2>&1 | tee $T/evidence/S-7b-proof-build.txt
what: S-5 again with S-7a's fix, under dist build number + 200000 so it is told apart from the first proof; the upload must show `--dist` with that number
expect-minutes: 20
max-minutes: 40
outputs: evidence/S-7b-proof-build.txt

### S-7c Crash the second proof once in Chrome [agent, opus, medium]
needs: S-7b
covers: AC-5, E-2
inputs: task, plan.md, steps/S-6/report.md, evidence/S-7b-proof-build.txt
outputs: steps/S-7c/report.md, evidence/S-7c-chrome.txt
what: this session, as S-6 did: `composeApp/build/web-proof` served from localhost, opened once in this Mac's Chrome at `/?proof=coroutine` (the browser tools, or playwright-core with channel chrome when the extension is not connected), the crash lines, the envelope and its answer and the time into the evidence; then the server stopped and `composeApp/build/web-proof` deleted

### S-7d Read the second proof back from Sentry [agent, opus, medium]
needs: S-7c
covers: AC-5, AC-6, AC-7, E-2
inputs: task, plan.md, steps/S-7/report.md, steps/S-7c/report.md, evidence/S-7b-proof-build.txt, evidence/S-7c-chrome.txt
outputs: steps/S-7d/report.md, evidence/S-7d-events.txt
what: S-7 again for the second proof's event, GET only: `judge()` must return nothing, no `js_` processing error on the event, the JavaScript frames resolved through the source map and the wasm frames of both halves carrying a Kotlin file and line. The same table, one row per criterion. A criterion still not met is a new step

### S-8 Read Sentry for the original failure, on or after 2026-12-07 (A-1) [agent, opus, medium]
needs: S-7
covers: AC-1, AC-2, AC-3, E-1
inputs: task, plan.md, notes.md
outputs: steps/S-8/report.md, evidence/S-8-events.txt
what: a general-purpose agent, GET only, started no earlier than 2026-12-07 (A-1). Issue 7817278407 and its events; every vinto issue seen since 2026-11-10 whose events come from the web app (platform javascript, surface not `worker`, and every proof dist left out: a dist 100000 or more above the build number); for each, its title, count, first and last seen, release and dist, and whether its chain names a coroutine handler's failure or the failure it was handed (E-1). Written into notes.md under a dated heading (AC-1). If one shows the original failure, the report names it and this session adds a step that fixes it, test first, named for the report (AC-2); if none does, the report says so with the dates read, for review.md (AC-3)

### S-9 Review [review]
needs: S-8, S-7d
covers: all
inputs: task, diff, evidence/
outputs: review.md
what: a fresh Opus session reviews vinto master's commits since 127a9a18 against the frozen task and this plan, with the step reports and the evidence. It looks for the proof trigger or its marker reaching a published bundle, a workflow path that builds the web bundle without the check, a unit test that could pass without the handler throwing, an event read back that is not the proof's, and evidence that does not show what its AC says. review.md records the original failure as dropped or fixed, as S-8 found

