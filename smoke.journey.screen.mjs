// How Vinto's Android release journey (smoke.journey.mjs) reads the screen and plays a solo round, as uiautomator
// reports it through ../gulnya/tools/android-journey.mjs: Home's single-player line, the table's question and the
// buttons on offer, the seat's own cards, and the round's verdict. The journey itself is smoke.journey.mjs, which
// imports these; smoke.journey.screen.test.mjs replays dump-shaped screens through them.
//
// Every control is found by the name TalkBack reads (its content description), the names the iOS UI tests press
// (iosApp/iosAppUITests/CommonTaskTests.swift), so a dump is read the way the accessibility tree is. The words are
// English: the device runs in English.

import fs from 'node:fs';
import path from 'node:path';

/** The bots' difficulty, easiest to hardest, as Settings' Game page names each (smoke.marks.json's tiers). */
export const TIERS = [{ id: 'easy', label: 'Easy' }, { id: 'moderate', label: 'Moderate' }, { id: 'hard', label: 'Hard' }];

/**
 * The turn of ours whose end calls Vinto: the second, so the round has a turn of play behind the `<tier>-playing` mark
 * and still ends in a couple of minutes at the Brisk pace. A call makes a verdict: a round nobody called ends when the
 * deck runs out, and then the table says neither "won" nor "lost" (GameScreen.kt, `Won`).
 */
export const CALL_ON_TURN = 2;

/**
 * The verdict on the felt, as the caller reads it (strings.xml table_round_you_won, table_round_you_lost) and as a
 * coalition member does (table_round_coalition_won, table_round_coalition_lost). Our side is the coalition whenever a
 * bot called, so its result is ours: the coalition winning is our round won.
 */
export const WON = ['You won this round', 'The coalition won this round'];
export const LOST = ['You lost this round', 'The coalition lost this round'];

/**
 * How long the felt is watched for the verdict once "See the score" is up. The strip can draw its button before the
 * sentence above it, and a round read from the button alone would be a round with no result; the verdict, not the
 * button, is the end (S-27-split, "Read the end, not a counter").
 */
export const VERDICT_MS = 6_000;

/** The longest a solo round may take, and the longest the table may ask nothing of us while the bots play. */
export const ROUND_MS = 8 * 60_000;
export const STALL_MS = 90_000;

/** The most taps a round may take: a control that answers nothing, pressed again and again, fails here. */
export const MAX_TAPS = 300;

/** The questions answered by touching one of our own cards (strings.xml ask_*), as the iOS common task lists them. */
export const TOUCH_A_CARD = [
  'Look at two of your cards', 'One more card to look at', 'Which card does it replace?', 'Look at one of your own cards',
  'Look at one card of another player', 'Choose any card', 'Choose two cards, from two different players',
  'Look at two cards, from two different players', 'Who draws a card?',
];

/** The answers that move a table on without choosing anything, in the order they are preferred. */
const MOVE_ON = [
  'Put it down', 'Leave them', 'Not throwing', 'No, thanks',
  // The final round somebody else called: the coalition confers, says it knows nothing, and starts the turns.
  'Share what I know', 'That’s all I know', 'Start the turns', 'I’m ready',
  'Done', 'Continue',
];

/** Home's single-player line, "Single player · three bots · Easy"; the dot can come through Android 7 as `&#183;`. */
const SOLO = /^Single player\b.*\b(Easy|Moderate|Hard)$/;

/** A seat's own card, "You, card 3", with ", worth 7" (or more) after it once it is face up. */
const OWN = /^You, card (\d+)\b/;

/** The tier label Home's single-player line names, or null off Home. */
export function homeTier(nodes) {
  for (const n of nodes) {
    const m = SOLO.exec(n.label) ?? SOLO.exec(n.text);
    if (m) return m[1];
  }
  return null;
}

/** Home: the single-player line with a way to start, Play (a fresh install) or New game (a round saved). */
export const onHome = (ui, nodes) => homeTier(nodes) !== null && Boolean(ui.find(nodes, 'Play') || ui.find(nodes, 'New game'));

/** Whether the table asks this: a line on screen holding the prompt. */
export const asked = (nodes, prompt) => nodes.some((n) => n.label.toLowerCase().includes(prompt.toLowerCase()));

/**
 * Our own cards on screen that a tap reaches, by slot: the card's own node when it is the button, or its label inside
 * a nameless button (Compose on Android 16 names the card's inner node and makes its frame the button; S-29's dump).
 */
export function ownCards(nodes) {
  const found = new Map();
  const buttons = nodes.filter((b) => b.clickable && b.bounds);
  const within = (n, b) => n.centre.x >= b.bounds.left && n.centre.x <= b.bounds.right
    && n.centre.y >= b.bounds.top && n.centre.y <= b.bounds.bottom;
  for (const n of nodes) {
    const m = OWN.exec(n.label);
    if (!m || !n.centre || !(n.clickable || buttons.some((b) => within(n, b)))) continue;
    const slot = Number(m[1]);
    if (!found.has(slot)) found.set(slot, { slot, node: n, face: /\bworth\b/.test(n.label) });
  }
  return [...found.values()].sort((a, b) => a.slot - b.slot);
}

