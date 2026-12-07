#!/usr/bin/env node
/**
 * The iosApp target's post-build guard, read out of iosApp/project.yml and run by `sh` over the build
 * settings Xcode gives a script phase: an archive (`ACTION=install`) or a build, in Debug, Release or
 * Capture, with or without VINTO_SYMBOLS_AFTER_ARCHIVE. A stub sentry-cli first on PATH records any call.
 * Run: node --test Scripts/archive-ios-guard.test.mjs
 *
 * Why (vinto/ios-crash-frames-have-no-lines): the phase that stood here uploaded dSYMs from inside the build,
 * and Vinto 1.5 (694) still reached Sentry with no dSYM. The upload and its check now run on the finished
 * archive in Scripts/archive-ios.mjs, so the phase only refuses a Release archive that script did not start.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..");
const NAME = "Release archives only through Scripts/archive-ios.mjs";

/** The iosApp target's post-build phases, in order: `{ name, script }`, the script unindented. */
function postBuildPhases() {
  const lines = readFileSync(join(repo, "iosApp", "project.yml"), "utf8").split("\n");
  const start = lines.findIndex((l) => l === "    postBuildScripts:");
  assert.ok(start >= 0, "iosApp/project.yml has no postBuildScripts");
  const phases = [];
  for (let i = start + 1; i < lines.length && (lines[i] === "" || lines[i].startsWith("     ")); i++) {
    const name = lines[i].match(/^ {6}- name: (.+)$/);
    if (name) phases.push({ name: name[1], script: "" });
    if (lines[i] === "        script: |") {
      const body = [];
      for (i++; i < lines.length && (lines[i] === "" || lines[i].startsWith("          ")); i++) {
        body.push(lines[i].slice(10));
      }
      phases.at(-1).script = body.join("\n");
      i--;
    }
  }
  return phases;
}

/** The phase between "Stamp build number" and "Capture check", where the dSYM upload used to be. */
function guard() {
  const phases = postBuildPhases();
  const at = phases.findIndex((p) => p.name === "Stamp build number");
  assert.equal(phases[at + 2]?.name, "Capture check", phases.map((p) => p.name).join(", "));
  return phases[at + 1];
}

function runGuard(settings) {
  const root = mkdtempSync(join(tmpdir(), "archive-guard-"));
  const bin = join(root, "bin");
  mkdirSync(bin);
  const log = join(root, "sentry-cli.log");
  writeFileSync(join(bin, "sentry-cli"), `#!/bin/sh\necho "$@" >> '${log}'\nexit 0\n`);
  chmodSync(join(bin, "sentry-cli"), 0o755);
  const env = { PATH: `${bin}:/usr/bin:/bin`, HOME: root, SRCROOT: join(repo, "iosApp"),
    DWARF_DSYM_FOLDER_PATH: join(root, "dSYMs"), ...settings };
  const r = spawnSync("/bin/sh", ["-c", guard().script], { env, encoding: "utf8" });
  return { ...r, out: r.stdout + r.stderr, uploads: existsSync(log) ? readFileSync(log, "utf8") : "" };
}

const passing = [
  { CONFIGURATION: "Debug", ACTION: "build" },
  { CONFIGURATION: "Debug", ACTION: "install" },
  { CONFIGURATION: "Release", ACTION: "build" },
  { CONFIGURATION: "Capture", ACTION: "build" },
  { CONFIGURATION: "Capture", ACTION: "install" },
  { CONFIGURATION: "Release", ACTION: "install", VINTO_SYMBOLS_AFTER_ARCHIVE: "1" },
];

test("the phase is named for what it does now", () => {
  assert.equal(guard().name, NAME);
});

test("Debug, Capture, a plain Release build and the script's own archive pass, and upload nothing", () => {
  for (const settings of passing) {
    const r = runGuard(settings);
    assert.equal(r.status, 0, `${JSON.stringify(settings)}\n${r.out}`);
    assert.equal(r.uploads, "", JSON.stringify(settings));
    assert.doesNotMatch(r.out, /error:/, JSON.stringify(settings));
  }
});

test("a Release archive the script did not start fails, naming node Scripts/archive-ios.mjs", () => {
  for (const flag of [undefined, "", "0", "yes"]) {
    const settings = { CONFIGURATION: "Release", ACTION: "install" };
    if (flag !== undefined) settings.VINTO_SYMBOLS_AFTER_ARCHIVE = flag;
    const r = runGuard(settings);
    assert.notEqual(r.status, 0, JSON.stringify(settings));
    assert.match(r.out, /error: .*`node Scripts\/archive-ios\.mjs`/, JSON.stringify(settings));
    assert.equal(r.uploads, "", JSON.stringify(settings));
  }
});

test("the archive script hands the guard its setting: the guard and the script name the same one", () => {
  assert.match(guard().script, /VINTO_SYMBOLS_AFTER_ARCHIVE/);
  const script = readFileSync(join(repo, "Scripts", "archive-ios.mjs"), "utf8");
  assert.match(script, /"VINTO_SYMBOLS_AFTER_ARCHIVE=1"/);
});

// The token is the guard's whole key: a doc that prints it gives a person a raw archive command that passes the
// guard with no upload and no check, which is build 694 again. Only the script hands it over, and only the guard
// reads it; project.pbxproj is xcodegen's output of project.yml. kirunak/ is the task's history, not a recipe.
test("no tracked file but the script, the guard and their tests names the guard's token", () => {
  const token = ["VINTO", "SYMBOLS", "AFTER", "ARCHIVE"].join("_");
  const allowed = ["Scripts/archive-ios.mjs", "Scripts/archive-ios.test.mjs", "Scripts/archive-ios-guard.test.mjs",
    "iosApp/project.yml", "iosApp/iosApp.xcodeproj/project.pbxproj"];
  const r = spawnSync("git", ["grep", "-l", "-F", token, "--", ".", ":(exclude)kirunak"],
    { cwd: repo, encoding: "utf8" });
  assert.ok(r.status === 0 || r.status === 1, r.stderr);
  const found = r.stdout.split("\n").filter(Boolean);
  assert.deepEqual(found.filter((f) => !allowed.includes(f)), []);
  assert.ok(found.includes("Scripts/archive-ios.mjs") && found.includes("iosApp/project.yml"), found.join(", "));
});
