// Exercises every god-mode tool through the game's test hook: dig, fill, spawn
// (ants, food, hazards), pheromone beacons, weather, speed, inspect, clear, regenerate.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, canvas, window, shot } = await loadGame(undefined, { query: '?test&seed=12345' });
const { TW } = game.constants, C = game.colonies[0];
const dpr = canvas.width / window.innerWidth;
const client = (wx, wy) => [((wx * 4 - game.cam.x) * game.cam.S) / dpr, ((wy * 4 - game.cam.y) * game.cam.S) / dpr];
const tileAt = (x, y) => game.tile[x + y * TW];
const ex = C.entrance % TW, ey = (C.entrance / TW) | 0;
game.step(300);

// dig
game.pickTool('dig'); game.pickSub('d2');
const before = tileAt(ex - 12, ey + 6);
for (let k = 0; k < 6; k++) game.toolAt(...client(ex - 11.5, ey + 6.5), true);
ok(before !== 0 && tileAt(ex - 12, ey + 6) === 0, `dig brush removes soil (tile ${before} -> ${tileAt(ex - 12, ey + 6)})`);

// fill (dig the spots first, then build them back up with each material)
game.pickSub('d1');
for (const dx of [-20, -24, -28, -32]) game.toolAt(...client(ex + dx + 0.5, ey + 8.5), true);
game.pickTool('fill'); game.pickSub('d1');
for (const [mat, id] of [['stone', 4], ['dirt', 2], ['sand', 6], ['clay', 3]]) {
  const dx = { stone: -20, dirt: -24, sand: -28, clay: -32 }[mat];
  game.pickSub('m_' + mat);
  game.toolAt(...client(ex + dx + 0.5, ey + 8.5), true);
  ok(tileAt(ex + dx, ey + 8) === id, `fill brush places ${mat} (tile ${tileAt(ex + dx, ey + 8)})`);
}

// inspect
const doc = window.document;
game.pickTool('inspect');
const target = game.ants.find((a) => a.col === 0 && a.role === 0 && !a.dead);
game.tapAt(...client(target.x, target.y));
ok(!!game.selected && !doc.getElementById('inspect').classList.contains('hide'), 'inspect selects an ant and opens the panel');
ok(doc.getElementById('in-role').textContent.length > 0 && doc.getElementById('in-task').textContent.length > 0, `inspect shows role/task/cargo (${doc.getElementById('in-role').textContent} / ${doc.getElementById('in-task').textContent} / ${doc.getElementById('in-carry').textContent})`);

// spawn (hazards go in well away from the nest so the colony gets a fair fight)
const counts = () => ({
  ants: game.ants.filter((a) => !a.dead && a.col === 0).length, items: game.items.length, spiders: game.spiders.length,
  rival: game.ants.filter((a) => a.col === 1).length, queens: game.ants.filter((a) => a.role === 2 && a.col === 0 && !a.dead).length,
  water: Array.from(game.water).reduce((s, v) => s + (v ? 1 : 0), 0), toxic: Array.from(game.toxic).reduce((s, v) => s + (v ? 1 : 0), 0),
});
game.pickTool('spawn');
for (const [kind, key] of [['worker', 'ants'], ['soldier', 'ants'], ['berry', 'items'], ['sugar', 'items'], ['beetle', 'items'], ['leaf', 'items'], ['spider', 'spiders'], ['rival', 'rival'], ['water', 'water'], ['toxic', 'toxic']]) {
  const b = counts();
  game.pickSub(kind);
  if (kind === 'water' || kind === 'toxic') game.toolAt(...client(ex - 40.5, ey + 10.5), true);
  else if (kind === 'spider' || kind === 'rival') game.toolAt(...client(ex + 45.5, ey - 2.5), true);
  else game.toolAt(...client(ex + 3.5, ey - 2.5), true);
  const a = counts();
  ok(a[key] > b[key], `spawn ${kind} (${key} ${b[key]} -> ${a[key]})`);
}
game.pickSub('queen'); game.toolAt(...client(ex + 10.5, ey + 4.5), true);
ok(counts().queens === 1, 'spawn queen replaces the old queen (' + counts().queens + ')');

// pheromone beacons
game.pickTool('beacon');
for (const [id, k] of [['b0', 0], ['b1', 1], ['b2', 2]]) {
  const n = game.beacons.length;
  game.pickSub(id); game.toolAt(...client(ex + 14.5, ey + 2.5 + k * 3), true);
  ok(game.beacons.length === n + 1, `beacon ${id} placed (${game.beacons.length})` + (game.beacons.length === n + 1 ? '' : ' - ' + doc.getElementById('toast').textContent));
}

// weather and speed
game.pickTool('weather'); game.pickSub('w_rain'); game.step(120);
ok(game.weather === 'rain', 'rain');
game.pickSub('w_sunny'); game.step(30);
ok(game.weather === 'sunny', 'sunny');
game.pickSub('s5'); ok(game.speed === 5, 'fast-forward 5x');
game.pickSub('s1'); ok(game.speed === 1, 'back to 1x');
game.pickSub('w_auto'); game.step(600);
ok(['sunny', 'cloudy', 'rain'].includes(game.weather), 'automatic weather resumes (' + game.weather + ')');

// pheromone overlay renders
game.showPhero = true; game.render(); game.showPhero = false; game.render();

// inspect again: a rival ant this time
game.pickTool('inspect');
const rival = game.ants.find((a) => a.col === 1 && !a.dead);
if (rival) { game.tapAt(...client(rival.x, rival.y)); ok(game.selected === rival && doc.getElementById('in-role').textContent.startsWith('RIVAL'), 'inspect tracks a rival ant (' + doc.getElementById('in-role').textContent + ')'); }
game.centerOnNest();
await shot(path.join(OUT_DIR, '04-god-tools.png'));

// keep running with everything on the map
const t0 = Date.now();
game.step(3000);
const bad = game.ants.filter((a) => !game.walk[a.cell] || !Number.isFinite(a.x) || !Number.isFinite(a.y)).length;
ok(errors.length === 0 && bad === 0 && C.pop > 0, `3,000 ticks with hazards on the map (${Date.now() - t0} ms, ${bad} bad ants, pop ${C.pop}, rivals ${counts().rival}, spiders ${game.spiders.length})`);

// clear + regenerate
game.clearWorld();
const left = game.ants.length + game.items.length + game.spiders.length;
game.step(10);
ok(left === 0 && game.ants.length === 0 && game.spiders.length === 0, 'clear world empties the map (ants, food, spiders)');
const e = game.newWorld(777, true);
game.centerOnNest(e); game.step(600); game.updateHud();
ok(game.ants.length >= 15 && errors.length === 0, 'regenerate world starts a fresh colony (' + game.ants.length + ' ants)');
ok(/^\d+$/.test(doc.getElementById('s-pop').textContent) && doc.getElementById('s-pop2').textContent.includes('WORKERS'), 'HUD shows the population counter (' + doc.getElementById('s-pop2').textContent + ')');
done();
