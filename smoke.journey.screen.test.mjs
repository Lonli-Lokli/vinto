// Vinto's Android journey reading dumps: node --test smoke.journey.screen.test.mjs
//
// Each case is a scripted device: a uiautomator dump per screen, served to the gate's own driver (makeUi in
// ../gulnya/tools/android-journey.mjs) through a fake adb shell, so a dump is parsed, found and tapped exactly as on
// the emulator. A tap moves the script on from the control under the finger; a screen can also move on by itself
// after some reads, as the bots play.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

// keep() writes under the working folder's dist/: a scratch one, not the repo's
process.chdir(fs.mkdtempSync(path.join(os.tmpdir(), 'vinto-journey-')));
const here = path.dirname(fileURLToPath(import.meta.url));
const { makeUi } = await import(path.join(here, '..', 'gulnya', 'tools', 'android-journey.mjs'));
const { playRound, homeTier, onHome, ownCards } = await import(path.join(here, 'smoke.journey.screen.mjs'));

const PKG = 'app.kupalinka.vinto';
const esc = (s) => s.replace(/&(?!#\d+;)/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

/**
 * One screen as a dump. Each entry is `'words'` (a line of text), `['Button']` (a control: clickable, its name the
 * content description), or `{ desc, text, clickable }`. Laid out one per row, 720 px wide, so every tap lands on one.
 */
function dump(entries) {
  const rows = entries.map((e, i) => {
    const n = typeof e === 'string' ? { text: e } : Array.isArray(e) ? { desc: e[0], clickable: true } : e;
    const top = 100 + i * 90;
    return `<node index="${i}" text="${esc(n.text ?? '')}" resource-id="" class="android.view.View" package="${PKG}"`
      + ` content-desc="${esc(n.desc ?? '')}" checkable="false" checked="false" clickable="${Boolean(n.clickable)}"`
      + ` enabled="true" focusable="false" focused="false" scrollable="false" long-clickable="false" password="false"`
      + ` selected="false" bounds="[20,${top}][700,${top + 80}]" />`;
  });
  return `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">${rows.join('')}</hierarchy>`;
}

/**
 * A scripted device. [screens] maps a name to `{ show: [...entries], on: { name: next }, after: [reads, next] }`;
 * [start] is the first. Returns the adb shell for makeUi and what was tapped, in order.
 */
function device(screens, start) {
  let at = start;
  let reads = 0;
  const tapped = [];
  const entries = () => screens[at].show;
  const go = (to) => { at = to; reads = 0; };
  const sh = (cmd, ...args) => {
    if (cmd === 'cat') {
      const xml = dump(entries());
      const after = screens[at].after;
      if (after && ++reads >= after[0]) go(after[1]);
      return xml;
    }
    if (cmd === 'input' && args[0] === 'tap') {
      const y = Number(args[2]);
      const i = Math.floor((y - 100) / 90);
      const e = entries()[i];
      const name = typeof e === 'string' ? e : Array.isArray(e) ? e[0] : (e?.desc || e?.text);
      tapped.push(name);
      const to = screens[at].on?.[name];
      if (to) go(to);
      return '';
    }
    if (cmd === 'input' && args[0] === 'keyevent') { tapped.push('Back'); return ''; }
    return '';
  };
  const ui = makeUi({ sh, pkg: PKG, activity: '.MainActivity', shots: null, screencap: () => Buffer.alloc(0), crashed: () => false, log: () => {} });
  return { ui, tapped, where: () => at };
}

const card = (slot, face) => ({ desc: face ? `You, card ${slot}, ${face}` : `You, card ${slot}`, clickable: true });
const hand = (faces = {}) => [1, 2, 3, 4, 5].map((s) => card(s, faces[s]));
const FAST = { idleMs: 0 };

/** The deal: two looks, Start the round. */
const DEAL = {
  deal: { show: ['Look at two of your cards', ...hand()], on: { 'You, card 1': 'peek' } },
  peek: { show: ['One more card to look at', ...hand({ 1: 'Q, worth 10' })], on: { 'You, card 2': 'ready' } },
  ready: { show: ['Ready when you are', ['Start the round'], ...hand({ 1: 'Q, worth 10', 2: '7, worth 7' })], on: { 'Start the round': 'bots1' } },
};

test('a round is dealt, played Draw then Discard, called on our second turn, and read to its verdict', { timeout: 30_000 }, async () => {
  const { ui, tapped } = device({
    ...DEAL,
    bots1: { show: ['Bot 1 is playing', ...hand()], after: [2, 'turn1'] },
    turn1: { show: ['Your turn', ['Draw Card'], ['Use 9'], ...hand()], on: { 'Draw Card': 'drawn1' } },
    drawn1: { show: ['You drew the 5', ['Swap Cards'], ['Discard']], on: { Discard: 'toss1' } },
    toss1: { show: ['The 5 went down. Toss in a match?', ['Call Vinto'], ['Continue'], ...hand()], on: { Continue: 'bots2' } },
    bots2: { show: ['Bot 2 is playing', ...hand()], after: [2, 'turn2'] },
    turn2: { show: ['Your turn', ['Draw Card'], ...hand()], on: { 'Draw Card': 'drawn2' } },
    drawn2: { show: ['You drew the J', ['Use Action'], ['Swap Cards'], ['Discard']], on: { Discard: 'toss2' } },
    toss2: { show: ['The J went down. Toss in a match?', ['Call Vinto'], ['Continue'], ...hand()], on: { 'Call Vinto': 'final' } },
    final: { show: ['Bot 3 is playing'], after: [2, 'over'] },
    over: { show: ['Round over', 'You won this round', 'You take -3, and the others take +1 each.', ['See the score']] },
  }, 'deal');
  let playing = 0;
  const own = [];
  const round = await playRound(ui, {
    ...FAST, onPlaying: async () => { playing += 1; }, onOwnTurn: async () => { own.push([...tapped]); },
  });
  assert.deepEqual(round, { verdict: 'won', draws: 2, discards: 2, called: true });
  assert.equal(playing, 1, 'the playing mark is taken once, after the first Discard');
  assert.deepEqual(own, [['You, card 1', 'You, card 2', 'Start the round']], 'the pause once, at our first turn, before Draw Card is pressed');
  assert.deepEqual(tapped, ['You, card 1', 'You, card 2', 'Start the round', 'Draw Card', 'Discard', 'Continue',
    'Draw Card', 'Discard', 'Call Vinto']);
});

test('the verdict drawn a moment after "See the score" is read, not a round with no result (read the end)', async () => {
  const { ui } = device({
    over: { show: ['Round over', ['See the score']], after: [3, 'said'] },
    said: { show: ['Round over', 'You lost this round', ['See the score']] },
  }, 'over');
  assert.equal((await playRound(ui, FAST)).verdict, 'lost');
});

test('a round nobody called ends with no verdict once the felt has been watched', async () => {
  const { ui } = device({ over: { show: ['Round over', ['See the score']] } }, 'over');
  assert.equal((await playRound(ui, { ...FAST, watch: 1_000 })).verdict, null);
});

test('in a toss-in after a bot\'s discard our cards are buttons, and none is touched (a wrong throw costs a card)', async () => {
  const { ui, tapped } = device({
    toss: { show: ['The 7 went down. Toss in a match?', ...hand({ 3: '7, worth 7' })], after: [4, 'over'] },
    over: { show: ['You lost this round', ['See the score']] },
  }, 'toss');
  assert.equal((await playRound(ui, FAST)).verdict, 'lost');
  assert.deepEqual(tapped, []);
});

test('a bot calls first: the coalition says it knows nothing, starts the turns, and our last turn is played', async () => {
  const { ui, tapped } = device({
    called: { show: ['Bot 2 called Vinto!', ['Share what I know']], on: { 'Share what I know': 'say' } },
    say: { show: ['Tell the others what you know.', ['Done'], ['That’s all I know']], on: { 'That’s all I know': 'plan' } },
    plan: { show: ['What should Bot 1 do with their turn?', ['Start the turns']], on: { 'Start the turns': 'turn' } },
    turn: { show: ['Your turn', ['Draw Card'], ...hand()], on: { 'Draw Card': 'drawn' } },
    drawn: { show: ['You drew the 2', ['Swap Cards'], ['Discard']], on: { Discard: 'toss' } },
    // The call is Bot 2's: no Call Vinto on offer now, and none pressed.
    toss: { show: ['The 2 went down. Toss in a match?', ['Continue'], ...hand()], on: { Continue: 'over' } },
    // A bot called, so we are in the coalition and the felt names it: its round won is ours.
    over: { show: ['The coalition won this round', ['See the score']] },
  }, 'called');
  const round = await playRound(ui, FAST);
  assert.deepEqual(round, { verdict: 'won', draws: 1, discards: 1, called: false });
  assert.deepEqual(tapped, ['Share what I know', 'That’s all I know', 'Start the turns', 'Draw Card', 'Discard', 'Continue']);
});

test('a bot\'s call that held is read as our round lost ("The coalition lost this round")', async () => {
  const { ui } = device({ over: { show: ['Round over', 'The coalition lost this round', ['See the score']] } }, 'over');
  assert.equal((await playRound(ui, FAST)).verdict, 'lost');
});

test('the round going Home is a failure, and Home\'s Continue is never pressed for the table\'s', { timeout: 20_000 }, async () => {
  const { ui, tapped } = device({
    home: { show: ['Single player · three bots · Easy', ['Continue'], ['New game'], ['Settings']] },
  }, 'home');
  await assert.rejects(playRound(ui, { ...FAST, maxTaps: 5 }), /left the table for Home/);
  assert.deepEqual(tapped, []);
});

test('a table that asks nothing fails within the stall time instead of hanging', async () => {
  const { ui } = device({ stuck: { show: ['Bot 1 is playing', ...hand()] } }, 'stuck');
  await assert.rejects(playRound(ui, { ...FAST, idleMs: 100, stallMs: 1_000 }), /asked nothing for 1 s/);
});

test('a control that answers nothing, pressed again and again, fails within the tap cap', { timeout: 20_000 }, async () => {
  const { ui } = device({ stuck: { show: ['Your turn', ['Draw Card']] } }, 'stuck');
  await assert.rejects(playRound(ui, { ...FAST, maxTaps: 3, roundMs: 10_000 }), /took 3 taps without ending \(the last: Draw Card\)/);
});

test('Home\'s line names the tier with the dot as Android 7 writes it (&#183;) and as current releases do', async () => {
  for (const line of ['Single player &#183; three bots &#183; Moderate', 'Single player · three bots · Moderate']) {
    const { ui } = device({ home: { show: [line, ['Play'], ['Play online'], ['Settings']] } }, 'home');
    const nodes = await ui.nodes();
    assert.equal(homeTier(nodes), 'Moderate', line);
    assert.ok(onHome(ui, nodes), line);
  }
});

test('Play online alone is not a way to start a solo game', async () => {
  const { ui } = device({ online: { show: ['Single player · three bots · Easy', ['Play online']] } }, 'online');
  assert.equal(onHome(ui, await ui.nodes()), false);
});

test('our cards are read by slot whether the dump gives the face after the name or not', async () => {
  const { ui } = device({ table: { show: [card(2, 'Q, worth 10'), card(1), card(10, '7, worth 7'), { desc: 'Bot 1, card 1', clickable: true }] } }, 'table');
  const cards = ownCards(await ui.nodes());
  assert.deepEqual(cards.map((c) => [c.slot, c.face]), [[1, false], [2, true], [10, true]]);
});

test('a card named inside a nameless button is ours to touch, and a named card no button holds is not (S-29, Android 16)', () => {
  const at = (label, left, top, right, bottom, clickable) => ({
    label, clickable, bounds: { left, top, right, bottom },
    centre: { x: Math.round((left + right) / 2), y: Math.round((top + bottom) / 2) },
  });
  const frame = at('', 250, 1460, 350, 1626, true); // the dump's button around "You, card 1"
  const label = at('You, card 1', 262, 1472, 338, 1614, false);
  const loose = at('You, card 2', 400, 1472, 476, 1614, false); // drawn, no button under it
  assert.deepEqual(ownCards([frame, label, loose]).map((c) => [c.slot, c.node]), [[1, label]]);
});
