/**
 * No deploy of the room without crash reporting.
 *
 *   node check-sentry.mjs [wrangler.jsonc]
 *
 * wrangler.jsonc's `build.command`, so wrangler runs it before every `deploy` and `dev` and
 * stops when it fails (measured on wrangler 4.127.1). That covers every path, CI's workflow and
 * a bare `npx wrangler deploy` from a laptop alike, which a workflow step cannot.
 *
 * Wrangler names its command in WRANGLER_COMMAND. Only `dev` may go without a DSN: a dev server
 * reports nothing anyway (`.dev.vars` blanks it). Anything else, a deploy, a versions upload, or
 * a run that names no command, is held to the rule: the committed config carries a DSN the
 * reporter can parse.
 */
import { readFileSync } from 'node:fs';
import { parseDsn } from './sentry.mjs';

const path = process.argv[2] ?? new URL('./wrangler.jsonc', import.meta.url);
const command = process.env.WRANGLER_COMMAND ?? '';

if (command === 'dev') process.exit(0);

let dsn;
try {
  // JSONC: line comments and trailing commas out before it is read, as gate-sentry.mjs does.
  const config = JSON.parse(
    readFileSync(path, 'utf8')
      .replace(/^\s*\/\/.*$/gm, '')
      .replace(/,(\s*[}\]])/g, '$1'),
  );
  dsn = config?.vars?.SENTRY_DSN;
} catch (error) {
  console.error(`check-sentry: cannot read ${path}: ${error.message}`);
  process.exit(1);
}

if (parseDsn(dsn) === null) {
  console.error(
    `check-sentry: refusing \`wrangler ${command || '(no command named)'}\`: ` +
      'wrangler.jsonc has no SENTRY_DSN the reporter can use, so this room would fail unseen.',
  );
  process.exit(1);
}
