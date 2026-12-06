# Intake: vinto/ios-crash-frames-have-no-lines

### Q-1 goal
Asked 2026-12-06: The bug's proposals, corrected to the tree on 2026-12-06. Agree to all five, or say which you want asked alone. 1. Approach: iOS reports through sentry-cocoa (the change report-through-the-sentry-sdk), not Mach-O images added to the hand-built envelope. This already landed on 2026-11-24 under gulnya/perf-regression-and-field-metrics S-65 (ec5deed5, 0d88e86c, a151c99a, e91968b0: the SDK starts in PhoneReports.swift, Kotlin reports go through CrashBridge, the envelope path is deleted). So this task is the rest: proving it. 2. Goal: an iOS Release crash shows the Kotlin file and line in Sentry. Held by a deliberate crash from a Release build on a real iPhone (a simulator sends nothing), read back as readable by gulnya's sentry-readable.mjs; and by the symbols uploaded from the archive (the change's 4.1 to 4.4). Today sentry-readable.mjs sees no iOS event at all. 3. Edge cases: a simulator sends nothing (isEmulatedDevice); the Capture build sends nothing; a crash before Kotlin starts; a crash in Swift; the surface tag and the deal's address are still carried (AReportSaysWhereItHappenedTest's iOS half). 4. Aspects: iOS only; no screen, theme or locale change; offline, a report the SDK queued is sent on the next launch. 5. Plan: the change's 4.1 to 4.4 (one release check, Scripts/archive-ios.mjs, the project.yml upload phase gone or a guard, proof on the next archive), then 5.1 to 5.3 (the deliberate crash on your iPhone, read back, the privacy checks in Sentry). Every Xcode job through the heavy lock. The one step only you can do is running the crash build on a real iPhone.

#### Q-1 answer, 2026-12-06
> Agree to all five

Ruling: → Goal, AC-1..AC-4, E-1..E-5, Aspects, plan (proposals 1-5 as asked)

### Q-2 other
Asked 2026-12-06: Anything else you want to mention for this task?

#### Q-2 answer, 2026-12-06
> No

Ruling: nothing more
