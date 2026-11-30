/**
 * Deploy the room, with its Sentry DSN, or not at all.
 *
 *   node deploy.mjs [--check] [more wrangler deploy arguments]
 *
 * The DSN is not committed: vinto is a public repository, and a committed one made every
 * stranger's `wrangler dev` report into the live project (VINTO-3A, VINTO-3B). It comes from the
 * SENTRY_DSN environment variable (CI: the `room` environment's secret), or else from
 * `.deploy.env` beside this file (`SENTRY_DSN=https://…`, git-ignored, for the Mac).
 *
 * No DSN the reporter can parse, no deploy. With one, it goes up as a Worker secret
 * (`--secrets-file`) with the deploy itself. Cloudflare never deletes a secret on a later deploy,
 * so a deploy run some other way keeps the last one sent. `--check` only checks.
 */
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseDsn } from './sentry.mjs';

const here = fileURLToPath(new URL('.', import.meta.url));
const local = join(here, '.deploy.env');

let dsn = process.env.SENTRY_DSN;
if (!dsn && existsSync(local)) {
  dsn = /^\s*SENTRY_DSN\s*=\s*"?([^"\n]*)"?\s*$/m.exec(readFileSync(local, 'utf8'))?.[1];
}
if (parseDsn(dsn) === null) {
  console.error(
    'deploy: refused, no Sentry DSN the room can report to. Set SENTRY_DSN, or put ' +
      'SENTRY_DSN=https://… in worker/cloudflare/.deploy.env (git-ignored).',
  );
  process.exit(1);
}

const args = process.argv.slice(2);
if (args[0] === '--check') {
  console.log('deploy: the Sentry DSN is there');
  process.exit(0);
}

const folder = mkdtempSync(join(tmpdir(), 'vinto-room-'));
const secrets = join(folder, 'secrets.env');
writeFileSync(secrets, `SENTRY_DSN=${dsn.trim()}\n`, { mode: 0o600 });
try {
  const wrangler = `wrangler${process.env.WRANGLER_VERSION ? `@${process.env.WRANGLER_VERSION}` : ''}`;
  const run = spawnSync('npx', ['--yes', wrangler, 'deploy', '--secrets-file', secrets, ...args], {
    cwd: here,
    stdio: 'inherit',
  });
  process.exitCode = run.status ?? 1;
} finally {
  rmSync(folder, { recursive: true, force: true });
}
