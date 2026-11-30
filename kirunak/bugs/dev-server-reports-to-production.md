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
- the owner's rule, 2026-11-30: the room is never deployed when its code has no Sentry; a bare `npx wrangler deploy` from a laptop (the way DEPLOYMENT.md and ROOM.md deploy) checked nothing, only CI's workflow did [file .github/workflows/deploy-room.yml]
- wrangler runs `build.command` before every `deploy` and `dev`, stops when it fails, builds nothing, and names its command in `WRANGLER_COMMAND` (`deploy`, `dev`); probed with wrangler 4.127.1 [command npx wrangler@4.127.1 deploy --dry-run]
- a dry-run deploy of the room's real config with the DSN line removed is refused by check-sentry.mjs, exit 1; with it the check passes [command npx wrangler@4.127.1 deploy --dry-run]
- gate-sentry's eight deploy-guard checks: four failed before check-sentry.mjs existed, all pass after [command node worker/cloudflare/gate-sentry.mjs]

## Fix written
- a committed `worker/cloudflare/.dev.vars` blanks `SENTRY_DSN` for every dev server; gate-sentry.mjs checks it; wrangler.jsonc says why [commit a1412de3]
- `check-sentry.mjs`, wrangler.jsonc's `build.command`, refuses any wrangler command but `dev` when the config has no DSN the reporter can parse; gate-sentry.mjs proves it [commit 197038cb]

## Questions
1. Take the fix: a dev server never reports, and no deploy goes without a DSN?
   Proposed: yes; the owner's rule (2026-11-30), held before the deploy by wrangler itself.
2. Drop deploy-room.yml's check after the deploy (`/health` `reporting`) and its own step before it, now that wrangler refuses first?
   Proposed: drop the one after the deploy (the owner, 2026-11-30: Sentry is not verified after a deploy); keep the step before it until the guard is merged and seen refusing once.
3. A deploy run with `--config <other file>` or `--var SENTRY_DSN:` is not seen by the check: leave it?
   Proposed: yes; both are deliberate overrides typed by hand, and nothing in the repository runs either.
4. Resolve VINTO-3A and VINTO-3B in Sentry as noise once merged?
   Proposed: yes, by the owner; neither came from the live room.
5. Done when?
   Proposed: gate-sentry passes on master and no new event comes with miniflare or `.wrangler/tmp` frames.
