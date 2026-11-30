/**
 * Crash reporting: that it reports, that it stays quiet, and that it never leaks a room code.
 *
 *   node worker/cloudflare/gate-sentry.mjs
 *
 * The scrubbing case is the one that matters. A room code is a shared secret that travels in
 * a URL, and a stack trace is exactly where one ends up without anybody deciding it should.
 * HOSTING.md §6c binds this zone to no identifiers; this is that rule applied to the pipe
 * nobody thinks of as telemetry.
 */
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { parseDsn, scrub, reportError, roomContext } from './sentry.mjs';

let failures = 0;
const check = (label, ok, detail = '') => {
  if (ok) console.log(`  pass  ${label}`);
  else { failures++; console.log(`  FAIL  ${label}${detail ? ` — ${detail}` : ''}`); }
};

console.log('\nsentry: reading a DSN');

const parsed = parseDsn('https://abc123@o1.ingest.us.sentry.io/456');
check('a DSN splits into key and endpoint', parsed?.key === 'abc123', JSON.stringify(parsed));
check(
  'the endpoint is the envelope API for that project',
  parsed?.url === 'https://o1.ingest.us.sentry.io/api/456/envelope/',
  parsed?.url,
);

for (const bad of [undefined, '', 'not-a-url', 'https://no-key@host/1'.replace('no-key@', ''), 'https://key@host/']) {
  check(`a malformed DSN (${JSON.stringify(bad)}) disables reporting instead of throwing`, parseDsn(bad) === null);
}

console.log('\nsentry: what never leaves');

// The case that actually happens: `reportError` scrubs `JSON.stringify(event)`, so by the
// time these patterns run, every quote in a message or a stack frame is escaped. The first
// version of `scrub` expected bare quotes, matched nothing, and reported clean — leaking both
// a room code and a seat token, silently. Raw *and* stringified, from here on.
const escapedLeak = JSON.stringify({
  message: 'join failed room: "7KQ2MP"',
  frame: 'index.mjs {"token":"aGVsbG8td29ybGQtc2VjcmV0"}',
});
const escapedClean = scrub(escapedLeak);
check(
  'a room code inside stringified JSON is scrubbed',
  !escapedClean.includes('7KQ2MP'),
  escapedClean,
);
check(
  'a seat token inside stringified JSON is scrubbed',
  !escapedClean.includes('aGVsbG8td29ybGQtc2VjcmV0'),
  escapedClean,
);
check(
  'and the message is still readable afterwards',
  escapedClean.includes('join failed') && escapedClean.includes('index.mjs'),
  escapedClean,
);


const leaky = [
  'GET wss://vinto-room.example/?room=7KQ2MP failed',
  'at handler (index.mjs) room: "7KQ2MP"',
  '{"token":"aGVsbG8td29ybGQtc2VjcmV0"}',
  'connection from 203.0.113.9 reset',
].join(' | ');
const clean = scrub(leaky);

check('a room code in a URL is redacted', !clean.includes('7KQ2MP'), clean);
check('a seat token is redacted', !clean.includes('aGVsbG8td29ybGQtc2VjcmV0'), clean);
check('an IP address is redacted', !clean.includes('203.0.113.9'), clean);
check('and something is left to read', clean.includes('<redacted>') && clean.includes('failed'), clean);

console.log('\nsentry: with no DSN configured');

let posted = 0;
const realFetch = globalThis.fetch;
globalThis.fetch = async (url, init) => { posted++; return new Response(null, { status: 200 }); };

