# Deploying Vinto

Written for somebody who is not a programmer. You do not need to understand the game's code to
follow this. You do need to be able to copy and paste, and to be careful about which of these
things are secrets.

If any step does something other than what it says here, **stop and ask** rather than
continuing. A half-done deploy is much harder to sort out than a not-started one.

---

## 1. What Vinto is made of

Three separate things, which live in different places and are deployed separately.

| Piece | What it is | Where it lives |
| --- | --- | --- |
| **The room service** | The referee for online games. It deals the cards, checks every move and tells each player only what they are allowed to see. | Cloudflare — a "Worker" at `vinto-room.kupalinka.app` |
| **The web version** | The game you can play in a browser. | Cloudflare Pages at `vinto.kupalinka.app` |
| **The phone apps** | Android and iPhone. | Google Play and the App Store |

Playing on your own does not use the room service at all — the game runs entirely on your own
phone. The room service exists only for playing with other people.

---

## 2. What you need before you start

- **A Cloudflare account** with the `kupalinka.app` domain already added to it.
- **Node.js** installed on your computer (version 22 or newer). Check by opening a terminal
  and typing `node --version`.
- **Java 17** installed. Check with `java -version`.
- The Vinto code on your computer.
- About an hour, and nobody waiting on you.

---

## 3. Every setting there is

This is the complete list. Nothing else needs setting.

### 3a. Settings that live in the code (already correct, listed so you recognise them)

You do not normally change these. They are here so that if you see one, you know what it is.

| Name | What it means | Value now |
| --- | --- | --- |
| `ROOM_OPEN` | Whether online play is switched on. `"false"` means the service answers "we are closed" to anybody trying to play. | `"false"` — **see §6, this is the switch that opens the game** |
| `ANALYTICS` | Where anonymous counts are written, so we can tell how many people play. Writes nothing about any individual person. It is the **portfolio's** store, shared with the other games — §7. | `kupalinka_events` |
| `ARCHIVE` | Where a played round is kept for a while, so a question about a specific game can be answered later. Holds the cards, so it is not something to leave lying about — §7c. | `vinto-rounds` |
| `DOOR` | How many requests one internet address may make per minute before being told to slow down. | 120 a minute |
| `ROOM` / `REGISTRY` | Internal names for the two pieces of the room service. | fixed, never change |
| `TEST_SEED` | Makes the cards come out in a fixed order, for testing. **Must never be set on the real service** — it would let people replay the same hand. | not set |

### 3b. Secrets — never put these in the code, never paste them into a chat or an email

| Name | What it is | Where you get it |
| --- | --- | --- |
| **Cloudflare login** | Permission to publish the room service. | You log in once with a browser — §5 |
| `RECORDINGS_KEY` | Lets you read back a recorded round when somebody writes in about one. Without it the archive is still written, but nobody can open it. | You invent it — §7c |
| `SENTRY_DSN` | Where the game reports crashes, so a fault somebody hit at 3am is something we hear about. | Sentry → Settings → Client Keys — §7a |
| **Android signing key** | Proves an Android app update really came from us. | You create it once — §8 |

> **If a secret leaks**, the fix is to replace it, not to hope. Cloudflare tokens can be
> deleted and re-made in a minute. The Android signing key is the one exception — see the
> warning in §8, and treat that file the way you would treat a passport.

### 3c. Files on your own computer that are deliberately not shared

These three are ignored by the code-sharing system on purpose, because they are either
personal to your machine or secret. If you have just downloaded the code, they will not exist
and you may need to create them.

| File | What goes in it | Needed for |
| --- | --- | --- |
| `local.properties` | `sdk.dir=/path/to/android/sdk` | Building the Android app |
| `keystore.properties` | The four lines in §8 | Publishing the Android app |
| `worker/cloudflare/.dev.vars` | Settings for testing on your own machine only | Optional, §4 |

---

## 4. Try it on your own computer first

Always do this before publishing anything. It uses no Cloudflare account and costs nothing.

Open a terminal, go to the Vinto folder, and run these one at a time:

```sh
./gradlew detekt
```
Checks the code is tidy. You want to see **BUILD SUCCESSFUL**.

