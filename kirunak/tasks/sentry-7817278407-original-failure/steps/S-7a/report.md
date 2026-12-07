# S-7a The source map goes up under the build's own dist

Done 2026-12-07, builder agent, vinto master, no Gradle run.

## What changed

- `tools/upload-web-sourcemaps.mjs` reads the dist from the build's generated
  `composeApp/build/generated/build-info/kotlin/game/vinto/app/BuildInfo.kt` (`BUILD_NUMBER`; resolved from the
  repository root, overridable) and passes `--dist <n>` to `sentry-cli sourcemaps upload`. It refuses, before the
  bundle is injected, when the file is missing, declares no `BUILD_NUMBER`, or has it empty. Only the number is read
  (the file holds the DSN too). The wasm `debug-files upload` is unchanged: matched by build id, no dist.
- To make it testable: `readDist(buildInfo)` and `sourcemapUploadArgs({ release, bundle, map, buildInfo, dist })` are
  exported, and the side-effecting run is `main()`, called only when the file is executed directly.
- `tools/upload-web-sourcemaps.test.mjs` (new, `node --test`): five tests over BuildInfo.kt fixtures written at run
  time into a scratch folder (a committed `.kt` under tools/ would be one more file for detekt): the upload arguments
  carry `--dist` with the fixture's number; release, url prefix and both files are kept and nothing else from the file
  (the fake DSN) leaks into them; a missing file, a file without `BUILD_NUMBER`, and an empty `BUILD_NUMBER` are each
  refused with a message naming the file or the constant.
- Docs made true: the script's header (matching is by release, dist and file name; why the dist; the 2026-12-07 fault)
  and the inject comment; `docs/kotlin/RELIABILITY.md`, the "Web — JS glue" row and the "fails silently" paragraph.
  `DEPLOYMENT.md` says nothing about this upload's matching, so it is unchanged.

## Red, then green

- Red (`evidence/S-7a-red.txt`): run against the script with only the export refactor (same arguments, no dist).
  4 of 5 failed on assertions: "no --dist in: sourcemaps upload --org echo-xl --project vinto --release vinto@1.5
  --url-prefix ~/ …", and "Missing expected exception" for the three refusals. The unchanged-arguments test passed.
- Green (`evidence/S-7a-green.txt`): 5 of 5 pass. `node --test tools/web-proof-check.test.mjs`: 14 of 14 pass.
  `readDist()` against this checkout's real build returns `100957` (S-5's proof build), and the script still runs
  `main()` when executed as a command.

## Commits

- e6c34201 Upload the web source map under the build's own dist (the script, RELIABILITY.md, the red and green
  evidence)
- dc05fb36 … its node test. Split from the first because the SLAP hook refused the two together (L, SLAP 42); the
  script alone measured M (34).

## CI

No workflow runs any `tools/*.test.mjs` (`grep -rn "node --test" .github/workflows` finds nothing), so no job was
added; `web-proof-check.test.mjs` is not run in CI either. If one should, the natural place is a step in
`deploy-web.yml` and `preview-web.yml` before the upload, or a small job in `kmp.yml`: `node --test
tools/upload-web-sourcemaps.test.mjs tools/web-proof-check.test.mjs`. Both workflows build the bundle with Gradle in
the same job before calling the script, so `BuildInfo.kt` exists there when it runs.

## Left

S-7b: the second proof build, whose upload must print `--dist <build number + 200000>`.