try {
  check('no DSN sends nothing', reportError({}, new Error('boom')) === null && posted === 0);
  check('an empty DSN sends nothing', reportError({ SENTRY_DSN: '' }, new Error('boom')) === null && posted === 0);

  const sent = reportError(
    { SENTRY_DSN: 'https://abc123@o1.ingest.us.sentry.io/456' },
    new Error('boom'),
    { surface: 'room-socket', actionIndex: 12 },
  );
  await sent;
  check('a configured DSN posts one envelope', posted === 1, `posted ${posted}`);

  // The body is built and scrubbed before it is sent, so a leak here is a leak in production.
  let body = '';
  globalThis.fetch = async (url, init) => { body = init.body; return new Response(null, { status: 200 }); };
  const err = new Error('failed for ?room=7KQ2MP');
  await reportError({ SENTRY_DSN: 'https://abc123@o1.ingest.us.sentry.io/456' }, err, { surface: 'worker' });
  check('the sent envelope carries no room code', !body.includes('7KQ2MP'), body.slice(0, 200));
  check('the sent envelope names no user', !/"user"\s*:/.test(body));
  check('the sent envelope carries the surface', body.includes('worker'));

  globalThis.fetch = async () => { throw new Error('network down'); };
  await reportError({ SENTRY_DSN: 'https://abc123@o1.ingest.us.sentry.io/456' }, new Error('boom'));
  check('a reporter that cannot reach Sentry does not throw', true);
} finally {
  globalThis.fetch = realFetch;
}

console.log('\nsentry: where in the game it went wrong');

// Task 9.9 wants a report to be an *address*: which deal, which stored recording, and how
// far into it. These are the numbers a maintainer replays from.
const dealt = {
  roomId: 'room-7KQ2MP',
  game: { gameId: 'game-1699' },
  session: { rounds: [{}, {}] },
  log: new Array(30),
  roundStartLogIndex: 12,
  seats: [{}, {}, {}, {}],
};
const context = roomContext(dealt, 'room-socket');

check('it names the deal', context.gameId === 'game-1699', JSON.stringify(context));
check('the round is the one being played, not the ones filed', context.round === 3, String(context.round));
check(
  'the action index is an offset into that round, not into the room',
  context.actionIndex === 18,
  String(context.actionIndex),
);
check('it carries the seat count', context.seatCount === 4, String(context.seatCount));
check('it carries the surface', context.surface === 'room-socket', context.surface);

// The one that matters. The room code is a join credential; `scrub` would strip one that
// arrived by accident, and this is the same rule applied on purpose, before it is sent.
check(
  'it never carries the room code',
  !JSON.stringify(context).includes('7KQ2MP'),
  JSON.stringify(context),
);
check(
  'it never carries the room id',
  !JSON.stringify(context).includes(dealt.roomId),
  JSON.stringify(context),
);

// A context builder that throws on an error path loses the error it came for.
for (const [label, state] of [
  ['null state', null],
  ['a string', 'not an object'],
  ['an empty room', {}],
  ['a lobby with no game', { seats: [{}, {}], log: [] }],
]) {
  let built = null;
  try {
    built = roomContext(state, 'worker');
  } catch (e) {
    built = null;
  }
  check(`${label} yields a context rather than a throw`, built?.surface === 'worker');
}

check('an undealt room names no game', roomContext({ seats: [] }, 'worker').gameId === undefined);

// And it reaches the envelope.
let addressed = '';
const keepFetch = globalThis.fetch;
globalThis.fetch = async (url, init) => { addressed = init.body; return new Response(null, { status: 200 }); };
try {
  await reportError(
    { SENTRY_DSN: 'https://abc123@o1.ingest.us.sentry.io/456' },
    new Error('boom'),
    roomContext(dealt, 'room-socket'),
  );
} finally {
  globalThis.fetch = keepFetch;
}
check('the sent envelope carries the game id', addressed.includes('game-1699'), addressed.slice(0, 300));
check('the sent envelope still carries no room code', !addressed.includes('7KQ2MP'));

// --- and the room this repository actually ships can reach a project ---------------------------
//
// Everything above proves the reporter WORKS. None of it proves this deployment has anywhere to
// report TO, and for the life of the room it did not: `wrangler secret list` on the live Worker
// returned one secret and it was not this one. Every catch-all 500, every `room-socket` and
// `room-alarm` failure, called a reporter that returned null before it built an event — silently,
// because absent-safe is silent by design and nothing ever asked which state it was in.
//
// So the config is the thing under test here, not the code. The portfolio's rule is already
// written down in `kupalinka/.github/workflows/deploy-workers.yml`: every Worker reports its
// crashes, a DSN is a public ingest key and is committed in the Worker's own config, and CI is
// where the blank one is refused. The room simply never adopted it.
console.log('\nsentry: this deployment has somewhere to report to');

