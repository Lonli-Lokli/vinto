// node --test tools/web-proof-check.test.mjs
//
// The check that keeps the web proof trigger out of every bundle a workflow publishes
// (vinto/sentry-7817278407-original-failure, D-2 and AC-8). Run as a command, because the exit
// code is the whole contract: deploy-web.yml and preview-web.yml stop on it.
//
// The text dists are folders under tools/fixtures/web-proof. The wasm ones are written here, at
// run time: a committed binary needs the owner's word (.slapignore), and these are a few bytes
// whose whole point is said better as code than as a file nobody can read in a diff.

import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const tool = join(here, 'web-proof-check.mjs');
const fixtures = join(here, 'fixtures', 'web-proof');

function check(...args) {
  const run = spawnSync(process.execPath, [tool, ...args], { encoding: 'utf8' });
  return { code: run.status, said: `${run.stdout}${run.stderr}` };
}

function scratch(t) {
  const dir = mkdtempSync(join(tmpdir(), 'web-proof-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

const MARKER = 'vinto-web-proof-5c1e';
const WASM = 'kotlin/vinto-kmp-composeApp.wasm';

/** A wasm header, then bytes that are not text, so only a byte-wise search can see past them. */
function wasm(...middle) {
  const header = Buffer.from([0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00]);
  const noise = Buffer.from([0xff, 0xfe, 0x00, 0x80, 0xc3, 0x28, 0x0b, 0x00, 0x9f, 0x92, 0x96]);
  return Buffer.concat([header, noise, ...middle, noise]);
}

/** A dist in a scratch folder: an index page and a module holding [data]. */
function wasmDist(t, data) {
  const dir = scratch(t);
  mkdirSync(join(dir, 'kotlin'));
  writeFileSync(join(dir, 'index.html'), '<!doctype html><title>Vinto</title>\n');
  writeFileSync(join(dir, WASM), data);
  return dir;
}

test('a bundle without the proof passes when the proof must be absent', () => {
  const { code, said } = check(join(fixtures, 'ships-clean'), '--absent');
  assert.equal(code, 0, said);
});

test('a bundle without the proof fails when the proof was asked for', () => {
  const { code, said } = check(join(fixtures, 'ships-clean'), '--present');
  assert.notEqual(code, 0, said);
  assert.match(said, /vinto-web-proof-5c1e/, 'the refusal should name what it looked for');
});

test('a wasm with nearly the marker in it is still clean', (t) => {
  const { code, said } = check(wasmDist(t, wasm(Buffer.from('vinto-web-proof-', 'latin1'))), '--absent');
  assert.equal(code, 0, said);
});

test('the proof inside the wasm fails a bundle that must not carry it, and names the file', (t) => {
  const { code, said } = check(wasmDist(t, wasm(Buffer.from(MARKER, 'latin1'))), '--absent');
  assert.notEqual(code, 0, said);
  assert.match(said, /vinto-kmp-composeApp\.wasm/);
});

test('the proof inside the wasm is found when it was asked for', (t) => {
  const { code, said } = check(wasmDist(t, wasm(Buffer.from(MARKER, 'latin1'))), '--present');
  assert.equal(code, 0, said);
});

test('the proof kept as UTF-16 code units is still found', (t) => {
  // Kotlin/Wasm may keep a string literal as two bytes a character rather than one.
  const { code, said } = check(wasmDist(t, wasm(Buffer.from(MARKER, 'utf16le'))), '--absent');
  assert.notEqual(code, 0, said);
  assert.match(said, /vinto-kmp-composeApp\.wasm/);
});

test('the proof in a script several folders down is still found', () => {
  const { code, said } = check(join(fixtures, 'carries-it-in-a-script'), '--absent');
  assert.notEqual(code, 0, said);
  assert.match(said, /import-object\.mjs/);
});

test('a dist that does not exist fails whichever answer was asked for', () => {
  const missing = join(fixtures, 'no-such-dist');
  for (const flag of ['--absent', '--present']) {
    const { code, said } = check(missing, flag);
    assert.notEqual(code, 0, `${flag}: ${said}`);
    assert.match(said, /no-such-dist/, 'the refusal should name the path it could not find');
  }
});

test('an empty dist fails, because a build that wrote nothing proves nothing', (t) => {
  const empty = scratch(t);
  for (const flag of ['--absent', '--present']) {
    const { code, said } = check(empty, flag);
    assert.notEqual(code, 0, `${flag}: ${said}`);
  }
});

test('a dist holding only empty folders is as empty as one holding nothing', (t) => {
  const hollow = scratch(t);
  mkdirSync(join(hollow, 'kotlin', 'strings'), { recursive: true });
  const { code, said } = check(hollow, '--absent');
  assert.notEqual(code, 0, said);
});

test('a path to a file rather than a dist fails', () => {
  const { code, said } = check(join(fixtures, 'ships-clean', 'index.html'), '--absent');
  assert.notEqual(code, 0, said);
});

test('without a flag it refuses to guess which answer was wanted', () => {
  const { code, said } = check(join(fixtures, 'ships-clean'));
  assert.notEqual(code, 0, said);
  assert.match(said, /--absent/);
});

test('an unknown flag, or both at once, is refused too', () => {
  assert.notEqual(check(join(fixtures, 'ships-clean'), '--absnet').code, 0);
  assert.notEqual(check(join(fixtures, 'ships-clean'), '--absent', '--present').code, 0);
});

test('without a dist it refuses rather than searching somewhere by default', () => {
  const { code, said } = check('--absent');
  assert.notEqual(code, 0, said);
});
