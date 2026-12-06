---
id: vinto/ios-crash-frames-have-no-lines
title: iOS crash reports never use the uploaded dSYMs
created: 2026-12-06
from: kirunak/tasks/ios-crash-frames-have-no-lines/bug.md
---

## Goal
An iOS Release crash shows the Kotlin file and line in Sentry. iOS already reports through sentry-cocoa (landed 2026-11-24 under gulnya/perf-regression-and-field-metrics S-65), so this task proves it: symbols uploaded from the archive, and a deliberate crash from a Release build on a real iPhone read back as readable. [owner 2026-12-06 Q-1]

## Acceptance criteria
- AC-1 One release check fails when any Mach-O slice in an .xcarchive (dwarfdump --uuid) is missing from Sentry with debug information, an executable under the same id included; written test first against recorded Sentry answers. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.1]
- AC-2 Scripts/archive-ios.mjs (Node) runs the xcodebuild archive from VERSIONING.md, uploads the debug files from the finished .xcarchive with sentry-cli, then runs the AC-1 check; VERSIONING.md points to it. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.2]
- AC-3 The post-build "Upload dSYMs to Sentry" phase in iosApp/project.yml is gone, or is a guard a Release build made outside the script cannot pass unnoticed. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.3]
- AC-4 On the next archive the AC-1 check passes and Sentry lists the app's dSYM with debug among its features. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.4]
- AC-5 A Release build on a real iPhone sends one deliberate TableTrouble report and one deliberate uncaught Kotlin exception. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.1]
- AC-6 node ~/sources/gulnya/tools/sentry-readable.mjs reads that iOS build back as readable, the Kotlin file and line in its frames. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.2]
- AC-7 The same events in Sentry carry no user, no device id or name, carry the surface tag and the deal's address, show the Kotlin type and message in the title, and the uncaught exception is one event, not two. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.3]

## Edge cases
- E-1 A simulator sends nothing (isEmulatedDevice). [owner 2026-12-06 Q-1]
- E-2 The Capture build sends nothing. [owner 2026-12-06 Q-1]
- E-3 A crash before Kotlin starts is still reported. [owner 2026-12-06 Q-1]
- E-4 A crash in Swift is still reported. [owner 2026-12-06 Q-1]
- E-5 The surface tag and the deal's address are still carried (AReportSaysWhereItHappenedTest's iOS half). [owner 2026-12-06 Q-1]
- E-6 Offline, a report the SDK queued is sent on the next launch. [owner 2026-12-06 Q-1]

## Out of scope
- O-1 Android, the web and the desktop: iOS only, so the Android half of the change's 5.1 and 5.2 is not this task. [owner 2026-12-06 Q-1]
- O-2 The change's §6 (its record and the owner's IP setting in Sentry): the plan is §4 then §5. [owner 2026-12-06 Q-1]
- O-3 Mach-O images added to the hand-built envelope: that path is deleted, and sentry-cocoa sends its own debug_meta. [owner 2026-12-06 Q-1]

## Decisions
- D-1 The approach is sentry-cocoa (the change report-through-the-sentry-sdk), whose §3 already landed in ec5deed5, 0d88e86c, a151c99a and e91968b0. [owner 2026-12-06 Q-1]
- D-2 Order: the change's 4.1 to 4.4, then 5.1 to 5.3; every Xcode job through the heavy lock. [owner 2026-12-06 Q-1]
- D-3 Running the crash build on a real iPhone is the owner's step, the one no device here can do (simulators send nothing). [owner 2026-12-06 Q-1]

## Aspects
- platforms: in (AC-5, AC-6) [owner 2026-12-06 Q-1]
- themes: n/a: no screen change [owner 2026-12-06 Q-1]
- large-text: n/a: no screen change [owner 2026-12-06 Q-1]
- rtl: n/a: no locale change [owner 2026-12-06 Q-1]
- locales-voice: n/a: no string a player reads changes [owner 2026-12-06 Q-1]
- offline: in (E-6) [owner 2026-12-06 Q-1]
- low-end: n/a: iOS only, and the memory gates are Android's [owner 2026-12-06 Q-1]
- foldables: n/a: no screen change [owner 2026-12-06 Q-1]
- mac: n/a: no screen change [owner 2026-12-06 Q-1]
- large-screens: n/a: no screen change [owner 2026-12-06 Q-1]
- reduce-motion: n/a: no screen change [owner 2026-12-06 Q-1]
- screen-readers: n/a: no screen change [owner 2026-12-06 Q-1]
- purchases: n/a: the plan (§4, §5) touches no purchase [owner 2026-12-06 Q-1]
- data-kept: n/a: the plan (§4, §5) touches no setting or save [owner 2026-12-06 Q-1]
- games-core-pin: n/a: the plan (§4, §5) changes no games-core code [owner 2026-12-06 Q-1]
- music-research: n/a: no music [owner 2026-12-06 Q-1]
- release-gates: in (AC-1, AC-2, AC-3, AC-4) [owner 2026-12-06 Q-1]

## Open questions
