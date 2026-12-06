#!/usr/bin/env node
/**
 * The Capture build starts no crash reporter on iOS: `PhoneReports.start()` returns under `#if CAPTURE` before it
 * reads anything, and the iosApp target's Capture configuration is the one that sets CAPTURE.
 * Run: node --test Scripts/capture-sends-no-report.test.mjs
 *
 * Why (vinto/ios-crash-frames-have-no-lines, E-2): the DSN is compiled into every build, and `start()` skipped only a
 * simulator or an empty DSN, so a Capture build on a phone started sentry-cocoa. CLAUDE.md, "The capture build": it
 * never sends a report. Read from the sources because iosAppTests builds in Debug, where CAPTURE is never set.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (...path) => readFileSync(join(repo, ...path), "utf8").split("\n");

/** The statements of `PhoneReports.start()` in order, trimmed, with blank and comment lines left out. */
function startBody() {
  const lines = read("iosApp", "iosApp", "PhoneReports.swift");
  const at = lines.findIndex((l) => /^\s*static func start\(\) \{\s*$/.test(l));
  assert.ok(at >= 0, "PhoneReports.swift has no `static func start() {`");
  const indent = lines[at].match(/^\s*/)[0];
  const body = [];
  for (let i = at + 1; i < lines.length && lines[i] !== `${indent}}`; i++) {
    const line = lines[i].trim();
    if (line !== "" && !line.startsWith("//")) body.push(line);
  }
  return body;
}

/** One configuration's settings under the iosApp target: `{ KEY: value }`, read from iosApp/project.yml. */
function iosAppConfig(name) {
  const lines = read("iosApp", "project.yml");
  const target = lines.indexOf("  iosApp:", lines.indexOf("targets:"));
  assert.ok(target >= 0, "iosApp/project.yml has no iosApp target");
  const end = lines.findIndex((l, i) => i > target && /^ {2}\S/.test(l));
  const configs = lines.indexOf("      configs:", target);
  assert.ok(configs > target && configs < end, "the iosApp target has no configs");
  const at = lines.indexOf(`        ${name}:`, configs);
  if (at < 0 || at > end) return {};
  const settings = {};
  for (let i = at + 1; i < end && (lines[i] === "" || lines[i].startsWith("          ")); i++) {
    const kv = lines[i].match(/^ {10}([A-Z_]+): (.+)$/);
    if (kv) settings[kv[1]] = kv[2];
  }
  return settings;
}

test("start() returns under #if CAPTURE before anything else", () => {
  assert.deepEqual(startBody().slice(0, 3), ["#if CAPTURE", "return", "#endif"], startBody().join("\n"));
});

test("the Capture configuration sets CAPTURE, and Debug and Release do not", () => {
  assert.equal(iosAppConfig("Capture").SWIFT_ACTIVE_COMPILATION_CONDITIONS, "CAPTURE");
  for (const name of ["Debug", "Release"]) {
    assert.ok(!/\bCAPTURE\b/.test(iosAppConfig(name).SWIFT_ACTIVE_COMPILATION_CONDITIONS ?? ""), name);
  }
});

test("the app starts its reporter only through PhoneReports.start()", () => {
  const app = read("iosApp", "iosApp", "iOSApp.swift").join("\n");
  assert.match(app, /PhoneReports\.start\(\)/);
  assert.doesNotMatch(app, /SentrySDK\.start/);
});
