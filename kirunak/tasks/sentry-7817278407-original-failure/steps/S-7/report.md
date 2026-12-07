# S-7 Read the proof back from Sentry

Done 2026-12-07, GET only. One event: `000001a2508e1737885dda27ca080c07` (issue 7886759466), release vinto@1.5,
dist 100957, environment development, commit tag 31859e27, received 12:50:20Z. Evidence: `evidence/S-7-events.txt`
(the section numbers below are its own).

| Criterion | Met? | Why |
| --- | --- | --- |
| AC-5 the proof's event reaches Sentry | **Met** | The one envelope S-6 sent is in the project as event `000001a2508e1737885dda27ca080c07`, title "RuntimeException: Exception while trying to handle coroutine exception", carrying all four values of the chain, the job's and the handler's failures among them (§2, §3, §5) |
| AC-6 sentry-readable reads it as readable, and the wasm frames of both halves carry a Kotlin file and line | **Not met** (the first half fails; the second half holds) | `sentry-readable.mjs vinto` skipped the event as planned (development, "1 event outside production", §1). `judge()` on the event JSON returns **UNREADABLE**: "Sentry reports js_no_source for http://localhost:8765/composeApp.js" (§4). Sentry's source-map debugger names the cause: the bundle for `~/composeApp.js` was found by release and refused as **`wrong-dist`**, because the event has dist 100957 and `upload-web-sourcemaps.mjs` uploads with no `--dist` (S-5 "Dist: None"; artifact bundle 4aaaa564 associated `{release: vinto@1.5, dist: null}`, §7). The wasm half is fine: the handler's failure has `HandlerThatFallsOver.handleException` at `WebProof.kt:71` and the job's failure `WebProof$coroutineHandlerThrows$slambda` at `WebProof.kt:57`, both in-app, `symbolicated`, with the right source line shown from the uploaded sources (§5) |
| AC-7 the debug file is listed under Debug Files with its sources, uploaded through tools/wasm-symbols.mjs | **Met** | Build id 3651dbd1-f0bb-cfab-4de6-4b8ce408950f lists two files: `9ab18f5c153789968f61.wasm.debug.wasm` wasm32 features `debug, symtab`, and its source bundle with features `sources`, both 12:48:42Z (§6); the event's debug image is `found` with `has_sources: true` (§3). The file is the one `tools/wasm-symbols.mjs` wrote, sent by `upload-web-sourcemaps.mjs`'s `debug-files upload --include-sources`, the deploy's own path (D-4); wasm-symbols.mjs itself uploads nothing, which the review may want to note against the AC's wording |
| E-2 the proof event is told apart by its own dist | **Met** | dist 100957 (build number + 100000), on the event and its tag; no other event in 30 days carries it, and its environment is development besides (§2, §3) |

## What a new step would do for AC-6

The event cannot be reprocessed, so AC-6 needs a fix and a second proof run:

1. Test first, then fix: `upload-web-sourcemaps.mjs` passes `--dist <the build's dist>` to `sentry-cli sourcemaps
   upload`, the dist read from the built dist itself (as the release is), with a node test that fails without it.
   (The other road, the reporter naming the injected source-map debug id in `debug_meta`, would make dist
   irrelevant but changes the reporter.)
2. Rebuild the proof under a new dist (S-5 again), crash it once (S-6 again), and read it back (S-7 again), expecting
   `judge()` to return nothing and no `js_` error on the event.

## Surprising

- **The shipped web builds have the same fault.** deploy-web.yml builds with `-PversionCode` and `Crashes.kt:102`
  sends `dist = BUILD_NUMBER`, while every vinto@1.5 artifact bundle has dist null (§7). So the JavaScript frames of
  any shipped web-app event would be refused as `wrong-dist` and `sentry-readable` would call it unreadable. No
  shipped web-app event exists in the 30-day window to show it. Worth a kirunak bug of its own.
- The event carries a `user` tag with the sender's IP, which Sentry inferred from the request (the envelope sets no
  user). Redacted in the evidence, but it sits against the "nothing identifying is ever reported" invariant, so the
  project's "prevent storing IP addresses" setting is worth checking.
- No exception value has a `mechanism` (no handled flag), and the kotlinx.coroutines frames show abs paths joined to
  this checkout (`/Users/volha/sources/vinto/JobSupport.kt`), which do not exist. Neither affects the criteria.
- `files/dsyms/?debug_id=` finds nothing with the undashed id; the dashed form, or `?query=`, finds both files.
