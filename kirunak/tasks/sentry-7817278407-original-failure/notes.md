# Notes: vinto/sentry-7817278407-original-failure

Background from the bug kirunak/bugs/sentry-7817278407-original-failure.md, written 2026-11-01, now kirunak/tasks/sentry-7817278407-original-failure/bug.md, read 2026-12-07. Background only: nothing in a bug is a ruling, and every line is asked again in the intake: first its proposed answers, all in one question, then each open question alone.

## bug.md
Headings:
- Who raised it
- Why
- What was found
- Questions

## Proposed answers, for the intake's first question, every one in its own text
1. After the next web deploy, read this issue's new events, or the issue its failure is now titled under, for the original failure and fix that?
   Proposed: yes; until a new event arrives there is nothing to fix, only the cause to wait for.
2. Use the same events to confirm the web symbols pipeline: wasm frames with a Kotlin file and line, the debug file listed under Debug Files with its sources?
   Proposed: yes; the first deploy with `tools/wasm-symbols.mjs` is the first time the upload runs against the real project.
3. Drop this bug if nothing recurs?
   Proposed: drop it four weeks after the deploy with no new event, since the reporter's own failure is fixed.

## Open questions, each asked alone after it
none

## Read during the intake, 2026-12-07
- Web deploys since the bug was written (deploy-web.yml, success): 2026-11-10, 2026-11-15, 2026-11-24, 2026-12-01; 2026-11-13 failed.
- Sentry 7817278407: count 2, first seen 2026-10-28, vinto@1.5, no event since. Read through the API with the token in ~/.sentryclirc, GET only.
- vinto issues seen from 2026-11-09 to 2026-12-07: four cocoa (the iOS proof build of ios-crash-frames-have-no-lines) and two javascript of 2026-11-30, both `surface=worker`, `server_name=vinto-room` (the room Worker, not the web app). So no web-app event of any kind has arrived since 2026-11-09.
- For the plan: AFailureIsNotHiddenByItsReportTest (commit a63037b) and AWebCrashReadsBackToALineTest (commit 0db0d3f) already cover the reporter and the envelope; AC-4's test must check something they do not, or it will not be seen to fail first.

## Read again at the owner's ask, 2026-12-07 (before the drop date)
- Sentry 7817278407: still count 2, first seen 2026-10-28, no new event.
- vinto issues seen since 2026-11-10: the same six as this morning. Four cocoa from the iOS proof build (dist 900, 2026-12-07) and two javascript from the room Worker (`surface=worker`, `server_name=vinto-room`, 2026-11-30). No event from the web app at all in 27 days.

## The web was blind from 2026-11-30, found 2026-12-07
- The owner asked whether the DSN rotation explained the silence. It does in part. The live site (build id cbcc2899f1221cee0364d1f00ea16002) carried key b72aaadb…, which the project no longer has. The project's only key, 1cd95745…, was created 2026-11-30T09:24. So from about 2026-11-30 Sentry refused every web report.
- From 2026-11-10 to 2026-11-30 the old key was live, and no web-app event arrived in those 20 days. The "no event" reading holds for that window only, not for the 27 days.
- The fix (bug vinto/sentry-dsn-key-gone, merge 4e16d648) takes the DSN from the secret VINTO_SENTRY_DSN. The owner pushed master on 2026-12-07 at d952afba, which started Deploy web (run 47793659376) and Deploy room (run 47793659373). The owner chose both deploys.
- Both runs succeeded. The live site now carries build ee85707c91f5187b3699a2acdf83cd69 (5954f28228fd2c0a5e2a.wasm) with key 1cd95745…, the project's active key, read back from vinto.kupalinka.app on 2026-12-07. From this deploy on, web reports can reach Sentry again.

## Sentry read for the original failure, 2026-12-07 (S-8, AC-1)
- Read 2026-12-07, ending 12:57Z, GET only, project vinto (the org's only one). Facts in evidence/S-8-events.txt.
- 7817278407 (VINTO-38): "BrowserCrash: Uncaught RuntimeException: Exception while trying to handle coroutine exception", culprit importObject.js_code, count 2, first seen 2026-10-28T20:27:33Z, release vinto@1.5. Its two events are past the project's event retention: the issue's events, hashes and tags all come back empty, and lastSeen is null. No release, dist, chain or frame of them can be read any more; what they held is only what bug.md recorded on 2026-11-01.
- Every vinto issue and event from 2026-11-10T00:00Z to 2026-12-07T12:57Z (the same seven by the project's issues, its events, the org's 90-day issues and Discover): four cocoa from the iOS proof build (dist 900, 2026-12-07); two javascript from the room Worker (surface worker, server_name vinto-room, 2026-11-30, "internal error; reference = ..." under wrangler dev's Ratelimit, no coroutine handler); and the S-6 web proof, issue 7886759466 (dist 100957, environment development), left out. No event from a shipped web build, under any title (E-1): none names a coroutine handler's failure and none the failure it was handed.
- Sentry's own stats for the project show no error filtered, rate-limited or invalid in the window; accepted errors only on 2026-11-30 (2, the Worker) and 2026-12-07 (5, the proofs). A report sent with the removed key cannot be tied to the project, so the stats cannot show the blind window.
- So no event shows the original failure. The evidence covers about 20 days with a live web key (2026-11-10 to 2026-11-30) and today after the redeploy, not the 27 days D-1 assumed: from 2026-11-30 until today's redeploy the web could not report.
