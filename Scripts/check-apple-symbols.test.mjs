#!/usr/bin/env node
// A COPY of the portfolio's test of the Apple symbol check, `tools/check-apple-symbols.test.mjs` in
// gulnya, as of gulnya commit c9a57054 (2026-12-06), with its fixtures in Scripts/fixtures/apple-symbols/.
// Two changes only: the command line test runs Scripts/ rather than tools/, and the last test holds the
// check's own copy to the commit its header names. Vinto builds without ../gulnya checked out; change the
// check there, then copy both again.
/**
 * The per-slice symbol check, against recorded `dwarfdump --uuid` output and recorded Sentry answers.
 * Run: node --test Scripts/check-apple-symbols.test.mjs
 *
 * Lifted with the check from asilak (Scripts/check-apple-symbols.test.mjs at c54c9fa9d), whose fixtures
 * it keeps, and given one recorded from Vinto (vinto/ios-crash-frames-have-no-lines S-1).
 *
 * Why: Asilak 1.4 (1191) reached testers with the app's executable in Sentry under the app's debug id and no
 * dSYM. A check that only asks "is the id there?" passes that build. These tests hold the check to its rules
 * (asilak's kirunak task every-binary-has-its-dsym, AC-1, AC-2, E-1 to E-3): a slice with a dSYM needs a
 * debug file, a library without one needs a symbol table, the app, an extension or the watch app without a
 * dSYM in the archive is refused, and an unreadable Sentry is refused at once. Nothing here touches the
 * network, Xcode or the disk outside a temp folder.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, realpathSync, symlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, posix } from "node:path";
import { fileURLToPath } from "node:url";
import { runCheck, findMachO, archiveBinaries, sentryConfig } from "./check-apple-symbols.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const fixtures = join(here, "fixtures", "apple-symbols");
const load = (name) => JSON.parse(readFileSync(join(fixtures, name), "utf8"));
const config = { base: "https://sentry.example", org: "o", project: "p", token: "t" };
const pathOf = (line) => line.replace(/^UUID: \S+ \(\S+\) /, "");

/** The archive's binaries and `dwarfdump`, played back from a fixture's recorded lines. */
function disk(fx) {
  const files = [...new Set(fx.dwarfdump.map(pathOf))].map((p) => `${fx.archive}/${p}`);
  return {
    archive: fx.archive,
    binaries: () => ({
      products: files.filter((f) => f.includes("/Products/")),
      dsyms: files.filter((f) => f.includes("/dSYMs/")),
    }),
    dwarfdump: (list) =>
      fx.dwarfdump
        .filter((l) => list.includes(`${fx.archive}/${pathOf(l)}`))
        .map((l) => l.replace(pathOf(l), `${fx.archive}/${pathOf(l)}`))
        .join("\n"),
  };
}

/** Sentry's dsyms listing, answered from a map of debug id to files; records every call. */
function sentry(answers, calls = []) {
  return async (url, init) => {
    calls.push({ url, init });
    const id = new URL(url).searchParams.get("query");
    return new Response(JSON.stringify(answers[id] ?? []), { status: 200 });
  };
}

function check(fx, over = {}) {
  const calls = [];
  const sleeps = [];
  const result = runCheck({
    ...disk(fx),
    fetch: sentry(fx.sentry, calls),
    sleep: async (ms) => { sleeps.push(ms); },
    config,
    ...over,
  });
  return result.then((r) => ({ ...r, calls, sleeps }));
}

const short = (r) => r.slices.filter((s) => !s.ok).map((s) => `${s.path} ${s.arch}`).sort();

test("Vinto 1.5 (694), recorded: refuses the app, whose id holds only its executable in Sentry",
  async () => {
    const r = await check(load("Vinto-694.json"));
    assert.equal(r.ok, false);
    assert.equal(r.slices.length, 1);
    assert.deepEqual(short(r), ["Vinto.app/Vinto arm64"]);
    const app = r.slices[0];
    assert.equal(app.uuid, "3f025f28-b359-350f-b2fc-78f92d3866a3");
    assert.equal(app.hasDsym, true, "the archive holds the app's dSYM");
    assert.equal(app.holds, "exe: symtab+unwind", "Sentry has the executable under the app's id, no dSYM");
    assert.match(app.reason, /no debug file in Sentry/);
    assert.equal(r.sleeps.reduce((a, b) => a + b, 0), 30_000, "asked again for half a minute, then refused");
    assert.equal(r.lines.at(-1), "Vinto.xcarchive: 1 slices, 0 ok, 1 short: refused");
  });

