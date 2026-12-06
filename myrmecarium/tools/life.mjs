// Ants live a full life: they get hungry and eat from the storeroom, they sleep at night
// (unless the heat lamp keeps them up), they grow old and die and their nestmates carry
// the dead away, and spare time goes into scouting, grooming, tending the queen and the
// brood and talking to nestmates. All of it is part of the seeded simulation.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();

const sig = (g) => JSON.stringify(g.ants.filter((a) => !a.dead).slice(0, 40).map((a) => [a.id, Math.round(a.x * 1000), Math.round(a.y * 1000), a.task, Math.round(a.hunger * 1000), Math.round(a.rest * 1000)]));
const first = await loadGame(undefined, { query: '?test&seed=12345' });
const second = await loadGame(undefined, { query: '?test&seed=12345' });
first.game.step(1500); second.game.step(1500);
ok(sig(first.game) === sig(second.game), 'hunger, sleep and activities are part of the seeded simulation (same seed, same lives)');

const { game, errors, shot, canvas } = first;
const { TW, TP } = game.constants, C = game.colonies[0], T = game.tasks, R = game.roles;
const workers = () => game.ants.filter((a) => !a.dead && a.col === 0 && a.role === R.WORKER);
const storedFood = () => game.items.filter((it) => !it.dead && it.stored && it.kind !== 6).length;      // 6 = I_CORPSE
const storedValue = () => game.items.reduce((v, it) => v + (!it.dead && it.stored && it.kind !== 6 ? it.val : 0), 0);
const I_CORPSE = 6;

// ---- hunger: a hungry worker walks to the storeroom and eats -----------------------------------
const w = workers().find((a) => a.carry === 0);
game.setTask(w, T.IDLE);
w.hunger = 0.95;
let ate = false, took = 0, prev = storedValue();
for (let k = 0; k < 4000 && !ate; k++) {      // tick by tick: the moment it takes a bite out of the storeroom
  game.step(1);
  const now = storedValue();
  if (w.task === T.EAT && w.st === 1 && !took) took = prev - now;
  prev = now;
  ate = w.eaten > 0;
}
ok(ate && w.hunger < 0.1, `a hungry worker walks to the storeroom and eats (hunger ${w.hunger.toFixed(2)}, meals ${w.eaten})`);
ok(took >= 1, `the meal comes out of the colony stores (${took} food units)`);

// ---- night: most of the colony sleeps, and the heat lamp keeps it up ------------------------------
game.dayT = 0.9;
let maxRest = 0, focus = '', sleeper = null, r0 = 0;
for (let k = 0; k < 80; k++) {
  game.step(30);
  if (C.resting > maxRest) { maxRest = C.resting; focus = game.colonyFocus(); }
  if (!sleeper) { const a = game.ants.find((x) => !x.dead && x.task === T.REST && x.arrived && x.rest > 0.3); if (a) { sleeper = a; r0 = a.rest; } }
}
ok(maxRest >= C.pop * 0.3, `at night a good part of the colony sleeps (${maxRest} of ${C.pop} ants)`);
ok(focus === 'СПИТ', `the colony reports what it is doing ("${focus}")`);
if (sleeper) game.step(180);
ok(!!sleeper && sleeper.rest < r0, `sleep restores a tired ant (${r0.toFixed(2)} -> ${sleeper ? sleeper.rest.toFixed(2) : '?'})`);
await shot(path.join(OUT_DIR, '11-life-night.png'));

game.dayT = 0.9; game.lampOn = true;
game.step(1200);      // the sleepers wake up
let lampRest = 0;
for (let k = 0; k < 60; k++) { game.step(30); lampRest = Math.max(lampRest, C.resting); }
ok(lampRest < maxRest * 0.5, `with the heat lamp on, far fewer ants sleep (${lampRest} of ${C.pop})`);
game.lampOn = false;

// ---- old age: an ant at the end of its life dies, and the dead are carried away ----------------------
game.dayT = 0.45;
const old = workers()[0];
old.age = old.life + 1;
let died = false, corpse = null;
for (let k = 0; k < 40 && !died; k++) { game.step(30); died = old.dead; }
if (died) corpse = game.items.find((it) => !it.dead && it.kind === I_CORPSE && Math.abs(it.x - old.x) < 1.5 && Math.abs(it.y - old.y) < 1.5) || null;
let cleaned = false;
for (let k = 0; k < 240 && corpse && !cleaned; k++) { game.step(30); cleaned = corpse.dead || corpse.stored || game.ants.some((a) => !a.dead && a.task === T.TRASH); }
ok(died, 'an ant that reaches the end of its life dies of old age');
ok(!!corpse, 'it leaves a corpse');
ok(cleaned, 'workers carry the dead away');

// ---- spare time is spent on something useful ------------------------------------------------------------
const NAMES = ['ЧИСТИТСЯ', 'РАЗВЕДЫВАЕТ ПОВЕРХНОСТЬ', 'УХАЖИВАЕТ ЗА КОРОЛЕВОЙ', 'УХАЖИВАЕТ ЗА РАСПЛОДОМ', 'БОЛТАЕТ С СОСЕДОМ'];
const seen = new Set();
for (let k = 0; k < 300; k++) { game.step(30); for (const a of game.ants) if (!a.dead && a.task === T.ACT) seen.add(a.act); }
ok(seen.size >= 3, `ants with time to spare do different things (${[...seen].sort().map((n) => NAMES[n]).join(', ')})`);

// ---- and the colony as a whole keeps itself fed and alive --------------------------------------------------
const pop0 = C.pop;
let sum = 0, n = 0, starving = 0;
for (let k = 0; k < 200; k++) { game.step(30); sum += C.foodN; starving += C.hungry; n++; }
ok(C.pop >= 20 && sum / n > 2, `the colony keeps itself fed and alive (${pop0} -> ${C.pop} ants, ${(sum / n).toFixed(1)} stored food on average)`);
ok(starving / n < C.pop * 0.5, `few ants go hungry (${(starving / n).toFixed(1)} of ${C.pop} on average)`);
ok(game.ants.filter((a) => !a.dead && a.col === 0).every((a) => Number.isFinite(a.x) && Number.isFinite(a.y) && !game.solid[a.cell]), 'every ant is on a walkable cell');
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

const e = C.entrance % TW;
game.dayT = 0.5;
game.cam.S = 4;
const vw = canvas.width / game.cam.S, vh = canvas.height / game.cam.S;
game.cam.x = (e + 1) * TP - vw / 2; game.cam.y = (game.surf[e] + 8) * TP - vh / 2;
await shot(path.join(OUT_DIR, '12-life-nest.png'));
done();
