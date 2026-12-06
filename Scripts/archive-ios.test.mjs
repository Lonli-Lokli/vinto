#!/usr/bin/env node
/**
 * Scripts/archive-ios.mjs, run for real from a copy of Scripts/ in a temp folder, with stub `xcodegen`,
 * `xcodebuild` and `sentry-cli` first on PATH and a stub check in place of Scripts/check-apple-symbols.mjs.
 * Every stub records its argv, its directory and the environment that matters; the stub xcodebuild writes
 * an archive folder where -archivePath says. Nothing here runs Xcode, touches Sentry or the repo's build/.
 * Run: node --test Scripts/archive-ios.test.mjs
 *
 * Why (vinto/ios-crash-frames-have-no-lines AC-2): Vinto 1.5 (694) shipped with its executable in Sentry and
 * no dSYM, so every iOS frame came back with no file and no line. The symbols now leave from the finished
 * archive, and Sentry is asked whether it holds them, before anything is exported: no export without a
 * passing check, and no flag that skips it.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmodSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync,
  writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const repo = realpathSync(join(dirname(fileURLToPath(import.meta.url)), ".."));
const ARG = "\x1f";
const FIELD = "\x1e";

/** A temp repo (Scripts/ with the script, build-number.sh and a stub check), stubs on PATH, a HOME. */
function setup({ rc = true } = {}) {
  const root = realpathSync(mkdtempSync(join(tmpdir(), "archive-ios-")));
  mkdirSync(join(root, "Scripts"));
  mkdirSync(join(root, "iosApp"));
  for (const name of ["archive-ios.mjs", "build-number.sh"]) {
    copyFileSync(join(repo, "Scripts", name), join(root, "Scripts", name));
  }
  chmodSync(join(root, "Scripts", "build-number.sh"), 0o755);
  const log = join(root, "calls.log");
  const record = (name) => `{ printf '%s' '${name}'; for a in "$@"; do printf '${ARG}%s' "$a"; done
printf '${FIELD}%s' "PWD=$PWD" "DEVELOPER_DIR=$DEVELOPER_DIR" \
  "VINTO_SYMBOLS_AFTER_ARCHIVE=$VINTO_SYMBOLS_AFTER_ARCHIVE"; printf '\\n'; } >> '${log}'`;
  writeFileSync(join(root, "Scripts", "check-apple-symbols.mjs"), `import { appendFileSync } from "node:fs";
import { basename } from "node:path";
const argv = process.argv.slice(2);
appendFileSync(${JSON.stringify(log)}, ["check", ...argv].join("${ARG}") + "${FIELD}" +
  ["PWD=" + process.cwd(), "SENTRY_ORG=" + process.env.SENTRY_ORG,
   "SENTRY_PROJECT=" + process.env.SENTRY_PROJECT].join("${FIELD}") + "\\n");
const out = process.env.STUB_CHECK_OUT ?? basename(argv[0]) + ": 1 slices, 1 ok, 0 short: passed";
if (out) console.log(out);
process.exitCode = Number(process.env.STUB_CHECK_EXIT ?? 0);
`);
  const bin = join(root, "bin");
  mkdirSync(bin);
  const stub = (name, body) => {
    writeFileSync(join(bin, name), `#!/bin/sh\n${record(name)}\n${body}\n`);
    chmodSync(join(bin, name), 0o755);
  };
  stub("xcodegen", `exit "\${STUB_XCODEGEN_EXIT:-0}"`);
  stub("sentry-cli", `exit "\${STUB_UPLOAD_EXIT:-0}"`);
  stub("xcodebuild", `last=""; path=""; prev=""
for a in "$@"; do [ "$prev" = "-archivePath" ] && path="$a"; prev="$a"; last="$a"; done
if [ "$last" = "archive" ]; then
  [ "\${STUB_ARCHIVE_EXIT:-0}" = 0 ] || exit "$STUB_ARCHIVE_EXIT"
  [ -n "\${STUB_NO_ARCHIVE:-}" ] || mkdir -p "$path/Products/Applications/Vinto.app"
  exit 0
fi
exit "\${STUB_EXPORT_EXIT:-0}"`);
  const home = join(root, "home");
  mkdirSync(home);
  if (rc) writeFileSync(join(home, ".sentryclirc"), "[auth]\ntoken=t\n");
  const archive = join(root, "build", "Vinto.xcarchive");

  const run = (args, env = {}, { path = `${bin}:/usr/bin:/bin` } = {}) => {
    const base = { ...process.env, PATH: path, HOME: home, BUILD_NUMBER: "777" };
    for (const k of ["DEVELOPER_DIR", "XCODE_SIGNING_ARGS", "SENTRY_AUTH_TOKEN", "SENTRY_ORG",
      "SENTRY_PROJECT", "STUB_CHECK_OUT"]) delete base[k];
    const r = spawnSync(process.execPath, [join(root, "Scripts", "archive-ios.mjs"), ...args],
      { cwd: root, env: { ...base, ...env }, encoding: "utf8" });
    const lines = existsSync(log) ? readFileSync(log, "utf8").trim().split("\n").filter(Boolean) : [];
    rmSync(log, { force: true });
    const calls = lines.map((line) => {
      const [argv, ...fields] = line.split(FIELD);
      const [cmd, ...rest] = argv.split(ARG);
      return { cmd, args: rest, env: Object.fromEntries(fields.map((f) => [f.slice(0, f.indexOf("=")),
        f.slice(f.indexOf("=") + 1)])) };
    });
    return { ...r, calls, names: calls.map(callName) };
  };
  return { root, archive, home, run };
}