/** 'won' or 'lost' once the felt says so, else null. */
export function verdict(ui, nodes) {
  if (WON.some((line) => ui.find(nodes, line))) return 'won';
  if (LOST.some((line) => ui.find(nodes, line))) return 'lost';
  return null;
}

/**
 * What to do on this screen: `{ end: true }` once the round is over ("See the score"), `{ tap: name, node }` for a
 * button, `{ card: slot, node }` for one of our cards, or null while the bots play. [state] is the round so far:
 * `draws` (our turns), `called`, `touched` (the slots touched already).
 *
 * Our turn is always Draw Card, then Discard: always legal, never a swap or a power, so the table never asks us
 * anything a swap or a power would. Our cards are touched only where a question asks for one: in a toss-in window they
 * are buttons too, and a touch there is a throw that costs a penalty card when it is wrong.
 */
export function next(ui, nodes, state, { callOnTurn = CALL_ON_TURN } = {}) {
  const button = (name) => { const node = ui.find(nodes, name); return node ? { tap: name, node } : null; };
  if (ui.find(nodes, 'See the score')) return { end: true };
  const start = button('Start the round');
  if (start) return start;
  if (TOUCH_A_CARD.some((p) => asked(nodes, p))) {
    const cards = ownCards(nodes);
    const card = cards.find((c) => !state.touched.has(c.slot) && !c.face) ?? cards.find((c) => !state.touched.has(c.slot))
      ?? cards[0];
    if (card) return { card: card.slot, node: card.node };
  }
  if (!state.called && state.draws >= callOnTurn) {
    const call = button('Call Vinto');
    if (call) return call;
  }
  for (const name of ['Draw Card', 'Discard', ...MOVE_ON]) {
    const found = button(name);
    if (found) return found;
  }
  return null;
}

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * One solo round from the deal to its verdict: answers the table until "See the score" is up, then watches the felt
 * for the verdict. `onPlaying` runs once, after our first Discard (the table in play, our first turn behind us).
 * `onOwnTurn` runs once, the first time our turn is offered (Draw Card or Call Vinto), before anything is pressed, and
 * the screen is read again after it: where the iOS smoke's SoloRound takes its mid-board pause.
 * Returns `{ verdict: 'won' | 'lost' | null, draws, discards, called }`; null only where nobody called (the deck ran out).
 */
export async function playRound(ui, {
  onPlaying = async () => {}, onOwnTurn = async () => {}, callOnTurn = CALL_ON_TURN, roundMs = ROUND_MS, stallMs = STALL_MS, watch = VERDICT_MS,
  maxTaps = MAX_TAPS, idleMs = 500, now = Date.now, sleep = pause,
} = {}) {
  const state = { draws: 0, called: false, touched: new Set(), discards: 0 };
  let ownTurn = false;
  const started = now();
  let moved = started;
  let taps = 0;
  for (;;) {
    const nodes = await ui.nodes();
    if (onHome(ui, nodes)) throw new Error('the round left the table for Home');
    const act = next(ui, nodes, state, { callOnTurn });
    if (act?.end) return { verdict: await roundEnd(ui, { watch }), draws: state.draws, discards: state.discards, called: state.called };
    if (act && !ownTurn && (act.tap === 'Draw Card' || act.tap === 'Call Vinto')) {
      ownTurn = true;
      await onOwnTurn();
      moved = now();
      continue;
    }
    if (act) {
      if (++taps > maxTaps) throw new Error(`the round took ${maxTaps} taps without ending (the last: ${act.tap ?? `card ${act.card}`})`);
      await ui.tap(act.node);
      moved = now();
      if (act.card !== undefined) state.touched.add(act.card);
      if (act.tap === 'Draw Card') state.draws += 1;
      if (act.tap === 'Call Vinto') state.called = true;
      if (act.tap === 'Discard' && ++state.discards === 1) await onPlaying();
      continue;
    }
    if (now() - moved > stallMs) throw new Error(`the table asked nothing for ${stallMs / 1000} s (${state.draws} turns played)`);
    if (now() - started > roundMs) throw new Error(`the round did not end in ${roundMs / 60_000} min (${state.draws} turns played)`);
    await sleep(idleMs);
  }
}

/** The verdict, watched for [watch] ms once the round is over; null when the felt never says one. */
export async function roundEnd(ui, { watch = VERDICT_MS } = {}) {
  return ui.until((nodes) => verdict(ui, nodes), { timeout: watch, what: 'the round\'s verdict' }).catch(() => null);
}

// What the journey read on the device, beside legacy-gate's screenshots, for a failure to be fixed from the real
// screen rather than a guess at it. Evidence, not a gate.
const DUMPS = path.join(process.cwd(), 'dist', 'legacy-smoke', 'journey-dumps');

/** Keeps one read of the screen as JSON, the nodes as android-journey parsed them. */
export function keep(name, nodes) {
  try {
    fs.mkdirSync(DUMPS, { recursive: true });
    fs.writeFileSync(path.join(DUMPS, `${name}.json`), JSON.stringify(nodes, null, 1));
  } catch { /* evidence, not a gate */ }
}
