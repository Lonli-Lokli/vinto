# When the app fails: crashes, errors as values, and reports that reached nobody

The crash reporter that was installed too late to catch a startup crash, the network failures
that reached players as JSON parser errors, and the two reasons a reported crash produced
nothing to look at.

Split out of [`README.md`](README.md) — this workspace's index, state and setup — when that
file grew past the size a tool will read in one go. The section numbers are unchanged, so an
older reference of the form `docs/kotlin/README.md §6c` still names the paragraph it meant.

---
## 6m. Crashes, and what a failed network call is allowed to look like

Two things the app claimed to have and did not, both reported from a phone.

### The crash reporter existed and was never installed in time

`installCrashHandler` was called from a `LaunchedEffect` inside a composable inside `App()`.
So the handler came into existence **after the first composition** — and the crash worth having
most is the one that stops the app on the launcher, which happens while the vault is being
opened, the deep link is being read and the resources are being resolved. All of that is before
`App()` draws anything. Nothing failed; there was simply nobody listening.

Worse, `SENTRY_DSN` was `private const val SENTRY_DSN = ""` in source, so **every build there
has ever been** reported nowhere, the ones that shipped included.

Both are fixed and the shape is worth knowing:

- `Crashes` (`composeApp/.../crash/Crashes.kt`) is a process-level object with an idempotent
  `install`, called by each of the four entry points **before** the call that composes —
  `MainActivity.onCreate` before `setContent`, `main()` before `application {}` and
  `ComposeViewport`, `MainViewController()` before `ComposeUIViewController {}`. `App()` still
  calls `install` as a last resort, for a host that embeds it directly, and its real remaining
  job is `Crashes.watching { … }`: *where* the app is, read at the moment of a crash.
