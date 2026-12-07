# VERSIONING.md — how Vinto versions across platforms

The same rule the rest of the portfolio follows (`game-deduction`, `game-dots`, `asilak` each
carry this file). Two numbers, deliberately decoupled. Don't conflate them.

| | What | Who sets it | Synced across platforms? |
|---|---|---|---|
| **Marketing version** | User-facing release name — `1.0`, `1.1`, `2.0` (semver). | **Human, manually**, at a release. | **No.** iOS can be `1.1` while Android is `1.0`. |
| **Build number** | Machine-monotonic counter that must strictly increase per store. | **Automatic** = `git rev-list --count HEAD` + 100. | Same commit → same number, but each store only needs its own monotonicity. |

> **Why decoupled:** stores gate *uploads* on the build number strictly increasing within a
> marketing version; they don't care that two platforms share a number. The marketing version
> tells the user-facing story and each platform ships on its own cadence. Forcing lockstep would
> mean burning a version on one platform just to match the other. Don't.

## Where each value lives

**Single source of truth for the build number:** `Scripts/build-number.sh` →
`git rev-list --count HEAD` **+ 100** (it fails outside git rather than guessing; `BUILD_NUMBER=<n>`
is the explicit escape hatch). Feeds both platforms.

**Why the +100.** On 2026-09-06 the release work was cherry-picked onto master rather than merged,
so master's history is shorter than the branch builds 384, 402 and 423 were archived from. The plain
count therefore went *backwards* across a release, and Google Play both refuses a versionCode that
does not strictly exceed the last one and reserves permanently every code it has ever been given —
those three can never be freed. The offset is a constant, so a build number is still one subtraction
away from its commit and `vydanne releases` can name it. `androidApp/build.gradle.kts` carries the
same number as `BUILD_NUMBER_OFFSET` for the local build that passes no `-PversionCode`.

**iOS** — set **once at the Xcode project level** (`iosApp/project.yml` → `settings.base`), so
every target inherits it and cannot drift; App Store validation rejects a version/build mismatch
between the app and any embedded content.

- `MARKETING_VERSION` — the human semver (`"1.0"`).
- `CURRENT_PROJECT_VERSION` — the build number; the `"1"` in `project.yml` is only a local
  fallback, overridden on the archive command.
- `iosApp/iosApp/Info.plist` reads both through `$(MARKETING_VERSION)` /
  `$(CURRENT_PROJECT_VERSION)` rather than carrying its own copy.
- `project.yml` is the source: run `xcodegen generate --spec iosApp/project.yml --project iosApp`
  after editing it, and commit the regenerated `.xcodeproj`.

**Android** — `androidApp/build.gradle.kts` → `defaultConfig`. Note `androidApp`, not
`composeApp`: the application module is the one that has a version at all (see its header for why
the two are split).

- `versionName = "1.0"` — manual semver, independent of iOS.
- `versionCode` — `git rev-list --count HEAD` at configuration time, overridable with
  `-PversionCode=<n>`, falling back to `1` in a non-git or exported tree. It goes through
  `providers.exec` because this build runs with the configuration cache on.

## Releasing

**Bump the marketing version** (only when shipping a user-facing release):

- iOS: edit `MARKETING_VERSION` in `iosApp/project.yml`, then re-run `xcodegen`.
- Android: edit `versionName` in `androidApp/build.gradle.kts`.

**Stamp the build number** — always from `Scripts/build-number.sh`, never by hand:

```sh
# iOS — App Store archive (needs a full clone, not a shallow checkout), and only through the
# script: it archives to build/Vinto.xcarchive, uploads the archive's dSYMs to Sentry, asks Sentry
# whether it holds them, and exports only after that check passes. Build 694 shipped without its
# dSYMs in Sentry, so its iOS crashes had no file and no line; the Xcode phase in project.yml now
# refuses a Release archive the script did not start. It runs the Xcode xcode-select names (the Mac
# keeps only the latest; the iPhone Duo hinge, `onHingeChange`, needs the iOS 27.1 SDK or newer)
# unless DEVELOPER_DIR says otherwise. Underneath it runs xcodegen, then an `xcodebuild archive` of the
# iosApp scheme in Release for generic iOS, stamped with Scripts/build-number.sh, then sentry-cli's
# upload and Scripts/check-apple-symbols.mjs; the script's header has the rest. There is no raw command
# here on purpose: a copied one would get past the guard without the upload or the check. An archive the
# check refuses, or whose upload failed, is moved aside from build/Vinto.xcarchive to
# build/Vinto-refused-<time>.xcarchive, so no later export reads it; the script prints where.
node Scripts/archive-ios.mjs --export app-store dist     # npm run ios:export; ios:archive skips the export

# Android — the bundle Play takes:
./gradlew :androidApp:bundleRelease -PversionCode="$(Scripts/build-number.sh)"
```

