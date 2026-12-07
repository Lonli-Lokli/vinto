# S-3: the proof branch

The builder agent wrote this text. Its subagent could not write the file, so this session saved it, after reading the
commit's diff.

## Branch and commit

- The worktree is `~/sources/vinto-proof-ios-crash`, on the branch `proof/ios-crash-frames`, cut from master 1bdcbe64.
- There is one commit, 7c4ca740. It is never merged and never pushed.
- It was committed with `LEFTHOOK=0`, because it touches Kotlin and the hook would run detekt. detekt runs first in
  S-4's job, through the heavy lock.
- SwiftLint (strict, the repo's config) found 0 violations.
- `node --test` of capture-sends-no-report, archive-ios and archive-ios-guard: 22 pass, 0 fail.
- `local.properties` and `keystore.properties` were copied from the main checkout. Both are ignored.
- The build number on this branch is 899 (799 commits + 100). Master's next commit reaches 899 too. The release
  name is the marketing version, as the plan says.

## The triggers

Launch with `-vintoProof <which>`. iOS puts the value in UserDefaults' argument domain. `Proof.requested` reads it
(`iosApp/iosApp/iOSApp.swift:82`). Without the argument it is nil, and nothing fires.

- **swift-early**: in `iOSApp.init`, at `iOSApp.swift:106-109`. The trap is `fatalError("vinto proof: swift-early")`
  at line 86. Sentry should show a Swift fatal error (EXC_BREAKPOINT) whose message carries
  "vinto proof: swift-early", with frames in `Proof.trapInSwift()` and `iOSApp.init`.
- **trouble**: `composeApp/src/iosMain/kotlin/game/vinto/app/ProofTriggers.kt:24` calls the real
  `reportTrouble(FailureKind.STAGE_STALLED, Surface.SOLO)`, which throws at `Failures.kt:183`. Sentry should show a
  handled error of type `game.vinto.app.TableTrouble` with the message `STAGE_STALLED in SOLO`.
- **uncaught**: `ProofTriggers.kt:38` runs `throw VintoProofCrash("vinto proof: uncaught")`, called from line 23.
  Sentry should show one fatal event of type `game.vinto.app.VintoProofCrash` (a subclass of
  IllegalStateException) with the message `vinto proof: uncaught`.

`trouble` and `uncaught` run on the main thread 5 s after launch, scheduled by Swift with
`DispatchQueue.main.asyncAfter` (`iOSApp.swift:90-94`, called at lines 118-120). That delay is what "after the
first frame" means here. `Crashes.install` runs when the first view is built, also before then.

## The order in iOSApp.init (swift-early)

1. `Proof.requested` is read. This is plain Swift.
2. `PhoneReports.start()` runs. It is the first Kotlin call: it reads `CrashBridge.shared` for the DSN and the
   build, starts sentry-cocoa, and calls `KotlinReports.register()`. Its CAPTURE gate and simulator gate are
   unchanged.
3. `fatalError` traps.

The trap cannot come before every Kotlin call, because `start()` needs `CrashBridge`. It does come before every
other one: before `WarmUpFirstFrame()`, before the first view and `MainViewController()`, and before
`Crashes.install`. Kotlin's own crash handling is not installed when it traps. That shows E-3 and E-4 as far as they
can be shown.

## The surface tag and the deal's address

Both Kotlin triggers first call `atAProofTable()` (`ProofTriggers.kt:31-35`):

- `Where.atTable(projectView(state, firstSeat))`, where `state = initializeGame(20261207)`, as a table does in
  `GameHolder.kt:412`. The deal's address is gameId `vinto-<seeded value>`, round 1, turn 1.
- `Crashes.watching { CrashSurface.SOLO }`, as `App.kt:630` does.

Each report then takes the real path, through `startBridge`, `bridgedReport` and Swift's `KotlinReports`. Swift sets
the `surface` tag and the `deal` context.

## Assumption for S-7 to check

`uncaught` leaves Kotlin through the Swift call, and `runProof` has no `@Throws`. Kotlin/Native treats that as
unhandled: it should run the hook `startBridge` set, then terminate. If Sentry shows no event for `uncaught`, look
here first.

## S-4 and S-6 for this branch

S-4's command is unchanged. The product is still `Vinto.app` with the bundle id `app.kupalinka.vinto`, so S-5 stands.
In S-6, launch `-vintoProof trouble` and keep the app open about 10 s, then `uncaught`, then `swift-early`, each crash
followed by a plain launch so the SDK sends it.