- The DSN is a **build input**, generated into `BuildInfo.kt` by `:composeApp:generateBuildInfo`
  from `-Pvinto.sentryDsn=`, else `VINTO_SENTRY_DSN` (CI: the repository secret of that name),
  else the `vinto.sentryDsn` line of the gitignored `local.properties`. It is **never
  committed**. For a while the project's own DSN was the default in the Gradle file; when the
  project's key was replaced on 2026-11-30, after strangers' dev servers had reported into it
  through a committed DSN (the room's VINTO-3A/3B), that copy kept the removed key and every
  client reported nowhere without a sound (kirunak bug vinto/sentry-dsn-key-gone). The owner's
  answer of 2026-12-07 was to keep it out of the repository, and
  `Scripts/no-sentry-dsn-in-source.test.mjs` fails while a real one is tracked.
  **A release without one fails**: `checkReleaseSentryDsn` refuses the Android release build
  type, the iOS Release frameworks and the production web distribution, naming
  `local.properties` and `VINTO_SENTRY_DSN`. Debug, the capture build and the tests build
  without one, and an empty value still switches reporting off.
- **`App()` does not install the reporter**, and that is now load-bearing. It used to, as a
  fallback for "a host that embeds `App()` directly", and the only such host is the test suite:
  with a real DSN that fallback would arm a live reporter inside every Compose test and post a
  CI runner's failures into the project's Sentry.
- The app scope carries `Crashes.handler()`, so a coroutine that fails on it is **reported**
  rather than printed to a console nobody is reading. That is the failure players describe as
  "it just sat there": the app is alive, the room never loads, and no fatal handler will ever
  see it.
- The per-process report budget went from **one** to five distinct failures. One was right while
  the fatal handler was the only caller and wrong the moment background failures started
  arriving too — the first thing to go wrong would have silenced the crash that ended the app.
  Repeats are still deduplicated by type and message, so a retry loop cannot run up a bill.

`CrashInstallTest` reads the four entry points and asserts the *ordering*, which is the only way
to check it: a runtime test composes `App()` and so installs the handler either way, and the
window that matters is the one before a harness has control. It failed on its own first run —
`import androidx.activity.compose.setContent` is a mention of `setContent` above every line of
the body, so a naive search finds it at character zero and every ordering check passes.

**Still not covered**, and recorded rather than done: a genuine native crash on iOS (a signal, a
Swift trap) is what the Sentry SDK would add; `setUnhandledExceptionHook` catches a Kotlin
exception reaching the top and nothing below it. Task 8.2 and `design.md` §A9 carry it.

### A network call that failed said so in a serialization error

All four connectors **discarded the HTTP status**. The room service answers 404 for a code it
never issued, 503 when it is closed, 429 for a room that is full — and every one of those bodies
went straight into a JSON parser, so a player who mistyped a room code was shown *"Unexpected
JSON token at offset 0"*. That is not a cosmetic fault: it is the difference between retyping
the code and deciding the app is broken.

And `RemoteRoom`'s socket loop caught every exception and backed off, for ever. A mistyped code,
a closed service and a phone in a tunnel produced the same screen — "Reaching the room…",
indefinitely — with nothing that could say which, or whether waiting would help.

What replaces it:

| | |
| --- | --- |
| `RoomTrouble` | Six things that can go wrong, in one vocabulary for four transports |
| `RoomServiceException.permanent` | Whether trying again can change the answer |
| `requireOk(status, body)` | Every connector's REST calls go through it, so a status means the same thing everywhere. The service's own words are carried through; an HTML error page is not |
| `RemoteRoom` | A permanent trouble closes the room at once; a room that has **never** answered gives up after three tries. A socket that drops *mid-game* still reconnects for as long as the app is open — the seat is held by its token |
| `LobbyWord.UNREACHABLE`, `LobbyUi.canRetry` | The lobby tells "this room ended" from "we never got there", and offers another go at the second |
| `RemoteRoom.notices` | Now actually read. It carried every lobby refusal the room sent and **nothing consumed it**, so a refused "add a bot" spun a seat for five seconds and then said nothing at all |

Two platforms can name the refusal and two cannot. Android's OkHttp hands the refusing response
to `onFailure` and the JDK wraps it in a `WebSocketHandshakeException`, so a 404 becomes "no such
room"; a **browser deliberately hides** the HTTP response of a failed WebSocket upgrade from the
page, and `NSURLSessionWebSocketTask` reports it through a session delegate this connector does
not have. Giving up after three tries is what turns those two into a sentence rather than a
spinner — a vaguer sentence, and a sentence.

Held by `RoomTroubleTest` (in `commonTest`, so the mapping is identical on all four targets) and
`UnreachableRoomTest`, which drives the real `RemoteRoom` against a refusing connector on virtual
time.

### A stack trace is only as useful as its frames

A crash report is a list of frames, and Sentry does two things with them: it names the issue
after the topmost `in_app` frame, and it folds the rest away. Send it one opaque string per
line and it can do neither — the first real report was titled after `kotlin.Throwable#<init>`,
which is where every crash in this app begins, so two unrelated bugs would have arrived looking
like one issue. `CrashFrame` takes each line apart instead; `CrashFramesTest` pins every shape
against lines copied from real reports rather than invented.

Getting a *name* into those frames is a different job on each target, and the mechanism is not
the same one three times:

| Target | What makes the frames readable | Where |
| --- | --- | --- |
| Android | R8 `mapping.txt`, uploaded by the Sentry Gradle plugin. The event must **name the mapping's uuid** or the upload is ignored — read from `assets/sentry-debug-meta.properties`, not the manifest, since plugin 6.x | `ProguardUuid.android.kt`, `androidApp/build.gradle.kts` |
| iOS | dSYMs, uploaded by a Release-only build phase. Sentry looks up the frame's `instruction_addr` **in the image `debug_meta` names**, and the hand-built envelope names none — so today an iOS frame is its `kfun:` name and no line. `sentry-cocoa` (`report-through-the-sentry-sdk` §3) sends the images | `iosApp/project.yml` |
| Web — wasm, the name | The **WebAssembly name section**, kept in the module itself. `wasm-opt` strips it by default; `binaryenArguments.add("-g")` keeps it, at +432 KB gzipped | `composeApp/build.gradle.kts`, `tools/check-wasm-names.mjs` |
| Web — wasm, the line | A **DWARF debug file** under the module's `build_id`, built from the source map `wasm-opt` keeps, uploaded with the Kotlin sources it names. The event names the module in `debug_meta` | `composeApp/build.gradle.kts`, `tools/wasm-symbols.mjs`, `tools/upload-web-sourcemaps.mjs` |
| Web — JS glue | `composeApp.js.map`, uploaded to Sentry under the release **and the build's dist** (`BUILD_NUMBER`, which every web report sends), and then **deleted before the deploy** | `tools/upload-web-sourcemaps.mjs`, `tools/strip-web-sourcemaps.mjs` |

The web rows are three on purpose. A browser stack has both kinds of frame, and **the wasm ones
are the ones holding our code**. Their names travel inside the `.wasm`; their files and lines did
not reach Sentry at all until 2026-10-28, and three things stood in the way, each of which looked
like the end of the road:

- **Sentry reads WebAssembly from DWARF, not from source maps**, filed under a `build_id` custom
  section. Kotlin/Wasm writes no `build_id`, and the DWARF it can write (`-Xwasm-generate-dwarf`) is
  version 5, on which `wasm-opt` stops (`unsupported DWARF version (5)`).
- **The only source map was for a module nobody runs.** The compiler maps the module *before*
  `wasm-opt`, and the plugin copied that map past the optimiser unchanged. Handed the map,
  `wasm-opt` carries it through every pass and writes one for the module that ships — byte-identical
  output, measured. The compiler's map has to be cleaned first: its `sourcesContent` is all nulls,
  and `wasm-opt` stops on those too.
- **Sentry's own reader cannot open Kotlin's module.** `symbolic` notes function types per
  recursion group and functions name them per type index; a Wasm GC module puts its types in
  recursion groups, so it refuses the file ("function references unknown type"). It needs nothing
  from the code, though, so the debug file is a module of custom sections only — the `build_id`
  and the DWARF — whose addresses are offsets into the served module, which is what V8 prints.

`tools/wasm-symbols.mjs` does the last two: it writes that debug file from the optimised map,
stamps the same `build_id` into the shipped module, and puts it in `index.html` for the reporter to
name in `debug_meta`. It matches the dist's module to the map by its bytes, and reads its own DWARF
back row by row before anything is uploaded; Sentry's `symbolic` and `sentry-cli debug-files check`
both accept the result ("wasm debug companion … Usable: yes") and resolve real V8 offsets to
`CrashHandler.wasmJs.kt:32`. Library frames resolve too, to package paths
(`kotlinx/coroutines/JobSupport.kt:734`), because the compiler is asked to keep their mappings.

**A source map is the source, so it is uploaded and then removed.** It used to be published
along with everything else in the dist, which handed every Kotlin file the web client was built
from to anyone who opened the network tab. Sentry's own advice is to upload it and not serve it,
and that is what happens now: the upload runs after the deploy has content-addressed the script,
and `strip-web-sourcemaps.mjs` then deletes the `.map` and the `sourceMappingURL` comment
that names it. That step is **unconditional** — never gated on the token or on a dry run —
because the upload is allowed to be skipped when there are no credentials and this is not: losing
symbolication is a bad day, and publishing what you meant to keep is not undoable. It checks its
own work and fails the deploy if anything is left. **Every workflow that publishes the web build
runs it**, the pull request's preview as much as the deploy: `preview-web.yml` builds the same dist
and once uploaded its preview version with the map still in it, so every preview served the
client's Kotlin sources. `WebSourceMapsStayUnpublishedTest` reads the workflows and fails one that
hands wrangler the dist before the strip, or strips only on a condition.

What the browser still receives is the wasm **name section**: fully-qualified Kotlin function
names, though no file, line, or source text. That is the price of a readable web crash, and it is
the same bargain a symbol table makes in any shipped binary — but it is worth knowing about
rather than discovering, if this ever stops being a public repository.

Two things worth keeping in mind before touching any of it.

**Every one of these fails silently when it is wrong.** An upload that does not match is not an
error anywhere; it is a report that still arrives and still reads badly. The three ways to get it
wrong are all the same shape — symbols keyed on something the event does not carry. The mapping
uuid, the instruction address, and the source map's *file name* and *dist* are each that key, which
is why the web upload runs **after** the deploy renames the script to `composeApp.<hash>.js`, and
goes up under the `BUILD_NUMBER` it reads from the build's own `BuildInfo.kt`. Until 2026-12-07 it
went up with no `--dist`: Sentry stored it as dist null and refused it as `wrong-dist` for every web
event, since each carries one.

**A build that cannot be symbolicated is not built.** All three paths used to warn and carry
on when credentials were missing, so that somebody without Sentry access could still build. What
that actually buys is a shipped release whose every crash is unreadable, behind a green pipeline
saying nothing went wrong — which is worse than the release not existing. So each of them now
fails instead, and **there is no waiver**: any client build whose symbols cannot reach Sentry
fails, whatever the reason. `VINTO_ALLOW_UNSYMBOLICATED=1` used to be one, and on Android all it
ever did was get past the check before the upload ran anyway — so it passed on a laptop, where
sentry-cli finds a `.sentryclirc` in the parents of a checkout under the home folder, and failed
every CI release bundle from 26 September. CI's release bundle uploads with the real token now.

Android is worth a note. `autoUploadProguardMapping` sounds like it guarantees the upload and
does not: measured by running the task directly, an *invalid* token fails the build loudly, but
*no credentials at all* makes it succeed in silence having uploaded nothing — and no credentials
is exactly the case that happens, on a runner whose secret was never added. The check therefore
runs before the upload rather than trusting it.

The wasm name section is the one with no upload to refuse it, so `tools/check-wasm-names.mjs`
reads the shipped binary's section table and fails the deploy if our names are gone. It is a
single flag away from being off — and taking that flag out looks like a 432 KB saving rather than
like turning off crash reports, which is why the check is on the artefact and not on the config.

**Measure the frames, don't reason about them.** The web shapes were settled by throwing on
purpose in the real production bundle, serving it, and reading Chrome's console. That reading
found the bug: V8 puts a space before the paren, the JVM pattern does not allow one, and every
web frame had been falling through unparsed.

## 6o. Errors as values, after a crash nobody could look at

An online game was opened and the app died. There was no report, because reporting had never
been switched on in any build — which is the first thing §6m is about and the reason the DSN is
now the project's own by default rather than an empty string. So the honest answer to *why*
that crash happened is: **nobody knows, and that was the bug behind the bug.**

What could be done was to go and find every way that path can end the app. Two were real, and
both are the same mistake in different clothes.

### The model handled it and the screen crashed on it

`tableFor` opens with `players.firstOrNull { it.id == viewerId } ?: return Table(Ask.Watching)`.
One function later, `FeltTable` reached the same seat with `players.first { it.id == viewerId }`
— which throws. So a view whose viewer has no seat produced a considered "you are watching" from
the model and a `NoSuchElementException` from the felt, with nothing between it and the launcher.

A solo game always seats you. It could only ever have fired online, where a room decides who is
seated, and online is the one place nothing catches it.

The fix is the type: `PlayerView.mySeat` is nullable, so the compiler asks the question at every
call site. The felt now draws four seats either way — a watcher's fourth player takes the chair
the viewer's own hand would have used, because the felt has exactly four places and a player
with nowhere to sit disappears from the game.

### The catch listed the exceptions somebody had thought of

`RemoteGameSession.dispatch` caught `TimeoutCancellationException` and `IllegalStateException`.
That covers a socket that is gone and a room that does not answer. It does not cover the write
*failing on a socket that is there* — an `IOException` on Android, a `CompletionException` on
the JVM, a wrapped `NSError` on iOS, a `DOMException` in a browser. Three of those four reach
the top of a coroutine and end the app.

### So the boundary answers instead of throwing

| | |
| --- | --- |
| `RoomConnector` | Returns `RoomAnswer<T>` — `Ok` or `Failed(trouble, reason)`. Nothing in the interface throws |
| `answering { }` | The one place allowed to catch broadly. Each connector wraps its own transport in it, so nothing above the seam sees an exception |
| `SendOutcome` | `Sent` or `Failed(reason)`, for a message handed to the wire |
| `permanent(trouble)` | A `when` with no `else`, so a seventh trouble cannot be added without somebody deciding whether it is worth retrying |

The point is not tidiness. A `when` over a sealed type is **exhaustive or it does not compile**,
so a call site that forgets the failure is a build error rather than a crash a player finds.
That was proved on the way in: changing `RoomConnector`'s return types broke `OnlineScreen` and
`DiscoverScreen` immediately, at exactly the two places that had been `catch (e: Exception)` and
would have gone on compiling for ever if either had been deleted.

Deliberately **not** `kotlin.Result`: it carries a `Throwable`, which is the thing being got rid
of, and `getOrNull` makes ignoring the failure a character shorter than handling it.

### And where the type system cannot help, the build does

`List.first {}` returns `T`, not `T?`, and throws. Kotlin has nothing to say about it, so
`PartialFunctionTest` does: it reads the files that read wire data — the online screens, the
session, the lobby model — and fails the build on `first {}`, `first()`, `last()`, `single()`,
`getValue(` and `!!`. It caught a fresh one on its own first run, in code committed an hour
earlier, whose defence was that the caller had already done a `firstOrNull` two frames up. That
is precisely the reasoning that put a `first {}` on the felt.

Scope is the client's view of the wire and stops there. The engine is not covered and should not
be: it owns its own state, `first {}` on a list it has just built is total in fact, and a rule
that cried wolf there would be switched off within a week.

## 6p. Why a crash on the online screen reached nobody

Reported twice: open the online screen, the app exits, and Sentry has nothing. The second half
of that turned out to have two causes, both certain, and both invisible to every gate this
repository has.

### The app had no `INTERNET` permission

`androidApp/src/main/AndroidManifest.xml` declared no permissions at all. Android then refuses
every socket the process opens — so **online play could not work** and **no crash report could
ever leave the device**: the handler fired, the envelope was built, and the platform denied the
POST. Two failures wearing one face, from a line nobody had written.

Nothing in the build could have caught it. `assembleDebug` produces a well-formed APK, every
JVM suite passes, and the Compose tests run in a process with no permission model at all. It
took a phone, and then it took reading the merged manifest. `ManifestTest` reads the manifest
now — and also asserts the list stays *short*, because a permission is a question asked of a
player and this game has no business asking most of them.

### And the report was fire-and-forget on a process being killed

`CrashReporter.report` did `scope.launch { post(...) }` and returned. The handler then chained
to the platform's, which on Android ends the process at once. A DNS lookup, a TLS handshake and
a POST do not fit in the microseconds between those two lines, so a correct reporter with a
correct envelope delivered nothing.

Two changes, and the second is the one that actually guarantees it:

- **The crashing thread waits.** `awaitCrashReport` is `runBlocking` with a four-second ceiling
  on the JVM, Android and Apple; in a browser it is a no-op, because an unhandled rejection
  does not tear the page down and there is nothing to block for. Short on purpose: an app that
  has already crashed must not sit there because a network is not answering.
- **The envelope is written down before the network is touched.** `Crashes` stores it in the
  vault under one key and clears it only when a send actually succeeds, so a POST cut off
  halfway is retried by the next launch. One slot, because a phone in a crash loop would
  otherwise fill the vault with copies of one bug and the newest is the one worth having.

`CrashReporter` is split into `envelopeFor` and `send(onSent)` to make that ordering possible,
and `CrashReporterTest` pins it: a failed send leaves the stored copy alone, a successful one
clears it.

### And the reason online play does not work at all is a flag

Checked against the deployment rather than reasoned about:

```
$ curl https://vinto-room.kupalinka.app/health
{"ok":true,"service":"vinto-room","engine":"kotlin","roomOpen":false}
$ curl -o/dev/null -w '%{http_code}' https://vinto-room.kupalinka.app/rooms          # 503
$ curl -X POST .../rooms -d '{"isPublic":false,"hostNickname":"probe"}'
The room is closed: server-side action validation is not implemented yet (see
ActionValidator, task 4.4). POST /replay to exercise the engine.                     # 503
```

So browsing and creating both fail at the service, exactly as designed — `ROOM_OPEN` is
`"false"` in `wrangler.jsonc` and ROOM.md §6i step 4 has never been walked. Two things follow,
and the second is the one nobody would notice:

- **The flag's own comment is now out of date.** It says "flip this to `true` in the same commit
  that lands the validator, never before"; the validator landed in phase 4 and the flag did not
  move. Opening the room is a deliberate act with credentials, so it stays a maintainer's step —
  but it is no longer *blocked* on anything in the code.
- **The deployment is stale.** Its refusal names task 4.4 as unfinished, which dates it to
  before most of this branch. Flipping the flag on what is deployed would open an old room; the
  Worker has to be rebuilt and redeployed either way.

What the client does about it: the **trouble** picks the sentence and the service's words go
underneath in small type. A player who taps Browse now reads "Online play is not open yet.
Single player and the lesson work as normal" rather than "server-side action validation is not
implemented yet (see ActionValidator, task 4.4)" — which is true, is addressed to somebody who
works on this, and tells a player nothing. `troubled()` is a `when` with no `else`, so a seventh
`RoomTrouble` is a compile error rather than a screen that says nothing.

When the service said nothing — the network was not there, and `answering` gave the generic
"could not reach the room service" — there is no small line at all: `RoomAnswer.Failed.detail` is
null for that one reason, and both Public rooms and Open a room read it. Under "No connection to
the room service" the line only said it again, and Public rooms wrapped it to say it a third
time (`OfflineSaysItOnceTest`).

### A catch that swallowed on purpose, and the dataset that was empty because of it

The room's counting was never lost, exactly: it was refused, once per event, for the life of
the deployment. `kupalinka_events` held **zero rows in ninety days** — not zero for Vinto, zero
for every game — while `kupalinka_usage` beside it counted visits perfectly, which is the
comparison that made it look like a dashboard problem rather than a writing one.

Three ordinary decisions produced it, none wrong on its own:

1. Every builder in `AnalyticsExports.kt` returns a **JSON string**, because that is what crosses
   the Kotlin/JS boundary cleanly, and it says so.
2. `writeDataPoint` takes an **object** with `indexes`, `blobs` and `doubles`. Nothing between
   the two parsed it.
3. `emit`'s catch is deaf **on purpose** — a sink that refuses a point must never fail the
   request that produced it, and there is nothing to retry.

The third is why the first two lasted. It is also right, and it is still there: what changed is
that being deaf is no longer being *private*. A refused point now reports to Sentry with
`surface: analytics`, **once per fault per isolate**, and there are exactly two faults it can
name — the sink refused us, or we built something that is not a point. Reporting per call would
send one event per game action for as long as a quota lasted, which buries every other report
and says nothing the first one did not. The fault is remembered only when it was actually
reported, so a deployment with no DSN is not quietly marked as having complained.

**The gate could not have caught it, and that is the part worth keeping.** `gate-analytics.mjs`
carried a *copy* of `emit` under the comment "exactly the shim's helper", handed the copy a stub
`writeDataPoint` that accepted whatever it was given, and checked that a write happened. It
always did. `emit` lives in `analytics.mjs` now and both the shim and the gate import the one
copy; the gate asserts what reaches the sink — an object, three named columns, indexed by the
game — and that a refusal is reported, and reported once.

### What is still unknown

**Why the app exits.** That is not diagnosed, and saying otherwise would be a guess dressed up.
What is now true is that the next one reports itself: the permission is there, the report
blocks until it is away, and an envelope survives the process dying. A crash during composition
reaches the default handler like any other, so this covers it.
