---
id: vinto/sentry-dsn-key-gone
title: Every Vinto client reports to a Sentry key that no longer exists
written: 2026-12-07
quad-damage: no
---

## Who raised it
found by the agent: the proof build of vinto/ios-crash-frames-have-no-lines (S-6) sent five deliberate reports from a
Release build on the owner's iPhone, the phone's queue emptied, and nothing reached Sentry. The build's DSN names a
public key the vinto project no longer has. Asked which key Vinto should carry, the owner chose:
> Keep it out of the repo
> Vinto is different because it's public and I don't want to get exceptions in sentry from people who trying to start forked app
owner, 2026-12-07, session 56babde8-df4f-4090-ba6c-9e1436a9a373

## Why
`composeApp/build.gradle.kts` compiles `DEFAULT_SENTRY_DSN` into every Android, iOS and web build unless
`-Pvinto.sentryDsn` or `VINTO_SENTRY_DSN` is set, and nothing sets either. Its public key (prefix b72a) was removed from
the `echo-xl/vinto` project; the project's only key now is "Glowing Magpie" (prefix 1cd9), created 2026-11-30 09:24Z.
Sentry turns away a report sent with a removed key and counts nothing, so every Vinto client since then, iOS 1.5 (694)
and Play alpha 683 included, reports nowhere and nobody hears. The way to see it: list the project's keys
(`GET /api/0/projects/echo-xl/vinto/keys/`) and compare their public keys with the one in the Gradle file.

