# Vinto Project - Claude Code Guide

  ## The repository is a Kotlin Multiplatform build

  **Read this before running anything.** The Gradle build is the repository root: `./gradlew`
  at the top level, `shared/*`, `composeApp/`, `androidApp/`, `worker/`, `iosApp/`. It is the
  build that ships the game — Android, iOS, Compose web, and the Cloudflare Worker that hosts
  a room.

  A Next.js client came first. It is **deleted**: it stopped shipping long ago, its CI went
  before it, and the last thing it was for — regenerating the parity corpus — is now a
  deliberate non-goal (`fixtures/recordings/README.md`).

  At the root beside the build: `fixtures/` (the frozen corpus and the PRNG vectors), `docs/`,
  `openspec/`.

  ## Quick Reference
  See @README.md for project overview and architecture
  See @docs/kotlin/ARCHITECTURE.md for the shape of the system: the invariants and why
  See @docs/kotlin/README.md for the Kotlin workspace: setup, module map, commands, state —
  its §0 says which companion file holds every other section (`CI.md`, `GATES.md`,
  `HOSTING.md`, `ROOM.md`, `UI.md`, `WORDS.md`, `RELIABILITY.md`, `TRAPS.md`, all in
  `docs/kotlin/`; the traps live in `TRAPS.md`)
  See @docs/game-engine/README.md for game engine documentation
  See @docs/game-engine/VINTO_RULES.md for complete game rules
  See @docs/game-engine/SCENARIOS.md for worked examples and edge cases

  ## Project Overview
  **This is an unofficial client for somebody else's game.** VINTO is a card game designed
  and published by other people; the official game is at <https://vinto.game>, and nothing
  here is affiliated with or endorsed by them. Every client says so on its first screen and
  links there (`HomeScreen.kt`, `Pages.OFFICIAL`, held by `AttributionTest`) — treat that
  line, and the two rows in Settings under About, as load-bearing rather than decoration.

  A strategic multiplayer card game. The rules live **once**, in Kotlin, as a pure reducer.
  They used to live twice; what survives that is a frozen replay corpus carrying the state
  hashes the other implementation computed.

  **Technology Stack:**
  - Language: Kotlin 2.4, Kotlin Multiplatform
  - UI: Compose Multiplatform 1.12 (Android, iOS, wasmJs)
  - Game Engine: Pure reducer (`GameEngine.reduce`), deterministic, seeded PRNG
  - Server: Cloudflare Worker + Durable Object per room (Kotlin/JS)
  - AI: Monte Carlo Tree Search (MCTS)
  - Build: Gradle 9.7, JDK 17 (every module sets `jvmTarget = 17`; a newer JDK breaks it)
  - Static analysis: detekt 2, all rules, `failOnSeverity = Info`

  ## Repository Structure

  shared/
    shapes/          # Card, Rank, GameState, GameAction, canonical JSON, SHA-256, Prng
    engine/          # GameEngine.reduce, ActionValidator, case handlers, replay
    bot/             # MCTS decision service, coalition planner, BotRunner
    client/          # GameSession: LocalGameSession and RemoteGameSession
    protocol/        # The wire, declared once (see docs/kotlin/PROTOCOL.md)
    room/            # Room and registry cores, testable off the Worker
  composeApp/        # Compose Multiplatform UI — one commonMain for all three clients.
                     # A KMP *library*: it has no assembleDebug (AGP 9 will not let the
                     # application plugin share a module with KMP)
  androidApp/        # The Android *application*: manifest, MainActivity, icons, signing.
                     # `:androidApp:assembleDebug` is the APK
  worker/            # Cloudflare Worker + Durable Object; JS shim in worker/cloudflare/
  iosApp/            # Xcode project embedding composeApp's framework (macOS only)
  build-logic/       # Convention plugins
  config/detekt/     # Ruleset and the per-module baselines
  tools/             # Generators and checks (Node); the mark in tools/brand/
  brand/             # The icon master SVG, the four seat-portrait masters, znachok's output
  Scripts/           # build-number.sh — the one source of the build number for both stores
  keystore/          # The Play upload key. Gitignored, and on ONE machine — back it up
  fastlane/metadata/ # The store listings, per locale, pushed by vydanne
  fixtures/          # The frozen corpus: 50 recordings + PRNG vectors

  ## Development Commands

  **Kotlin — from the repository root:**
  ```bash
  ./gradlew :shared:engine:jvmTest        # the parity gate for one module
  ./gradlew detekt                        # static analysis, every module
  ./gradlew :androidApp:assembleDebug     # Android APK — `androidApp`, not `composeApp`
  ./gradlew :composeApp:jvmTest           # Compose UI suites, headless
  ./gradlew :composeApp:run               # the desktop window — fastest look at a UI change
  ./gradlew :worker:jsProductionExecutableCompileSync   # the Worker bundle
  ./gradlew :shared:bot:jvmTest -Pgames.suite=deep --tests '*TournamentDeepTest*' -Ptournament   # bot strength
  ./gradlew detekt -PdetektFix            # let ktlint FIX the formatting it would report
  ```

  **Releasing** — never hand-edit a version; VERSIONING.md says which number is which:
  ```bash
  ./gradlew :androidApp:bundleRelease -PversionCode="$(Scripts/build-number.sh)"   # the .aab Play takes
  xcodegen generate --spec iosApp/project.yml --project iosApp   # after editing project.yml
  node tools/check-translations.mjs       # every locale against the English source
  node ../znachok/bin/znachok.mjs --config znachok.config.mjs    # app icons from brand/vinto-icon.svg
  node /path/to/vydanne/bin/vydanne.mjs preflight                # what the stores are still missing
  ```

  Full command list, including iOS and the Worker gates: `docs/kotlin/README.md` §4.

  ## The capture build: the only build with the store scenes

  App Store guideline 2.5.19 is about what sits in a binary, so no store build and no debug build holds
  the store screenshots' scenes or the handle that opens them (owner, 2026-10-18). They live in `composeApp/src/captureMain` (package
  `game.vinto.app.capture`: `MarketingScene`, `Staged`, and `CAPTURE_ID`, the id every app's capture
  build shares, which is also the handle key) and compile into three
  places only: the desktop (`jvmMain`, whose window and tests ship nowhere), Android's `capture` build
  type (`androidApp/src/capture`: `CaptureActivity` and its manifest, with the scenes as a source
  directory, since `composeApp` is a single-variant library), and iOS's Capture configuration
  (`composeApp/src/captureIos`: `CaptureViewController`, which Swift opens under `#if CAPTURE`; scheme
  `iosApp-capture`). Never the web. `commonMain` keeps only the neutral `FirstScreen` `App` opens on.

  The capture build installs as `app.kupalinka.vinto.capture`, is optimised like release, sends no
  crash report (`BuildConfig.CRASH_REPORTS`; `CaptureViewController` installs none, and Swift's
  `PhoneReports.start()` returns under `#if CAPTURE`, before sentry-cocoa starts) and asks no store
  (`BuildConfig.STORE`; StoreKit is never attached). The rule, in full: capture code lives only in the
  capture build, and the id `kupalinka-capture-a47d267ea8c1795fbb7df224` is the one every capture file carries.
  `Scripts/capture-check.mjs` (a copy of the portfolio's check, with `Scripts/android-archive.mjs`; its header
  names the portfolio commit it matches, and Vinto's build reads nothing outside this repo) runs after every APK and AAB the
  app packages and after the iOS app in every configuration, inside the step that builds it: a store or debug
  build holding the id fails, a capture build without it fails, and a build that cannot find or run the check
  (the copy missing, no Node) fails. No flag turns it off. The capture build never sends a report and never
  talks to a store.

  ```bash
  npm run capture-android        # installs the capture build, zdymak opens CaptureActivity per scene
  npm run capture-ios            # zdymak builds iosApp-capture (Capture) and launches each scene
  npm run capture-headless       # the same scenes on the desktop, no device
  ```

  The XCUITests open each screen through the handle, so they run on `-scheme iosApp-capture`.

  ## Tooling is Kotlin or Node — never Python

  Anything written for this repository is Kotlin or Node.js. This is a portfolio-wide rule, not a
  preference about this one game, and it applies to generators and checks as much as to shipped
  code: `tools/svg-to-drawable.mjs`, `tools/check-translations.mjs` and `Scripts/build-number.sh`
  are the shape to copy.

  Four Python generators predate the rule and still work — `make-card-faces.py`,
  `make-launcher-icons.py`, `make-sfx.py`, `make-web-icons.py`. Nothing runs them automatically
  and their output is committed, so they are inert until somebody edits the art. **Do not add a
  fifth**, and port one when you next need to change it.

  ## Art is SVG, and drawables are generated from it

  The deck is `card_*.xml` — Android vector drawables, which Compose Multiplatform reads on every
  target. New art follows: author an SVG master under `brand/`, then
  `node tools/svg-to-drawable.mjs <master.svg…> --out composeApp/src/commonMain/composeResources/drawable`.
  Commit both halves. The converter refuses anything it has no mapping for rather than dropping
  it silently, so a master that needs groups or gradients is a deliberate change to the converter.

  A PNG is the exception, not the default — the four seat portraits were 780 KB of PNG and are
  3.5 KB of XML.

  Coding Conventions

  Kotlin:
  - `data class` / `sealed interface` for state and actions; exhaustive `when` with no `else`,
    so a new case is a compile error rather than a screen that says nothing
  - Pure functions in the engine; no platform APIs in shared modules
  - Comments explain **decisions**, not signatures
  - Test names are sentences (`theWholeFinalRoundIsHandedToTheTable`) — backticked names with
    spaces are JVM-only and much of the suite is `commonTest`

  State Management:
  - `GameState` is immutable and authoritative — the single source of truth
  - A screen only ever sees a redacted `PlayerView`; never duplicate game state in UI state
  - Compose state holds presentation only: modals, highlights, the animation queue

  Game Engine:
  - All game logic is pure — no side effects, no async, no clock, no ambient randomness
  - Actions are serialisable; every one goes through `ActionValidator` before `reduce`, and
    bots take that same path rather than applying moves directly
  - Randomness comes from `GameState.rngState` alone
  - Purity is what lets the same code be the authority in a Durable Object and the simulator
    inside MCTS. Performance matters here: MCTS runs the reducer thousands of times a turn

  Static analysis:
  - detekt runs with every rule the tool ships. Where this project disagrees with a rule, the
    disagreement is written beside it in `config/detekt/detekt.yml` — argue there rather than
    adding a `@Suppress`
  - One baseline per module; fix an entry and delete its line, never regenerate to go green

  Git Workflow

  Main Branch: master
  Kotlin work: `kotlin` (the Kotlin Multiplatform migration; not yet merged to master)

  **Branch Naming for Issues:**
  - Pattern: `issue-{ISSUE_NUMBER}`
  - Example: Issue #10 → branch `issue-10`
  - Do NOT append timestamps or prefixes
  - Reuse existing issue branch if it exists

  **Invoking Claude Code (GitHub App):** comment on the issue with
  `@claude-code please work on this issue using branch issue-{ISSUE_NUMBER}`

  Pre-commit Hooks:
  Uses lefthook for git hooks

  Fixing a reported bug

  **Reproduce it with a failing test first, then fix it — whenever the bug can be reached by
  a test at all.** The order is the rule: the test is written against the report, watched go
  red on the code as it stands, and only then is the code changed until it goes green. A test
  written after the fix proves the fix compiles; one written before it proves the bug was
  understood. Pick the lowest layer that exhibits it — the engine for a rules fault, the
  client model for a prompt or a log line, the Compose suite for what the screen draws — and
  name the test for the report rather than for the code. The rare bug no test can reach (a
  phone's own keyboard, a store listing) is fixed with a note saying why not.

  Common Tasks

  Adding a New Game Action — **one engine, and a corpus that is not regenerated**:
  1. Add the type to `shared/shapes/.../GameAction.kt`
  2. Add a handler under `shared/engine/src/commonMain/.../cases/`, wired into
     `GameEngine.reduce`
  3. Teach `ActionValidator` when it is legal — **including who may send it**; that check is
     the whole anti-cheat boundary
  4. Dispatch it from the UI

  If the change moves any recorded state, `CorpusReplayTest` goes red. The corpus is almost
  certainly the thing that was right: it carries hashes a second implementation computed, and it
  is **frozen** — `CorpusIsFrozenTest` fails if a recording changes, and
  `fixtures/recordings/README.md` says what to do instead of rewriting it. Three times it has
  not been right, all on the record there and all because the two engines shared the defect the
  corpus records: the seen-cards channel (2026-09-07), the tails of six games whose Vinto call
  ate a queued toss-in (2026-09-15, four of them again 2026-09-20), and the tail of one where a
  King's won card ate the next (2026-12-07).

  Dependencies of Note

  Kotlin (see gradle/libs.versions.toml for the pinned versions):
  - kotlinx-serialization: the wire format and the recording format
  - kotlinx-coroutines: GameSession, the bot queue, the room's pacing
  - Compose Multiplatform: the UI, one commonMain for Android, iOS and web

  AI:
  - Custom MCTS in `shared/bot/`, verified by rule-following rather than decision parity

  Testing

  kotlin.test + coroutines-test, run through Gradle. The engine is pure, so its tests are
  ordinary unit tests. The parity gate is `:shared:engine:jvmTest`, which replays every
  recording in `fixtures/recordings/`.

  Error Handling

  Client-Side:
  - `Crashes` (`composeApp/.../crash/`) installs a process-level handler **before the first
    composition** on all four targets, and posts a hand-built Sentry envelope. The crashing
    thread waits for the send, and the envelope is written to the vault first so a report
    survives the process dying
  - Errors that cross the wire are **values, not exceptions**: `RoomAnswer`, `SendOutcome` and
    `RoomTrouble` are sealed, so a call site that forgets a failure is a compile error

  Deployment

  Two `workflow_dispatch` workflows publish, and neither runs on a push — deploying is a
  decision rather than a consequence of merging:

  - `deploy-room.yml` — the room Worker at `vinto-room.kupalinka.app` (live and open)
  - `deploy-web.yml` — the website Worker at `vinto.kupalinka.app`

  Both claim their hostname from `routes` in their own `wrangler.jsonc`, so there is no
  dashboard step. Android and iOS go through the stores (phase 8, not yet set up). The
  maintainer's runbook is `docs/kotlin/ROOM.md` §6i, and DEPLOYMENT.md is the plain-language
  version.