**Tag per store, `<store>/<version>+<build>`** — `ios/1.4+129`, `play/1.0+99`. The prefix names
the STORE rather than the OS, so an Android build ships to `play`; the two sides stay independent,
which is the point of not forcing them into step. The build number is what makes the tag worth
having: it resolves to exactly one commit, so a crash report or a store binary leads back to the
tree it was archived from.

**Tag only what is serving users** — `READY_FOR_SALE` on the App Store, the `production` track on
Play. A version in review, or one sitting on `alpha`/`internal`, has not shipped, and a tag saying
it has is worse than no tag. Tag it when it goes live.

**Read the facts from the store, never from a changelog**, and tag the commit the BUILD names — not
the one that bumped `MARKETING_VERSION`, which is the intuitive place and the wrong one, because the
archive is cut days later. Three of Niva's tags were once minted that way and were wrong by 9, 3 and
23 commits. `vydanne releases` lists every version with the build attached to it, resolves each to a
commit — asserting `rev-list --count` matches, since `rev-list --reverse | sed -n Np` is ordered
rather than counted and on a merged history the Nth line need not be the Nth commit — and prints the
exact `git tag -a` line for anything shipped and untagged:

```sh
npm run store:releases   # App Store
npm run play:releases    # Google Play
```

Always `git tag -a`: the message carries the state read from the store, and on Play it is the ONLY
record of it. `edits.tracks` returns what a track serves now and there is no endpoint for a
superseded production release, so an untagged one is not recoverable later. Tag as you release.

## The third number: the wire

Beside the marketing version and the build number there is `PROTOCOL_VERSION` in
`shared/protocol`, which is neither. It says what a build can *say and read* on the wire, and
it moves only when that changes (`docs/kotlin/PROTOCOL.md`, "Compatibility rule"). Two builds
with different build numbers usually speak the same protocol; when they do not, the room's
floor (`MIN_PROTOCOL`) decides who is seated and who is sent to the store — which is why a
protocol bump is a coupled release of the room and both apps (DEPLOYMENT.md §9).

## Invariants (don't break)

- **Builds are published from `master` and nowhere else.** This is the invariant the others
  rest on, and it is enforced: `tools/check-release-branch.mjs` runs ahead of `store:prerelease`,
  `play:internal` and `play:closed`, and refuses unless `HEAD` is an ancestor of (or equal to)
  `master`. A commit count only means something along the history that survives — publish from a
  branch, then squash it onto master, and the number counts commits that no longer exist while
  Play keeps the versionCode forever. That is exactly how 384, 402 and 423 were spent and how
  master came to need the +100. `ALLOW_OFF_MASTER=1` overrides one run, in the command line where
  it can be read.
- **The build number strictly increases** per marketing version, per store.
  `git rev-list --count` plus a constant guarantees it — as long as the checkout is a full clone. A shallow CI
  checkout counts only the commits it fetched, which is not monotonic; use `fetch-depth: 0` or
  pass `-PversionCode` explicitly.
- **No per-target version overrides on iOS.** One project-level source, or things drift and Apple
  rejects the upload.
- **The marketing version is a human decision**, never auto-derived. The build number is never
  hand-edited.

> Vinto's first store release is `1.0` on both platforms. `androidApp` previously declared
> `versionCode = 1` and `versionName = "0.1.0"`, neither of which was ever uploaded anywhere, so
> there is no monotonicity to preserve across the change — the first Play upload is the commit
> count, which is far above 1.