/** `xcodebuild archive`, `xcodebuild export`, `check`, `sentry-cli`, `xcodegen`. */
const callName = (c) => {
  if (c.cmd !== "xcodebuild") return c.cmd;
  return c.args.includes("-exportArchive") ? "xcodebuild export" : `xcodebuild ${c.args.at(-1)}`;
};
const one = (r, name) => {
  const found = r.calls.filter((c) => callName(c) === name);
  assert.equal(found.length, 1, `${name}: ${found.length} calls; ran ${r.names.join(", ")}\n${r.stderr}`);
  return found[0];
};

test("archives as VERSIONING.md gives it, uploads the archive's debug files, then checks Sentry", () => {
  const { root, archive, run } = setup();
  const r = run([]);
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(r.names, ["xcodegen", "xcodebuild archive", "sentry-cli", "check"]);
  const gen = one(r, "xcodegen");
  assert.deepEqual(gen.args, ["generate", "--spec", "iosApp/project.yml", "--project", "iosApp"]);
  assert.equal(gen.env.PWD, root);
  const xb = one(r, "xcodebuild archive");
  assert.deepEqual(xb.args, ["-project", "iosApp/iosApp.xcodeproj", "-scheme", "iosApp", "-configuration",
    "Release", "-destination", "generic/platform=iOS", "-archivePath", archive, "-allowProvisioningUpdates",
    "CURRENT_PROJECT_VERSION=777", "VINTO_SYMBOLS_AFTER_ARCHIVE=1", "archive"]);
  assert.equal(xb.env.PWD, root);
  assert.equal(xb.env.DEVELOPER_DIR, "/Applications/Xcode-27.1.app/Contents/Developer");
  assert.equal(xb.env.VINTO_SYMBOLS_AFTER_ARCHIVE, "1");
  assert.deepEqual(one(r, "sentry-cli").args, ["debug-files", "upload", "--include-sources", "--wait",
    "--org", "echo-xl", "--project", "vinto", archive]);
  const check = one(r, "check");
  assert.deepEqual(check.args, [archive]);
  assert.equal(check.env.SENTRY_ORG, "echo-xl");
  assert.equal(check.env.SENTRY_PROJECT, "vinto");
});

test("the check is always Vinto's project, whatever SENTRY_ORG or SENTRY_PROJECT the shell carries", () => {
  const { run } = setup();
  const r = run([], { SENTRY_ORG: "other", SENTRY_PROJECT: "asilak" });
  assert.equal(r.status, 0, r.stderr);
  assert.equal(one(r, "check").env.SENTRY_ORG, "echo-xl");
  assert.equal(one(r, "check").env.SENTRY_PROJECT, "vinto");
});

test("DEVELOPER_DIR from the environment wins; XCODE_SIGNING_ARGS reach the archive and the export", () => {
  const { run } = setup();
  const r = run(["--export", "app-store", "dist"],
    { DEVELOPER_DIR: "/X.app/Contents/Developer", XCODE_SIGNING_ARGS: " CODE_SIGN_STYLE=Manual  A=b " });
  assert.equal(r.status, 0, r.stderr);
  const xb = one(r, "xcodebuild archive");
  assert.equal(xb.env.DEVELOPER_DIR, "/X.app/Contents/Developer");
  assert.deepEqual(xb.args.slice(-3), ["CODE_SIGN_STYLE=Manual", "A=b", "archive"]);
  const ex = one(r, "xcodebuild export");
  assert.equal(ex.env.DEVELOPER_DIR, "/X.app/Contents/Developer");
  assert.deepEqual(ex.args.slice(-2), ["CODE_SIGN_STYLE=Manual", "A=b"]);
});

test("--export development <dir> exports for a device install, only after the check has passed", () => {
  const { root, archive, run } = setup();
  const r = run(["--export", "development", "build/proof-export"]);
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(r.names, ["xcodegen", "xcodebuild archive", "sentry-cli", "check", "xcodebuild export"]);
  const ex = one(r, "xcodebuild export");
  assert.deepEqual(ex.args, ["-exportArchive", "-archivePath", archive, "-exportOptionsPlist",
    join(root, "iosApp", "ExportOptions-development.plist"), "-exportPath",
    join(root, "build", "proof-export"), "-allowProvisioningUpdates"]);
});

test("--export app-store <dir> exports with iosApp/ExportOptions.plist", () => {
  const { root, run } = setup();
  const r = run(["--export", "app-store", "dist"]);
  assert.equal(r.status, 0, r.stderr);
  const ex = one(r, "xcodebuild export");
  const plist = ex.args[ex.args.indexOf("-exportOptionsPlist") + 1];
  assert.equal(plist, join(root, "iosApp", "ExportOptions.plist"));
  assert.equal(ex.args[ex.args.indexOf("-exportPath") + 1], join(root, "dist"));
});

test("a refused check exits non-zero, says so, and exports nothing", () => {
  const { run } = setup();
  const r = run(["--export", "development", "out"],
    { STUB_CHECK_EXIT: "1", STUB_CHECK_OUT: "Vinto.xcarchive: 1 slices, 0 ok, 1 short: refused" });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /archive-ios: .*Sentry does not hold/);
  assert.ok(!r.names.includes("xcodebuild export"), r.names.join(", "));
});

test("a check that exits 0 without this archive's `: passed` summary line exports nothing", () => {
  const { run } = setup();
  for (const out of ["", "Other.xcarchive: 1 slices, 1 ok, 0 short: passed",
    "Vinto.xcarchive: 1 slices, 0 ok, 1 short: refused"]) {
    const r = run(["--export", "app-store", "dist"], { STUB_CHECK_OUT: out });
    assert.notEqual(r.status, 0, `check printed ${JSON.stringify(out)}`);
    assert.match(r.stderr, /no passing summary/);
    assert.ok(!r.names.includes("xcodebuild export"), r.names.join(", "));
  }
});

