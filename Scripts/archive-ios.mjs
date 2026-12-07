#!/usr/bin/env node
/**
 * The one way Vinto's Release archive is made: archive, upload the archive's debug files to Sentry, ask
 * Sentry whether it holds them, and only then export.
 *
 *   node Scripts/archive-ios.mjs                                   archive, upload, check
 *   node Scripts/archive-ios.mjs --export development <dir>        ... then export for a device install
 *   node Scripts/archive-ios.mjs --export app-store <dir>          ... then export for App Store Connect
 *
 * Why (vinto/ios-crash-frames-have-no-lines): Vinto 1.5 (694) reached Sentry as its executable alone. The
 * Xcode phase that uploaded dSYMs ran inside the build, before the archive held them, and nothing asked
 * Sentry afterwards, so every iOS crash came back with no file and no line. The upload now reads the
 * finished archive, `Scripts/check-apple-symbols.mjs` asks Sentry about every slice in it, and a refusal
 * stops the run before anything is exported. There is no flag that skips a step. The Xcode phase in
 * iosApp/project.yml refuses a Release archive that this script did not start (VINTO_SYMBOLS_AFTER_ARCHIVE).
 *
 * An archive whose upload failed, or that the check did not pass, is moved aside to
 * build/Vinto-refused-<time>.xcarchive, dSYMs and all, and the run says where: left at build/Vinto.xcarchive, the
 * size export ExportOptions-size.plist describes would read it by hand, past the check.
 *
 * A passing archive stays at build/Vinto.xcarchive, where the ExportOptions comments and VERSIONING.md put it, and
 * `npm run ios:export` exports to dist/, where vydanne reads the .ipa. It runs the Xcode xcode-select names, the
 * Mac's only one, unless DEVELOPER_DIR says otherwise; $XCODE_SIGNING_ARGS is split on whitespace and passed
 * to both xcodebuild calls.
 */
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, renameSync } from "node:fs";
import { homedir } from "node:os";
import { basename, delimiter, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const ARCHIVE = join(ROOT, "build", "Vinto.xcarchive");
const ORG = "echo-xl";
const PROJECT = "vinto";
const EXPORTS = {
  development: join(ROOT, "iosApp", "ExportOptions-development.plist"),
  "app-store": join(ROOT, "iosApp", "ExportOptions.plist"),
};
const USAGE = "usage: node Scripts/archive-ios.mjs [--export development|app-store <dir>]";

class Failure extends Error {}

/** `[]` or `["--export", kind, dir]`; anything else is a usage error. */
function parse(args) {
  if (args.length === 0) return {};
  if (args.length === 3 && args[0] === "--export" && Object.hasOwn(EXPORTS, args[1]) && args[2]) {
    return { kind: args[1], dir: resolve(ROOT, args[2]) };
  }
  return null;
}

/** Runs a command from ROOT with its output shown; a failure names `what`. */
function run(what, cmd, args, env) {
  const r = spawnSync(cmd, args, { cwd: ROOT, env, stdio: "inherit" });
  if (r.error) throw new Failure(`${what} could not start: ${r.error.message}`);
  if (r.status !== 0) throw new Failure(`${what} failed (exit ${r.status ?? r.signal})`);
}

function onPath(cmd, env) {
  return env.PATH.split(delimiter).some((dir) => dir && existsSync(join(dir, cmd)));
}

function hasToken(env) {
  if (env.SENTRY_AUTH_TOKEN) return true;
  try {
    return /^\s*token\s*=\s*\S/m.test(readFileSync(join(env.HOME || homedir(), ".sentryclirc"), "utf8"));
  } catch {
    return false;
  }
}

function buildNumber(env) {
  const r = spawnSync(join(ROOT, "Scripts", "build-number.sh"), [], { cwd: ROOT, env, encoding: "utf8" });
  const n = (r.stdout ?? "").trim();
  if (r.status !== 0 || !/^\d+$/.test(n)) {
    throw new Failure(`no build number from Scripts/build-number.sh: ${(r.stderr ?? "").trim() || n}`);
  }
  return n;
}

/** The check, its output shown and read: it must exit 0 and print this archive's `: passed` summary. */
function check(env) {
  const what = "Scripts/check-apple-symbols.mjs";
  const r = spawnSync(process.execPath, [join(ROOT, "Scripts", "check-apple-symbols.mjs"), ARCHIVE],
    { cwd: ROOT, env: { ...env, SENTRY_ORG: ORG, SENTRY_PROJECT: PROJECT }, encoding: "utf8" });
  process.stdout.write(r.stdout ?? "");
  process.stderr.write(r.stderr ?? "");
  if (r.error) throw new Failure(`${what} could not start: ${r.error.message}`);
  if (r.status !== 0) {
    throw new Failure(`Sentry does not hold this archive's symbols (${what}: exit ${r.status}); `
      + "nothing exported");
  }
  const summary = new RegExp(`^${basename(ARCHIVE).replace(/\./g, "\\.")}: .*: passed$`, "m");
  if (!summary.test(r.stdout ?? "")) {
    throw new Failure(`${what} printed no passing summary for ${basename(ARCHIVE)}; nothing exported`);
  }
}

/** Moves the archive out of build/Vinto.xcarchive to a name no export reads; returns where it went. */
function moveAside() {
  const time = new Date().toISOString().replace(/[-:]/g, "").replace(".", "-");
  let to = join(dirname(ARCHIVE), `Vinto-refused-${time}.xcarchive`);
  for (let n = 2; existsSync(to); n++) to = join(dirname(ARCHIVE), `Vinto-refused-${time}-${n}.xcarchive`);
  renameSync(ARCHIVE, to);
  return to;
}

function main(args) {
  const options = parse(args);
  if (!options) {
    console.error(USAGE);
    return 2;
  }
  const env = { ...process.env, PATH: process.env.PATH ?? "" };
  env.VINTO_SYMBOLS_AFTER_ARCHIVE = "1";
  const signing = (env.XCODE_SIGNING_ARGS ?? "").split(/\s+/).filter(Boolean);

  // Before the archive, so a missing upload tool costs nothing.
  for (const tool of ["xcodegen", "xcodebuild", "sentry-cli"]) {
    if (!onPath(tool, env)) throw new Failure(`${tool} not found on PATH`);
  }
  if (!hasToken(env)) {
    throw new Failure("no Sentry token: set SENTRY_AUTH_TOKEN, or token under [auth] in ~/.sentryclirc");
  }
  const number = buildNumber(env);

  run("xcodegen", "xcodegen", ["generate", "--spec", "iosApp/project.yml", "--project", "iosApp"], env);
  run("xcodebuild archive", "xcodebuild", ["-project", "iosApp/iosApp.xcodeproj", "-scheme", "iosApp",
    "-configuration", "Release", "-destination", "generic/platform=iOS", "-archivePath", ARCHIVE,
    "-allowProvisioningUpdates", `CURRENT_PROJECT_VERSION=${number}`, "VINTO_SYMBOLS_AFTER_ARCHIVE=1",
    ...signing, "archive"], env);
  if (!existsSync(ARCHIVE)) throw new Failure(`no archive at ${ARCHIVE} after xcodebuild archive`);

  try {
    run("sentry-cli debug-files upload", "sentry-cli", ["debug-files", "upload", "--include-sources", "--wait",
      "--org", ORG, "--project", PROJECT, ARCHIVE], env);
    check(env);
  } catch (e) {
    if (!(e instanceof Failure)) throw e;
    throw new Failure(`${e.message}. The archive is moved aside to ${moveAside()}, where no export reads it`);
  }
  console.log(`archive-ios: ${ARCHIVE} (build ${number}): symbols uploaded and held by Sentry`);

  if (options.kind) {
    run(`xcodebuild export (${options.kind})`, "xcodebuild", ["-exportArchive", "-archivePath", ARCHIVE,
      "-exportOptionsPlist", EXPORTS[options.kind], "-exportPath", options.dir, "-allowProvisioningUpdates",
      ...signing], env);
    console.log(`archive-ios: exported (${options.kind}) to ${options.dir}`);
  }
  return 0;
}

try {
  process.exitCode = main(process.argv.slice(2));
} catch (e) {
  if (!(e instanceof Failure)) throw e;
  console.error(`archive-ios: ${e.message}`);
  process.exitCode = 1;
}
