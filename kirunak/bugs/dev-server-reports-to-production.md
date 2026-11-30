---
id: vinto/dev-server-reports-to-production
title: Every wrangler dev run reports into the live Sentry project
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
- `.dev.vars` with `SENTRY_DSN=""` blanks the DSN in `wrangler dev`, and `wrangler deploy --dry-run` still binds the committed one; probed on a scratch worker with wrangler 4.127.1, CI's version [command npx wrangler@4.127.1 dev / deploy --dry-run]
- the new gate-sentry check failed before the fix (.dev.vars missing) and passes after [command node worker/cloudflare/gate-sentry.mjs]

## Fix written
- a committed `worker/cloudflare/.dev.vars` blanks `SENTRY_DSN` for every dev server; gate-sentry.mjs checks it; wrangler.jsonc says why [commit a1412de3]

## Questions
1. Take the fix: a dev server never reports, a deployment always does?
   Proposed: yes; the deploy's own check of `/health` `reporting` is untouched, and a dev run's failures are in its log.
2. Resolve VINTO-3A and VINTO-3B in Sentry as noise once merged?
   Proposed: yes, by the owner; neither came from the live room.
3. Done when?
   Proposed: gate-sentry passes on master and no new event comes with miniflare or `.wrangler/tmp` frames.