```sh
./gradlew :shared:shapes:jvmTest :shared:engine:jvmTest :shared:bot:jvmTest \
          :shared:client:jvmTest :shared:protocol:jvmTest :shared:room:jvmTest
```
Checks the rules of the game still work. This is the important one. **BUILD SUCCESSFUL** again.

```sh
./gradlew :composeApp:run
```
Opens the game in a window on your computer. Play a round. Listen for four sounds: a card
being dealt, a card landing, a thud when somebody gets a penalty, and a chime when the round
ends. Close the window when you are done.

Now the room service, on your own machine:

```sh
./gradlew :worker:jsProductionExecutableCompileSync
cd worker/cloudflare
npx wrangler dev --port 8787 --var ROOM_OPEN:true
```

Leave that running. In a **second** terminal window, in the same folder:

```sh
node gate-real-room.mjs && node gate-sessions.mjs && node gate-lobby.mjs \
  && node gate-lifecycle.mjs && node gate-limits.mjs && node gate-registry.mjs \
  && node gate-room-codes.mjs && node gate-two-clients.mjs && node gate-engine-replay.mjs \
  && node gate-analytics.mjs
```

Every one should end with **PASS**. If any says FAIL, stop — that is the system telling you
something is wrong, and publishing it would put the same problem in front of players.

Press `Ctrl+C` in the first window to stop the local service.

---

## 5. Log in to Cloudflare

Once per computer.

```sh
cd worker/cloudflare
npx wrangler login
```

A browser window opens. Approve it. You can close the browser afterwards.

To check it worked: `npx wrangler whoami` — it should print the account name.

---

## 6. Publish the room service

> **Read this before running anything.** The `ROOM_OPEN` setting decides whether online play
> is switched on. It is `"false"` today, and that is correct: the service is published and
> tested with online play *shut*, and opened only in the same release that puts the matching
> app in people's hands. Opening it earlier means people find a game nothing can connect to.

**Step one — publish with online play still shut:**

```sh
cd worker/cloudflare
node deploy.mjs            # needs the Sentry key, §7a
```

**Step two — check it is alive.** In a browser, go to:

```
https://vinto-room.kupalinka.app/health
```

You should see something like `{"ok":true,"service":"vinto-room","roomOpen":false}`.

> Cloudflare takes a few minutes to update everywhere in the world. If you see the *old*
> answer, wait a minute and refresh. Do not assume something is broken and deploy again —
> that has caused someone to chase a problem that did not exist. Refresh until it changes,
> then refresh a few more times to be sure it has changed everywhere.

**Step three — check the game rules survived the trip:**

```sh
GATE_URL=https://vinto-room.kupalinka.app node gate-engine-replay.mjs
```

This replays fifty recorded games through the published service and checks every single move
comes out the same. It should end with **PASS**.

**Step four — open online play.** Only when the web and phone versions are ready to publish
on the same day. Open `worker/cloudflare/wrangler.jsonc` in a text editor, find this line:

```
"vars": { "ROOM_OPEN": "false" },
```

Change `"false"` to `"true"`, save, and deploy again:

```sh
node deploy.mjs
```

Then check `https://vinto-room.kupalinka.app/health` again and wait until it says
`"roomOpen":true`.

**To close online play again** — if something is going wrong and you need to stop it — change
it back to `"false"` and deploy. That is the emergency brake, and it is safe to use.

### 6a. Doing all of that from a phone

Everything above needs a computer with `wrangler` on it. That is a bad place for the one
operation this project cannot do without: online play can break on a Sunday and stay broken
until somebody is back at a desk. So the same deploy can be run by GitHub instead, from the
**Actions** tab, which works in the GitHub mobile app.

> **Why the workflow lives on `master`.** GitHub only offers *Run workflow* for a workflow
> that exists on the repository's **default branch**. A copy on a feature branch does not
> appear in the Actions list at all. `deploy-room.yml` therefore went to `master` on its own,
> in a one-file pull request, while the rest of the Kotlin work is still on `kotlin` — and
> the two copies have to be kept in step, or the button runs a version nobody edited.

**Set it up once.** Both halves are web pages, so a phone is enough for these too.

