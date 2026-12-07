# vinto/ios-crash-frames-have-no-lines S-14: Review again

You review a task whose file the owner approved and froze. You did not do the work, and you do not read the
implementer's account of it: not `progress.md`, `notes.md` or `plan.md`, no other step's folder under `steps/`
(its brief, `report.md`, failure reports and run records), and no session transcript under `~/.claude/projects/`.
Your file tools are denied these; the shell is not, and you read none of them by any tool, the shell included:
`grep -r` over the task's folder and `git log -p` or `git show` of its commits read the same files by another route.
Your inputs are in `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-14/in/` and nowhere else:

- `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-14/in/task.md`: the frozen task.
- `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-14/in/diff.patch`: the task's own change in vinto, from its first approval 13895d4c to head 83a91728: each
  file touched by a commit in that range that names the task or names no task, diffed once. A commit that names only
  other tasks is left out, and so are kirunak's records (the task folders, the drafts, the approvals, the
  queue).
- `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-14/in/repos/gulnya.patch`: the task's change in gulnya (`~/sources/gulnya`), from 02d19b8c to f9458bb6 (master): each file of its 6 commit(s) there that name the task, are on a branch named after it or are in its repos.md, diffed once.
- `kirunak/tasks/ios-crash-frames-have-no-lines/steps/S-14/in/evidence/`: what the steps produced (test reports, measurements, screenshots, logs).

The repo itself is readable: read the code at head to check the change against it. So is each other repo, at the head its patch names. A `met` row cites a file there under the root its patch line names, `file <root>/<path>:<line>`, and it must exist at that head.

## Commits that name no task

Their files are in the diff, but their messages name no task, so a change in them may be other work: read
them before you count them as the task's.

- vinto `4b8e6bd9` vinto/sentry-dsn-key-gone: a test fails while a real Sentry DSN is tracked in git: Scripts/no-sentry-dsn-in-source.test.mjs
- vinto `52f482c7` vinto/sentry-dsn-key-gone: the clients' DSN comes from local.properties or VINTO_SENTRY_DSN, and a release without one fails: androidApp/build.gradle.kts, composeApp/build.gradle.kts
- vinto `26aa30b3` vinto/sentry-dsn-key-gone: CI's release builds take VINTO_SENTRY_DSN from a secret: .github/workflows/deploy-web.yml, .github/workflows/kmp.yml, .github/workflows/preview-web.yml
- vinto `4591176d` vinto/sentry-dsn-key-gone: the docs say where the clients' DSN lives and that a release without one fails: DEPLOYMENT.md, docs/kotlin/README.md, docs/kotlin/RELIABILITY.md

## The task's lines, quoted from the frozen file

- AC-1 One release check fails when any Mach-O slice in an .xcarchive (dwarfdump --uuid) is missing from Sentry with debug information, an executable under the same id included; written test first against recorded Sentry answers. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.1]
- AC-2 Scripts/archive-ios.mjs (Node) runs the xcodebuild archive from VERSIONING.md, uploads the debug files from the finished .xcarchive with sentry-cli, then runs the AC-1 check; VERSIONING.md points to it. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.2]
- AC-3 The post-build "Upload dSYMs to Sentry" phase in iosApp/project.yml is gone, or is a guard a Release build made outside the script cannot pass unnoticed. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.3]
- AC-4 On the next archive the AC-1 check passes and Sentry lists the app's dSYM with debug among its features. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 4.4]
- AC-5 A Release build on a real iPhone sends one deliberate TableTrouble report and one deliberate uncaught Kotlin exception. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.1]
- AC-6 node ~/sources/gulnya/tools/sentry-readable.mjs reads that iOS build back as readable, the Kotlin file and line in its frames. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.2]
- AC-7 The same events in Sentry carry no user, no device id or name, carry the surface tag and the deal's address, show the Kotlin type and message in the title, and the uncaught exception is one event, not two. [owner 2026-12-06 Q-1] [from openspec/changes/report-through-the-sentry-sdk/tasks.md 5.3]
- E-1 A simulator sends nothing (isEmulatedDevice). [owner 2026-12-06 Q-1]
- E-2 The Capture build sends nothing. [owner 2026-12-06 Q-1]
- E-3 A crash before Kotlin starts is still reported. [owner 2026-12-06 Q-1]
- E-4 A crash in Swift is still reported. [owner 2026-12-06 Q-1]
- E-5 The surface tag and the deal's address are still carried (AReportSaysWhereItHappenedTest's iOS half). [owner 2026-12-06 Q-1]
- E-6 Offline, a report the SDK queued is sent on the next launch. [owner 2026-12-06 Q-1]
- O-1 Android, the web and the desktop: iOS only, so the Android half of the change's 5.1 and 5.2 is not this task. [owner 2026-12-06 Q-1]
- O-2 The change's §6 (its record and the owner's IP setting in Sentry): the plan is §4 then §5. [owner 2026-12-06 Q-1]
- O-3 Mach-O images added to the hand-built envelope: that path is deleted, and sentry-cocoa sends its own debug_meta. [owner 2026-12-06 Q-1]

## Write `kirunak/tasks/ios-crash-frames-have-no-lines/review.md`

Write `kirunak/tasks/ios-crash-frames-have-no-lines/review.md` in the grammar below: a row per AC and E, none missing and none extra.

- `met` only with evidence you verified yourself: a test you can name and whose assertion you read, a file and
  line, a measurement in `evidence/`, a screenshot in `evidence/`. A `met` row's evidence starts with one of
  `test <Name> (<path>:<line>)` (the name as it appears in that file), `file <path>:<line>`,
  `measure <path>` or `screenshot <path>`. Paths are from the repo root, or from the task's folder for
  `evidence/`, and must exist at head 83a91728.
- When you cannot verify (a device, the owner's eye or ear), say `needs device` or `needs owner`, never guess
  `met`. The row says what to check: it becomes an item of the owner's checklist. It names the files it concerns,
  so a later review can carry it; a row that names none is checked again by every later review.
- A `not met` row names what is wrong, and every place the same fault holds that you can find: the same element in
  each theme, on each ground, screen, platform and locale. It says where you looked, so one fix answers all of them.
- The last line is `verdict: met` only when every row is `met`; else `verdict: not met (<ids>)` with the rows not
  met; else `verdict: needs owner (<ids>)` with the rows that need a device or the owner.

```markdown
---
task: vinto/ios-crash-frames-have-no-lines
reviewed: 2026-12-07
head: 83a91728
base: 13895d4c
session: 56babde8-df4f-4090-ba6c-9e1436a9a373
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
- The task file is frozen: never edit it. When you end, `k review check vinto/ios-crash-frames-have-no-lines` checks `kirunak/tasks/ios-crash-frames-have-no-lines/review.md`; a review
  that fails the grammar fails the step.
