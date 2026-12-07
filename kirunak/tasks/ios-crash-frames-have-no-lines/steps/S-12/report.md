# S-12: the deliberate reports on the iPhone, with a live key

## The owner's yes

- "Yes" (2026-12-07) to archiving again and installing once the phone was unlocked; then "Go / Unlocked". The
  condition from S-6 stands: nothing uninstalled. The install upgraded Vinto in place, 1.5 (899) to 1.5 (900).

## The build

- S-11's archive: proof commit 23023dce (the proof triggers 7c4ca740 with the DSN fix of the bug
  vinto/sentry-dsn-key-gone cherry-picked), build 900, symbols uploaded and held (`evidence/S-11-archive.txt`).
- Its binary carries the project's live key (prefix 1cd9) and not the removed one (b72a), read from the archive.
- Exported ad hoc (release-testing), the profile listing this iPhone.

## The launches (UTC, each "Launched application"; `evidence/S-12-device.txt`)

| Trigger | Launched |
|---|---|
| trouble | 07:54:10 |
| uncaught | 07:54:35 |
| plain | 07:54:57 |
| swift-early | 07:55:38 |
| plain | 07:55:50 |

Installed 07:54:09, terminated 07:56:31.

## What Sentry shows (GET only, echo-xl/vinto, events since 07:50Z)

| Event time | Level | Title | Event |
|---|---|---|---|
| 07:54:11 | fatal | WatchdogTermination: The OS watchdog terminated your app, possibly because it overused RAM. | 6514060b… |
| 07:54:16 | error | game.vinto.app.TableTrouble: STAGE_STALLED in SOLO | 552c8b43… |
| 07:54:42 | fatal | game.vinto.app.VintoProofCrash: vinto proof: uncaught | 1c34490b… |
| 07:55:40 | fatal | Proof.trapInSwift | 448070c4… |

All four are release vinto@1.5, dist 900, device iPhone19,2.

- AC-5: the TableTrouble and the uncaught Kotlin exception both arrived. The uncaught one is one event.
- E-3, E-4: the Swift trap in `iOSApp.init` arrived.
- E-6: both fatal events were sent from the next plain launch, after the process died.
- The Kotlin type and message are in both Kotlin titles (part of AC-7). S-7 reads the frames, tags and privacy.

## For S-7: an event nobody triggered

- The WatchdogTermination at 07:54:11 came from the first launch after the install. sentry-cocoa reports a
  watchdog termination when the previous run ended in the foreground with no crash it saw. That previous run was
  S-6's last plain launch, ended by `devicectl device process terminate` at 07:13:19, or the install replacing the
  app. Neither is the OS watchdog. S-7 reads the event and says whether it is this kill. If so, it is a false alarm
  this proof's way of stopping the app makes, not a fault in the app.