1. **Make a Cloudflare API token.** In the Cloudflare dashboard: *My Profile → API Tokens →
   Create Token*, and pick the **"Edit Cloudflare Workers"** template. Under *Account
   Resources* choose the account that owns the Worker; under *Zone Resources* choose
   `kupalinka.app`. Copy the token — Cloudflare shows it once and never again.

   > The very first deploy also creates the DNS record for `vinto-room.kupalinka.app`, because
   > the Worker claims that hostname itself. If a deploy fails saying it cannot touch DNS, edit
   > the token and add **Zone → DNS → Edit** for `kupalinka.app`. Every deploy after the first
   > only needs the template.

2. **Find your account id.** It is in the Cloudflare dashboard under *Workers & Pages →
   Overview*, in the right-hand column, and it is also in the address bar of any account page:
   `dash.cloudflare.com/<account id>/...`.

3. **Give them to GitHub.** In the repository: *Settings → Environments → New environment*,
   named exactly **`room`**. Add two *environment secrets*:

   | Name | Value |
   | --- | --- |
   | `CLOUDFLARE_API_TOKEN` | the token from step 1 |
   | `CLOUDFLARE_ACCOUNT_ID` | the id from step 2 |

   An *environment* rather than plain repository secrets, for two reasons worth the extra
   click: you can add **required reviewers** so a deploy waits for somebody to approve it, and
   every deploy that has ever run is listed in one place afterwards.

**Then, whenever you want to deploy.** Open *Actions → Deploy room → Run workflow*. Two
questions:

- **Open the room to players?** Defaults to **false**, every time, deliberately. `false`
  publishes the current service with online play shut — which is the right thing to do first,
  and the right thing to do if you are only fixing a bug in the engine. Choose `true` when the
  room should actually accept players.
- **Dry run?** Builds the Worker, runs the room's gates and measures the bundle, and publishes
  nothing. Use it if you want to know a deploy *would* work.

The run does the gates first, so a room that cannot deal a hand is never published; then it
deploys; then it polls `/health` until the edge agrees, and fails if it never does. Cloudflare
takes a few minutes to update everywhere, and a deploy that reported success while the old
version was still answering is exactly the trap this waits out for you.

**The emergency brake works from a phone too**: run it again with *Open the room to players?*
set to `false`.

---

## 7. The stats page

Anonymous counts only: how many rounds were played, how far people get, how long a round
takes, what a room costs us to run. **No names, no room codes, no way to identify anybody** —
the code is built so those cannot be recorded even by accident, and there is an automatic
check that fails the build if anyone tries.

### Where the page is

`https://stats.kupalinka.app`

It is the **whole portfolio's** dashboard rather than Vinto's own, and Vinto is one game on
it. Getting in is a Cloudflare sign-in with an address on the allowed list — there is no
password to invent, none to look after, and none that ends up in a browser history. The list
itself lives beside the dashboard, in `workers/px/wrangler.toml` in the `kupalinka` repository.

### There is nothing to set up

Not for the room service, not for the website, not for Vinto at all. If you came here from the
secrets table in §3b looking for the three things this section used to ask for, that is the
change: there are none now, and the ones that used to be here can be deleted (see the end of
this section).

Three pieces already fit together, and each of them was published by an ordinary deploy.

| Piece | What it does | How it got there |
| --- | --- | --- |
| **The room service** | Writes each round's numbers straight into the shared store. | Its `ANALYTICS` setting (§3a). Deploying it is the whole of the setup — no token, no key, no address. |
| **The website** | Counts page loads, and the game's own events, through `px.kupalinka.app` — the portfolio's shared counter. | `loader.js`, published with every website deploy (§6c). |
| **`stats.json`** | Says how Vinto wants its numbers *drawn*: the titles, the groupings, which ones to average. | `composeApp/src/wasmJsMain/resources/stats.json`, published with every website deploy (§6c). |

**The dashboard finds Vinto by itself.** It reads the list of games the portfolio site
publishes at `kupalinka.app/games.json`, which already names Vinto and points at the
`stats.json` above. So there is no registry to add a game to and no list to remember to edit on
launch day — which is exactly when a list maintained by memory turns out to be wrong.

### Changing what the page shows

