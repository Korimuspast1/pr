// The other animals of the terrarium: aphids, ladybugs, caterpillars, butterflies, bees,
// flies, fireflies, snails, grasshoppers, stag beetles, woodlice, centipedes and frogs
// (there are no earthworms). They are there from the start, they move, eat and get eaten,
// they come and go on their own, the SPAWN tool can place every one of them, and the ants
// herd and hunt. Every one of them has its own needs - food, water, sleep, stress,
// depression, company - and dies of old age when its time is up.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();

const sig = (g) => JSON.stringify(g.critters.filter((c) => !c.dead).map((c) => [c.kind, Math.round(c.x * 1000), Math.round(c.y * 1000)]));
const first = await loadGame(undefined, { query: '?test&seed=12345' });
const second = await loadGame(undefined, { query: '?test&seed=12345' });
const startCount = (g) => { const n = {}; for (const c of g.critters) if (!c.dead) n[c.kind] = (n[c.kind] || 0) + 1; return n; };
const n0 = startCount(first.game);      // the animals a new world starts with, before anything has happened to them
first.game.step(1800); second.game.step(1800);
ok(sig(first.game) === sig(second.game), 'the animals are part of the seeded simulation (same seed, same animals)');

const { game, errors, shot, canvas, window } = first;
const doc = window.document;
const { TW, TH, TP } = game.constants, C = game.colonies[0], T = game.tasks, R = game.roles;
const KINDS = Object.keys(game.CRIT), NEED = game.NEED, obits = game.obits;
const alive = (k) => game.critters.filter((c) => !c.dead && (!k || c.kind === k));
const count = () => { const n = {}; for (const c of alive()) n[c.kind] = (n[c.kind] || 0) + 1; return n; };
const e = C.entrance % TW;
const clamp = (v) => Math.max(3, Math.min(TW - 4, v | 0));
const client = (wx, wy) => [((wx * TP - game.cam.x) * game.cam.S) / 3, ((wy * TP - game.cam.y) * game.cam.S) / 3];
let lcg = 7;
const rnd = () => (lcg = (lcg * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff;
const farX = (lo) => { for (let k = 0; k < 40; k++) { const x = 6 + ((rnd() * (TW - 12)) | 0); if (Math.abs(x - e) >= lo) return x; } return e < TW / 2 ? TW - 8 : 8; };
const obits0 = { ...obits };

// ---- a new world is already inhabited ---------------------------------------------------------
ok(KINDS.length === 13 && !KINDS.includes('worm') && !('worm' in game.SPR.critter) && alive('worm').length === 0, `thirteen kinds of animal share the tank and not one of them is an earthworm: ${KINDS.join(', ')}`);
ok(alive().length >= 20 && Object.keys(n0).length >= 6, `a new world already has animals in it (${alive().length}: ${JSON.stringify(n0)})`);
ok(n0.aphid >= 8, 'aphids sit on the bushes');
ok(alive('aphid').every((c) => c.plant >= 0), 'every aphid belongs to a bush');

// ---- the SPAWN tool places every kind ------------------------------------------------------------
let placed = 0;
for (let i = 0; i < KINDS.length; i++) {
  const k = KINDS[i], x = 24 + i * 13, before = alive(k).length;
  game.spawnCritterAt(k, x, game.surf[x] - 1);
  if (alive(k).length > before) placed++;
  game.render();
}
ok(placed === KINDS.length, `the SPAWN tool places all ${KINDS.length} kinds (${placed})`);
game.pickTool('spawn');
const menu = doc.getElementById('sub').textContent;
ok(menu.includes('CENTIPEDE') && menu.includes('WOODLOUSE') && !menu.includes('EARTHWORM') && !menu.includes('WORM'), 'the SPAWN menu lists the animals and no longer offers an earthworm');
ok(errors.length === 0, 'drawing every kind works: ' + errors.join(' | '));

// ---- they move -------------------------------------------------------------------------------------
game.dayT = 0.45;      // daytime
game.step(120);
const pos0 = new Map(alive().map((c) => [c.id, [c.x, c.y]]));
game.step(600);
const awake = alive().filter((c) => !c.asleep && c.depr < 1);
let moved = 0;
for (const c of awake) { const p = pos0.get(c.id); if (p && Math.hypot(c.x - p[0], c.y - p[1]) > 0.5) moved++; }
ok(moved >= awake.length * 0.6, `the animals that are awake move about (${moved} of ${awake.length} are somewhere else 10 s later)`);
ok(alive('centipede').every((c) => !game.solid[c.cell]) && alive('aphid').every((c) => !game.solid[c.cell]), 'burrowing animals and aphids are never inside a wall');

// ---- ants keep aphids like cattle --------------------------------------------------------------------
const ap = alive('aphid').sort((a, b) => Math.abs(a.x - e) - Math.abs(b.x - e))[0];
ap.honey = 2;
let herded = false, honeyHome = false;
for (let k = 0; k < 120 && !honeyHome; k++) {
  game.step(30);
  for (const a of game.ants) if (!a.dead && a.task === T.HERD) herded = true;
  honeyHome = game.items.some((it) => !it.dead && it.kind === game.I_HONEY && it.stored);
}
ok(herded, 'a worker goes out to milk an aphid');
ok(honeyHome, 'the honeydew is carried home to the storeroom');

// ---- soldiers hunt small prey ---------------------------------------------------------------------------
game.dayT = 0.4;      // daytime: the guards are awake
const cat = game.spawnCritterAt('caterpillar', e + 3, game.surf[e + 3] - 1);
cat.sp = 0;      // it sits still on the doorstep
const meat0 = game.items.filter((it) => !it.dead && it.kind === game.I_MEAT).length, carry0 = game.ants.filter((a) => !a.dead && a.carry === game.I_MEAT).length;
let hunted = false, hp = cat.hp;
for (let k = 0; k < 900 && !cat.dead; k++) {
  game.step(5);
  for (const a of game.ants) {
    if (a.dead || a.col !== 0) continue;
    if (a.task === T.FIGHT && a.ref === cat) hunted = true;      // a soldier that goes for it
    if (a.role === R.SOLDIER && cat.hp < hp && Math.hypot(a.x - cat.x, a.y - cat.y) < 4) hunted = true;      // or one that happens to stand beside it and bites
  }
  hp = cat.hp;
}
const meat = game.items.filter((it) => !it.dead && it.kind === game.I_MEAT).length > meat0 || game.ants.filter((a) => !a.dead && a.carry === game.I_MEAT).length > carry0;
ok(hunted && meat && cat.dead, `soldiers hunt a caterpillar near the nest and bring the meat home (hunted ${hunted}, meat ${meat}, dead ${cat.dead})`);

// ---- a sentry that spots prey drops its post and hunts it ------------------------------------------------------------
const standCell = (x) => { for (let y = game.surf[x] - 1; y <= game.surf[x] + 3; y++) if (game.walk[x + y * TW]) return [x + 0.5, y + 0.5]; return null; };
let sentry = false, tried = 0;
for (let cx = 14; cx < TW - 14 && !sentry; cx += 7) {
  const here = standCell(cx), post = standCell(cx - 5);
  if (!here || !post) continue;
  if (game.ants.some((a) => !a.dead && Math.hypot(a.x - here[0], a.y - here[1]) < 14)) continue;      // a quiet stretch: nobody else around to do the job
  const s = game.ants.find((a) => !a.dead && a.col === 0 && a.role === R.SOLDIER && a.task !== T.FIGHT);
  if (!s) break;
  tried++;
  const prey = game.spawnCritterAt('caterpillar', cx, game.surf[cx] - 1);
  prey.sp = 0;
  s.x = post[0]; s.y = post[1]; s.tx = s.x; s.ty = s.y; s.cell = (s.x | 0) + (s.y | 0) * TW; s.path = null;
  game.setTask(s, T.GUARD); s.st = 1; s.wait = 30;
  for (let k = 0; k < 60 && !sentry && !prey.dead; k++) { game.step(1); if (s.task === T.FIGHT && s.ref === prey) sentry = true; }
  if (!sentry && !prey.dead) game.killCritter(prey, true);
}
ok(sentry && tried > 0, `a sentry that spots a caterpillar five tiles away drops its post and hunts it (${tried} sentries tried)`);

// ---- a ladybug eats aphids ---------------------------------------------------------------------------------
const ap2 = alive('aphid')[0], aphids0 = alive('aphid').length;
const lb = game.spawnCritterAt('ladybug', ap2.x + 1, game.surf[ap2.x | 0] - 1);
lb.hunger = 0.8;
for (let k = 0; k < 120 && !lb.eat; k++) game.step(30);      // the herd as a whole comes and goes, so the check is what this ladybug has eaten
ok(lb.eat > 0 && lb.hunger < 0.8, `a hungry ladybug eats aphids and is less hungry (${lb.eat} eaten, herd ${aphids0} -> ${alive('aphid').length}, hunger 0.8 -> ${lb.hunger.toFixed(2)})`);

// ---- a caterpillar turns into a butterfly ---------------------------------------------------------------------
const leaves = (b) => { let n = 0; for (let x = Math.max(1, b.x - 5); x <= Math.min(TW - 2, b.x + 5); x++) for (let y = game.surf[x] - 8; y < game.surf[x]; y++) { const d = game.decor[x + y * TW]; if (d === 3 || d === 4) n++; } return n; };      // D_BUSH, D_BBERRY
const bx = game.bushes.filter((b) => !b.dead).sort((a, b) => leaves(b) - leaves(a))[0].x;
const cat2 = game.spawnCritterAt('caterpillar', bx, game.surf[bx] - 1);
cat2.eat = 7;      // it has eaten enough
cat2.fear = 0;      // this one is not afraid of the ants that tend the herd on its bush: the check is about metamorphosis
const flies0 = alive('butterfly').length, fliers = new Set(alive('butterfly').map((c) => c.id));
let cocoon = false, hatched = false;
for (let k = 0; k < 100 && !cocoon; k++) { game.step(30); cocoon = cat2.st === 2; }
for (let k = 0; k < 60 && !hatched; k++) {      // the butterfly that comes out of this very cocoon (others may die of old age meanwhile)
  game.step(30);
  hatched = alive('butterfly').some((c) => !fliers.has(c.id) && Math.hypot(c.x - cat2.x, c.y - cat2.y) < 4);
}
ok(cocoon && hatched, `a well-fed caterpillar spins a cocoon and a butterfly comes out (cocoon ${cocoon}, hatched ${hatched}, butterflies ${flies0} -> ${alive('butterfly').length})`);

// ---- a frog catches ants ----------------------------------------------------------------------------------------
game.dayT = 0.4;
const fx = Math.min(TW - 10, e + 6);      // right beside the entrance, where the foragers come and go
const frog = game.spawnCritterAt('frog', fx, game.surf[fx] - 1);
frog.hunger = 0.8;
const ants0 = game.ants.filter((a) => !a.dead && a.col === 0).length;
for (let k = 0; k < 120 && !frog.meals; k++) game.step(30);
ok(frog.meals > 0, `a hungry frog beside the nest catches ants with its tongue (${ants0} -> ${game.ants.filter((a) => !a.dead && a.col === 0).length} ants, ${frog.meals} caught)`);
game.killCritter(frog, true);

// ---- every creature has needs of its own -----------------------------------------------------------------------------
{
  const kinds = [...KINDS, 'spider'];
  const has = (k) => { const n = NEED[k]; return !!n && ['eat', 'drink', 'rest', 'greg', 'night', 'fear'].every((f) => typeof n[f] === 'number') && Array.isArray(n.wet) && n.wet.length === 2 && Array.isArray(n.warm) && n.warm.length === 2; };
  const profiles = new Set(kinds.map((k) => [NEED[k].eat, NEED[k].drink, NEED[k].rest, NEED[k].night, NEED[k].greg].join('/')));
  ok(kinds.every(has) && profiles.size >= 10, `every kind has its own needs (${kinds.length} kinds, ${profiles.size} different ways of living)`);
  const bodies = [...alive(), ...game.spiders.filter((s) => !s.dead)];
  ok(bodies.every((c) => ['hunger', 'thirst', 'sleep', 'stress', 'depr', 'lone', 'age', 'life'].every((f) => typeof c[f] === 'number')) && bodies.every((c) => c.life > 0), `every animal and spider in the tank carries its hunger, thirst, sleep, stress, depression and company (${bodies.length} of them)`);
  const night = NEED.aphid.night === -1 && NEED.firefly.night === 1 && NEED.frog.night === 0;
  const company = NEED.aphid.greg === 1 && NEED.centipede.greg === 0;
  const food = new Set([NEED.aphid.eat, NEED.frog.eat, NEED.caterpillar.eat, NEED.spider.eat]).size === 4;
  ok(night && company && food, 'the needs differ by kind: aphids sleep at night and need their herd, fireflies sleep by day, a frog naps when tired, a centipede wants to be alone, and each kind gets hungry at its own pace');
}

// ---- the inspector shows them -----------------------------------------------------------------------------------------
{
  let shown = 0, kindsShown = new Set();
  for (const c of alive()) {
    if (kindsShown.has(c.kind) && shown > 20) continue;
    game.tapAt(...client(c.x, c.y));
    if (game.selected !== c) continue;
    kindsShown.add(c.kind); shown++;
    if (!doc.getElementById('in-need').textContent || !doc.getElementById('in-mood').textContent || !doc.getElementById('in-age').textContent.includes('%')) ok(false, `the inspector shows the needs of a ${c.kind}`);
  }
  ok(shown > 0 && kindsShown.size >= 5, `the inspector shows what an animal needs and how it feels (${kindsShown.size} kinds checked: ${[...kindsShown].join(', ')})`);
  const sp = game.spawnSpider(e + 40, game.surf[clamp(e + 40)] - 1);
  game.tapAt(...client(sp.x, sp.y));
  ok(game.selected === sp && doc.getElementById('in-role').textContent === 'SPIDER' && doc.getElementById('in-need').textContent.length > 0 && doc.getElementById('in-mood').textContent.length > 0,
    `a spider can be inspected too (${doc.getElementById('in-task').textContent} / ${doc.getElementById('in-need').textContent} / ${doc.getElementById('in-mood').textContent})`);
  sp.hp = 1; sp.age = sp.life - 0.5;      // (it dies of old age a moment later, below)
}

// ---- hunger: a meal helps, and an empty stomach kills ------------------------------------------------------------------
{
  const cat3 = game.spawnCritterAt('caterpillar', bx, game.surf[bx] - 1);
  cat3.fear = 0; cat3.hunger = 0.9;
  for (let k = 0; k < 2000 && !cat3.eat && !cat3.dead; k++) game.step(1);
  ok(cat3.eat > 0 && cat3.hunger < 0.7, `a hungry caterpillar eats a leaf and is less hungry (hunger 0.90 -> ${cat3.hunger.toFixed(2)}, leaves eaten ${cat3.eat})`);
  game.killCritter(cat3, true);
  const wl = game.spawnCritterAt('woodlouse', farX(20), 0);
  for (let k = 0; k < 2400 && !wl.dead; k++) { wl.hunger = 1.4; game.step(1); }      // nothing to eat, ever
  ok(wl.dead && wl.cause === 'STARVED' && (obits.STARVED || 0) > (obits0.STARVED || 0), `an animal that finds nothing to eat starves (${obits.STARVED || 0} starved so far)`);
}

// ---- thirst: a puddle helps, and no water at all kills -------------------------------------------------------------------
{
  const lb2 = game.spawnCritterAt('ladybug', farX(30), 0);
  lb2.thirst = 0.9; lb2.fear = 0; lb2.sp = 0;
  game.setWater(lb2.cell, 2);      // a shallow puddle under its feet
  const before = lb2.thirst;
  for (let k = 0; k < 40; k++) { game.setWater(lb2.cell, 2); game.step(1); }
  ok(lb2.thirst < before - 0.1, `an animal standing in a puddle drinks (thirst ${before.toFixed(2)} -> ${lb2.thirst.toFixed(2)})`);
  game.setWater(lb2.cell, 0);
  for (let k = 0; k < 2400 && !lb2.dead; k++) { lb2.thirst = 1.4; lb2.hunger = 0.1; game.step(1); }
  ok(lb2.dead && lb2.cause === 'THIRST' && (obits.THIRST || 0) > (obits0.THIRST || 0), `an animal that never gets a drink dies of thirst (${obits.THIRST || 0} so far)`);
}

// ---- sleep: by day and by night, each kind at its own hour ------------------------------------------------------------------
{
  const diurnal = (c) => NEED[c.kind].night === -1, nocturnal = (c) => NEED[c.kind].night === 1;
  const canSleep = (c) => !(c.air && !game.CRIT[c.kind].fly) && c.st !== 2 && !(c.kind === 'frog' && c.leaving) && c.depr < 1 && c.stress < 0.5 && c.hunger < 0.8 && c.thirst < 0.8;
  const ready = (c) => { c.sleep = 0.8; c.asleep = false; };
  game.dayT = 0.9;      // deep night
  const here = new Set(alive().map((c) => c.id));      // (animals that arrive in the next two seconds are not part of the check)
  for (const c of alive()) ready(c);
  game.step(120);
  const night = alive().filter((c) => here.has(c.id) && canSleep(c));
  const nAsleep = night.filter((c) => c.asleep);
  ok(nAsleep.length >= 3 && night.filter((c) => diurnal(c)).every((c) => c.asleep) && night.filter((c) => !diurnal(c)).every((c) => !c.asleep),
    `at night the animals of the day sleep and the animals of the night are up (${nAsleep.length} of ${night.length} asleep: ${[...new Set(nAsleep.map((c) => c.kind))].join(', ')})`);
  const sleeper = nAsleep[0], s0 = sleeper ? sleeper.sleep : 0;
  game.step(120);
  ok(!!sleeper && sleeper.sleep < s0 && sleeper.asleep, `a sleeping animal rests: its need for sleep goes down (${s0.toFixed(2)} -> ${sleeper.sleep.toFixed(2)})`);
  game.dayT = 0.5;      // midday
  const here2 = new Set(alive().map((c) => c.id));
  for (const c of alive()) ready(c);
  game.step(120);
  const day = alive().filter((c) => here2.has(c.id) && canSleep(c));
  const dAsleep = day.filter((c) => c.asleep);
  ok(dAsleep.length >= 2 && day.filter((c) => nocturnal(c)).every((c) => c.asleep) && day.filter((c) => !nocturnal(c)).every((c) => !c.asleep),
    `by day it is the other way round (${dAsleep.length} of ${day.length} asleep: ${[...new Set(dAsleep.map((c) => c.kind))].join(', ')})`);
  const wl = game.spawnCritterAt('woodlouse', farX(30), 0);
  for (let k = 0; k < 3000 && !wl.dead; k++) { wl.sleep = 1.6; wl.stress = 1; wl.hunger = 0.1; wl.thirst = 0.1; game.step(1); }      // too frightened to sleep, for days on end
  ok(wl.dead && wl.cause === 'EXHAUSTION' && (obits.EXHAUSTION || 0) > (obits0.EXHAUSTION || 0), `an animal that is too frightened to sleep dies of exhaustion (${obits.EXHAUSTION || 0} so far)`);
}

// ---- stress: ants frighten the small animals --------------------------------------------------------------------------------
{
  const x = farX(60), wl = game.spawnCritterAt('woodlouse', x, 0);
  for (let k = 0; k < 40; k++) game.spawnAnt(R.WORKER, 0, x + (k % 5) - 2 + 0.5, wl.y + 0.5);      // a crowd of ants around it
  let peak = 0, curled = false;
  for (let k = 0; k < 240; k++) { game.step(1); peak = Math.max(peak, wl.stress); if (wl.st === 1) curled = true; }
  ok(peak > 0.6 && curled, `a woodlouse surrounded by ants grows stressed and rolls into a ball (stress up to ${peak.toFixed(2)}, curled ${curled})`);
  const hopper = game.spawnCritterAt('hopper', farX(60), 0);
  const hx = hopper.x;
  for (let k = 0; k < 40; k++) game.spawnAnt(R.WORKER, 0, clamp(hopper.x) + (k % 5) - 2 + 0.5, hopper.y + 0.5);
  let leapt = false;
  for (let k = 0; k < 300; k++) { game.step(1); if (Math.abs(hopper.x - hx) > 6) { leapt = true; break; } }
  ok(leapt, `a grasshopper with ants around it leaps away (${Math.abs(hopper.x - hx).toFixed(1)} tiles)`);
}

// ---- depression: a hard life wears an animal down, a good one lets it recover ----------------------------------------------------
{
  const snail = game.spawnCritterAt('snail', farX(60), 0);
  let low = 0, peak = 0;
  for (let k = 0; k < 9000 && !snail.dead; k++) {      // a bone-dry tank: no dew, no puddles, the air itself is wrong for a snail
    if (k % 30 === 0) game.humid = 0.1;
    snail.hunger = 0.1; snail.thirst = 0.1; snail.sleep = 0.1;      // nothing else is wrong with it: only the air
    game.step(1); peak = Math.max(peak, snail.depr);
    if (peak > 0.6 && !low) low = k;
    if (snail.dead) break;
  }
  ok(peak > 0.6 && snail.dead && snail.cause === 'DEPRESSION' && (obits.DEPRESSION || 0) > (obits0.DEPRESSION || 0), `a snail in a bone-dry tank grows depressed and dies of it (depression reached ${peak.toFixed(2)}, cause ${snail.cause})`);
  game.humid = 0.55;
  const bf = game.spawnCritterAt('butterfly', 120, 6);
  bf.depr = 0.7; bf.hunger = 0.1; bf.thirst = 0.1; bf.stress = 0;
  for (let k = 0; k < 600; k++) { bf.hunger = Math.min(bf.hunger, 0.3); bf.thirst = Math.min(bf.thirst, 0.3); bf.stress = 0; game.step(1); }
  ok(bf.depr < 0.6, `depression lifts when life is good again (0.70 -> ${bf.depr.toFixed(2)} in 10 s)`);
  const wl = game.spawnCritterAt('woodlouse', farX(60), 0);
  for (let k = 0; k < 3000 && !wl.dead; k++) { wl.stress = 0.9; wl.depr = 1.05; wl.sleep = 0.2; wl.hunger = 0.1; wl.thirst = 0.1; game.step(1); }
  ok(wl.dead && wl.cause === 'DEPRESSION', 'an animal that has given up lies still and dies');
}

// ---- company: a bee on its own is lonely --------------------------------------------------------------------------------------
{
  game.dayT = 0.9;      // night: no new bees fly in
  const b = alive('bee')[0] || game.spawnCritterAt('bee', 120, 6);
  for (const c of alive('bee')) if (c !== b) c.dead = true;
  b.lone = 0; b.life = 1000;      // (this one is going to live long enough for the check)
  for (let k = 0; k < 5400; k++) { for (const c of alive('bee')) if (c !== b) c.dead = true; game.step(1); }
  const peak = b.lone;
  const mate = game.spawnCritter('bee', b.x + 1, b.y);
  for (let k = 0; k < 120; k++) { mate.x = b.x + 1; mate.y = b.y; game.step(1); }
  ok(peak > 0.2 && b.lone < peak - 0.1, `a bee with no other bee near grows lonely, and company cheers it up (loneliness ${peak.toFixed(2)} -> ${b.lone.toFixed(2)})`);
}

// ---- old age: every animal and spider has its time ---------------------------------------------------------------------------------
{
  const snail = game.spawnCritterAt('snail', farX(60), 0);
  snail.age = snail.life * 0.9;
  game.step(2);
  const old = snail.old, pace = snail.pace;
  snail.age = snail.life - 0.5;
  const o0 = obits['OLD AGE'] || 0;
  game.step(60);
  ok(old && Math.abs(pace - 0.65) < 0.01 && snail.dead && snail.cause === 'OLD AGE' && (obits['OLD AGE'] || 0) > o0, `an old animal is slower, and when its time is up it dies of old age (old ${old}, pace ${pace}, died ${snail.dead}, cause ${snail.cause})`);
  const sx = farX(40), sp = game.spawnSpider(sx, game.surf[clamp(sx)] - 1);
  const o1 = obits['OLD AGE'] || 0, items0 = game.items.filter((it) => !it.dead && it.kind === 7).length;
  doc.getElementById('toast').textContent = '';
  sp.age = sp.life - 0.5;
  game.step(60);
  const toast = doc.getElementById('toast').textContent;
  ok(sp.dead && sp.cause === 'OLD AGE' && (obits['OLD AGE'] || 0) > o1 && game.items.filter((it) => !it.dead && it.kind === 7).length > items0 && toast !== 'SPIDER SLAIN', `a spider grows old and dies quietly, leaving its body (toast "${toast}")`);
  const spans = alive().map((c) => c.life - c.age);
  ok(spans.length > 0 && spans.every((v) => v > 0), `no animal outlives its lifespan (${spans.length} alive, the oldest has ${Math.max(...spans).toFixed(0)} s left)`);
}

// ---- they come and go on their own ----------------------------------------------------------------------------------
const seen = new Set(); let peak = 0;
for (let k = 0; k < 12; k++) {      // a whole day and a whole night
  game.step(1200);
  for (const c of alive()) seen.add(c.kind);
  peak = Math.max(peak, alive().length);
}
ok(peak <= 130 && seen.size >= 10, `the tank keeps its own balance over a whole day (peak ${peak} animals, ${seen.size} kinds: ${[...seen].join(', ')})`);
ok((obits['OLD AGE'] || 0) >= 3, `left alone, the animals die of old age (${JSON.stringify(obits)})`);
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

// ---- a look at them ----------------------------------------------------------------------------------------------------
game.pickTool('spawn'); game.pickSub('ladybug');
game.dayT = 0.5;
const cx = e + 6;
for (const [k, dx] of [['ladybug', -4], ['snail', -2], ['hopper', 0], ['beetle', 3], ['woodlouse', 6], ['caterpillar', 9], ['butterfly', -6], ['bee', -3], ['fly', 1], ['firefly', 4]]) game.spawnCritterAt(k, cx + dx, game.surf[clamp(cx + dx)] - (game.CRIT[k].fly ? 3 : 1));
game.cam.S = 6;
const vw = canvas.width / game.cam.S, vh = canvas.height / game.cam.S;
game.cam.x = cx * TP - vw / 2; game.cam.y = (game.surf[cx] - 5) * TP - vh / 2;
await shot(path.join(OUT_DIR, '10-fauna.png'));
done();