## What was found
- The only Sentry DSN tracked in the repo is `DEFAULT_SENTRY_DSN` at composeApp/build.gradle.kts:387-388; every other DSN in the tree is a test's `o1` placeholder [command git grep -n -E "ingest(\.us)?\.sentry\.io|@o473632"]
- The value is the Gradle property, else the environment variable, else that default (composeApp/build.gradle.kts:480-483), and no workflow passes either: kmp.yml builds `:androidApp:bundleRelease`, deploy-web.yml and preview-web.yml build `:composeApp:wasmJsBrowserDistribution`, none with a DSN [command grep -n "SENTRY\|bundleRelease\|wasmJsBrowserDistribution" .github/workflows/*.yml]
- The project's keys hold one public key, prefix 1cd9, "Glowing Magpie", created 2026-11-30T09:24:00Z; the build's prefix b72a is in no key of the vinto, kupalinka or asilak projects [command GET https://sentry.io/api/0/projects/echo-xl/vinto/keys/]
- Five deliberate reports from the proof build (build 899) left the phone's sentry-cocoa queue and none arrived in the project [file kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-6/report.md]
- The room was moved to the new key already: worker/cloudflare/.deploy.env (gitignored) was written 2026-11-30 09:24, the minute the new key was made, and holds prefix 1cd9; deploy-room.yml takes the `room` environment's SENTRY_DSN secret, "never committed (a committed one made strangers' dev servers report into the live project, VINTO-3A/3B)" [file .github/workflows/deploy-room.yml]
- So the key was rotated for the room on 2026-11-30 and the clients' committed default was left on the old one; the Gradle file's comment still says the project's own DSN is the default "at the product owner's direction", which the owner's answer of 2026-12-07 reverses [file composeApp/build.gradle.kts]
- Every other portfolio app's committed DSN is live (asilak 6c47, katyafm 2558, vodar 677f, palon 4f64, uharu a0de, niva c79c, hronka df79), so the fault is Vinto's alone; and only Vinto keeps its DSN out of git, because only its repo is public (owner 2026-12-07) [command GET https://sentry.io/api/0/projects/echo-xl/<project>/keys/]
- gulnya/tools/release-secrets.mjs sets each repo's CI secrets from what its workflows name, deriving some and taking the rest from gulnya's gitignored .release-secrets.env, so a new `VINTO_SENTRY_DSN` secret needs a value there or a derive case, and the owner's `--apply` [file ~/sources/gulnya/tools/release-secrets.mjs]
- The test, seen failing on master: "no tracked file holds a Sentry DSN of a real org" names composeApp/build.gradle.kts:388 (key b72a…); after the fix 2 pass, 0 fail [command node --test Scripts/no-sentry-dsn-in-source.test.mjs]
- On the branch, through the heavy lock: with no DSN, :composeApp:checkReleaseSentryDsn and :androidApp:bundleRelease both fail at the check with its one-line message; with local.properties the check passes; the dry runs of bundleRelease, wasmJsBrowserDistribution and linkReleaseFrameworkIosArm64 hold the check, and those of bundleCapture, assembleDebug and the Capture iOS link do not; :composeApp:jvmTest --tests "*CrashReport*" with no DSN passes [command /private/tmp/claude-501/s/703872683481/scratchpad/dsn-proof.sh]
- A fork pull request already fails kmp.yml's release bundle step at the mapping upload (no SENTRY_AUTH_TOKEN), so requiring the DSN there breaks nothing new [file .github/workflows/kmp.yml]

## Fix written
- the test, alone: a tracked real-org Sentry DSN fails it, the key masked [commit 4b8e6bd9]
- composeApp/build.gradle.kts: the default is gone; the DSN is the Gradle property, VINTO_SENTRY_DSN or local.properties; checkReleaseSentryDsn fails a release (Android release and bundle, iOS Release links outside Capture, web production) without a usable one [commit 52f482c7]
- kmp.yml, deploy-web.yml and preview-web.yml pass the VINTO_SENTRY_DSN secret to their release builds [commit 26aa30b3]
- RELIABILITY.md, DEPLOYMENT.md §7a and docs/kotlin/README.md say where the DSN lives [commit 4591176d]

## Questions
1. Where does the DSN come from, once it is out of the repo?
   Proposed: the Gradle property `vinto.sentryDsn`, else `VINTO_SENTRY_DSN`, else `vinto.sentryDsn` in the gitignored local.properties, as the room's deploy.mjs reads .deploy.env; the default goes, and no ingest DSN of the real org may be tracked in the repo (a test fails while one is). [owner 2026-12-07 answer above]
2. Which builds refuse to build with no DSN?
   Proposed: the ones that reach a player: Android release and bundleRelease, the iOS Release framework (so every archive), and the web production distribution. Debug, the Capture build and the tests may build without one, and an explicit empty value still switches reporting off for a test.
3. What does CI carry?
   Proposed: a `VINTO_SENTRY_DSN` secret passed as the environment variable in kmp.yml's release build, deploy-web.yml and preview-web.yml; release-secrets.mjs derives it from Vinto's local.properties so the Mac and CI take the one value. The owner set the repository secret VINTO_SENTRY_DSN on 2026-12-07 ("Done"); this Mac's gh login cannot list secrets (403), so the first release build on CI confirms it.
4. Is the room's CI secret the live key?
   Proposed: unknown from here (a secret's value cannot be read). The local .deploy.env is live; the next deploy-room run's "A room that cannot report does not ship" step and /health say whether the room reports, and a test event read back settles it.
5. Do iOS 1.5 (694) and Play 683 need a new build?
   Proposed: both report nothing while they carry the old key. The fix reaches players with the next build of each; whether to cut one early for it is the owner's.
6. Should the portfolio check that a build's DSN key is live?
   Proposed: yes, as a release gate in gulnya (a GET of the project's keys before an upload), so a rotated key fails the next release of any app instead of going quiet; a draft in gulnya, not this bug.
7. Is this the task, whole?
   Proposed: Goal: every Vinto release build reports to a live Sentry key that is never tracked in git, and a release build without one fails. AC: a test fails while a real-org ingest DSN is tracked; a release (Android release/bundle, iOS Release, web production) without a DSN fails with a message naming local.properties and VINTO_SENTRY_DSN; Debug, Capture and tests still build; the three workflows pass the secret; RELIABILITY.md, DEPLOYMENT.md §7a and the Gradle comment say where the DSN lives. Edge cases: an explicit empty value still means off; a Capture build sends nothing either way. Plan: the test, seen failing; the fix; the docs; the owner sets the secret; a test event from a debug build read back.
