---
task: vinto/ios-crash-frames-have-no-lines
blocked-by: []
---

Base: vinto master 976e65aa (2026-12-06), gulnya master as found by S-1. Steps run from the task's session
(`k step start` with the session's id, `k step finish` once the outputs are in); the review under a fresh `uuidgen`
id. A `builder` never runs Xcode, Gradle or a device itself: it returns the exact command, and this session queues it
through `node ~/sources/gulnya/tools/heavy-lock.mjs run --session <session> ...` in the background, one at a time.
Commits are small (the SLAP hook), name `(vinto/ios-crash-frames-have-no-lines S-n)`, and nothing is pushed. A commit
touching Kotlin runs detekt in its hook, so it goes through the heavy lock too.

Reading of the task (this plan's, for the review to judge):
- **§3 landed already** (D-1), so the work is the change's §4 and §5 (D-2). Its tasks.md stays frozen and unticked;
  progress is recorded here, never there.
- **"Written once in gulnya with asilak's" (AC-1).** Asilak already has the check, tested:
  `asilak/Scripts/check-apple-symbols.mjs` (235 lines, last c54c9fa9d) and its `node --test` file with recorded
  fixtures, from its task every-binary-has-its-dsym. S-1 moves it into `gulnya/tools/` as the portfolio's one
  check, project and org from the environment or `~/.sentryclirc` as it already reads them. Vinto takes a copy into
  `Scripts/` whose header names the gulnya commit, as `Scripts/capture-check.mjs` and `Scripts/android-archive.mjs`
  do, because Vinto's build reads nothing outside the repo (CLAUDE.md). Switching asilak to the shared copy is not
  this task: S-1 writes a kirunak draft for it in asilak.
- **The deliberate reports (AC-5) come from a proof build that is never merged.** No trigger for a deliberate crash
  ships in a store binary. The branch `proof/ios-crash-frames` (S-3), cut from master after S-2, adds launch
  arguments that set off each report; its archive goes through `Scripts/archive-ios.mjs` like any release, so its
  dSYMs are uploaded and checked (AC-4 is that archive, S-4). Its build number is the branch's commit count + 100, which
  a later master commit will reach too; the release name is the marketing version, so a real archive of exactly that
  commit count would share the build in Sentry. The report names the number, and the branch is deleted after S-8.
- **The iPhone is this Mac's paired iPhone 18 Pro (00008160-0011381420E14036, `devicectl` shows it available).**
  Installing the proof build replaces the App Store Vinto on it. S-6 asks the owner first, the owner unlocks the
  phone, and this session installs and launches through `xcrun devicectl`. Afterwards the owner reinstalls Vinto
  from the App Store (S-9). Nothing else about the iPhone needs the owner (D-3).
- **Edge cases, where each is proven.** E-1 (a simulator sends nothing) and E-2 (the Capture build sends nothing):
  S-5 runs the proof build's uncaught trigger once on a simulator, and S-7 reads that no event with the simulator's
  device model arrived. E-2 was to hold by the code path alone, and S-2 found it does not: the Kotlin half installs no reporter,
  but Swift's `PhoneReports.start()` runs in every configuration, so a Capture build on a real phone starts
  sentry-cocoa. S-10 (added 2026-12-06) fixes that before the proof branch is cut. E-3 (before Kotlin starts) and E-4 (in Swift): the
  proof build has a Swift trap trigger read in `iOSApp.init` before Kotlin's framework is first called, and S-7 reads
  both events back. E-5: AC-7's surface tag and deal address, on the device. E-6 (offline): a fatal crash is always
  sent on the next launch, so the uncaught exception and the Swift trap, both read back after a relaunch, show a
  queued report being sent; the phone is not put in airplane mode.
- **Sentry writes**: the dSYM uploads of S-4's archive, and the proof build's events. Nothing else is written.

### S-1 The shared Apple symbol check in gulnya [agent, opus, high]
covers: AC-1
inputs: task, plan.md
outputs: steps/S-1/report.md, evidence/S-1-check.txt
what: the `builder` agent, in gulnya's main checkout, reading `~/sources/asilak/Scripts/check-apple-symbols.mjs`, its `.test.mjs` and `Scripts/fixtures/apple-symbols/`, and vinto's `build/Vinto.xcarchive`; committing only its own new files with `git commit -- <paths>` (other sessions have work there). `tools/check-apple-symbols.mjs` and `tools/check-apple-symbols.test.mjs`, from asilak's at c54c9fa9d, with nothing asilak-only left in them (the default project goes; SENTRY_PROJECT or `~/.sentryclirc` names it, and a missing one is a refusal). Test first: the moved test, plus one new case recorded from Vinto (`xcrun dwarfdump --uuid` of every Mach-O and every dSYM in `~/sources/vinto/build/Vinto.xcarchive`, paths relative, and Sentry's GET answers for org `echo-xl` project `vinto`, token stripped), seen failing before the check is moved, then passing. The evidence: the test's pass line and the check's real output (GET only) on `build/Vinto.xcarchive`, whatever it says. Then the k-draft skill writes `asilak/apple-symbols-from-gulnya` (asilak's Scripts to take the gulnya copy). The report gives the gulnya commit(s), the draft's id, and what the real run said

### S-2 Scripts/archive-ios.mjs and the guard [agent, opus, high]
needs: S-1
covers: AC-2, AC-3, E-2
inputs: task, plan.md, steps/S-1/report.md, VERSIONING.md, package.json, iosApp/project.yml, iosApp/ExportOptions.plist, Scripts/capture-check.mjs
outputs: steps/S-2/report.md, evidence/S-2-tests.txt
what: the `builder` agent, in vinto's main checkout, with asilak's `Scripts/apple-symbols.sh` and `apple-symbols.test.mjs` as the pattern. `Scripts/check-apple-symbols.mjs` and its test copied from S-1's gulnya commit, the header naming it. `Scripts/archive-ios.mjs` (Node), its test written first with a stub `xcodebuild`, `sentry-cli` and check on PATH and seen failing: `xcodebuild archive` exactly as VERSIONING.md gives it (Xcode 27.1, the build number from `Scripts/build-number.sh`, `build/Vinto-<N>.xcarchive`) with `VINTO_SYMBOLS_AFTER_ARCHIVE=1`, then `sentry-cli debug-files upload --include-sources --wait --org echo-xl --project vinto <archive>`, then the check, any failure non-zero and no skip; `--export development <dir>` exports the archive with a development method plist for a device install (S-5), `--export app-store <dir>` with `iosApp/ExportOptions.plist`, both only after the check passes. `npm run ios:archive` calls it; VERSIONING.md points to it. In `iosApp/project.yml` the "Upload dSYMs to Sentry" phase stops uploading and becomes the guard: a Release archive (`ACTION = install`) without `VINTO_SYMBOLS_AFTER_ARCHIVE=1` fails, naming `Scripts/archive-ios.mjs`; Debug, a plain Release build and Capture pass; `xcodegen generate` and the regenerated project committed. `node --test` of both test files into the evidence. The report quotes CaptureViewController's line showing no reporter is installed (E-2), and returns S-4's archive command

### S-3 The proof branch [agent, opus, high]
needs: S-2, S-10
covers: AC-5, E-3, E-4
inputs: task, plan.md, steps/S-2/report.md, iosApp/iosApp/PhoneReports.swift, iosApp/iosApp/KotlinReports.swift, composeApp/src/iosMain/kotlin/game/vinto/app/crash/CrashBridge.kt, composeApp/src/jvmTest/kotlin/game/vinto/app/AReportSaysWhereItHappenedTest.kt
outputs: steps/S-3/report.md
what: the `builder` agent, in a worktree `~/sources/vinto-proof-ios-crash` on the new branch `proof/ios-crash-frames` from master after S-2. One commit, never merged: a launch argument `-vintoProof <which>` read in `iOSApp.init`. `swift-early` traps in Swift before Kotlin's framework is first called (E-3, E-4); `trouble` sends one handled `TableTrouble` report through the real Kotlin reporting path, with a surface and a deal's address set as a game would (AC-5, AC-7, E-5); `uncaught` throws an uncaught Kotlin exception from Kotlin code on the main thread after the first frame (AC-5). The report names each trigger's file and line, the Kotlin type and message each should show, and returns S-4's command for this branch. No test: the branch is a probe, judged by what Sentry reads back

### S-4 Archive the proof build, upload and check its symbols [heavy]
needs: S-3
covers: AC-2, AC-4
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/ios-crash-frames-have-no-lines; mkdir -p $T/evidence; cd ~/sources/vinto-proof-ios-crash && { echo "proof at $(git rev-parse HEAD), build $(Scripts/build-number.sh)"; node Scripts/archive-ios.mjs --export development build/proof-export; } 2>&1 | tee $T/evidence/S-4-archive.txt
what: the proof branch archived through S-2's script, as a release is: the archive, the upload with sources, the check (its lines and summary show the app's dSYM with `debug` among its features, AC-4), then a development export for S-6. A failing check stops before the export
expect-minutes: 25
max-minutes: 50
outputs: evidence/S-4-archive.txt

### S-11 Archive the proof build again, with a live DSN [heavy]
needs: S-6
covers: AC-2, AC-4
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/ios-crash-frames-have-no-lines; cd ~/sources/vinto-proof-ios-crash && { echo "proof at $(git rev-parse HEAD), build $(Scripts/build-number.sh)"; node Scripts/archive-ios.mjs --export development build/proof-export; } 2>&1 | tee $T/evidence/S-11-archive.txt
what: S-6 found the build's DSN names a key Sentry removed (bug vinto/sentry-dsn-key-gone, fix on bug/sentry-dsn-key-gone). The proof branch takes that fix as a cherry-pick (23023dce, build 900), so the archive reads the live key from the proof worktree's gitignored local.properties, and its Release link passes checkReleaseSentryDsn. Archived, uploaded and checked as S-4 was, then exported ad hoc (release-testing) as S-6 did, the iPhone being in that profile
expect-minutes: 25
max-minutes: 50
outputs: evidence/S-11-archive.txt

### S-12 The deliberate reports on the iPhone, with a live key [owner]
needs: S-11
covers: AC-5, E-3, E-4, E-6
inputs: task, plan.md, evidence/S-11-archive.txt, steps/S-6/report.md
outputs: steps/S-12/report.md, evidence/S-12-device.txt
what: S-6 again with build 900: the owner said yes on 2026-12-07 (installed over the top, nothing uninstalled), unlocks the phone, and this session installs and runs the same launches, trouble, uncaught, plain, swift-early, plain

### S-5 A simulator sends nothing [heavy]
needs: S-12
covers: E-1
command: set -o pipefail; T=~/sources/vinto/kirunak/tasks/ios-crash-frames-have-no-lines; S='iPhone 18 Pro Max'; cd ~/sources/vinto-proof-ios-crash && { date -u +%FT%TZ; xcodebuild build -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Release -destination "platform=iOS Simulator,name=$S" -derivedDataPath build/proof-sim && { xcrun simctl boot "$S" || true; } && xcrun simctl install "$S" build/proof-sim/Build/Products/Release-iphonesimulator/Vinto.app && xcrun simctl launch "$S" app.kupalinka.vinto -vintoProof uncaught; sleep 15; xcrun simctl launch "$S" app.kupalinka.vinto; sleep 30; xcrun simctl terminate "$S" app.kupalinka.vinto; xcrun simctl shutdown "$S"; date -u +%FT%TZ; } 2>&1 | tee $T/evidence/S-5-simulator.txt
what: the proof branch's Release build on the simulator, its uncaught trigger launched and then a plain launch that would send a queued report; the two times bracket the window S-7 searches for an event. The app's product name comes from S-3's report if it is not `Vinto.app`
expect-minutes: 15
max-minutes: 30
outputs: evidence/S-5-simulator.txt

### S-6 The deliberate reports on the iPhone [owner]
needs: S-4
covers: AC-5, E-3, E-4, E-6
inputs: task, plan.md, evidence/S-4-archive.txt
outputs: steps/S-6/report.md, evidence/S-6-device.txt
what: this session asks the owner whether it may replace the App Store Vinto on their iPhone with the proof build, and to unlock the phone, and claims the phone through `devices.mjs`. With a yes: `xcrun devicectl device install app` of the exported app from `build/proof-export`, then `xcrun devicectl device process launch` with `-vintoProof trouble`, then `uncaught`, then `swift-early`, each crash followed by a plain launch so the SDK sends it. Each launch's time and outcome go into the evidence. A no stops the task here and the report says so

### S-7 Read back from Sentry [agent, opus, medium]
needs: S-5
covers: AC-6, AC-7, E-1, E-3, E-4, E-5, E-6
inputs: task, plan.md, evidence/S-11-archive.txt, evidence/S-5-simulator.txt, steps/S-12/report.md, evidence/S-12-device.txt
outputs: steps/S-7/report.md, evidence/S-7-readable.txt, evidence/S-7-events.txt
what: run by this session itself (GET only). `node ~/sources/gulnya/tools/sentry-readable.mjs vinto` into evidence/S-7-readable.txt: the cocoa build it judges must be the proof build, and readable. Then each proof event read from Sentry's API: the Kotlin file and line in the frames of `trouble` and `uncaught`, the Swift frame of `swift-early`; no `user`, no device id or name; the surface tag and the deal's address; the Kotlin type and message in the title; exactly one event for the uncaught exception; and no event in S-5's window from a simulator. Each AC and edge case with what was read goes into evidence/S-7-events.txt, a failing one named. A failure is a new step added here, not a fix in this step

### S-8 Review [review]
needs: S-7
covers: all
inputs: task, diff, evidence/
outputs: review.md
what: a fresh Opus session reviews vinto master's commits since 976e65aa, gulnya's S-1 commits, and the proof branch's commit, against the frozen task and this plan, with the step reports and the evidence. It looks for a deliberate trigger reaching master, an archive path that can export without the check passing, a guard a Release archive can pass outside the script, and evidence that does not show what its AC says

### S-9 Put the iPhone and the tree back [owner]
needs: S-14
covers: all
inputs: task, review.md
outputs: steps/S-9/report.md
what: the owner reinstalls Vinto from the App Store on their iPhone. This session removes the worktree `~/sources/vinto-proof-ios-crash` and deletes the branch `proof/ios-crash-frames` (its commit sha kept in the report), `build/proof-export` and `build/proof-sim`

### S-10 The Capture build starts no reporter [agent, opus, high]
needs: S-2
covers: E-2
inputs: task, plan.md, steps/S-2/report.md, iosApp/iosApp/iOSApp.swift, iosApp/iosApp/PhoneReports.swift, iosApp/project.yml
outputs: steps/S-10/report.md, evidence/S-10-tests.txt
what: the `builder` agent, in vinto's main checkout. Test first, seen failing: the strongest check that runs here without a device (a Swift test in a target the Capture configuration builds, if one exists, else a Node test over the Swift source and project.yml that pins it), then the fix: `PhoneReports.start()` starts nothing in a build compiled with `CAPTURE` (inside `start` itself, so no caller can miss it). Any Xcode build or test it needs is returned as an exact command for this session to queue, never run by the agent. Small commits naming the step; the report gives the commits, the test and its red and green runs

### S-13 The guard has no documented way round it [agent, opus, high]
needs: S-8
covers: AC-2, AC-3
inputs: task, plan.md, review.md, VERSIONING.md, Scripts/archive-ios.mjs, Scripts/archive-ios.test.mjs, Scripts/archive-ios-guard.test.mjs, iosApp/project.yml, iosApp/ExportOptions-size.plist
outputs: steps/S-13/report.md, evidence/S-13-tests.txt
what: the `builder` agent, in vinto's main checkout, for review.md's AC-3 row and its AC-2 finding. Test first, seen failing, then the fix, in Node only: (1) no file but Scripts/archive-ios.mjs, iosApp/project.yml and their tests names the guard's token VINTO_SYMBOLS_AFTER_ARCHIVE, so VERSIONING.md no longer prints a raw archive command a person could copy past the guard, and says in words what the script runs; (2) an archive the check refuses, or whose upload failed, does not stay at build/Vinto.xcarchive, where the documented size export (iosApp/ExportOptions-size.plist) would read it: the script moves it aside and says where. `node --test Scripts/` before and after, into evidence/S-13-tests.txt. No Xcode, Gradle or device. Small commits naming the step

### S-14 Review again [review]
needs: S-13
covers: all
inputs: task, diff, evidence/
outputs: review.md
what: a fresh Opus session, as S-8, with S-8's review as the one before it: is AC-3 met now, and does anything S-13 changed break AC-2
