# vinto/ios-crash-frames-have-no-lines S-13: The guard has no documented way round it

You run one step of a task whose file the owner approved and froze. Do this step only, then stop.

## What this step does, quoted from the plan

the `builder` agent, in vinto's main checkout, for review.md's AC-3 row and its AC-2 finding. Test first, seen failing, then the fix, in Node only: (1) no file but Scripts/archive-ios.mjs, iosApp/project.yml and their tests names the guard's token VINTO_SYMBOLS_AFTER_ARCHIVE, so VERSIONING.md no longer prints a raw archive command a person could copy past the guard, and says in words what the script runs; (2) an archive the check refuses, or whose upload failed, does not stay at build/Vinto.xcarchive, where the documented size export (iosApp/ExportOptions-size.plist) would read it: the script moves it aside and says where. `node --test Scripts/` before and after, into evidence/S-13-tests.txt. No Xcode, Gradle or device. Small commits naming the step

## The plan's rules for every step, quoted from the plan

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

## The task's goal, quoted from the frozen file

An iOS Release crash shows the Kotlin file and line in Sentry. iOS already reports through sentry-cocoa (landed 2026-11-24 under gulnya/perf-regression-and-field-metrics S-65), so this task proves it: symbols uploaded from the archive, and a deliberate crash from a Release build on a real iPhone read back as readable. [owner 2026-12-06 Q-1]

## The lines this step covers, quoted from the frozen file

- AC-2 Scripts/archive-ios.mjs (Node) runs the xcodebuild archive from VERSIONING.md, uploads the debug files from the finished .xcarchive with sentry-cli, then runs the AC-1 check; VERSIONING.md points to it. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.2]
- AC-3 The post-build "Upload dSYMs to Sentry" phase in iosApp/project.yml is gone, or is a guard a Release build made outside the script cannot pass unnoticed. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.3]

## Inputs

- task: kirunak/tasks/ios-crash-frames-have-no-lines/task.md
- kirunak/tasks/ios-crash-frames-have-no-lines/plan.md
- kirunak/tasks/ios-crash-frames-have-no-lines/review.md
- VERSIONING.md
- Scripts/archive-ios.mjs
- Scripts/archive-ios.test.mjs
- Scripts/archive-ios-guard.test.mjs
- iosApp/project.yml
- iosApp/ExportOptions-size.plist

## Outputs: write every one

- kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/report.md
- kirunak/tasks/ios-crash-frames-have-no-lines/evidence/S-13-tests.txt

## Rules

- One bounded job: about 100 calls at most. If the step needs more, write `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/needs.json` as
  `{ "unfinished": "<what is left>" }`, write the report, and end your turn: this conversation resumes once with half
  more budget. A step that ends with no needs.json is done, so never end one with work left or with its last heavy
  job failing.
- Read with ranges: find the place with `grep -n` first, then read only the lines you need.
- No heavy job here (a build, a test run, an emulator or a simulator). When the step needs one, write
  `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/needs.json` as
  `{ "heavy": { "what": "<what it is>", "command": ["<program>", "<argument>"], "maxMinutes": <minutes> }, "then": "resume" }`
  and end your turn. The job runs outside this conversation, which then resumes with its result. When you have a
  measured length of the same job (a past run's minutes), add `"expectMinutes": <minutes>`, no more than
  `maxMinutes`; without one, leave it out.
- When you write or change a plan's steps: put each `[heavy]` step after every step that does not take its output
  (`needs:` them), split one stated over the workspace's short line or mark it `resumable: yes` or `long: <why>`, and
  leave store sets to a release's `final: yes` steps, each saying in its title what it makes (`sooner: <why>` only
  when the owner needs one before). `k plan check` names what breaks these.
- A question only the owner can answer: write `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/needs.json` as `{ "owner": "<the question>" }` and end
  your turn.
- No agents.
- Every result is a file under `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/`, or under `kirunak/tasks/ios-crash-frames-have-no-lines/evidence/` named `S-13-<name>` or inside `kirunak/tasks/ios-crash-frames-have-no-lines/evidence/S-13/`: the evidence commit takes only those. The task file is frozen: never edit it.
- Last, write `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-13/report.md`, at most a page: what you did, the files, what is left.
