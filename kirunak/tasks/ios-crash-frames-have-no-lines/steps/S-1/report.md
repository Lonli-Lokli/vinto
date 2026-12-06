# S-1: the shared Apple symbol check in gulnya, and its first real run on Vinto

## Commits

gulnya master, five commits, because SLAP refused one of 854 lines:
- ef77da80: the fixtures
- 1337a7df: the test, first half
- 4b1c42fd: the test, second half
- ab462f9a: the check, first part
- c9a57054: the whole check. An app's copy names this commit in its header.

asilak: 0e5b84049, the draft `asilak/apple-symbols-from-gulnya` alone. Nothing is committed in vinto.

## Files

- gulnya/tools/check-apple-symbols.mjs: the logic of asilak c54c9fa9d, with nothing asilak-only left. Its header says where it was lifted from, that it is the portfolio's one copy, and that an app copies it into Scripts/ naming the gulnya commit. A missing token, org or project is refused (`no Sentry <key>: set SENTRY_<KEY>, or <key> under [<section>] in ~/.sentryclirc; none is assumed`).
- gulnya/tools/check-apple-symbols.test.mjs: 21 tests. Asilak's 18, plus three new ones: Vinto 694 as recorded, a missing project refused, and no app named below the header. The session reran them: 21 pass, 0 fail.
- gulnya/tools/fixtures/apple-symbols/: asilak's four fixtures, plus Vinto-694.json (recorded 2026-12-06, no credentials).
- evidence/S-1-check.txt: the failing-first runs (the module missing; then 2 of 21 failing against asilak's check unchanged), the green run, and the real check's output.

## The real run

2026-12-06T21:34:48Z, GET only, exit 1:

    short  arm64  3f025f28-b359-350f-b2fc-78f92d3866a3  Vinto.app/Vinto  dSYM: yes  Sentry: exe: symtab+unwind  (no debug file in Sentry)
    Vinto.xcarchive: 1 slices, 0 ok, 1 short: refused

- The archive (1.5, build 694, arm64) has one Mach-O, the app; its dSYM has the same UUID. It has no frameworks.
- Sentry holds only the executable under that UUID (uploaded 2026-10-13T06:38:10Z) and no debug file. The dSYM never reached Sentry. That is the bug as reported: frames with no file and no line.

## Left

- ~/.sentryclirc names no project, so every run sets SENTRY_PROJECT=vinto. S-2's archive-ios.mjs sets it.
- Vinto's Scripts/ copy, naming c9a57054, is S-2.
- Once, by mistake, the agent ran `python3 -c 1`, which does nothing. No Python is in any file.
- The agent could not write this report itself (the harness refused it); the session wrote it from the agent's text and checked the commits and tests.
