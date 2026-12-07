# S-10: the Capture build starts no reporter (E-2)

Written by this session. The builder wrote the test and the fix; the session queued the Xcode job and checked the
results itself.

## Commits (master, not pushed)

- dcc114ad: Scripts/capture-sends-no-report.test.mjs, three Node tests over the Swift source and project.yml. Run
  before the fix: 1 of 3 red, because `start()` did not begin with `#if CAPTURE / return / #endif`.
- 07ac930d: `PhoneReports.start()` returns under `#if CAPTURE` before anything else, so no caller can start
  sentry-cocoa in a Capture build. CLAUDE.md says so. After the fix: 3 of 3 green.
- b0dd633b, dab02b1c: found while this step waited, and fixed so S-4 can archive. S-2's `Scripts/archive-ios.mjs`
  set DEVELOPER_DIR to /Applications/Xcode-27.1.app by default. That folder is gone: the Mac keeps only its latest
  Xcode (27.2, at /Applications/Xcode.app, owner 2026-11-02), and no script names an Xcode path. The test went red
  first (b0dd633b, 14 of 15). The script now runs the Xcode that xcode-select names, unless DEVELOPER_DIR says
  otherwise, and VERSIONING.md says the same (dab02b1c). The script and guard tests then passed, 22 of 22.

## The Xcode job (evidence/S-10-xcode.txt)

Run through the heavy lock at 07ac930d, with Xcode 27.2:

- the `iosApp-capture` scheme, Capture configuration, built for the iPhone 18 Pro Max simulator: BUILD SUCCEEDED;
- `iosApp-tests`: 7 tests, 0 failures, TEST SUCCEEDED.

The first three attempts did not run:

- the queued waiter died;
- the script named the missing Xcode 27.1;
- the disk was full.

## What is left

E-2 holds on a real phone only through the code path, because no Capture build is installed on the iPhone in this
task. S-7 reads Sentry for any event from a Capture build, and should find none.