Open `composeApp/src/wasmJsMain/resources/stats.json` and add a few lines. It is a description
of charts rather than code — a title, which event to count, and how to group it — so adding a
chart needs no programming and no change to the dashboard. Publish the website (§6c) and the
new chart is there.

The events it may name are the ones the game actually sends, and that list lives in the code
(`Analytics.kt`). Name one that does not exist and the dashboard draws a panel saying so,
rather than an empty chart that looks like nobody played.

### A note on what "no counts yet" means

The page reads a store that is filled by people playing. On a service nobody has used, or in
the first hour after opening, the panels will say there is nothing to draw. That is the page
working. Give it a day before concluding anything is wrong.

### What happened to the old page, and what to delete

Vinto used to serve a dashboard of its own at `vinto-room.kupalinka.app/counts?key=…`, and
setting it up meant making a read token, finding an account id, inventing a password, and
storing all three as secrets on the room service. **That page is gone, and so are those three
secrets.** Every game in the portfolio would have needed its own copy of the queries, the
charts and the setup ritual; one dashboard reads them all instead, and each game publishes a
small `stats.json` saying how it wants to be drawn.

Two things worth knowing afterwards:

- `ANALYTICS_TOKEN`, `ANALYTICS_ACCOUNT_ID` and `DASHBOARD_KEY` are read by nothing now. If
  they are still on the service, delete them: Cloudflare dashboard → **Workers & Pages →
  vinto-room → Settings → Variables and Secrets**. (At the time of writing the service had no
  secrets on it at all, so there is most likely nothing to delete — and `RECORDINGS_KEY` from
  §7c is the only one it should ever have.)
- The store the counts go into is named `kupalinka_events` and is **shared with the other
  games**. That is deliberate — it is one store with one schema and one privacy story — and it
  is why the room service needs no key: stores belong to the Cloudflare account, so the
  setting in §3a *is* the connection.

---

## 7c. The round archive

Separate from §7, and it answers a different kind of question. The stats page answers "how
many"; this answers "**that** one". Somebody writes in a few days later — *a King was played
and nobody took a penalty, Tuesday evening some time* — and there is no room code in the
message, because a room code is a way in and the apps deliberately never put one in a report.

So every round played online is filed away as it finishes, under the clock:
`2026/09/08/22/S3C9Z6-3.json`. An evening is a prefix rather than a search, and the file is
the same kind of document the service can replay through the real rules.

**That clock is UTC, not the clock the player was looking at.** Worth remembering when
somebody says "Tuesday evening": in British summer time you want the hour before the one they
named, and further afield the day itself can be the one either side.

Rounds played on your own are not filed at all — they never leave the phone.

### Two things to set up, once each

**1. A key to read it with.** Without one, the archive is written but the door answers "not
found" to everybody, including you.

```sh
cd worker/cloudflare
npx wrangler secret put RECORDINGS_KEY
```

Make up a long random one — 30-odd characters, no words. `openssl rand -hex 20` will produce
one if you have a terminal open anyway. Keep it wherever you keep passwords.

> It is **its own** key on purpose, not shared with anything else. A recording is every hand at
> one table, so this key opens something real; what it does *not* open is anything else, which
> is why it is not the same key as any other.
>
> You can also set it without a terminal: Cloudflare dashboard → **Workers & Pages →
> vinto-room → Settings → Variables and Secrets**, with *Encrypt* turned on, named exactly
> `RECORDINGS_KEY`.

**2. Make the archive forget after thirty days.**

```sh
npx wrangler r2 bucket lifecycle add vinto-rounds --name expire-30d --expire-days 30
```

This one is easy to skip because nothing breaks without it, and it matters anyway: with no
expiry the service quietly becomes a permanent record of every hand every player has ever
held. Thirty days answers "last week" and keeps nothing beyond what anybody would expect.

It is set on the store rather than done by the service, so it keeps happening whether or not
the service is running, and it cannot be forgotten by a room that has shut down.

To check what is set: `npx wrangler r2 bucket lifecycle list vinto-rounds`. A store that has
only Cloudflare's own *"Default Multipart Abort Rule"* has **not** got the expiry yet.

### Reading a round back

With the key set, ask for an evening and then for one round out of it:

