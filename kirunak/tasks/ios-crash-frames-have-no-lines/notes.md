# Notes: vinto/ios-crash-frames-have-no-lines

Background from the bug kirunak/bugs/ios-crash-frames-have-no-lines.md, written 2026-11-01, now kirunak/tasks/ios-crash-frames-have-no-lines/bug.md, read 2026-12-06. Background only: nothing in a bug is a ruling, and every line is asked again in the intake: first its proposed answers, all in one question, then each open question alone.

## bug.md
Headings:
- Who raised it
- Why
- What was found
- Questions

## Proposed answers, for the intake's first question, every one in its own text
1. Fix it the way `report-through-the-sentry-sdk` §3–4 already plans, moving iOS onto `sentry-cocoa`, rather than adding Mach-O images to the hand-built envelope?
   Proposed: yes. The SDK sends its own `debug_meta` images and also catches what the Kotlin hook cannot (a signal, a Swift trap); images added to the hand-built envelope would be deleted again by task 3.6.
2. Goal and criteria: an iOS Release crash shows the Kotlin file and line in Sentry?
   Proposed: yes, held by the change's own 5.1–5.2: a deliberate crash from a release build on an iPhone, read back readable with `sentry-readable.mjs`; plus 3.6, the envelope path deleted, and 4.1–4.4, symbols uploaded from the archive.
3. Edge cases?
   Proposed: a simulator sends nothing (`isEmulatedDevice`); the Capture build sends nothing (`CRASH_REPORTS`, no SDK attached); a crash before Kotlin starts; a crash in Swift; the surface tag and the deal's address still carried (`AReportSaysWhereItHappenedTest`'s iOS half).
4. Aspects?
   Proposed: iOS only; no screen, theme or locale changes; offline: a report queued by the SDK is sent on the next launch.
5. Plan?
   Proposed: tasks 3.1–3.6, then 4.1–4.4, then 5.1–5.3 of the change, in order; every Xcode build and simulator test through the machine's heavy lock.

## Open questions, each asked alone after it
none

## The tree on 2026-12-06 (read by the intake)
- already landed: the change's §3, iOS on sentry-cocoa, under gulnya/perf-regression-and-field-metrics S-65: ec5deed5 (project.yml takes sentry-cocoa 9.35.0), 0d88e86c (PhoneReports.swift starts the SDK behind isEmulatedDevice), a151c99a and e91968b0 (CrashBridge D4; the hand-built envelope path deleted, 3.6). The frozen openspec tasks.md still shows 3.1, 3.2 and 3.4 to 3.6 unticked.
- still open in the change: 4.1 to 4.4 (one release check, `Scripts/archive-ios.mjs`, which does not exist yet, the project.yml "Upload dSYMs to Sentry" phase going or becoming a guard, proof on the next archive) and 5.1 to 5.3 (a deliberate crash from a release build on a real iPhone, read back, privacy checks in Sentry).
- `node ~/sources/gulnya/tools/sentry-readable.mjs vinto` on 2026-12-06: exit 0, lists only the javascript project ("readable, 2 issues"); no iOS event from the sentry-cocoa build has reached it yet, so nothing yet proves an iOS frame reads.

- 2026-12-07: with the owner's yes, Vinto 1.5 (694)'s symbols, short in S-1's check, were uploaded from `build/Vinto.xcarchive` with sources (`node ../gulnya/tools/apple-symbols.mjs upload build/Vinto.xcarchive --project vinto --include-sources`): arm64 3f025f28 now holds debug, symtab, unwind and sources in Sentry, and the check passes. The same session uploaded Niva 228 (35b08913) and Vodar 852 (2057f595), both passing. Outside the plan's Sentry writes, which name only S-4's archive and the proof events. [owner 2026-12-07]