test("1191 iOS, recorded: refuses the app, the watch app, the complication and the Swift library",
  async () => {
  const r = await check(load("Asilak-1191.json"));
  assert.equal(r.ok, false);
  assert.equal(r.slices.length, 10);
  const watch = "Asilak.app/Watch/WatchStudy Watch App.app";
  assert.deepEqual(short(r), [
    "Asilak.app/Asilak arm64",
    "Asilak.app/Frameworks/libswiftCompatibilitySpan.dylib arm64",
    "Asilak.app/Frameworks/libswiftCompatibilitySpan.dylib arm64e",
    `${watch}/PlugIns/WatchComplicationExtension.appex/WatchComplicationExtension arm64`,
    `${watch}/PlugIns/WatchComplicationExtension.appex/WatchComplicationExtension arm64_32`,
    `${watch}/WatchStudy Watch App arm64`,
    `${watch}/WatchStudy Watch App arm64_32`,
  ]);
  const app = r.slices.find((s) => s.path === "Asilak.app/Asilak");
  assert.equal(app.hasDsym, true);
  assert.match(app.holds, /^exe: /, "the executable under the app's id is not its debug file");
});

test("1191 Mac, recorded: refuses both app slices and the three Swift library slices", async () => {
  const r = await check(load("Asilak-mac-1191.json"));
  assert.equal(r.ok, false);
  assert.equal(r.slices.length, 7);
  assert.deepEqual(short(r), [
    "Asilak.app/Contents/Frameworks/libswiftCompatibilitySpan.dylib arm64",
    "Asilak.app/Contents/Frameworks/libswiftCompatibilitySpan.dylib arm64e",
    "Asilak.app/Contents/Frameworks/libswiftCompatibilitySpan.dylib x86_64",
    "Asilak.app/Contents/MacOS/Asilak arm64",
    "Asilak.app/Contents/MacOS/Asilak x86_64",
  ]);
});

test("1074 (hand-built from design.md D1): refuses only the two Swift library slices", async () => {
  const r = await check(load("Asilak-1074.handbuilt.json"));
  assert.equal(r.ok, false);
  assert.deepEqual(short(r), [
    "Asilak.app/Frameworks/libswiftCompatibilitySpan.dylib arm64",
    "Asilak.app/Frameworks/libswiftCompatibilitySpan.dylib arm64e",
  ]);
});

test("1074 with the library's symbol table present (hand-built): passes, a library needs no dSYM",
  async () => {
  const r = await check(load("Asilak-1074-library-present.handbuilt.json"));
  assert.equal(r.ok, true, r.lines.join("\n"));
  assert.ok(r.slices.some((s) => !s.hasDsym && !s.needsDsym && s.ok));
});

/** Hand-built from 1074: the dSYMs of the given bundles taken out of the archive, Sentry unchanged. */
function without(fx, bundle) {
  return { ...fx, dwarfdump: fx.dwarfdump.filter((l) => !pathOf(l).startsWith(`dSYMs/${bundle}`)) };
}

test("the app with no dSYM in the archive (hand-built) is refused even though Sentry has a debug file",
  async () => {
  const r = await check(without(load("Asilak-1074-library-present.handbuilt.json"), "Asilak.app.dSYM"));
  assert.equal(r.ok, false);
  assert.deepEqual(short(r), ["Asilak.app/Asilak arm64"]);
  assert.match(r.slices.find((s) => !s.ok).reason, /no dSYM in the archive/);
});

test("an extension or the watch app with no dSYM (hand-built) is refused like the app", async () => {
  let fx = load("Asilak-1074-library-present.handbuilt.json");
  fx = without(without(fx, "ShareExtension.appex.dSYM"), "WatchStudy Watch App.app.dSYM");
  const r = await check(fx);
  assert.deepEqual(short(r), [
    "Asilak.app/PlugIns/ShareExtension.appex/ShareExtension arm64",
    "Asilak.app/Watch/WatchStudy Watch App.app/WatchStudy Watch App arm64",
    "Asilak.app/Watch/WatchStudy Watch App.app/WatchStudy Watch App arm64_32",
  ]);
});

