---
id: vinto/sentry-stores-reporter-ip
title: Sentry stores each crash reporter's IP address
written: 2026-12-07
quad-damage: yes
---

## Who raised it
found by the agent: the S-7 read-back of vinto/sentry-7817278407-original-failure (2026-12-07, session
30c5f629-380c-46ff-8da2-dfef89b83b12) saw the proof event carry a `user` tag holding the sending machine's IP
address, although the envelope the app sends sets no user.

## Why
ARCHITECTURE.md §2 holds that nothing identifying is ever counted or reported, and RELIABILITY.md says a crash report
carries no identifier. But Sentry fills in the sender's IP address from the request itself and keeps it on the
event, because neither the vinto project nor the echo-xl org has "Prevent Storing of IP Addresses" on. So every crash
report from every client, the web's included, is stored with the player's IP. To see it, GET a vinto event and read
its `user` and its `user` tag, or GET the project and read `scrubIPAddresses`.

## What was found
- Event 000001a2508e1737885dda27ca080c07 (issue 7886759466, the proof crash) carries a `user` tag with the sender's IP; the envelope sends no `user` [file kirunak/tasks/sentry-7817278407-original-failure/evidence/S-7-events.txt]
- GET projects/echo-xl/vinto/ gives `scrubIPAddresses: false` and `dataScrubber: true`; GET organizations/echo-xl/ gives `scrubIPAddresses: false` and `dataScrubber: false` [command node scratchpad/sentry-ipsetting.mjs, 2026-12-07]
- The crash pipe's own envelope sets no `user` field anywhere [command grep -rn 'ip_address\|"user"' composeApp/src/commonMain/kotlin/game/vinto/app/crash]
- CrashReportTest holds what the envelope carries, not what Sentry adds on arrival, so no test can see this fault [file docs/kotlin/ARCHITECTURE.md]
- The room Worker already stops it for its own reports: `sdk: { settings: { infer_ip: 'never' } }`, added after VINTO-3A arrived carrying an IP (2026-11-30); the app's envelope has no such setting [file worker/cloudflare/sentry.mjs]
- The project's platform reads `javascript-nextjs`, left over from the retired Next.js client [command node scratchpad/sentry-ipsetting.mjs, 2026-12-07]

## Questions
1. Where should the fix go: the Sentry setting, the envelope, or both?
   Proposed: the envelope first, as the room Worker does: `Crashes` sends `"sdk": {"settings": {"infer_ip": "never"}}` on every client, held by a CrashReportTest line written first and seen failing, so no account setting is needed for the fix. The owner may also switch on "Prevent Storing of IP Addresses" for the project and the org as a second guard; that is an account change only the owner makes.
2. Should the IP addresses already stored be scrubbed?
   Proposed: no. Sentry's setting only affects new events; the stored ones age out under the plan's retention (90 days). Deleting the few existing web and phone events by hand loses crash history for little gain. What is missing is the owner's view on that trade.
3. Does this apply to the portfolio's other apps' Sentry projects?
   Proposed: yes, as a gulnya bug per app once this one is settled, since the org-level setting is off for all of them (portfolio-faults-are-bugs-with-fixes). Not part of this bug.
4. The task, whole?
   Proposed: goal, no crash report from any vinto client is stored with an IP address. AC-1 the project and org settings read `scrubIPAddresses: true` (GET). AC-2 a new event sent after the change carries no IP in `user` or its tags. AC-3 if the envelope change is made, a CrashReportTest line holds it. Edge case: the room Worker's server-side reports, which Sentry sees from Cloudflare's IP rather than the player's, are covered by the same setting. Aspects: release-gates in (the envelope ships), the rest n/a. Plan: S-1 the owner switches the settings; S-2 the envelope field, test first; S-3 one event read back.