```sh
curl -H "x-recordings-key: THE-KEY" \
  "https://vinto-room.kupalinka.app/rounds?from=2026/09/08/22"

curl -H "x-recordings-key: THE-KEY" \
  "https://vinto-room.kupalinka.app/rounds?at=2026/09/08/22/S3C9Z6-3.json"
```

`from` can be a day (`2026/09/08`) or an hour (`2026/09/08/22`). Prefer the hour: a listing
returns a page at a time, and an evening is comfortably inside one.

If a crash report is what you have rather than a time, it names a deal instead, and that works
too: `?game=THE-DEAL-ID`.

A wrong key, a missing key and a service with no archive all answer the same **not found** —
a door that says "you need a key" has told a stranger there is something here worth having one
for.

---

## 6c. Publish the website

`vinto.kupalinka.app` does not load — *DNS_PROBE_FINISHED_NXDOMAIN*, or "can't reach this
page". That is not a fault to diagnose. There is no such address, because the website has
never been published. The room service at `vinto-room.kupalinka.app` is up and open; the
*website* has never existed.

**One step, and no browser needed.**

*Actions → **Deploy web** → Run workflow*, with the branch dropdown set to `kotlin`.

That is the whole thing. It builds the browser version of the game, checks the page,
publishes it, **creates the `vinto.kupalinka.app` address itself**, and then keeps checking
until that address really serves the version it just built.

It uses the same `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` you set up in §6a for the
room, so if the room deploys, this will too. There is a **dry run** tick-box that builds and
measures everything and publishes nothing, which is a safe way to watch it work first.

> **Give it a few minutes on the first run.** A brand-new address needs a DNS record and a
> security certificate, and Cloudflare does not switch every location over at the same moment.
> The workflow waits and re-checks for ten minutes before giving up. If it does give up, look
> at whether the deploy step itself succeeded before assuming anything is broken — this has
> already sent the maintainer chasing a bug that did not exist, twice.

### Why there is no dashboard step any more

The website used to be a Cloudflare **Pages** project, and Pages custom domains can *only* be
attached by a person clicking through the dashboard — there is no command for it. That put
the one thing you actually wanted behind "find a computer".

It is now a **Worker** serving the same files, and a Worker claims its address from a line in
`composeApp/cloudflare/wrangler.jsonc`, exactly the way `vinto-room.kupalinka.app` already
does. Same files, same picture, same everything — it is only *how* it is published that
changed, so that all of it fits in a button.

### What is in the repository already

You do not need to prepare anything. The published site includes the icons, the sharing
picture, `robots.txt`, `sitemap.xml`, the "not found" page and the rules that make invitation
links work — all of them in `composeApp/src/wasmJsMain/resources/`, and all published by the
workflow.

The two files §6b asks you to create belong in that same folder, in a `.well-known`
sub-folder. Put them there and commit them, and every future deploy carries them
automatically; put them anywhere else and the next deploy removes them.

### The old Pages project

There is a leftover Pages project called `vinto`, serving an earlier copy at
`vinto-6dr.pages.dev`. Nothing links to it and it costs nothing. Once you are happy the real
site works, you can delete it in the dashboard — Workers & Pages → vinto → Settings → Delete.
There is no hurry, and nothing breaks if you never do.

---

## 6b. Making invitation links open the app

When somebody shares a game, the invitation now carries a link like
`https://vinto.kupalinka.app/r/7KQ2MP`. Tapping it should open the app straight at that table.
For that to work on a phone, the website has to vouch for the app — otherwise anyone could
claim to handle your links. That means publishing **two small files** on the website, once.

They go in a folder called `.well-known` at the top of the Pages project, so they end up at
`https://vinto.kupalinka.app/.well-known/…`. In this repository that folder is
`composeApp/src/wasmJsMain/resources/.well-known/` — commit them there and each deploy
publishes them.

> **Do §6c first.** There is no website yet, so there is nowhere to put these. Neither
> file does anything until `vinto.kupalinka.app` actually resolves — which is now one
> workflow run away rather than a trip to a computer.

### For Android — `assetlinks.json`

You need one number from the signing key you made in §8. In a terminal:

```sh
keytool -list -v -keystore ~/keys/vinto-upload.jks -alias vinto
```

Look for the line starting **`SHA256:`** and copy the long string of hex pairs. Then create
`.well-known/assetlinks.json` containing:

