// Vinto's release journey on Android: what a new player does first, on the exact bundle about to be uploaded. From a
// fresh install's Home, one solo round against the three bots at each difficulty (Easy, Moderate, Hard), each played
// to its verdict and its score sheet; then what the hardest table leaves behind under the smaller ones; then the one
// share sheet Vinto has outside a room, Settings' "Tell somebody".
//
// Played by ../gulnya/tools/legacy-gate.mjs after its two launches (on the API 24 device, and on a current Android
// with --modern), through ../gulnya/tools/android-journey.mjs. The receipt records it; once vydanne.config.mjs passes
// `journey: true` to the legacy gate's guardRelease(), a Play upload needs it to have passed.
//
// A round is played the way the iOS common task plays it (iosApp/iosAppUITests/CommonTaskTests.swift), by the names
// the table's buttons carry, never by reasoning from the cards: our turn is Draw Card then Discard, our cards are
// touched only where the table asks for one (the setup's two looks), and the second turn of ours calls Vinto, so the
// round ends on a verdict. A bot may call first; the coalition then says it knows nothing and starts its turns. The
// bots decide as much as we do whether the round is won or lost, so a run reaches what its rounds give.
//
// THE MARKS (gulnya/perf-regression-and-field-metrics D-5; `smoke.marks.json` names the tiers), through the gate's
// `ui.mark`, the same names the iOS release smoke prints: `launch` (a cold start) and `idle-30s` on Home; per tier
// `<tier>-playing` (after our first Discard) and `<tier>-won` or `<tier>-lost` (whichever the felt says); and after Hard
// `hard-then-<tier>` (Easy's and Moderate's new game dealt in the same process, left on its first question).
// `<tier>-shared` is unreachable (smoke.marks.json: a solo round has no result to share). `<tier>-paused` and
// `<tier>-resumed` are taken where the iOS smoke takes them, the first time our turn is offered: Home and 10 s in the
// background, the game brought back to its own task with the turn offered again (android-journey.mjs's `ui.pause` and
// `ui.resume`). A mark that cannot be taken is left out and said in a `SMOKE ... left out:` line, never printed under
// another name.
//
// How it reads the screen and plays a round is in smoke.journey.screen.mjs.

import { TIERS, homeTier, onHome, playRound, keep } from './smoke.journey.screen.mjs';

/** A shared mark, on a driver that has `ui.mark` (the gate's does). */
const shared = async (ui, name, opts) => { if (typeof ui.mark === 'function') await ui.mark(name, opts); };

