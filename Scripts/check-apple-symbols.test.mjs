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