```json
[{
  "relation": ["delegate_permission/common.handle_all_urls"],
  "target": {
    "namespace": "android_app",
    "package_name": "game.vinto.app",
    "sha256_cert_fingerprints": ["PASTE THE SHA256 LINE HERE"]
  }
}]
```

> If you publish through Google Play, Play re-signs the app, so the fingerprint you need is
> the one **Play** shows under *Release → Setup → App signing*, not the one from your own
> keystore. Using the wrong one is the single most common reason these links do not work.

### For iPhone and iPad — `apple-app-site-association`

Create `.well-known/apple-app-site-association` — **no file extension** — containing:

```json
{
  "applinks": {
    "details": [{
      "appIDs": ["TEAMID.game.vinto.app"],
      "components": [{ "/": "/r/*" }]
    }]
  }
}
```

`TEAMID` is your Apple Developer Team ID: developer.apple.com → Membership. The file must be
served as `application/json`; Cloudflare Pages does that for `.well-known` files already.

### Checking it worked

Both take a few minutes to be picked up, and Android caches its answer, so reinstall the app
after publishing. Then send yourself a link and tap it: the app should open at the table
rather than the browser opening the website.

**Until these files exist, nothing breaks** — the links simply open the website instead of the
app, and the room code is still printed in the invitation for typing in. There is also a
`vinto://` link that works without any of this, which is what the app falls back on.

---

## 7b. Page-load statistics for the website

Separate from §7, and **optional** — §7 already counts visits. `loader.js` runs before the game
itself loads, so somebody whose browser cannot manage a 3.7 MB game is counted anyway, and how
long people stayed is already drawn on the dashboard. What this would add is the part that
counter deliberately does not collect: where visitors arrived from, and how fast the page was
for them.

**It is a switch in the Cloudflare dashboard, not something in the code.**

**Do not switch it on for the `vinto` Pages project.** That project is the leftover described
in §6c — it serves an older copy at `vinto-6dr.pages.dev` that nothing links to, so counting
there would count nobody and still look like it had worked. The website is a **Worker** now
(`vinto-web`), for the reason in `docs/kotlin/HOSTING.md` §6c: a Pages custom domain can only
be attached by hand in the dashboard, and this project's whole deploy story is a button in the
GitHub mobile app.

So add the **site**, by hostname, rather than opening a project's settings:

1. Cloudflare dashboard → **Analytics & Logs** → **Web Analytics**.
2. **Add a site**, and give it `vinto.kupalinka.app` — the hostname
   `composeApp/cloudflare/wrangler.jsonc` claims in its `routes`.
3. Choose the automatic option if it is offered for this hostname. It is on a zone Cloudflare
   proxies, so Cloudflare can inject the counting script itself and nothing needs rebuilding.

If the automatic option is not offered, Cloudflare gives you a small `<script>` snippet with a
site token in it instead. That one **is** a code change: it belongs in
`composeApp/src/wasmJsMain/resources/index.html`, and the token is not a secret — it is public
by design and identifies the site rather than the account.

It is free, it uses **no cookies**, and it does not follow anybody between sites — which is
why there is no consent banner to add. Results appear under **Analytics & Logs** →
**Web Analytics** in the same dashboard, usually within a few minutes of the first visitor.

---

## 7a. Crash reporting

When something goes wrong for a player, we want to know. Sentry is where those reports go.

**The room's key is not in the repository.** vinto is public, and while the key was committed
every stranger's `wrangler dev` reported into our project as if it were the live room. It is a
Worker secret now, and `worker/cloudflare/deploy.mjs` sends it with every deploy:

- **CI** takes it from the `room` environment's `SENTRY_DSN` secret (GitHub → Settings →
  Environments → room).
- **The Mac** takes it from `SENTRY_DSN` in the shell, or from `worker/cloudflare/.deploy.env`,
  one line `SENTRY_DSN=https://…`. Git ignores that file.

Deploy with `node deploy.mjs` in `worker/cloudflare`, never a bare `npx wrangler deploy`. With no
key, or one that is not a DSN, it refuses and nothing is published. Cloudflare keeps a secret
across later deploys, so a deploy without the key never empties the one already there.