const leftOut = (name, why) => console.log(`        SMOKE ${name} left out: ${why}`);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** Home, after the system Back where something else is up (Settings' pages, a table, its score sheet). */
async function home(ui, what) {
  for (let press = 0; press <= 4; press++) {
    const nodes = await ui.until((n) => (n.length ? n : null), { what: 'the app on screen' });
    if (onHome(ui, nodes)) return nodes;
    if (press === 4) break;
    ui.back();
    await ui.until((n) => onHome(ui, n), { timeout: 4_000, what: 'Home' }).catch(() => null);
  }
  throw new Error(`Home did not come back ${what}`);
}

/**
 * Settings, the Game page, the tier and the Brisk pace, and back Home by the system Back (the chevron is at the top
 * of a page the taps may have scrolled). Home's single-player line must then name the tier.
 */
async function chooseTier(ui, tier) {
  await ui.tap('Settings');
  await ui.tap('Game', { scroll: true });
  // Up to build 991 the settings' pages shared one scroll position, so the Game page opened with its tiers above the
  // fold (pixel_legacy). Each opens at its top now; this still goes back towards it, for a bundle built before that.
  await ui.waitFor('Brisk', { timeout: 10_000 }).catch(() => null);
  await ui.reveal(tier.label, { direction: 'down' });
  await ui.tap(tier.label, { scroll: true });
  await ui.tap('Brisk', { scroll: true });
  ui.back(); // the Game page to the settings' front page
  // About is below the fold on a small phone (pixel_2gb, S-29): the Game page gone, About is scrolled to.
  await ui.until((n) => !ui.find(n, 'Brisk'), { timeout: 10_000, what: 'the Game page to close' });
  if (!(await ui.reveal('About', { swipes: 4 }))) throw new Error('the settings\' front page has no About');
  ui.back();
  await ui.until((nodes) => homeTier(nodes) === tier.label, { timeout: 15_000, what: `Home's line to say ${tier.label}` });
}

/** New game where a round is saved, Play on a fresh install, and the deal's first question. */
async function deal(ui, tier) {
  const nodes = await ui.nodes();
  await ui.tap(ui.find(nodes, 'New game') ? 'New game' : 'Play');
  await ui.until((n) => ui.find(n, 'Start the round') || n.some((x) => /^Look at two of your cards/.test(x.label)),
    { timeout: 30_000, what: `the ${tier.label} table's first question` });
}

export default async function journey(ui) {
  try {
    await play(ui);
  } catch (e) {
    keep('failed', await ui.nodes({ all: true }).catch(() => []));
    throw e;
  }
}

async function play(ui) {
  // D-5's `launch`: a cold start, timed, read once the game draws (the gate's ui.mark force-stops and starts it).
  await shared(ui, 'launch', { cold: true });
  await ui.until((nodes) => onHome(ui, nodes), { timeout: 30_000, what: 'Home (Play and the single-player line)' });
  // A notice over Home is closed once, and only while it is up.
  const notice = ui.find(await ui.nodes(), 'Not now');
  if (notice) await ui.tap(notice);
  await sleep(30_000); // no tap, no read: the game idles
  await shared(ui, 'idle-30s');

  for (const tier of TIERS) await playTier(ui, tier);

  // D-5's `hard-then-<tier>`: what the hardest table leaves behind under a smaller one, in the same process. Each is a
  // new game, left on its first question, and Back takes it Home for the next.
  const hardest = TIERS.at(-1);
  for (const tier of TIERS.filter((t) => t !== hardest)) {
    await chooseTier(ui, tier);
    await deal(ui, tier);
    await sleep(3000); // the deal's flight
    await shared(ui, `${hardest.id}-then-${tier.id}`);
    await home(ui, `after the ${tier.label} deal`);
  }

  // The share sheet: Settings, About, Tell somebody, and back to the game.
  await ui.tap('Settings');
  await ui.tap('About', { scroll: true });
  await ui.tap('Tell somebody', { scroll: true });
  await ui.assertShareSheet();
  await ui.waitFor('Tell somebody', { timeout: 15_000, what: 'About again after the share sheet' });
  ui.screenshot('journey-back-from-share');
  await home(ui, 'after the share sheet');
}

/**
 * D-5's `<tier>-paused` and `-resumed`, where the iOS smoke's midBoard takes them, the first time our turn is offered:
 * Home and 10 s in the background, the paused mark read there; then the game brought back to its own task in the same
 * process, the turn offered again (Draw Card or Call Vinto), 2 s for the picture to settle, and the resumed mark
 * (android-journey.mjs). False on a driver that cannot send the game to the background.
 */
async function pausedAndResumed(ui, tier) {
  if (typeof ui.pause !== 'function' || typeof ui.resume !== 'function') return false;
  await ui.pause(`${tier.id}-paused`);
  await ui.resume(`${tier.id}-resumed`, { board: (nodes) => ui.find(nodes, 'Draw Card') ?? ui.find(nodes, 'Call Vinto') });
  return true;
}

/** [tier]'s round from Home to its verdict and score sheet, with the tier's marks, and back Home. */
async function playTier(ui, tier) {
  const started = Date.now();
  await chooseTier(ui, tier);
  await deal(ui, tier);
  ui.screenshot(`journey-table-${tier.id}`); // the table, as the smallest supported screen draws it
  let paused = false;
  const round = await playRound(ui, {
    onPlaying: () => shared(ui, `${tier.id}-playing`),
    onOwnTurn: async () => { paused = await pausedAndResumed(ui, tier); },
  });
  if (round.discards === 0) leftOut(`${tier.id}-playing`, 'the round ended before our first turn');
  if (!paused) {
    const why = round.draws === 0 && !round.called ? 'the round ended before our first turn' : 'the driver cannot send the game to the background';
    leftOut(`${tier.id}-paused`, why);
    leftOut(`${tier.id}-resumed`, why);
  }
  ui.screenshot(`journey-end-${tier.id}`);
  if (round.verdict) {
    await shared(ui, `${tier.id}-${round.verdict}`);
    leftOut(`${tier.id}-${round.verdict === 'won' ? 'lost' : 'won'}`, `the round was ${round.verdict}`);
  } else {
    leftOut(`${tier.id}-won`, 'nobody called, so the felt said neither');
    leftOut(`${tier.id}-lost`, 'nobody called, so the felt said neither');
  }
  leftOut(`${tier.id}-shared`, 'unreachable (smoke.marks.json: a solo round has no result to share)');
  const how = round.verdict ? `${round.verdict}` : 'ended with no verdict';
  const who = round.called ? `we called on turn ${round.draws}` : `a bot called (${round.draws} turns of ours)`;
  console.log(`        ${tier.label}: ${how}, ${who}, ${Math.round((Date.now() - started) / 1000)} s`);

  // The score sheet, as a player opens it; it scrolls on a small phone, so its buttons are scrolled to.
  await ui.tap('See the score', { scroll: true });
  await ui.until((n) => ui.find(n, 'Deal the next round') || n.some((x) => /^Round \d+$/.test(x.label)),
    { timeout: 15_000, what: `${tier.label}'s score sheet` });
  if (!(await ui.reveal('Deal the next round', { swipes: 4 }))) throw new Error(`${tier.label}: the score sheet did not open`);
  ui.screenshot(`journey-score-${tier.id}`);
  await home(ui, `after ${tier.label}'s score sheet`);
}
