---
task: vinto/sentry-7817278407-original-failure
reviewed: 2026-12-07
head: 00f9460a
base: 127a9a18
session: 63b84afe-6747-4bc1-b12a-450ed46881b0
---

| id | verdict | evidence |
| --- | --- | --- |
| AC-1 | needs owner | The read is in evidence/S-8-events.txt: the issue and all 7 vinto events from 2026-11-10 to 2026-12-07T12:57Z. This review may not open notes.md. Check that kirunak/tasks/sentry-7817278407-original-failure/notes.md says what was found. |
| AC-2 | met | measure evidence/S-8-events.txt: sections 2 to 4 list no event from a shipped web build since 2026-11-10, so there was no failure to fix |
| AC-3 | met | measure evidence/S-8-events.txt: no such event by 2026-12-07; the drop and its dates are recorded under Findings, AC-3 |
| AC-4 | met | test aHandlerThatThrowsSendsOneReportCarryingBothFailures (composeApp/src/jvmTest/kotlin/game/vinto/app/ACoroutineWhoseHandlerThrowsIsReportedWholeTest.kt:67); red in evidence/S-2-red.txt lines 466-467 (0 reports, 1 expected) |
| AC-5 | met | measure evidence/S-7c-chrome.txt: the build of dist 200971, on localhost:8765 in Google Chrome 158, sent one envelope, answered 200; evidence/S-7d-events.txt section 3 reads that event from Sentry |
| AC-6 | needs owner | evidence/S-7d-events.txt sections 1, 4 and 5. The tool's judge() finds nothing wrong, and the app's own wasm frame in each half has its line (WebProof.kt:71, WebProof.kt:57). Kotlin's standard-library wasm frames in both halves have no file or line. Say whether that is enough; see Findings, AC-6. |
| AC-7 | met | measure evidence/S-7d-events.txt: section 6 lists the debug file (symtab, debug) and its source bundle (sources) under build id db27a789, which evidence/S-7b-proof-build.txt shows tools/wasm-symbols.mjs wrote |
| AC-8 | met | test eachPublisherSearchesItsDistForTheTriggerBeforeAnythingLeaves (composeApp/src/jvmTest/kotlin/game/vinto/app/TheWebProofNeverShipsTest.kt:61); the check it requires is tools/web-proof-check.mjs, which found the marker in the real proof wasm (evidence/S-7b-proof-build.txt) and not in a shipping build (evidence/S-4-green.txt line 311) |
| E-1 | met | measure evidence/S-8-events.txt: section 2 lists every vinto issue in the window whatever its title, and section 3 sorts each one; none is from a shipped web build |
| E-2 | met | measure evidence/S-7d-events.txt: section 2 has dist 200971 on this event alone (the first proof has 100957, the shipped iOS 1.5 events 900) |

## Findings
- AC-3: The original failure behind Sentry 7817278407 is dropped. Dates read: 2026-11-10 to 2026-12-07 (12:57Z), on 2026-12-07. No event from a shipped web build in that window, under any title. Sentry no longer holds the issue's two events of 2026-10-28.
- AC-3: The silence is weaker than 27 days. evidence/S-8-events.txt section 5 says the live site carried a removed Sentry key from 2026-11-30 until the redeploy of 2026-12-07, so a web crash in that week could not have arrived. About 20 days were really listened to. The criterion is met as written; the owner should know this before accepting the drop.
- AC-4: The kept test runs the trigger on the desktop, through the shared reporter but the JVM's own handler and stack. The browser's half (the relayed error and its wasm stack) is held by an older test, AFailureIsNotHiddenByItsReportTest.theBrowsersCoroutineReportNamesBothFailures. composeApp has no wasmJs tests, and the Chrome proof joins the two. Not rerun here (no heavy job); read, with the result file of 2026-12-07T12:32Z showing it passed.
- AC-5: Two proof events reached Sentry, one per proof build. The first (dist 100957) came back unreadable because the source map was uploaded with no dist; tools/upload-web-sourcemaps.mjs was fixed and the second (dist 200971) is the one judged. Their issues, 7886759466 and 7886794613, were last read before this review; 7886794613 was still unresolved in evidence/S-7d-events.txt.
- AC-6: Run as a command, sentry-readable.mjs skips the proof event, since it judges only production builds; the verdict comes from calling its judge() on the event. For a web event judge() looks only at Sentry's own errors (none here), so the file and line rest on the frames listed in evidence/S-7d-events.txt section 5.
- AC-6: Of the wasm frames, 3 of 8 in the handler's half and 2 of 10 in the job's half carry a file and line. The rest are all kotlin.* standard-library frames (exception constructors, coroutine start), symbolicated by name only. Where each half threw is readable. The header of tools/wasm-symbols.mjs says standard-library frames get a file and line; on this event they do not.
- AC-7: wasm-symbols.mjs writes the debug file; the upload itself is done by tools/upload-web-sourcemaps.mjs, the same two steps deploy-web.yml runs.
- AC-8: CI runs the Kotlin test but not tools/web-proof-check.test.mjs or tools/upload-web-sourcemaps.test.mjs; both passed here at head (19 tests).

verdict: needs owner (AC-1, AC-6)
