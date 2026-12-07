# S-3 report: the proof trigger, its Gradle switch and the workflow lines

Built by the `builder` agent; saved by the session, since the agent's write here was refused. No Gradle was run and
nothing was committed. `node --test tools/web-proof-check.test.mjs` still passes (14 of 14). `TheWebProofNeverShipsTest`'s
logic, replayed in Node over the edited workflows, passes for both: deploy-web.yml builds at line 133 and checks at 141,
before its first upload at 197; preview-web.yml builds at 102 and checks at 107, before 125. Neither check step has an
`if:`, and neither workflow names `vinto.webProof`.

## What changed and why

1. **The trigger** (`composeApp/src/webProofMain/kotlin/game/vinto/app/proof/WebProof.kt`, replacing the stub).
   `WebProof.coroutineHandlerThrows(context = EmptyCoroutineContext): Job` builds the scope
   `context + SupervisorJob(parent = context[Job]) + CoroutineName(MARKER) + HandlerThatFallsOver` and launches
   `error("vinto web proof: the job fell over")`.
   - The supervisor is needed because only a supervised child handles its own failure. Under a plain job the failure
     goes to the parent and the handler never runs.
   - `HandlerThatFallsOver` is a private `object` in WebProof.kt that implements `CoroutineExceptionHandler`. It
     throws `error("vinto web proof: the handler fell over")`.
   - kotlinx.coroutines wraps the handler's throw ("Exception while trying to handle coroutine exception", with the
     job's failure suppressed under it) and hands it to the platform's last resort. That is the thread's uncaught
     handler on the JVM and `reportError` (window `error`) in a browser.
   - Nothing calls `Crashes.report`. `MARKER` is read at run time, as the `CoroutineName`.
   - `error()` stands in for `throw IllegalStateException(...)` because of detekt's `UseCheckOrError`. It is
     inline, so the frames stay in WebProof.kt.
2. **The Gradle switch** (`composeApp/build.gradle.kts`). A top-level
   `val webProof = providers.gradleProperty("vinto.webProof").orNull == "true"`, read lazily for `wasmJsMain`:
   - With the flag on, the build adds `src/webProofMain/kotlin` and `src/webProofWasmJs/kotlin`.
   - Without it, the build adds `src/webShipWasmJs/kotlin`.
   - `jvmTest` always keeps `src/webProofMain/kotlin`.
3. **The hook is chosen at build time, not registered.** `Main.kt` calls `afterReporterInstalled()` straight after
   `Crashes.install(...)`.
   - `src/webShipWasmJs/.../AfterReporter.kt` defines it as `= Unit`.
   - `src/webProofWasmJs/.../AfterReporter.kt` reads `window.location.search` once and fires the trigger on a
     `proof=coroutine` parameter.
   - Why no registry: Kotlin/Wasm runs a file's top-level initialisers only when something in that file is used.
     `kotlin.EagerInitialization` is deprecated and experimental in the 2.4.10 wasm stdlib, and whether DCE keeps an
     unreferenced eager property could only be learned in Chrome.
4. **The workflows.** Each gains `- name: 'Gate: no web proof trigger in what ships'` /
   `run: node tools/web-proof-check.mjs "$DIST" --absent`. It comes straight after `Build the Compose/Wasm client`,
   with no `if:`. `$DIST` is the workflow env `composeApp/build/dist/wasmJs/productionExecutable` (deploy-web.yml:72,
   preview-web.yml:58).

## Files, split into S-4's two commits

- (a) `.github/workflows/deploy-web.yml`, `.github/workflows/preview-web.yml`,
  `composeApp/src/jvmTest/kotlin/game/vinto/app/TheWebProofNeverShipsTest.kt`.
- (b) `composeApp/build.gradle.kts`, `composeApp/src/webProofMain`, `composeApp/src/webProofWasmJs` (new, not in the
  plan's command), `composeApp/src/webShipWasmJs` (new, not in the plan's command),
  `composeApp/src/wasmJsMain/kotlin/game/vinto/app/Main.kt`, `composeApp/src/jvmTest`.

## What the green run might expose

- `webProofWasmJs` is compiled by no step before S-5 unless S-4 adds
  `:composeApp:compileProductionExecutableKotlinWasmJs -Pvinto.webProof=true`. The session added it to S-4.
- The browser half relies on kotlinx.coroutines on wasmJs handing an unhandled coroutine failure to `reportError`
  (CrashHandler.wasmJs.kt:45-46). If it only logs, S-6 sees the console line and no envelope.
- On the JVM the failure reaches the default handler only after kotlinx-coroutines-test's `ExceptionCollector`
  declines it. Outside `runTest` it should.
- An IDE indexing both `AfterReporter.kt` files will show a redeclaration. Gradle compiles one at a time.

## upload-web-sourcemaps.mjs and the proof's dist (read only)

- Everything it uploads comes from the folder it is given: `DIST = process.argv[2]` (:59).
  - The script is the single `composeApp.*.js` in it (:89-94), with its map beside it (:95).
  - The debug file and its build id come from `composeApp/build/wasm-symbols/symbols.json` (:81, :86), written by
    `tools/wasm-symbols.mjs` (:629) for that same folder.
  - The build id is the first 16 bytes of the SHA-256 of the folder's own `.wasm` (wasm-symbols.mjs:507-508), so the
    proof's debug file goes up as its own.
- It passes no Sentry `--dist`. The event's dist comes from the app (`dist = BUILD_NUMBER`, Crashes.kt:102), so E-2's
  own dist is set by S-5's `versionCode + 100000`.
- For S-7: if the proof event's JavaScript frames stay minified, a dist mismatch with the release file is the likely
  reason. The wasm frames resolve by build id and do not depend on it.