test("a product binary that prints no debug id (hand-built) is refused by name", async () => {
  const fx = load("Asilak-1074-library-present.handbuilt.json");
  const d = disk(fx);
  const silent = `${fx.archive}/Products/Applications/Asilak.app/Frameworks/NoUuid.framework/NoUuid`;
  const r = await check(fx, {
    binaries: () => { const b = d.binaries(); return { ...b, products: [...b.products, silent] }; },
  });
  assert.equal(r.ok, false);
  assert.match(r.error ?? "", /no debug id/);
  const where = "Asilak.app/Frameworks/NoUuid.framework/NoUuid";
  const named = (l) => l.includes("no debug id") && l.includes(where);
  assert.ok(r.lines.some(named), r.lines.join("\n"));
});

test("Sentry answering 401 (hand-built) refuses at once, with no retry", async () => {
  const calls = [];
  const r = await check(load("Asilak-1074-library-present.handbuilt.json"), {
    fetch: async (url) => {
      calls.push(url);
      return new Response('{"detail":"Invalid token"}', { status: 401 });
    },
  });
  assert.equal(r.ok, false);
  assert.match(r.error, /401/);
  assert.equal(calls.length, 1);
  assert.deepEqual(r.sleeps, []);
});

test("Sentry timing out or answering 5xx (hand-built) refuses at once", async () => {
  const timeout = await check(load("Asilak-1074-library-present.handbuilt.json"), {
    fetch: async () => {
      throw new DOMException("The operation was aborted due to timeout", "TimeoutError");
    },
  });
  assert.equal(timeout.ok, false);
  assert.match(timeout.error, /timeout/i);
  assert.deepEqual(timeout.sleeps, []);
  const down = await check(load("Asilak-1074-library-present.handbuilt.json"), {
    fetch: async () => new Response("bad gateway", { status: 502 }),
  });
  assert.equal(down.ok, false);
  assert.match(down.error, /502/);
});

test("a slice Sentry lists nothing for is asked again for about half a minute, then refused", async () => {
  const fx = load("Asilak-1074-library-present.handbuilt.json");
  const late = Object.keys(fx.sentry)[0];
  let asked = 0;
  const answers = { ...fx.sentry };
  const r = await check(fx, {
    fetch: async (url) => {
      const id = new URL(url).searchParams.get("query");
      if (id === late && ++asked < 3) return new Response("[]", { status: 200 });
      return new Response(JSON.stringify(answers[id] ?? []), { status: 200 });
    },
  });
  assert.equal(r.ok, true, "it appeared on the third ask");
  assert.equal(asked, 3);

  delete answers[late];
  const never = await check({ ...fx, sentry: answers });
  assert.equal(never.ok, false);
  const total = never.sleeps.reduce((a, b) => a + b, 0);
  assert.ok(total >= 25_000 && total <= 35_000, `waited ${total} ms`);
  assert.equal(never.calls.filter((c) => c.url.includes(late)).length, 1 + never.sleeps.length);
});

/** The 1074 fixture with the app's id answering only its executable for the first `exeFor` asks. */
function exeFirst(exeFor) {
  const fx = load("Asilak-1074-library-present.handbuilt.json");
  const id = "442cf43b-0000-4000-8000-000000000001";
  const exe = [{ debugId: id, objectName: "Asilak", data: { type: "exe", features: ["symtab", "unwind"] } }];
  let asked = 0;
  return {
    fx,
    fetch: async (url) => {
      const q = new URL(url).searchParams.get("query");
      const body = q === id && ++asked <= exeFor ? exe : fx.sentry[q] ?? [];
      return new Response(JSON.stringify(body), { status: 200 });
    },
  };
}

test("a slice whose executable is listed before its debug file is asked again, and passes once it appears",
  async () => {
    const { fx, fetch } = exeFirst(1);
    const r = await check(fx, { fetch });
    assert.equal(r.ok, true, r.lines.join("\n"));
    assert.deepEqual(r.sleeps, [5_000]);
  });

