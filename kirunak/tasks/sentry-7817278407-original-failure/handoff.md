# Handoff: vinto/sentry-7817278407-original-failure (accepted 2026-12-07)

## State now
- The original web failure is dropped: no Sentry event shows it. The listening covers about 20 days, not 27: the web
  could not report from 2026-11-30 (the DSN's rotation) until the redeploy of 2026-12-07 (notes.md).
- The web symbols pipeline is proven once, in Chrome, against Sentry: issue 7886794613 (VINTO-3H), dist 200971. Both
  halves of the crash name their Kotlin file and line. It needed the source map uploaded under the build's dist.
- Nothing that ships carries the proof crash: it compiles only with `-Pvinto.webProof=true`, and
  `tools/web-proof-check.mjs` runs in both web workflows before an upload.
- Both proof builds are deleted and the local server is stopped. No store build was made.

## Open
- vinto/sentry-stores-reporter-ip: Sentry keeps each reporter's IP. No fix yet. The owner has not said whether it
  goes into the next store builds.
- vinto/sentry-web-groups-by-wasm-glue: the fix is a Sentry stack-trace rule, an account change only the owner makes.
  Not answered yet.
- vinto/wasm-frames-without-lines: Kotlin standard-library frames have a name only. The header of
  tools/wasm-symbols.mjs wrongly says they get lines.
- CI does not run tools/web-proof-check.test.mjs or tools/upload-web-sourcemaps.test.mjs (both pass here).
- master is ahead of origin and the owner pushes. An untracked `.build/` (two build-cache files) is not the task's.

## Next step
Release both stores from this Mac, in a fresh session: read the live store state with vydanne first, and ask the
owner about the IP fix before building.

## The owner's decisions, 2026-12-07
- Release from this Mac, not from CI, once this task is done.
- Look at Sentry now instead of waiting for the drop date (A-1).
- AC-1: the notes say what was found. AC-6: our own frames' lines are enough; library frames stay with their bug.

## Where things are
- evidence/S-8-events.txt (the Sentry read), evidence/S-7d-events.txt (the proof read back), review.md (the findings).
- The proof trigger: composeApp/src/webProofMain/kotlin. How the plan built and served it: plan.md.
