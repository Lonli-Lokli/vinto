/**
 * Calling a Durable Object: the one failure Cloudflare calls safe to retry is retried once.
 *
 *   node worker/cloudflare/gate-durable.mjs
 *
 * Sentry VINTO-3A (2026-11-30) was "internal error; reference = …", Cloudflare's own transient
 * failure of a stub's `fetch`, with no deploy anywhere near it. The Worker answered the player
 * a 500 on the first try. Cloudflare marks such an error `retryable` and says to retry it with a
 * new stub when the call is idempotent, and never to retry one marked `overloaded`
 * (https://developers.cloudflare.com/durable-objects/best-practices/error-handling/).
 *
 * Plain Node, no Gradle: the helper is tested here, and index.mjs (which needs the Kotlin
 * bundle) is read as text for which calls go through it.
 */
import { readFileSync } from 'node:fs';
import { callObject, isRetryable } from './durable.mjs';

let failures = 0;
const check = (label, ok, detail = '') => {
  if (ok) console.log(`  pass  ${label}`);
  else { failures++; console.log(`  FAIL  ${label}${detail ? ` — ${detail}` : ''}`); }
};

const transient = () => Object.assign(new Error('internal error; reference = 3j9s8s7jsg4r9vrq5ns5iki6'), { retryable: true });
const overloaded = () => Object.assign(new Error('Durable Object is overloaded'), { retryable: true, overloaded: true });
const noSleep = async () => {};

/** A namespace whose stubs fail with the given errors in turn, then answer 200. */
function stubs(...errors) {
  const made = { stubs: 0, requests: [] };
  const get = () => {
    made.stubs++;
    return {
      fetch: async (request) => {
        made.requests.push(request);
        const error = errors.shift();
        if (error) throw error;
        return new Response('ok', { status: 200 });
      },
    };
  };
  return { get, made };
}

console.log('\ndurable: which errors are retried');

check('a retryable error is', isRetryable(transient()));
check('an overloaded one is not', !isRetryable(overloaded()));
check('a plain error is not', !isRetryable(new Error('boom')));
check('nothing at all is not', !isRetryable(undefined));

console.log('\ndurable: calling');

{
  const { get, made } = stubs(transient());
  const answer = await callObject(get, () => new Request('https://registry/public'), { sleep: noSleep });
  check('a transient failure is retried and the second answer returned', answer.status === 200);
  check('the retry asks a new stub', made.stubs === 2, `stubs ${made.stubs}`);
  check('and builds a new request', made.requests.length === 2 && made.requests[0] !== made.requests[1]);
}

{
  const { get, made } = stubs(transient(), transient());
  let thrown = null;
  try { await callObject(get, () => new Request('https://registry/public'), { sleep: noSleep }); } catch (e) { thrown = e; }
  check('it gives up after one retry, throwing the failure', thrown?.retryable === true && made.stubs === 2, `stubs ${made.stubs}`);
}

for (const [label, error] of [['an overloaded object', overloaded()], ['a plain error', new Error('boom')]]) {
  const { get, made } = stubs(error);
  let thrown = null;
  try { await callObject(get, () => new Request('https://registry/public'), { sleep: noSleep }); } catch (e) { thrown = e; }
  check(`${label} is thrown at once, never retried`, thrown === error && made.stubs === 1, `stubs ${made.stubs}`);
}

{
  const { get, made } = stubs();
  const answer = await callObject(get, () => new Request('https://registry/public'), { sleep: noSleep });
  check('a call that works is made once', answer.status === 200 && made.stubs === 1);
}

console.log('\ndurable: the Worker\'s idempotent calls go through it');

const source = readFileSync(new URL('./index.mjs', import.meta.url), 'utf8');
const handler = source.slice(source.indexOf('async function handle('));
check('the handler is found in index.mjs', handler.length > 0 && source.includes('async function handle('));
for (const [label, pattern] of [
  ['the replay shard', /callObject\(\s*\(\)\s*=>\s*env\.ROOM\.get\(env\.ROOM\.idFromName\(shard\)\)/],
  ['the public list', /callObject\(registry,\s*\(\)\s*=>\s*new Request\('https:\/\/registry\/public'\)/],
  ['resolving a code', /callObject\(\s*registry,\s*\(\)\s*=>\s*\n?\s*new Request\(\s*`https:\/\/registry\/resolve/],
  ['reaching a room by GET', /callObject\(\(\)\s*=>\s*env\.ROOM\.get\(id\),\s*\(\)\s*=>\s*request\)/],
]) {
  check(`${label} is retried`, pattern.test(handler));
}
// Minting is not idempotent: a mint that failed after the registry wrote it, retried, makes a
// second room. It stays a single call and is answered as it is.
check('minting is not retried', /registry\(\)\.fetch\(\s*new Request\('https:\/\/registry\/mint'/.test(handler));

if (failures) {
  console.log(`\n${failures} failed`);
  process.exit(1);
}
console.log('\nall passed');
