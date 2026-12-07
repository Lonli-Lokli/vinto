#!/usr/bin/env node
/**
 * Says whether a built web dist carries the web proof trigger.
 *
 *     node tools/web-proof-check.mjs <dist-dir> --absent|--present
 *
 * Exits 0 only when the answer is the one asked for. Run with `--absent` straight after
 * `./gradlew :composeApp:wasmJsBrowserDistribution` in `deploy-web.yml` and `preview-web.yml`,
 * before anything in the dist is sent anywhere; run with `--present` on the proof build, to show
 * the search can find what it is looking for.
 *
 * ## Why it exists
 *
 * Sentry had to be shown that a web crash reads back to a Kotlin file and line, and the only way
 * to show it is one real crash from a real browser (vinto/sentry-7817278407-original-failure). So
 * there is a trigger, in `composeApp/src/webProofMain`, that throws a coroutine failure whose
 * handler throws too, the shape of the report that started it. It is compiled into the wasm only
 * when `-Pvinto.webProof=true` is passed, and that bundle is served on one Mac and nowhere else
 * (the task's D-2): a player who could reach it would be one URL away from sending the project a
 * crash on purpose.
 *
 * A Gradle property is a promise about configuration, though, and what matters is what shipped. A
 * workflow that passed the property, a source set wired to the wrong compilation, a refactor that
 * moved the file into `commonMain`: none of those fails a build, and each puts the trigger on the
 * site. So the bundle itself is searched, for the marker the trigger carries at run time,
 * `vinto-web-proof-5c1e`, and a publishing workflow that finds it stops there (AC-8).
 *
 * ## How it searches
 *
 * Every file under the dist, recursively, as bytes: the marker can be a Latin-1 string in the
 * wasm's data, UTF-16 code units there, or a JavaScript string in the glue script once the
 * compiler hands literals to the browser's own strings. All three are looked for. The dist is the
 * uncompressed one Gradle writes; the edge compresses what it serves, so no `.gz` or `.br` is ever
 * in it to hide the marker.
 *
 * ## It refuses to guess
 *
 * A dist that is missing, or holds no file at all, fails either way: an empty folder carries no
 * marker, and saying so would let a build that wrote nothing pass as a build that is clean. And
 * without one of the two flags there is no answer to compare with, so that fails too.
 */

import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

const MARKER = 'vinto-web-proof-5c1e';
const SHAPES = [Buffer.from(MARKER, 'latin1'), Buffer.from(MARKER, 'utf16le')];
const FLAGS = ['--absent', '--present'];

function fail(...lines) {
  lines.forEach((line) => console.error(line));
  process.exit(1);
}

const flags = process.argv.slice(2).filter((arg) => arg.startsWith('--'));
const paths = process.argv.slice(2).filter((arg) => !arg.startsWith('--'));
const usage = 'usage: node tools/web-proof-check.mjs <dist-dir> --absent|--present';

if (flags.length !== 1 || !FLAGS.includes(flags[0])) {
  fail(`web-proof-check: say which answer is wanted, ${FLAGS.join(' or ')}, once (got ${flags.join(' ') || 'none'}).`, usage);
}
if (paths.length !== 1) {
  fail(`web-proof-check: name one dist to search (got ${paths.length}).`, usage);
}
const wantPresent = flags[0] === '--present';
const dist = paths[0];

let stat;
try {
  stat = statSync(dist);
} catch {
  fail(`web-proof-check: no dist at ${dist}. Build it first; a dist that is not there proves nothing.`);
}
if (!stat.isDirectory()) fail(`web-proof-check: ${dist} is not a folder.`);

/** Every file under [dir], symlinks followed, so a linked folder is searched like a real one. */
function filesUnder(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? filesUnder(path) : [path];
  });
}

const files = filesUnder(dist);
if (files.length === 0) {
  fail(`web-proof-check: ${dist} holds no files. A build that wrote nothing is not a clean build.`);
}

const carriers = files.filter((file) => {
  const bytes = readFileSync(file);
  return SHAPES.some((shape) => bytes.includes(shape));
});

if (wantPresent && carriers.length === 0) {
  fail(
    `web-proof-check: ${MARKER} was asked for and is not in any of the ${files.length} files under ${dist}.`,
    'This is the proof build, so its trigger was not compiled in: was -Pvinto.webProof=true passed?',
  );
}
if (!wantPresent && carriers.length > 0) {
  fail(
    `web-proof-check: the web proof trigger (${MARKER}) is in a bundle that must not carry it:`,
    ...carriers.map((file) => `  ${relative(dist, file)}`),
    'Only the proof build served on this Mac may compile src/webProofMain; nothing that publishes passes -Pvinto.webProof.',
  );
}
console.log(
  wantPresent
    ? `web-proof-check: ${MARKER} found in ${carriers.map((file) => relative(dist, file)).join(', ')}.`
    : `web-proof-check: none of the ${files.length} files under ${dist} carries ${MARKER}.`,
);
