#!/usr/bin/env node
// A COPY of the portfolio's Apple symbol check, `tools/check-apple-symbols.mjs` in gulnya,
// as of gulnya commit c9a57054 (2026-12-06). Vinto must build without ../gulnya checked out, so
// Scripts/archive-ios.mjs calls this copy and reads no gulnya file. Change it there, then copy it again:
// Scripts/check-apple-symbols.test.mjs fails when this file, from its doc comment on, differs from the commit
// named here. Everything below is the original.
/**
 * Does Sentry hold the crash symbols of every binary slice in an Apple archive? Read-only: GET requests.
 *
 *   node tools/check-apple-symbols.mjs <path/to/App.xcarchive>
 *
 * The portfolio's one copy. Lifted from asilak's Scripts/check-apple-symbols.mjs at c54c9fa9d (asilak's
 * kirunak task every-binary-has-its-dsym) with nothing of one app left in it, by
 * vinto/ios-crash-frames-have-no-lines S-1. An app whose build reads nothing outside its repo copies this
 * file into its Scripts/ with a header naming the gulnya commit it matches; a change is made here first,
 * tested by tools/check-apple-symbols.test.mjs.
 *
 * Every Mach-O under Products/Applications/<app> (the app, its extensions, the watch app, frameworks, dylibs)
 * is one slice per architecture (`xcrun dwarfdump --uuid`). For each, Sentry's dsyms listing is asked for
 * that debug id, and the rules are:
 *   - a slice whose dSYM is in the archive's dSYMs/ needs a Sentry file with `debug` in its features
 *     (the executable under the same id, which uploads without its dSYM leave there, is not enough);
 *   - a library with no dSYM in the archive (Sentry.framework, libswiftCompatibilitySpan.dylib) needs
 *     `symtab`;
 *   - the app, an extension or the watch app with no dSYM in the archive is refused outright;
 *   - a slice whose Sentry-side rule is unmet (nothing listed, or the executable before its debug file) is
 *     asked again for about half a minute (processing behind `--wait`); a missing dSYM is never retried;
 *   - a product Mach-O that prints no debug id is refused by name;
 *   - an unreadable answer (network, timeout, 401, 5xx) refuses at once.
 * One line per slice, then a summary; exit 1 on any refusal. Credentials: SENTRY_AUTH_TOKEN, SENTRY_ORG,
 * SENTRY_PROJECT (and SENTRY_URL), each else from ~/.sentryclirc, the places sentry-cli reads. Nothing is
 * defaulted: every app shares the rc, so a missing project or org is refused rather than guessed.
 */
import { execFileSync } from "node:child_process";
import { closeSync, openSync, readdirSync, readFileSync, readSync, realpathSync, statSync } from "node:fs";
import { homedir } from "node:os";
import { basename, posix } from "node:path";
import { fileURLToPath } from "node:url";

// Archive paths are joined with `/` on every OS, as dwarfdump prints them and the fixtures record them:
// Windows' own join wrote `\`, so no slice matched its binary and the tests failed there.
const { join } = posix;

const MAGIC = new Set([
  "feedface", "feedfacf", "cefaedfe", "cffaedfe", "cafebabe", "cafebabf", "bebafeca", "bfbafeca",
]);
const REQUEST_MS = 20_000;

/** Every regular file under `dir` whose first four bytes are a Mach-O or universal-binary magic number. */
export function findMachO(dir) {
  const found = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) found.push(...findMachO(path));
    else if (entry.isFile() && statSync(path).size >= 4) {
      const fd = openSync(path, "r");
      const head = Buffer.alloc(4);
      readSync(fd, head, 0, 4, 0), closeSync(fd);
      if (MAGIC.has(head.toString("hex"))) found.push(path);
    }
  }
  return found.sort();
}

/** The archive's product binaries and the DWARF files of its dSYMs. */
export function archiveBinaries(archive) {
  const apps = join(archive, "Products", "Applications");
  const bundles = readdirSync(apps).filter((n) => n.endsWith(".app"));
  if (bundles.length !== 1) throw new Error(`expected one .app in ${apps}, found ${bundles.length}`);
  const dsymDir = join(archive, "dSYMs");
  let dsyms = [];
  try {
    dsyms = readdirSync(dsymDir)
      .map((d) => join(dsymDir, d, "Contents", "Resources", "DWARF"))
      .flatMap((dwarf) => { try { return findMachO(dwarf); } catch { return []; } });
  } catch { /* an archive with no dSYMs folder: every own binary is refused below */ }
  return { products: findMachO(join(apps, bundles[0])), dsyms };
}

