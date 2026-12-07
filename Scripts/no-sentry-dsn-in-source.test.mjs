#!/usr/bin/env node
/**
 * No tracked file holds a real Sentry DSN: the clients' DSN comes from local.properties or
 * VINTO_SENTRY_DSN.
 * Run: node --test Scripts/no-sentry-dsn-in-source.test.mjs
 *
 * Why (vinto/sentry-dsn-key-gone): composeApp/build.gradle.kts compiled a committed DSN into every
 * Android, iOS and web build. Its key was rotated on 2026-11-30, after strangers' dev servers had
 * reported into the live project through a committed DSN (the room's VINTO-3A/3B), and every client
 * went on reporting to the removed key without a sound. The owner's answer of 2026-12-07: "Keep it
 * out of the repo". A test's placeholder (org `o1`) is not a DSN anybody can report through, and a
 * description such as `https://<a long string>@<something>…` is not one either.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..");

/** The orgs a test's DSN names: placeholders that reach no project. */
const PLACEHOLDER_ORGS = new Set(["o1"]);

/**
 * `https://<key>@o<org>.ingest[.us|.de].sentry.io/<project>`, and the older
 * `https://<key>@sentry.io/<project>`.
 */
const DSN = new RegExp(
  String.raw`https?://([A-Za-z0-9]+)(?::[A-Za-z0-9]+)?@` +
    String.raw`(?:(o\d+)\.)?(?:ingest\.(?:[a-z]{2}\.)?)?sentry\.io/\d+`,
  "g",
);

/** The key's first four characters and no more: a failure must not print the key it found. */
const mask = (key) => `${key.slice(0, 4)}…`;

/** Every DSN in one text whose org is not a placeholder, as `{ line, key }`. */
function realDsns(text) {
  const found = [];
  text.split("\n").forEach((line, i) => {
    for (const m of line.matchAll(DSN)) {
      if (!PLACEHOLDER_ORGS.has(m[2])) found.push({ line: i + 1, key: m[1] });
    }
  });
  return found;
}

/** The tracked files that are text: a NUL in the first 8000 bytes marks a binary, as git does. */
function trackedTextFiles() {
  const out = execFileSync("git", ["ls-files", "-z"], { cwd: repo, maxBuffer: 64 * 1024 * 1024 });
  return out.toString("utf8").split("\0").filter(Boolean).flatMap((path) => {
    let bytes;
    try {
      bytes = readFileSync(join(repo, path));
    } catch {
      return []; // tracked but deleted in the working tree, or a submodule's directory
    }
    return bytes.subarray(0, 8000).includes(0) ? [] : [{ path, text: bytes.toString("utf8") }];
  });
}

test("the scanner finds a real org's DSN and passes the placeholders", () => {
  // Assembled from parts, so this file holds no whole DSN for the scan below to find.
  const real = "https://" + "0123456789abcdef0123456789abcdef" + "@o98765" + ".ingest.us.sentry.io/42";
  assert.deepEqual(realDsns(`a\n${real}\n`), [{ line: 2, key: "0123456789abcdef0123456789abcdef" }]);
  assert.equal(mask("0123456789abcdef"), "0123…");
  const placeholders = [
    "https://abc123@o1" + ".ingest.us.sentry.io/456",
    "https://public@o1" + ".ingest.sentry.io/2",
    "`https://<a long string>@<something>" + ".ingest.us.sentry.io/<a number>`",
  ];
  assert.deepEqual(realDsns(placeholders.join("\n")), []);
});

test("no tracked file holds a Sentry DSN of a real org", () => {
  const found = trackedTextFiles().flatMap(({ path, text }) =>
    realDsns(text).map(({ line, key }) => `${path}:${line} (key ${mask(key)})`));
  assert.deepEqual(
    found,
    [],
    "a Sentry DSN is tracked in git; it belongs in local.properties (vinto.sentryDsn) " +
      `or VINTO_SENTRY_DSN:\n` +
      found.join("\n"),
  );
});
