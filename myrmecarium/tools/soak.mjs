// Long soak test: 36,000 ticks (10 simulated minutes) on a fixed seed.
// Checks that the colony feeds itself, digs, builds a mound, stays deterministic
// and never puts an ant inside a wall.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();
const seed = Number(process.argv[2] || 12345);
const { game, errors, shot } = await loadGame(undefined, { query: '?test&seed=' + seed });
const { TW, TH } = game.constants, C = game.colonies[0];

const airBelow = () => { let n = 0; for (let y = 0; y < TH; y++) for (let x = 0; x < TW; x++) { const i = x + y * TW; if (!game.tile[i] && y >= game.surf[x] + 2 && y < TH - 9) n++; } return n; };
const moundSum = () => game.mound.reduce((a, b) => a + b, 0);
const bad = () => { let n = 0; for (const a of game.ants) { if (!Number.isFinite(a.x) || !Number.isFinite(a.y) || a.x < 0 || a.x >= TW || a.y < 0 || a.y >= TH) n++; else if (game.solid[(a.x | 0) + (a.y | 0) * TW]) n++; } return n; };
const stats = () => ({ tick: game.tick, pop: C.pop, w: C.nW, s: C.nS, brood: C.broodN, food: C.food, stored: C.foodN, items: game.items.length, air: airBelow(), mound: +moundSum().toFixed(1), plans: game.plans.length, chambers: game.chambers.length, weather: game.weather, spiders: game.spiders.length });
const signatureOf = (g) => { const c = g.colonies[0]; return JSON.stringify([g.tick, c.pop, c.food, c.entrance, g.items.length, g.ants.slice(0, 24).map((a) => [a.id, a.x, a.y, a.task])]); };

const air0 = airBelow();
console.log('start', JSON.stringify(stats()));
const t0 = Date.now();
let sig3000 = '';
for (let k = 0; k < 12; k++) {
  game.step(3000);
  if (k === 0) sig3000 = signatureOf(game);
  console.log(JSON.stringify(stats()), 'badAnts', bad(), 'ms/tick', ((Date.now() - t0) / ((k + 1) * 3000)).toFixed(3));
}

ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));
ok(C.pop >= 30, 'population grew and held: ' + C.pop);
ok(C.food > 0 && C.foodN > 0, `colony feeds itself (stored ${C.foodN}, reserve ${C.food})`);
ok(airBelow() > air0 + 40, `tunnels grew ${air0} -> ${airBelow()}`);
ok(moundSum() > 1, 'mound built: ' + moundSum().toFixed(1));
ok(bad() === 0, 'no ants in walls / NaN');

// determinism: the same seed must replay to the same state
const again = await loadGame(undefined, { query: '?test&seed=' + seed });
again.game.step(3000);
ok(signatureOf(again.game) === sig3000, 'same seed replays identically');

await shot(path.join(OUT_DIR, '03-soak-end.png'));
done();
