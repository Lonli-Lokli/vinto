# S-8 Read Sentry for the original failure (A-1)

Done 2026-12-07, GET only, by a general-purpose agent; this report written by the session from its hand-back.
Evidence: `evidence/S-8-events.txt`; the facts also in notes.md under "Sentry read for the original failure,
2026-12-07 (S-8, AC-1)".

| Criterion | Result | Why |
| --- | --- | --- |
| AC-1 | **Met**, with one limit | Read 2026-11-10T00:00Z to 2026-12-07T12:57Z four ways (project issues, project events, the org's 90-day issues, Discover), the same seven events each time; Sentry's stats for 11-01..12-07 show no error filtered, rate-limited or invalid. The limit: issue 7817278407's own two events (2026-10-28) are past retention, so only the issue's summary is readable now |
| E-1 | Checked | No event from a shipped web build under any title: the seven are four iOS proof events (cocoa, dist 900), two room Worker events (VINTO-3A, 3B, surface=worker, "internal error"), and the S-6 proof (dist 100957, left out) |
| AC-2 | Does not apply | No event shows the original failure |
| AC-3 | **The case** | The original failure is dropped |

For review.md (AC-3): the original failure behind Sentry 7817278407 is dropped on 2026-12-07. Sentry was read that
day, GET only, from 2026-11-10T00:00Z to 2026-12-07T12:57Z: no event from a shipped web build arrived under any title,
and Sentry's stats show no web error filtered or rate-limited. The issue stays at its two events of 2026-10-28, now
past retention. Caveat: the silence covers about 20 days (2026-11-10 to 2026-11-30), not the 27 D-1 assumed: from
2026-11-30 until today's redeploy the site carried a removed key, so no web report could arrive. From today a
recurrence arrives with its whole chain, and would be a new bug.

Also seen: the two Worker events come from a `wrangler dev` bundle (`file:///workspace/vinto/worker/cloudflare/.wrangler/tmp/dev-*`,
failing in miniflare's `Ratelimit.limit`) yet are tagged environment production. Already fixed outside this task: the DSN that made any `wrangler dev`
report into the live project is no longer committed (worker/cloudflare/wrangler.jsonc, the comment above `vars`).

Lesson: a task that waits on a Sentry event reads it, or keeps its JSON, within about 30 days.
