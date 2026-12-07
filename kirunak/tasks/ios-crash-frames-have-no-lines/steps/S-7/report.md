# S-7 Read back from Sentry

Run by the task's session, GET only, 2026-12-07 08:14 to 08:17Z. No key and no token is in any file here.

## What was read

- `node ~/sources/gulnya/tools/sentry-readable.mjs vinto` (evidence/S-7-readable.txt): the newest cocoa build is
  vinto@1.5, dist 900, the proof build, and it reads as readable.
- The project's events from 06:00Z to now: four, all from the proof build on the iPhone (iPhone19,2, not a
  simulator). Each read in full from the API; what each criterion needs is in evidence/S-7-events.txt.

## Result

| | Read | |
|---|---|---|
| AC-6 | Kotlin file and line in the frames: Failures.kt:174 and :183, ProofTriggers.kt:24 (trouble); ProofTriggers.kt:38 and :23 (uncaught); all symbolicated against the uploaded dSYM | met |
| AC-7 | no user fields, no device name or id; surface=SOLO; deal {gameId, round 1, turn 1}; Kotlin type and message in both titles; one event for the uncaught exception | met |
| E-1 | no event at all from 07:57Z to 08:16Z, though the simulator crashed at 08:13:05Z | met |
| E-3, E-4 | Proof.trapInSwift: EXC_BREAKPOINT, iOSApp.init iOSApp.swift:108 then iOSApp.swift:86, before Kotlin | met |
| E-5 | as AC-7 | met |
| E-6 | both fatal events sent by the next launch | met |

No criterion failed, so no step was added.

## For the review and the owner

- **Sentry adds a city to every event.** The app sends no user, and `ip_address` is null, but each event's user
  carries `geo` (country, region, city) that Sentry works out from the address the report came from. That is the
  project's IP setting in Sentry, which O-2 leaves out of this task. It is named here so the owner can decide it.
- **The WatchdogTermination is the proof's relaunch.** Its breadcrumbs are the `trouble` run's (07:54:10 to
  07:54:11), and the `uncaught` launch at 07:54:35 used `--terminate-existing`, killing that run in the foreground.
  sentry-cocoa reads that as a watchdog termination. It corrects S-12's guess, which named S-6's terminate or the
  install. A watchdog report from a real player is still worth reading; this one is not the app's.
- The last proof run was also terminated, so this install's next launch may send one more WatchdogTermination.
  S-9 replaces the install with the App Store build, whose DSN key b72a Sentry no longer accepts, so nothing
  more should arrive from it.