const xcrunDwarfdump = (files) =>
  files.length ? execFileSync("xcrun", ["dwarfdump", "--uuid", ...files], { encoding: "utf8" }) : "";

/** `UUID: <id> (<arch>) <path>` lines into slices; the path made relative to `under`. */
function parseDwarfdump(text, under) {
  return text.split("\n").flatMap((line) => {
    const m = line.match(/^UUID: ([0-9A-Fa-f-]{36}) \(([^)]+)\) (.+)$/);
    if (!m) return [];
    const path = m[3].startsWith(`${under}/`) ? m[3].slice(under.length + 1) : m[3];
    return [{ uuid: m[1].toLowerCase(), arch: m[2], path }];
  });
}

/** The app's executable, an extension's or the watch app's: anything that is not a framework or dylib. */
const isOwnBundle = (path) => !path.endsWith(".dylib") && !path.includes(".framework/");

const WHERE = {
  token: ["SENTRY_AUTH_TOKEN", "token under [auth]"],
  org: ["SENTRY_ORG", "org under [defaults]"],
  project: ["SENTRY_PROJECT", "project under [defaults]"],
};

/** SENTRY_* from the environment, else ~/.sentryclirc ([auth] token, [defaults] org, project, url). */
export function sentryConfig(env = process.env, rcText = readRc()) {
  const rc = {};
  let section = "";
  for (const raw of rcText.split("\n")) {
    const line = raw.trim();
    const s = line.match(/^\[(.+)\]$/);
    if (s) section = s[1].trim();
    else if (line && !line.startsWith("#") && !line.startsWith(";") && line.includes("=")) {
      const at = line.indexOf("=");
      rc[`${section}.${line.slice(0, at).trim()}`] = line.slice(at + 1).trim();
    }
  }
  const config = {
    base: (env.SENTRY_URL || rc["defaults.url"] || "https://sentry.io").replace(/\/+$/, ""),
    org: env.SENTRY_ORG || rc["defaults.org"],
    project: env.SENTRY_PROJECT || rc["defaults.project"],
    token: env.SENTRY_AUTH_TOKEN || rc["auth.token"],
  };
  for (const key of ["token", "org", "project"]) {
    if (config[key]) continue;
    const [variable, rcKey] = WHERE[key];
    throw new Error(`no Sentry ${key}: set ${variable}, or ${rcKey} in ~/.sentryclirc; none is assumed`);
  }
  return config;
}

const readRc = () => {
  try { return readFileSync(join(homedir(), ".sentryclirc"), "utf8"); } catch { return ""; }
};

class Unreadable extends Error {}

/** Sentry's files for one debug id; anything but a 200 with a JSON list is Unreadable. */
async function listFiles(fetchImpl, config, uuid) {
  const project = `${encodeURIComponent(config.org)}/${encodeURIComponent(config.project)}`;
  const url = `${config.base}/api/0/projects/${project}/files/dsyms/?query=${uuid}`;
  let res;
  try {
    res = await fetchImpl(url, {
      method: "GET",
      headers: { Authorization: `Bearer ${config.token}` },
      signal: AbortSignal.timeout(REQUEST_MS),
    });
  } catch (e) {
    const why = e.name === "TimeoutError" ? `timeout after ${REQUEST_MS / 1000} s` : e.message;
    throw new Unreadable(`${uuid}: ${why}`);
  }
  if (res.status !== 200) throw new Unreadable(`${uuid}: HTTP ${res.status}`);
  let body;
  try { body = await res.json(); } catch { throw new Unreadable(`${uuid}: the answer is not JSON`); }
  if (!Array.isArray(body)) throw new Unreadable(`${uuid}: the answer is not a list`);
  return body.filter((f) => String(f.debugId ?? f.uuid ?? "").toLowerCase().startsWith(uuid));
}

/** `dbg: debug+symtab+unwind; exe: symtab+unwind`, or `nothing`. */
const describe = (files) => {
  if (!files.length) return "nothing";
  const one = (f) => `${f.data?.type ?? "?"}: ${[...(f.data?.features ?? [])].sort().join("+") || "none"}`;
  return [...new Set(files.map(one))].join("; ");
};

const NO_DSYM = "no dSYM in the archive";

function judge(slice, files) {
  const has = (feature) => files.some((f) => (f.data?.features ?? []).includes(feature));
  if (slice.needsDsym && !slice.hasDsym) return NO_DSYM;
  if (slice.hasDsym) return has("debug") ? null : "no debug file in Sentry";
  return has("symtab") ? null : "no symbol table in Sentry";
}