test("a slice with only its executable in Sentry for the whole window is refused after half a minute",
  async () => {
  const { fx, fetch } = exeFirst(Infinity);
  const r = await check(fx, { fetch });
  assert.equal(r.ok, false);
  assert.deepEqual(short(r), ["Asilak.app/Asilak arm64"]);
  assert.match(r.slices.find((s) => !s.ok).reason, /no debug file in Sentry/);
  assert.equal(r.sleeps.reduce((a, b) => a + b, 0), 30_000);
});

test("the app with no dSYM in the archive is refused without waiting: Sentry cannot change that",
  async () => {
  const r = await check(without(load("Asilak-1074-library-present.handbuilt.json"), "Asilak.app.dSYM"));
  assert.equal(r.ok, false);
  assert.deepEqual(r.sleeps, []);
});

test("it only reads: every call is a GET to the dsyms listing, every slice asked, with the token as a bearer",
  async () => {
    const r = await check(load("Asilak-mac-1191.json"), { sleep: async () => {} });
    const first = r.calls.filter((c, i, all) => all.findIndex((d) => d.url === c.url) === i);
    assert.equal(first.length, 7);
    for (const c of r.calls) {
      const listing = "https://sentry.example/api/0/projects/o/p/files/dsyms/?query=";
      assert.ok(c.url.startsWith(listing), c.url);
      assert.match(c.url.slice(listing.length), /^[0-9a-f-]{36}$/);
      assert.equal(c.init?.method ?? "GET", "GET");
      assert.equal(c.init.headers.Authorization, "Bearer t");
    }
  });

test("one line per slice (verdict, arch, debug id, path, dSYM, Sentry) and a summary line", async () => {
  const r = await check(load("Asilak-1191.json"));
  assert.equal(r.lines.length, 11);
  const slice = /^(ok|short) +arm64e? +[0-9a-f-]{36} +Asilak\.app\/\S.* +dSYM: (yes|no) +Sentry: /;
  assert.match(r.lines[0], slice);
  assert.match(r.lines.at(-1), /Asilak-1191\.xcarchive: 10 slices, 3 ok, 7 short: refused/);
});

test("the slices come from every Mach-O under the app and every dSYM's DWARF file", () => {
  const root = mkdtempSync(join(tmpdir(), "apple-symbols-"));
  const archive = join(root, "A.xcarchive");
  const put = (rel, bytes) => {
    mkdirSync(dirname(join(archive, rel)), { recursive: true });
    writeFileSync(join(archive, rel), Buffer.concat([Buffer.from(bytes), Buffer.alloc(64)]));
  };
  put("Products/Applications/A.app/A", [0xcf, 0xfa, 0xed, 0xfe]);
  put("Products/Applications/A.app/Frameworks/S.framework/S", [0xca, 0xfe, 0xba, 0xbe]);
  put("Products/Applications/A.app/Frameworks/l.dylib", [0xca, 0xfe, 0xba, 0xbf]);
  put("Products/Applications/A.app/Info.plist", [0x62, 0x70, 0x6c, 0x69]);
  put("Products/Applications/A.app/icon.png", [0x89, 0x50, 0x4e, 0x47]);
  put("dSYMs/A.app.dSYM/Contents/Resources/DWARF/A", [0xcf, 0xfa, 0xed, 0xfe]);
  put("dSYMs/A.app.dSYM/Contents/Info.plist", [0x3c, 0x3f, 0x78, 0x6d]);
  const app = join(archive, "Products/Applications/A.app");
  assert.deepEqual(findMachO(app).map((f) => f.slice(app.length + 1)).sort(), [
    "A", "Frameworks/S.framework/S", "Frameworks/l.dylib",
  ]);
  const b = archiveBinaries(archive);
  assert.equal(b.products.length, 3);
  assert.deepEqual(b.dsyms, [posix.join(archive, "dSYMs/A.app.dSYM/Contents/Resources/DWARF/A")]);
});