You get the value from Sentry → **Settings** → **Client Keys (DSN)**; it looks like
`https://<a long string>@<something>.ingest.us.sentry.io/<a number>`. `/health` answers
`"reporting": true` on a room that has it.

### The apps report too, and their key is not in the repository either

The room service reads its key from the command above. The phone, tablet and browser apps
cannot: they run on other people's devices, where a Cloudflare secret does not exist, so their
copy is compiled into the app when it is built. It is never committed. A committed copy is how
strangers reported into the room's project, and when the key was replaced on 2026-11-30 the
apps' committed copy kept the old one, so every app reported nowhere and nothing said so.

The build takes the apps' key from the first of these that is set:

- `-Pvinto.sentryDsn=https://…` on the Gradle command line.
- `VINTO_SENTRY_DSN` in the shell. **CI** takes it from the repository secret of that name
  (GitHub → Settings → Secrets and variables → Actions).
- **The Mac** takes it from `local.properties` at the top of the repository, one line
  `vinto.sentryDsn=https://…` beside `sdk.dir`. Git ignores that file.

A build that reaches players refuses to build without one: the Android release (`assembleRelease`
and `bundleRelease`), the iOS Release configuration, so every archive, and the web production
build (`wasmJsBrowserDistribution`). It stops with one line saying where to put the key. Debug
builds, the capture build and the tests build without one. An empty value, such as
`-Pvinto.sentryDsn=`, switches reporting off, and a release refuses that too.

The value is the same kind of DSN as the room's, from Sentry → **Settings** → **Client Keys
(DSN)**. A test, `Scripts/no-sentry-dsn-in-source.test.mjs`, fails if a real one is ever
committed.

> **Is the DSN a secret?** Not in the usual sense — it can only *send* reports, never read
> them, and it has to be inside the phone apps for them to report at all. What somebody could
> do with a stolen one is send us junk reports and use up our monthly allowance. So: not a
> disaster, but not something to post publicly either. If it does get out, make a new one in
> Sentry, put it in `.deploy.env`, `local.properties` and both GitHub secrets, and only then
> delete the old one in the same screen, so no build is left reporting to a key that is gone.
>
> **Crash reports never contain a room code, a nickname or an address.** Those are stripped
> before anything is sent, and there is an automatic check that fails the build if the
> stripping stops working.

To check it works, look in Sentry for an event called `VintoSetupCheck` — one was sent while
this was being set up.

## 8. The Android signing key, and the file you upload

> **The single most important warning in this document.** Android identifies an app by the key
> it was signed with. If you lose this file or its passwords, you can **never** update the app
> again — you would have to publish a new one, and everybody who installed the old one would
> have to find and install the new one by hand. Back it up somewhere safe that is not only
> your laptop.

**The key already exists**: `keystore/vinto-upload.jks`, with `keystore.properties` beside it.
Both are gitignored, so they are on this machine and nowhere else — **back both up now** if that
has not been done. If you ever need to make a new one:

