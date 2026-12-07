# S-6 Crash the proof once in Chrome

Done 2026-12-07. One run, one crash, one envelope, accepted by Sentry.

| | |
| --- | --- |
| Page | `http://localhost:8765/?proof=coroutine`, the S-5 proof bundle served by a scratchpad Node server |
| Browser | Google Chrome 158.0.8127.108 on this Mac, headless, driven by playwright-core |
| Crash | 2026-12-07T12:50:19Z: `pageerror: RuntimeException: Exception while trying to handle coroutine exception` (kotlinx.coroutines' wrapper for a handler that threw) |
| Envelope | POST to the vinto project's ingest at 12:50:20.76Z, 8,988 bytes, event id `000001a2508e1737885dda27ca080c07`, `sent_at` 12:50:19.063Z |
| Answer | 200 `{"id":"000001a2508e1737885dda27ca080c07"}` at 12:50:21.86Z |
| Dist | 100957 |
| Build id | 3651dbd1f0bbcfab4de64b8ce408950f (debug file uploaded in S-5) |
| Release | vinto@1.5 (source map debug id f612f865-48fe-59e9-bf6e-1bd9ac052ccf) |
| Proof commit | 31859e27 |

One deviation from the plan: the Chrome browser tools could not connect (the extension was not running), so the page
was opened in the same installed Chrome through playwright-core instead. That still meets AC-5 (served on this Mac,
run in Chrome, the event reached Sentry). The script and the server lived in the scratchpad only, so nothing
repeatable is kept in the repository (O-1).

Only one envelope was sent, so the report holds both halves in one event, or S-7 will show otherwise. Two WebGL
warnings come from headless Chrome's renderer and are not the app's.

After the run the server was stopped and `composeApp/build/web-proof` deleted.

For S-7: read event `000001a2508e1737885dda27ca080c07` (dist 100957, environment not production, since the page
was on localhost).
