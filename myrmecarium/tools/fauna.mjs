// The other animals of the terrarium: aphids, ladybugs, caterpillars, butterflies, bees,
// flies, fireflies, snails, grasshoppers, stag beetles, woodlice, earthworms, centipedes
// and frogs. They are there from the start, they move, eat and get eaten, they come and
// go on their own, the SPAWN tool can place every one of them, and the ants herd and hunt.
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

const { game, errors, shot, canvas } = first;
const { TW, TH, TP } = game.constants, C = game.colonies[0], T = game.tasks, R = game.roles;
const KINDS = Object.keys(game.CRIT);
const alive = (k) => game.critters.filter((c) => !c.dead && (!k || c.kind === k));
const count = () => { const n = {}; for (const c of alive()) n[c.kind] = (n[c.kind] || 0) + 1; return n; };
const e = C.entrance % TW;

// ---- a new world is already inhabited ---------------------------------------------------------
ok(KINDS.length === 14, `fourteen kinds of animal share the tank: ${KINDS.join(', ')}`);
ok(alive().length >= 20 && Object.keys(n0).length >= 6, `a new world already has animals in it (${alive().length}: ${JSON.stringify(n0)})`);
ok(n0.aphid >= 8 && n0.worm >= 3, 'aphids sit on the bushes and earthworms are in the soil');
ok(alive('aphid').every((c) => c.plant >= 0), 'every aphid belongs to a bush');
ok(alive('worm').every((c) => !game.solid[c.cell]), 'earthworms have opened a tunnel where they are');

// ---- the SPAWN tool places every kind ------------------------------------------------------------
let placed = 0;
for (let i = 0; i < KINDS.length; i++) {
  const k = KINDS[i], x = 24 + i * 13, before = alive(k).length;
  game.spawnCritterAt(k, x, game.surf[x] - 1);
  if (alive(k).length > before) placed++;
  game.render();
}
ok(placed === KINDS.length, `the SPAWN tool places all ${KINDS.length} kinds (${placed})`);
ok(errors.length === 0, 'drawing every kind works: ' + errors.join(' | '));

// ---- they move -------------------------------------------------------------------------------------
const pos0 = new Map(alive().map((c) => [c.id, [c.x, c.y]]));
game.step(600);
let moved = 0;
for (const c of alive()) { const p = pos0.get(c.id); if (p && Math.hypot(c.x - p[0], c.y - p[1]) > 0.5) moved++; }
ok(moved >= alive().length * 0.6, `the animals move about (${moved} of ${alive().length} are somewhere else 10 s later)`);
ok(alive('worm').every((c) => !game.solid[c.cell]) && alive('aphid').every((c) => !game.solid[c.cell]), 'burrowing animals and aphids are never inside a wall');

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
for (let k = 0; k < 120 && !lb.eat; k++) game.step(30);      // the herd as a whole comes and goes, so the check is what this ladybug has eaten
ok(lb.eat > 0, `a ladybug eats aphids (${lb.eat} eaten, herd ${aphids0} -> ${alive('aphid').length})`);

// ---- a caterpillar turns into a butterfly ---------------------------------------------------------------------
const leaves = (b) => { let n = 0; for (let x = Math.max(1, b.x - 5); x <= Math.min(TW - 2, b.x + 5); x++) for (let y = game.surf[x] - 8; y < game.surf[x]; y++) { const d = game.decor[x + y * TW]; if (d === 3 || d === 4) n++; } return n; };      // D_BUSH, D_BBERRY
const bx = game.bushes.filter((b) => !b.dead).sort((a, b) => leaves(b) - leaves(a))[0].x;
const cat2 = game.spawnCritterAt('caterpillar', bx, game.surf[bx] - 1);
cat2.eat = 7;      // it has eaten enough
const flies0 = alive('butterfly').length, fliers = new Set(alive('butterfly').map((c) => c.id));
let cocoon = false, hatched = false;
for (let k = 0; k < 100 && !cocoon; k++) { game.step(30); cocoon = cat2.st === 2; }
for (let k = 0; k < 60 && !hatched; k++) {      // the butterfly that comes out of this very cocoon (others may die of old age meanwhile)
  game.step(30);
  hatched = alive('butterfly').some((c) => !fliers.has(c.id) && Math.hypot(c.x - cat2.x, c.y - cat2.y) < 4);
}
ok(cocoon && hatched, `a well-fed caterpillar spins a cocoon and a butterfly comes out (cocoon ${cocoon}, hatched ${hatched}, butterflies ${flies0} -> ${alive('butterfly').length})`);

// ---- a frog catches ants ----------------------------------------------------------------------------------------
const fx = Math.min(TW - 10, e + 6);      // right beside the entrance, where the foragers come and go
const frog = game.spawnCritterAt('frog', fx, game.surf[fx] - 1);
const ants0 = game.ants.filter((a) => !a.dead && a.col === 0).length;
for (let k = 0; k < 120 && !frog.meals; k++) game.step(30);
ok(frog.meals > 0, `a frog beside the nest catches ants with its tongue (${ants0} -> ${game.ants.filter((a) => !a.dead && a.col === 0).length} ants, ${frog.meals} caught)`);

// ---- they come and go on their own ----------------------------------------------------------------------------------
const seen = new Set(); let peak = 0;
for (let k = 0; k < 12; k++) {      // a whole day and a whole night
  game.step(1200);
  for (const c of alive()) seen.add(c.kind);
  peak = Math.max(peak, alive().length);
}
ok(peak <= 130 && seen.size >= 10, `the tank keeps its own balance over a whole day (peak ${peak} animals, ${seen.size} kinds: ${[...seen].join(', ')})`);
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

// ---- a look at them ----------------------------------------------------------------------------------------------------
game.pickTool('spawn'); game.pickSub('ladybug');
const cx = e + 6;
for (const [k, dx] of [['ladybug', -4], ['snail', -2], ['hopper', 0], ['beetle', 3], ['woodlouse', 6], ['caterpillar', 9], ['butterfly', -6], ['bee', -3], ['fly', 1], ['firefly', 4]]) game.spawnCritterAt(k, cx + dx, game.surf[clamp(cx + dx)] - (game.CRIT[k].fly ? 3 : 1));
function clamp(v) { return Math.max(3, Math.min(TW - 4, v | 0)); }
game.cam.S = 6;
const vw = canvas.width / game.cam.S, vh = canvas.height / game.cam.S;
game.cam.x = cx * TP - vw / 2; game.cam.y = (game.surf[cx] - 5) * TP - vh / 2;
await shot(path.join(OUT_DIR, '10-fauna.png'));
done();
