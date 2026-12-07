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
import { chmodSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, realpathSync,
  rmSync, writeFileSync } from "node:fs";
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
/**
 * An archive that did not pass is not left at build/Vinto.xcarchive, where ExportOptions-size.plist's size export
 * reads one: it sits beside it as build/Vinto-refused-<time>.xcarchive, whole (its dSYMs kept), and stderr says where.
 */
function assertMovedAside(root, archive, r, why) {
  assert.ok(!existsSync(archive), `${why}: an archive is still at ${archive}`);
  const aside = readdirSync(join(root, "build")).filter((n) => /^Vinto-refused-.+\.xcarchive$/.test(n));
  assert.ok(aside.length >= 1, `${why}: nothing moved aside in build/: ${readdirSync(join(root, "build"))}`);
  const latest = join(root, "build", aside.sort().at(-1));
  assert.ok(existsSync(join(latest, "Products", "Applications", "Vinto.app")), `${why}: ${latest} is not whole`);
  assert.ok(r.stderr.includes(latest), `${why}: stderr does not name ${latest}\n${r.stderr}`);
}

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
  // The Mac keeps one Xcode, the one xcode-select names (gulnya one-machine skill): no script names an Xcode path.
  assert.equal(xb.env.DEVELOPER_DIR, "");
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

test("a refused check moves the archive aside, so no later export can read it, and says where", () => {
  const { root, archive, run } = setup();
  const r = run([], { STUB_CHECK_EXIT: "1", STUB_CHECK_OUT: "Vinto.xcarchive: 1 slices, 0 ok, 1 short: refused" });
  assert.notEqual(r.status, 0);
  assertMovedAside(root, archive, r, "refused check");
});

test("a check that exits 0 without the `: passed` line moves the archive aside too", () => {
  const { root, archive, run } = setup();
  for (const out of ["", "Other.xcarchive: 1 slices, 1 ok, 0 short: passed"]) {
    const r = run(["--export", "app-store", "dist"], { STUB_CHECK_OUT: out });
    assert.notEqual(r.status, 0, `check printed ${JSON.stringify(out)}`);
    assertMovedAside(root, archive, r, `check printed ${JSON.stringify(out)}`);
  }
});

test("a failed upload moves the archive aside, so no later export can read it, and says where", () => {
  const { root, archive, run } = setup();
  const r = run(["--export", "app-store", "dist"], { STUB_UPLOAD_EXIT: "3" });
  assert.notEqual(r.status, 0);
  assertMovedAside(root, archive, r, "failed upload");
});

test("a passing run leaves the archive at build/Vinto.xcarchive and moves nothing, export or none", () => {
  for (const [args, env] of [[[], {}], [["--export", "app-store", "dist"], {}],
    [["--export", "app-store", "dist"], { STUB_EXPORT_EXIT: "70" }]]) {
    const { root, archive, run } = setup();
    run(args, env);
    assert.ok(existsSync(archive), `${args.join(" ")} ${JSON.stringify(env)}`);
    assert.deepEqual(readdirSync(join(root, "build")), ["Vinto.xcarchive"]);
  }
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

test("a failed upload stops before the check and the export", () => {
  const { run } = setup();
  const r = run(["--export", "app-store", "dist"], { STUB_UPLOAD_EXIT: "3" });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /archive-ios: .*upload/);
  assert.deepEqual(r.names, ["xcodegen", "xcodebuild archive", "sentry-cli"]);
});

test("a failed archive stops before the upload; so does an archive xcodebuild never wrote", () => {
  const { run } = setup();
  const failed = run(["--export", "app-store", "dist"], { STUB_ARCHIVE_EXIT: "65" });
  assert.notEqual(failed.status, 0);
  assert.match(failed.stderr, /archive-ios: .*xcodebuild archive/);
  assert.deepEqual(failed.names, ["xcodegen", "xcodebuild archive"]);
  const missing = run([], { STUB_NO_ARCHIVE: "1" });
  assert.notEqual(missing.status, 0);
  assert.match(missing.stderr, /archive-ios: no archive at /);
  assert.deepEqual(missing.names, ["xcodegen", "xcodebuild archive"]);
});

test("a failed xcodegen or a missing build number stops before xcodebuild", () => {
  const { run } = setup();
  const gen = run([], { STUB_XCODEGEN_EXIT: "1" });
  assert.notEqual(gen.status, 0);
  assert.match(gen.stderr, /archive-ios: .*xcodegen/);
  assert.deepEqual(gen.names, ["xcodegen"]);
  const number = run([], { BUILD_NUMBER: "" }); // the temp folder is no git checkout: build-number.sh refuses
  assert.notEqual(number.status, 0);
  assert.match(number.stderr, /archive-ios: .*build number/);
  assert.deepEqual(number.names, []);
});

test("a failed export exits non-zero after a passing check", () => {
  const { run } = setup();
  const r = run(["--export", "app-store", "dist"], { STUB_EXPORT_EXIT: "70" });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /archive-ios: .*export/);
});

// xcodebuild is not among them: /usr/bin/xcodebuild is on every Mac.
test("no sentry-cli or xcodegen on PATH, or no Sentry token, stops before anything runs", () => {
  const { root, run } = setup();
  for (const missing of ["sentry-cli", "xcodegen"]) {
    const only = join(root, `bin-without-${missing}`);
    mkdirSync(only);
    for (const name of ["sentry-cli", "xcodebuild", "xcodegen"].filter((n) => n !== missing)) {
      copyFileSync(join(root, "bin", name), join(only, name));
      chmodSync(join(only, name), 0o755);
    }
    const r = run([], {}, { path: `${only}:/usr/bin:/bin` });
    assert.notEqual(r.status, 0, missing);
    assert.match(r.stderr, new RegExp(`archive-ios: ${missing} not found`));
    assert.deepEqual(r.names, [], missing);
  }
  const { run: bare } = setup({ rc: false });
  const r = bare([]);
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /archive-ios: no Sentry token/);
  assert.deepEqual(r.names, []);
  assert.equal(bare([], { SENTRY_AUTH_TOKEN: "t" }).status, 0);
});

test("no flag skips anything: an unknown option or a half-given --export is refused before anything runs",
  () => {
  const { run } = setup();
  for (const args of [["--skip-check"], ["--no-upload"], ["--export"], ["--export", "development"],
    ["--export", "ad-hoc", "out"], ["--export", "app-store", "dist", "extra"]]) {
    const r = run(args);
    assert.equal(r.status, 2, args.join(" "));
    assert.match(r.stderr, /usage: node Scripts\/archive-ios\.mjs/);
    assert.deepEqual(r.names, [], args.join(" "));
  }
});

test("the archive path is the one the repo's other tools read: build/Vinto.xcarchive", () => {
  const source = readFileSync(join(repo, "Scripts", "archive-ios.mjs"), "utf8");
  assert.match(source, /"build", "Vinto\.xcarchive"/);
  for (const reader of ["iosApp/ExportOptions-size.plist", "VERSIONING.md"]) {
    assert.match(readFileSync(join(repo, reader), "utf8"), /build\/Vinto\.xcarchive/, reader);
  }
});

test("the development export plist is a debugging export for team JNHFD8PCM8, signed automatically", () => {
  const plist = readFileSync(join(repo, "iosApp", "ExportOptions-development.plist"), "utf8");
  const value = (key) => plist.match(new RegExp(`<key>${key}</key>\\s*<string>([^<]*)</string>`))?.[1];
  assert.equal(value("method"), "debugging");
  assert.equal(value("teamID"), "JNHFD8PCM8");
  assert.equal(value("signingStyle"), "automatic");
});
