# Handoff: vinto/ios-crash-frames-have-no-lines (accepted 2026-12-07)

## State now
- An iOS store archive is made only by `npm run ios:archive` (`Scripts/archive-ios.mjs`): it archives with
  `VINTO_SYMBOLS_AFTER_ARCHIVE=1`, uploads the dSYMs from the finished .xcarchive with sentry-cli, runs
  `Scripts/check-apple-symbols.mjs` (a checked copy of gulnya's check), and exports (`npm run ios:export`) only
  after the check passed. A refused archive is moved to `build/Vinto-refused-<time>.xcarchive`. A Release archive
  made any other way fails on the guard phase in `iosApp/project.yml`. 51 Node tests (`node --test Scripts/*.test.mjs`).
- Proven on the owner's iPhone with proof build 1.5 (900): TableTrouble, an uncaught Kotlin exception and a Swift
  trap reached Sentry, read back readable with Kotlin file and line (`evidence/S-7-*.txt`). Build 899 sent nothing
  (the dead DSN key, fixed by bug vinto/sentry-dsn-key-gone).
- The Capture build never starts sentry-cocoa (`PhoneReports.start()` returns under `#if CAPTURE`).
- The proof branch, worktree and builds are gone; the iPhone runs a store build again (owner, 2026-12-07).

## Open
- E-6 (an offline report sent on the next launch) never tried on a device: the owner skipped it (2026-12-07) and
  accepted with "Checked on device" open.
- gulnya bug `gulnya/symbols-rule-refuses-own-copy` (gulnya 42671680, Quad Damage yes): gulnya's
  `tools/apple-symbols-rule.mjs` refuses Vinto, so Vinto's next games-core bump is refused until it merges. Once it
  does, Vinto takes gulnya's guard text word for word: rename the token to `APPLE_SYMBOLS_AFTER_ARCHIVE` in
  `iosApp/project.yml`, the generated project and `Scripts/archive-ios.mjs` with its guard test (a vinto bug then).
- Nothing pushed: vinto master and gulnya master are ahead of origin.
- Sentry adds a coarse `user.geo` from the sender's IP to every event; turning that off is the owner's Sentry
  setting (O-2).

## Decisions
- Vinto's build reads nothing outside its repo, gulnya included (owner, 2026-12-07: "Vinto should not read another
  private repo").
- Only an archive must carry its dSYMs (owner, 2026-12-06, "Archives only").
- Vinto's DSN stays out of git (owner, 2026-12-07); `local.properties` / `VINTO_SENTRY_DSN`.
- Never uninstall Vinto from the owner's iPhone; install over it (owner, 2026-12-07).

## Where things are
- Review: `review.md` (S-14, verdict needs owner (E-6)); evidence under `evidence/`.
- Proof commits, deleted with their branch: 7c4ca740 (triggers), 23023dce (DSN fix on top).
- Sentry: org echo-xl, project vinto; build 900 events in release vinto@1.5, dist 900.
