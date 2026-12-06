// Random events: with ?events the world brings its own surprises (storms, heat waves,
// floods, frost, meteors, spiders, raids ...). They are deterministic for a seed, can be
// switched off, and the colony survives them.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();

function hash(g) {
  let h = 2166136261 >>> 0;
  const mix = (v) => { for (let s = 0; s < 24; s += 8) { h ^= (v >>> s) & 0xff; h = Math.imul(h, 16777619) >>> 0; } };
  for (const arr of [g.tile, g.water, g.lava, g.fire, g.ice, g.decor]) for (let i = 0; i < arr.length; i++) mix(arr[i]);
  for (const a of g.ants) if (!a.dead) { mix(Math.round(a.x * 1000)); mix(Math.round(a.y * 1000)); }
  for (const it of g.items) if (!it.dead && !it.stored) { mix(Math.round(it.x * 100)); mix(Math.round(it.y * 100)); }
  return h >>> 0;
}

const plain = await loadGame(undefined, { query: '?test&seed=12345' });
ok(plain.game.events.on === false, 'events stay off in plain test mode');

const { game, errors, canvas, window, shot } = await loadGame(undefined, { query: '?test&events&seed=12345' });
const { TW, TP } = game.constants, C = game.colonies[0];
const doc = window.document;
ok(game.events.on === true, 'events are on with ?events');

// ---- the schedule: the first event arrives by itself ---------------------------------------
game.step(2100);
ok(game.events.log.length === 0, 'no event during the first 35 seconds');
game.step(600);
ok(game.events.log.length === 1 && game.events.next > 0, `the first event arrives on its own (${game.events.log[0]}) and the next one is scheduled`);
game.events.on = false;      // the schedule is paused while every event is tried out by hand

// ---- every event runs cleanly -----------------------------------------------------------------
const bad = () => game.ants.filter((a) => !a.dead && (!Number.isFinite(a.x) || !Number.isFinite(a.y))).length;
const seen = new Set();
for (const name of game.EVENTS) {
  const t0 = game.tick;
  game.runEvent(name);
  game.step(600);
  seen.add(name);
  ok(game.events.log[game.events.log.length - 1] === name && errors.length === 0 && bad() === 0 && game.tick === t0 + 600, `event ${name} runs cleanly`);
}
ok(seen.size === game.EVENTS.length && game.EVENTS.length === 10, `all ${game.EVENTS.length} events are implemented`);
ok(C.pop >= 10 && C.queen && !C.queen.dead, `the colony survives every event (pop ${C.pop})`);

// ---- deterministic ------------------------------------------------------------------------------
const a = await loadGame(undefined, { query: '?test&events&seed=777' });
const b = await loadGame(undefined, { query: '?test&events&seed=777' });
for (const g of [a.game, b.game]) { g.step(600); g.runEvent('STORM'); g.step(900); g.runEvent('FLOOD'); g.step(600); g.runEvent('EARTHQUAKE'); g.step(600); g.runEvent('RAID'); g.step(600); }
ok(hash(a.game) === hash(b.game) && a.errors.length === 0 && b.errors.length === 0 && a.game.events.log.join() === b.game.events.log.join(),
  `events replay identically from the same seed (${a.game.events.log.join(', ')})`);

// ---- switching them off ----------------------------------------------------------------------------
const n0 = game.events.log.length;
game.step(7000);
ok(game.events.log.length === n0, 'no event fires while they are switched off');
game.pickTool('weather');
const evBtn = [...doc.getElementById('sub').querySelectorAll('button')].find((x) => x.textContent.trim() === 'СОБЫТИЯ');
ok(!!evBtn && !evBtn.classList.contains('on'), 'WORLD has a СОБЫТИЯ switch that shows the current state');
evBtn.click();
ok(game.events.on === true && [...doc.getElementById('sub').querySelectorAll('button')].find((x) => x.textContent.trim() === 'СОБЫТИЯ').classList.contains('on'), 'tapping it turns events on');
game.step(1500);
ok(game.events.log.length === n0 + 1, `an event fires soon after switching them on (${game.events.log[game.events.log.length - 1]})`);

// ---- screenshot of an event in progress ----------------------------------------------------------------
game.pickTool('pan');
game.runEvent('STORM');
game.step(240);
game.centerOnNest();
await shot(path.join(OUT_DIR, '07-storm.png'));
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));
done();
