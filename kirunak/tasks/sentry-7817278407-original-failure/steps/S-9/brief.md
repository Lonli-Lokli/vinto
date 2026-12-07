# vinto/sentry-7817278407-original-failure S-9: Review

You review a task whose file the owner approved and froze. You did not do the work, and you do not read the
implementer's account of it: not `progress.md`, `notes.md` or `plan.md`, no other step's folder under `steps/`
(its brief, `report.md`, failure reports and run records), and no session transcript under `~/.claude/projects/`.
Your file tools are denied these; the shell is not, and you read none of them by any tool, the shell included:
`grep -r` over the task's folder and `git log -p` or `git show` of its commits read the same files by another route.
Your inputs are in `kirunak/tasks/sentry-7817278407-original-failure/steps/S-9/in/` and nowhere else:

- `kirunak/tasks/sentry-7817278407-original-failure/steps/S-9/in/task.md`: the frozen task.
- `kirunak/tasks/sentry-7817278407-original-failure/steps/S-9/in/diff.patch`: the task's own change in vinto, from its first approval 127a9a18 to head 00f9460a: each
  file touched by a commit in that range that names the task or names no task, diffed once. A commit that names only
  other tasks is left out, and so are kirunak's records (the task folders, the drafts, the approvals, the
  queue).
  The task was amended after its first approval: A-1, the last amendment, was approved in 2c6357c1, and `git diff 2c6357c1 00f9460a` over these files shows what changed since.
- `kirunak/tasks/sentry-7817278407-original-failure/steps/S-9/in/evidence/`: what the steps produced (test reports, measurements, screenshots, logs).

The repo itself is readable: read the code at head to check the change against it.

## The task's lines, quoted from the frozen file

- AC-1 On or after 2026-12-07, Sentry 7817278407 and every web-app event of the vinto project since 2026-11-10 are read, and what was found is written in notes.md. [owner 2026-12-07 Q-9]
- AC-2 If such an event shows the original failure, it is fixed, with a test named for the report and seen to fail before the fix. [owner 2026-12-07 Q-1]
- AC-3 If no such event exists by 2026-12-07, review.md records the original failure as dropped, with the dates read. [owner 2026-12-07 Q-9]
- AC-4 A unit test holds that a coroutine failure whose CoroutineExceptionHandler throws too yields one web report that carries both failures. It is written first and seen to fail before the code it checks exists. [owner 2026-12-07 Q-4] [owner 2026-12-07 Q-6]
- AC-5 A proof web build, served on this Mac and run in Chrome, throws that crash once, and its event reaches Sentry. [owner 2026-12-07 Q-3] [owner 2026-12-07 Q-5]
- AC-6 node ~/sources/gulnya/tools/sentry-readable.mjs reads that event back as readable, and the wasm frames of both halves carry a Kotlin file and line. [owner 2026-12-07 Q-1] [owner 2026-12-07 Q-6]
- AC-7 Sentry lists the proof build's debug file under Debug Files with its sources, uploaded through tools/wasm-symbols.mjs. [owner 2026-12-07 Q-1] [owner 2026-12-07 Q-6]
- AC-8 A test fails if the bundle that deploy-web.yml or preview-web.yml publishes carries the proof trigger. [owner 2026-12-07 Q-6]
- E-1 The original failure may now arrive under a different issue title, because the report chains both failures; an event under that issue counts for AC-1 and AC-2. [owner 2026-12-07 Q-1] [from kirunak/tasks/sentry-7817278407-original-failure/bug.md Questions 1]
- E-2 The proof event is told apart from a 1.5 build's by its own dist. [owner 2026-12-07 Q-6]
- O-1 A repeatable end-to-end check (headless Chrome, then a read from Sentry) kept in the repository: the proof runs once, and the kept test is a unit test. [owner 2026-12-07 Q-4] [owner 2026-12-07 Q-5]

## Write `kirunak/tasks/sentry-7817278407-original-failure/review.md`

Write `kirunak/tasks/sentry-7817278407-original-failure/review.md` in the grammar below: a row per AC and E, none missing and none extra.

- `met` only with evidence you verified yourself: a test you can name and whose assertion you read, a file and
  line, a measurement in `evidence/`, a screenshot in `evidence/`. A `met` row's evidence starts with one of
  `test <Name> (<path>:<line>)` (the name as it appears in that file), `file <path>:<line>`,
  `measure <path>` or `screenshot <path>`. Paths are from the repo root, or from the task's folder for
  `evidence/`, and must exist at head 00f9460a.
- When you cannot verify (a device, the owner's eye or ear), say `needs device` or `needs owner`, never guess
  `met`. The row says what to check: it becomes an item of the owner's checklist. It names the files it concerns,
  so a later review can carry it; a row that names none is checked again by every later review.
- A `not met` row names what is wrong, and every place the same fault holds that you can find: the same element in
  each theme, on each ground, screen, platform and locale. It says where you looked, so one fix answers all of them.
- The last line is `verdict: met` only when every row is `met`; else `verdict: not met (<ids>)` with the rows not
  met; else `verdict: needs owner (<ids>)` with the rows that need a device or the owner.

```markdown
---
task: vinto/sentry-7817278407-original-failure
reviewed: 2026-12-07
head: 00f9460a
base: 127a9a18
session: 63b84afe-6747-4bc1-b12a-450ed46881b0
---

| id | verdict | evidence |
| --- | --- | --- |
| AC-1 | met | test <Name> (<path>:<line>) |
| E-1 | needs device | <what to check, on what> |

## Findings
- <id>: <what is wrong, or what the owner should know>

verdict: needs owner (E-1)
```

## Rules

- One bounded job: about 100 calls at most.
- Read with ranges: find the place with `grep -n` first, then read only the lines you need.
- No heavy job and no agents.
- The task file is frozen: never edit it. When you end, `k review check vinto/sentry-7817278407-original-failure` checks `kirunak/tasks/sentry-7817278407-original-failure/review.md`; a review
  that fails the grammar fails the step.
