---
id: vinto/room-transient-error-not-retried
title: A transient Durable Object error reaches the player as a 500
written: 2026-11-30
quad-damage: yes
---

## Who raised it
> (the owner pasted Sentry issue VINTO-3A with no words of their own)

owner, 2026-11-30, session 0a6c2d45-af78-424e-8e9b-1caf0f335213

## Why
Sentry VINTO-3A (2026-11-30 01:56 UTC, surface `worker`): "Error: internal error; reference =
3j9s8s7jsg4r9vrq5ns5iki6", Cloudflare's own transient failure of a Durable Object stub's `fetch`. No call in the
room Worker retries it, so the Worker's catch answered the player a 500 "something went wrong" on the first try. The
same event shows a player's IP although `sentry.mjs` sends no `user`. To see it: the Sentry issue, and
`node worker/cloudflare/gate-durable.mjs` on master (fails: no retry exists).

## What was found
- every Durable Object call in the Worker's handler is a bare `stub.fetch`: replay shard, mint, public list, resolve, room [file worker/cloudflare/index.mjs]
- the top-level catch reports any throw as surface `worker` and answers 500 [file worker/cloudflare/index.mjs]
- no Worker deploy since 2026-09-26, so not a reset by a code update [command git log -- worker/cloudflare]
- Cloudflare marks such errors `retryable`, says to retry an idempotent call with a new stub, and never one marked `overloaded` [research https://developers.cloudflare.com/durable-objects/best-practices/error-handling/]
- Sentry fills `user.ip_address` from the sender for a `javascript` event unless the SDK's `settings.infer_ip` is `never`; whose IP it saw (the player's or Cloudflare's egress) is not known [file worker/cloudflare/sentry.mjs]
- `node worker/cloudflare/gate-durable.mjs` failed before the fix (no `durable.mjs`) and passes after, 18 checks [command node worker/cloudflare/gate-durable.mjs]
- `node worker/cloudflare/gate-sentry.mjs` failed its new no-IP check before the fix and passes after [command node worker/cloudflare/gate-sentry.mjs]

## Fix written
- `durable.mjs`'s `callObject` retries a `retryable`, not `overloaded`, failure once after 50-100 ms with a new stub and request, else throws as before; used for the replay shard, the public list, resolving a code and reaching a room by GET; minting stays one call (a retried mint could make a second room); gate-durable.mjs, in CI and RELEASE-GATE.md [commit d5b36b36]
- the room's crash report sends `sdk.settings.infer_ip: never`, checked in gate-sentry.mjs [commit 6b5574c2]

## Questions
1. Take the fix as written: retry once, idempotent calls only, minting never?
   Proposed: yes; a second failure is still reported, so a lasting outage stays seen.
2. Done when?
   Proposed: both gates pass, the Worker is deployed with the rest of the room's next release, and the next VINTO events carry no IP.
3. Also turn on "Prevent Storing of IP Addresses" in the vinto Sentry project's settings?
   Proposed: yes, by the owner in Sentry's web settings; the envelope's flag covers the room, the setting covers every client.
