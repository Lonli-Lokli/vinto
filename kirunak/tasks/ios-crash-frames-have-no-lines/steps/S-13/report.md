# S-13: The guard has no documented way round it

Review.md's AC-3 row and AC-2 finding, test first in Node only. No Xcode, Gradle or device.

## Commits (vinto master, not pushed)

- `2cc4088b` VERSIONING.md prints no raw archive command carrying the guard's token; a test holds it.
- `4a8c14e5` archive-ios.mjs moves an archive the check refused, or whose upload failed, aside from
  build/Vinto.xcarchive and says where.

## What changed

1. `Scripts/archive-ios-guard.test.mjs` gains "no tracked file but the script, the guard and their tests names the
   guard's token": `git grep -l` over the tree, kirunak/ excluded as history. Allowed: Scripts/archive-ios.mjs, its
   two tests, iosApp/project.yml and iosApp/iosApp.xcodeproj/project.pbxproj (xcodegen's output of project.yml,
   which must carry the guard). Red on VERSIONING.md alone. VERSIONING.md now says in words what the script runs
   (xcodegen, an xcodebuild archive of the iosApp scheme in Release, stamped from build-number.sh, sentry-cli's
   upload, the check) and why no raw command is printed. No other doc named the token.
2. `Scripts/archive-ios.test.mjs` gains three tests (a refused check; a check exiting 0 without the `: passed` line,
   two outputs; a failed upload): nothing left at build/Vinto.xcarchive, a whole archive at
   build/Vinto-refused-<time>.xcarchive, stderr naming that path. All three red before the fix. A fourth holds that a
   pass, with or without export, and a failed export after a passing check move nothing. `Scripts/archive-ios.mjs`
   wraps the upload and the check; on a Failure it renames the archive to `Vinto-refused-<UTC time>.xcarchive`
   (a `-2`, `-3` suffix if taken) and appends the path to the error. Its header, VERSIONING.md and
   iosApp/ExportOptions-size.plist's comment now say the size export reads only an archive that passed
   (`plutil -lint` OK).

## Tests

Baseline 46/46 pass; final 51/51 pass. Red and green runs: evidence/S-13-tests.txt. `node --test Scripts/` with a
directory fails on Node 24 ("Cannot find module"), so the runs are `node --test Scripts/*.test.mjs`.

## Left

Nothing for this step. A real archive through the script would run the rename on a real .xcarchive (a heavy job,
not needed here: the stub archive is a directory tree in the same way).
