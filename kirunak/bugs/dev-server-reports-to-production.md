---
id: vinto/dev-server-reports-to-production
title: The room's committed Sentry DSN lets any dev server report into the live project
written: 2026-11-30
quad-damage: yes
---

## Who raised it
> Also.this failure,.and maybe more

owner, 2026-11-30, session 0a6c2d45-af78-424e-8e9b-1caf0f335213, pasting Sentry VINTO-3B

## Why
The room's Sentry DSN is committed in `worker/cloudflare/wrangler.jsonc` `vars`, and vinto is a public repository,
so every `wrangler dev` (CI's gates, the Mac, anyone's clone) reports into the live vinto project as environment
`production`. VINTO-3B (2026-11-30 01:57 UTC) shows it: its frames are miniflare's
(`/opt/vinto-ci/wrangler/node_modules/miniflare/.../ratelimit.worker.js`, `.wrangler/tmp/dev-…/index.js`, under
`/workspace/vinto`), a machine that is not ours. VINTO-3A, a minute earlier from the same /64, is the same run. To
see it: the two Sentry issues; `node worker/cloudflare/gate-sentry.mjs` on master passes with no guard for it.

## What was found
- the DSN is in `vars`, which `wrangler dev` uses as they are [file worker/cloudflare/wrangler.jsonc]
- the repository is public, no fork, so anyone may run it [command gh repo view --json visibility]
- nothing in vinto or gulnya names `/opt/vinto-ci` or `/workspace/vinto`: an outside machine [command git grep -n "vinto-ci\|/workspace/vinto"]
- the owner, 2026-11-30: the DSN is passed in, on the Mac and on CI, never committed, and no deploy goes without it [owner 2026-11-30]
- the apps already take theirs that way, `VINTO_SENTRY_DSN` or `-Pvinto.sentryDsn` [file composeApp/build.gradle.kts]
- wrangler 4.127.1 `deploy --secrets-file` binds the value as a hidden secret, and Cloudflare never deletes a secret on a later deploy [command npx wrangler@4.127.1 deploy --dry-run --secrets-file]
- gate-sentry's "wrangler.jsonc carries no DSN" fails on master's config and passes after; deploy.mjs refuses with no DSN or a malformed one, exit 1 [command node worker/cloudflare/gate-sentry.mjs]
- the old DSN stays in the public history, so old clones still report until its key is replaced in Sentry [command git log -p -- worker/cloudflare/wrangler.jsonc]

## Fix written
- the DSN leaves wrangler.jsonc; `worker/cloudflare/deploy.mjs` takes it from `SENTRY_DSN` (CI: the `room` environment's secret) or the git-ignored `.deploy.env`, refuses without a usable one, and deploys with it as a secret; CI and the docs deploy through it; an earlier try (a `.dev.vars`, a wrangler build command) is reverted [commit 1bb6bf7f]

## Questions
1. Take the fix: the DSN outside the repository, passed in by deploy.mjs, and no deploy without it?
   Proposed: yes, the owner's own design (2026-11-30).
2. Before the first deploy from it, add `SENTRY_DSN` to the GitHub `room` environment's secrets and put `.deploy.env` on the Mac?
   Proposed: yes, by the owner; without it the CI deploy is refused, as meant.
3. Replace the Sentry client key the old DSN carries, since it stays in the public history?
   Proposed: yes, by the owner in Sentry → Client Keys, then the new one into both places of question 2; until then old clones can still report.
4. Resolve VINTO-3A and VINTO-3B in Sentry as noise once merged?
   Proposed: yes, by the owner; neither came from the live room.
5. Done when?
   Proposed: gate-sentry passes on master, a deploy through deploy.mjs answers `"reporting": true` on /health, and no new event comes with miniflare or `.wrangler/tmp` frames.
