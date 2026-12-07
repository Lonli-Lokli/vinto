# S-7c Crash the second proof once in Chrome

- The bundle built in S-7b (dist 200971, `composeApp/build/web-proof`) was served from `http://localhost:8765` by a
  plain Node static server and opened once at `/?proof=coroutine` in Google Chrome 158.0.8127.108, headless, through
  playwright-core with channel `chrome` (the Chrome extension was not connected, as in S-6).
- 2026-12-07T13:11:37.926Z the page threw `RuntimeException: Exception while trying to handle coroutine exception`,
  the D-3 shape.
- 2026-12-07T13:11:38.515Z one envelope of 8989 bytes was posted to the vinto project's ingest; Sentry answered 200
  with id `000001a250a19aa58869e9803146e915`. No other request went to Sentry.
- The page closed after 20 s; the server was stopped and `composeApp/build/web-proof` deleted.

The event id is the one S-7d reads back. AC-5 is met again for the second proof; AC-6 waits on S-7d.

Evidence: `evidence/S-7c-chrome.txt` (the key is not in the logged URL, and the envelope's `dsn` field is redacted).