```sh
keytool -genkeypair -v -keystore keystore/vinto-upload.jks -alias vinto-upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

`keystore.properties` names it, in the main Vinto folder:

```properties
storeFile=keystore/vinto-upload.jks
storePassword=the password you chose
keyAlias=vinto-upload
keyPassword=the password you chose
```

> If `keystore.properties` does not exist, the build still works, but produces an app that
> **cannot be published** — it is for testing only. That is deliberate: a build that failed
> because a secret was missing would be a build nobody tested until the day it mattered.

### Building the file Play takes

Play wants an **app bundle** (`.aab`), not an APK, and it comes from `androidApp` — not
`composeApp`, which is a library and has no such task:

```sh
npm run play:build      # ./gradlew :androidApp:bundleRelease -PversionCode="$(Scripts/build-number.sh)", then dist/
```

It appears at `androidApp/build/outputs/bundle/release/vinto-<version>-<build>-release.aab`, and
`play:build` copies that one file to `dist/vinto-<version>-<build>.aab`, which is the folder the
upload takes it from. The version number comes from the script rather than by hand — VERSIONING.md
says why, and Play refuses an upload whose number does not go up.

### Then open it on the oldest Android it supports, every time

```sh
npm run play:legacy     # ../gulnya/tools/legacy-gate.mjs check dist: about five minutes
```

This installs the exact bundle in `dist/` on an Android 7 (API 24) emulator, opens it twice, and
scans it for platform calls an Android 7 phone does not have, against `legacy-baseline.json`. A
pass writes a receipt beside the bundle, and **Play refuses the upload without one**: the guard is
at the top of `vydanne.config.mjs`. It exists because 1.1 (656) went to testers with a call that
ends the app on Android 7 and nothing here could see it. `npm run play:closed` runs the branch
check, the build, the R8 check, this gate and the upload, in that order.

### Then look inside it, every time

```sh
unzip -l "$(ls -t dist/*.aab | head -1)" | grep composeResources
```

Two different things have gone wrong here, and neither showed up any other way.

**Resources missing entirely.** For one build the bundle contained no strings, no cards and no
portraits, and the app died on the launcher at the first word it tried to draw. Every test was
green, because the tests read resources off the classpath rather than out of the package. If
that list comes back empty, that is what has happened.

**Deleted files still present.** The four seat portraits were replaced, the old ones deleted, and
they were still in the bundle — the task that assembles them only ever *added* files, so anything
from a previous build stayed. That mattered a great deal here: the old art is the reason the app
could not be submitted at all. It is fixed (the task mirrors the sources now), but the check is
cheap and the failure is invisible:

```sh
unzip -l "$(ls -t dist/*.aab | head -1)" | grep -i "avatar"    # four .xml files, nothing else
```

A stale file in a package is not something `git status` can see.

---

## 9. The order to do it in on release day

**When the wire's number moved** (`PROTOCOL_VERSION` in `shared/protocol` is higher than
the last release's — the pull request says so), the room and the apps are one release and
ship together, in this order, because the new room refuses the old apps at the door:

1. Build both apps from the same commit that will go to the room (VERSIONING.md), and upload
   them to both stores first — Play's closed track, TestFlight — so that a review that takes a
   day starts before the room moves rather than after.
2. When both stores have accepted the builds, merge to `master`: that publishes the room and
   the site together. From that moment an app below the floor sees "update the app" with a
   button to its store, and an app between the floor and the current number is seated and told
   once. Nobody already in a game is cut off.
3. Release the store builds to their tracks the same hour. The gap between step 2 and this is
   the only window in which somebody can be told to update to a build that is not there yet;
   keep it short, or do step 2 the moment the tracks go live.

**When the number did not move**, the old order stands:

1. §4 — everything passes on your own computer
2. §6 steps 1–3 — publish the room service, still shut, and check the rules survived
3. §6c — publish the website, and give it its address. Then submit the phone apps
4. §6 step 4 — open online play, the **same day** the apps are available
5. Test it for real: two devices, make a room, join with the code, add two bots, play a round.
   Close one app in the middle and watch a robot take over that seat, then reopen it and watch
   the person get their seat back.

---

## 10. If something goes wrong

| What you see | What it means | What to do |
| --- | --- | --- |
| `/health` shows the old answer | Cloudflare has not finished updating everywhere | Wait a minute, refresh. Do not deploy again |
| `/health` says `roomOpen: false` after §6 step 4 | Either it has not updated yet, or the file was not saved before deploying | Refresh a few times; if still wrong, check the file and deploy again |
| "the room service is closed" | Online play is switched off | That is `ROOM_OPEN` — §6 step 4 |
| A gate script says FAIL | Something is genuinely wrong | **Do not publish.** Send the whole output to a developer |
| `wrangler: command not found` | Node.js is not installed, or not on this computer | §2 |
| Anything else unexpected | — | Stop. Nothing here is urgent enough to guess at |

**To undo a publish of the room service**, publish the previous version again from the
Cloudflare dashboard (Workers → vinto-room → Deployments → the older one → Rollback). Online
play can also simply be switched off with §6 step 4 in reverse, which is faster and usually
what you want.

---

## For developers

The technical version of all of this, with the reasoning behind each decision, is
`docs/kotlin/README.md` and the files beside it — `docs/kotlin/ROOM.md` §6i is the same
runbook written for somebody who will read the code.
The analytics design is `openspec/changes/archive/add-live-analytics/`.
