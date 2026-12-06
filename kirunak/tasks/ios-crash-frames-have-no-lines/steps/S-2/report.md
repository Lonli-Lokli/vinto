# S-2: Scripts/archive-ios.mjs and the guard

The session wrote this from the builder's report, after checking the tests itself (41 pass, 0 fail) and reading the
guard in project.yml.

## Commits (master, not pushed)

3968ca59 fixtures · 3cbd97fb, fa585980 the check's test · 889158b8, 2b0b9dd9 the check (header: gulnya c9a57054) ·
364f9591 archive-ios.mjs and iosApp/ExportOptions-development.plist · 508e2ea1, 430a960a its test · 6626183b
package.json, VERSIONING.md, the ExportOptions.plist comment · 9dfe6036 the guard, its test, project.yml and the
regenerated pbxproj · dcb3e0a6 evidence/S-2-tests.txt (each test file red first, then green).

## What archive-ios.mjs does

It refuses unknown arguments (no skip flag exists), a missing `xcodegen` or `sentry-cli`, and a missing token. Then:
the build number from `Scripts/build-number.sh`; `xcodegen generate`; `xcodebuild archive` as VERSIONING.md gave it
(Xcode 27.1 by default, `CURRENT_PROJECT_VERSION=N`, `$XCODE_SIGNING_ARGS`) with `VINTO_SYMBOLS_AFTER_ARCHIVE=1`
both as a setting and in the environment; `sentry-cli debug-files upload --include-sources --wait --org echo-xl
--project vinto <archive>`; the check, which must exit 0 and print its `passed` summary; and only then an export
when asked (`--export development|app-store <dir>`). The tests prove no export follows a refused check, a check
exiting 0 without the summary, or a failed upload, archive, xcodegen or build number.

The archive stays at `build/Vinto.xcarchive` (not the plan's `Vinto-<N>`), the path ExportOptions-size.plist and
VERSIONING.md already read. `npm run ios:archive` is the script; `npm run ios:export` is
`node Scripts/archive-ios.mjs --export app-store dist`, so no unchecked archive is exported. `EXPORT_OPTIONS` went;
nothing used it. The development export uses method `debugging` (Xcode's current name for development).

## The guard (AC-3)

The phase is now "Release archives only through Scripts/archive-ios.mjs": it fails when `ACTION=install`,
`CONFIGURATION=Release` and `VINTO_SYMBOLS_AFTER_ARCHIVE` is not 1, naming the script; Debug, Capture, a plain
Release build and tests pass, and it never calls sentry-cli. Its test extracts the phase from project.yml and runs
it under `sh`. No other Release archiver of Vinto was found (ios-smoke builds for testing, zdymak builds Capture,
the workflows run no xcodebuild). Whether the real archive sees the variable is first shown in S-4.

## E-2 does not hold by the code path

- Kotlin: `composeApp/src/captureIos/kotlin/game/vinto/app/CaptureViewController.kt:19-28` installs no reporter.
- Swift: `iosApp/iosApp/iOSApp.swift:82` calls `PhoneReports.start()` in every configuration, and
  `PhoneReports.swift:44-58` skips only on a simulator or an empty DSN; every build carries the DSN
  (`composeApp/build.gradle.kts:387, 483`). A Capture build on a real phone would start sentry-cocoa.
- That is a fault in this open task's edge case, so it is fixed here: plan step S-10.

## S-4's command

`node Scripts/archive-ios.mjs --export development build/proof-export` in ~/sources/vinto-proof-ios-crash, as
planned. It writes `build/Vinto.xcarchive` and `build/proof-export` there.