// JSONC: the comments in that file are load-bearing prose and it ends on a trailing comma.
// Both are legal there and neither is legal here, so both come out before it is read.
const config = JSON.parse(
  readFileSync(new URL('./wrangler.jsonc', import.meta.url), 'utf8')
    .replace(/^\s*\/\/.*$/gm, '')
    .replace(/,(\s*[}\]])/g, '$1'),
);
const shipped = parseDsn(config?.vars?.SENTRY_DSN);
check('the room ships with a DSN', Boolean(config?.vars?.SENTRY_DSN), 'vars.SENTRY_DSN is missing');
check('and it is one the reporter can use', shipped !== null, `${config?.vars?.SENTRY_DSN}`);

// But only a deployed room reports. The DSN above is committed and the repository is public, so
// without this every `wrangler dev` (CI's gates, a laptop, a stranger's clone) reported into the
// live project as `production`: VINTO-3A and VINTO-3B (2026-11-30) were miniflare's own rate
// limiter failing on someone else's machine. `wrangler dev` reads `.dev.vars` over `vars`, and
// `wrangler deploy` never reads it (both measured on wrangler 4.127.1).
let devVars = '';
try { devVars = readFileSync(new URL('./.dev.vars', import.meta.url), 'utf8'); } catch { /* checked below */ }
const devDsn = /^SENTRY_DSN=(.*)$/m.exec(devVars)?.[1];
check('a dev server reports nothing: .dev.vars blanks SENTRY_DSN', devDsn !== undefined && parseDsn(devDsn.replace(/^"|"$/g, '')) === null, devVars || '.dev.vars is missing');

console.log('\nsentry: no deploy without a DSN');

// The room must never be deployed unable to report, by any path: CI, or a bare `npx wrangler
// deploy` from a laptop, which no workflow step guards. Wrangler runs `build.command` before
// every `deploy` and `dev`, stops on its failure, and names the command in WRANGLER_COMMAND
// (measured on wrangler 4.127.1). So check-sentry.mjs refuses anything but `dev` without a DSN.
check('wrangler runs check-sentry.mjs before every deploy', /node check-sentry\.mjs/.test(config?.build?.command ?? ''), JSON.stringify(config?.build));
{
  const { spawnSync } = await import('node:child_process');
  const { mkdtempSync, writeFileSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const dir = mkdtempSync(join(tmpdir(), 'gate-sentry-'));
  const configWith = (vars) => {
    const path = join(dir, `wrangler-${Math.random().toString(36).slice(2)}.jsonc`);
    writeFileSync(path, `{\n  // a comment, as the real one has\n  "name": "x",\n  "vars": ${JSON.stringify(vars)},\n}\n`);
    return path;
  };
  const run = (command, path) => spawnSync(process.execPath, [fileURLToPath(new URL('./check-sentry.mjs', import.meta.url)), path], {
    env: { ...process.env, WRANGLER_COMMAND: command ?? '' },
    encoding: 'utf8',
  }).status;
  const good = configWith({ SENTRY_DSN: 'https://abc123@o1.ingest.us.sentry.io/456' });
  const none = configWith({});
  const blank = configWith({ SENTRY_DSN: '' });
  const broken = configWith({ SENTRY_DSN: 'not-a-dsn' });
  check('a deploy with a DSN goes ahead', run('deploy', good) === 0);
  check('a deploy with no DSN is refused', run('deploy', none) !== 0);
  check('a deploy with a blank DSN is refused', run('deploy', blank) !== 0);
  check('a deploy with a DSN the reporter cannot parse is refused', run('deploy', broken) !== 0);
  check('a versions upload with no DSN is refused', run('versions upload', none) !== 0);
  check('a run that names no command is held to a deploy', run(undefined, none) !== 0);
  check('a dev server with no DSN still starts', run('dev', none) === 0);
  check('and the committed config passes', run('deploy', fileURLToPath(new URL('./wrangler.jsonc', import.meta.url))) === 0);
}

console.log(failures === 0 ? '\nsentry gate: PASS\n' : `\nsentry gate: ${failures} FAILED\n`);
process.exit(failures === 0 ? 0 : 1);