test("Sentry's org, project and token come from the environment, else ~/.sentryclirc, never a default",
  () => {
  const rc = "[auth]\ntoken=rc-token\n\n[defaults]\norg=rc-org\nproject=rc-project\n";
  assert.deepEqual(sentryConfig({ SENTRY_AUTH_TOKEN: "e", SENTRY_ORG: "eo", SENTRY_PROJECT: "ep" }, rc),
    { base: "https://sentry.io", org: "eo", project: "ep", token: "e" });
  assert.deepEqual(sentryConfig({}, rc),
    { base: "https://sentry.io", org: "rc-org", project: "rc-project", token: "rc-token" });
  assert.throws(() => sentryConfig({ SENTRY_ORG: "o", SENTRY_PROJECT: "p" }, ""), /token/);
  assert.throws(() => sentryConfig({ SENTRY_AUTH_TOKEN: "e", SENTRY_PROJECT: "p" }, ""), /org/);
  assert.throws(() => sentryConfig({ SENTRY_AUTH_TOKEN: "e", SENTRY_ORG: "o" }, ""), /project/);
});

test("no project in the environment or the rc is refused, naming where to set it, and no app is assumed",
  () => {
  // The rc this Mac has: a token and an org, no project. Every app shares it, so a default would ask the
  // wrong one.
  const rc = "[auth]\ntoken=rc-token\n\n[defaults]\norg=some-org\n";
  let message = "";
  try {
    sentryConfig({}, rc);
  } catch (e) {
    message = e.message;
  }
  assert.match(message, /^no Sentry project: /);
  assert.match(message, /SENTRY_PROJECT/);
  assert.match(message, /~\/\.sentryclirc/);
  assert.doesNotMatch(message, /asilak|sentry-env\.sh/i);
});

test("nothing below the check's header names one app: no app's project, org, script or archive", () => {
  // The header names where the check came from (asilak's commit) and how apps copy it; the code names nobody.
  const source = readFileSync(join(here, "check-apple-symbols.mjs"), "utf8");
  const code = source.slice(source.indexOf("*/") + 2);
  assert.doesNotMatch(code, /asilak|vinto|echo-xl|sentry-env\.sh|Scripts\//i);
});

test("run through a symlinked repo path, the command line still runs: a missing archive exits non-zero",
  () => {
  // Node resolves symlinks in import.meta.url but not in process.argv[1]; a guard comparing the two
  // skipped main(), printed nothing and exited 0, which a caller took as a pass (asilak S-8 review F-1).
  const dir = realpathSync(mkdtempSync(join(tmpdir(), "check-apple-symbols-link-")));
  const repo = join(dir, "repo");
  symlinkSync(realpathSync(join(here, "..")), repo);
  const env = { ...process.env, HOME: dir };
  for (const k of ["SENTRY_AUTH_TOKEN", "SENTRY_ORG", "SENTRY_PROJECT", "SENTRY_URL"]) delete env[k];
  const cli = join(repo, "Scripts", "check-apple-symbols.mjs");
  const r = spawnSync(process.execPath, [cli, join(dir, "missing.xcarchive")],
    { cwd: dir, env, encoding: "utf8" });
  assert.notEqual(r.status, 0, `stdout: ${r.stdout}\nstderr: ${r.stderr}`);
  assert.match(r.stderr, /check-apple-symbols: /);
});

test("the check is gulnya's, byte for byte below its header, at the commit the header names", (t) => {
  // Vinto's build reads no gulnya file, so the copy can drift unseen; this reads gulnya only when it is
  // checked out beside Vinto, and skips otherwise.
  const copy = readFileSync(join(here, "check-apple-symbols.mjs"), "utf8");
  const commit = copy.match(/as of gulnya commit ([0-9a-f]{7,40})/)?.[1];
  assert.ok(commit, "the copy's header names no gulnya commit");
  const gulnya = join(here, "..", "..", "gulnya");
  const r = spawnSync("git", ["-C", gulnya, "show", `${commit}:tools/check-apple-symbols.mjs`],
    { encoding: "utf8" });
  if (r.status !== 0) {
    t.skip(`${gulnya} at ${commit} not readable here: ${r.stderr.trim()}`);
    return;
  }
  const below = (text) => text.slice(text.search(/^\/\*\*/m));
  assert.equal(below(copy), below(r.stdout), `Scripts/check-apple-symbols.mjs differs from gulnya ${commit}`);
});
