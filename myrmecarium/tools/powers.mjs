// God powers: lightning, meteor, fire, lava, rain cloud, planting, healing, erasing.
// Every power runs through the same seeded simulation, so the whole sequence replays
// identically from the same seed.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();

function hash(g) {
  let h = 2166136261 >>> 0;
  const mix = (v) => { for (let s = 0; s < 24; s += 8) { h ^= (v >>> s) & 0xff; h = Math.imul(h, 16777619) >>> 0; } };
  for (const arr of [g.tile, g.water, g.lava, g.fire, g.scorch, g.decor, g.ice]) for (let i = 0; i < arr.length; i++) mix(arr[i]);
  for (const a of g.ants) if (!a.dead) { mix(Math.round(a.x * 1000)); mix(Math.round(a.y * 1000)); }
  return h >>> 0;
}

// One scripted run. `log` is called with the measured values so the first run can assert on them.
function script(g, log) {
  const { TW, TH, TP, T_STONE, I_SEED } = g.constants;
  const count = (arr) => { let n = 0; for (let i = 0; i < arr.length; i++) if (arr[i]) n++; return n; };
  const airIn = (cx, cy, r) => { let n = 0; for (let y = Math.floor(cy - r); y <= cy + r; y++) for (let x = Math.floor(cx - r); x <= cx + r; x++) if (x >= 0 && y >= 0 && x < TW && y < TH && Math.hypot(x + 0.5 - cx, y + 0.5 - cy) <= r && !g.tile[x + y * TW]) n++; return n; };
  const sum = (arr, x0, x1, y0, y1) => { let n = 0; for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) n += arr[x + y * TW]; return n; };
  const alive = (list) => list.filter((o) => !o.dead).length;
  const s = (x) => g.surf[x];
  const R = {};
  g.step(60);

  // ---- lightning -------------------------------------------------------------------
  const lx = 40.5, ly = s(40) - 0.5, a0 = airIn(lx, ly, 4);
  g.doPower('p_bolt', lx, ly);
  R.flash = g.flash; R.boltCrater = airIn(lx, ly, 4) - a0;
  const lx2 = 20.5, ly2 = s(20) + 14, a1 = airIn(lx2, ly2, 4);      // a second strike into solid ground: the crater is easier to measure there
  g.doPower('p_bolt', lx2, ly2);
  R.boltCraterDeep = airIn(lx2, ly2, 4) - a1;
  g.step(30);

  // ---- meteor ----------------------------------------------------------------------
  const mx = 62.5, my = s(62) - 0.5, m0 = airIn(mx, my, 7);
  g.doPower('p_meteor', mx, my);
  R.meteorsInFlight = g.meteors.length;
  let flight = 0, shake = 0, fireSeen = 0;
  while (g.meteors.length && flight < 600) { g.step(1); flight++; shake = Math.max(shake, g.shake); fireSeen = Math.max(fireSeen, count(g.fire)); }
  R.flight = flight; R.shake = shake; R.meteorCrater = airIn(mx, my, 7) - m0; R.meteorFire = fireSeen;
  g.step(60);

  // ---- fire: a bush burns, the fire stays local and dies out ----------------------------
  const bx = 100;
  if (!g.bushes.some((b) => !b.dead && Math.abs(b.x - bx) <= 3)) g.doPower('p_bush', bx + 0.5, s(bx) - 0.5);
  const bush = g.bushes.find((b) => !b.dead && Math.abs(b.x - bx) <= 3);
  const leaves0 = sum(g.decor, bx - 6, bx + 6, s(bx) - 6, s(bx) - 1);
  g.doPower('p_fire', bush.x + 0.5, s(bush.x) - 0.6);
  g.step(12);
  R.fireLit = count(g.fire);
  let burn = 0, peak = R.fireLit;
  while (count(g.fire) && burn < 3600) { g.step(20); burn += 20; peak = Math.max(peak, count(g.fire)); }
  R.burnTicks = burn; R.firePeak = peak; R.fireOut = count(g.fire) === 0; R.bushDead = bush.dead;
  R.bushBurnt = leaves0 - sum(g.decor, bx - 6, bx + 6, s(bx) - 6, s(bx) - 1);
  R.scorch = count(g.scorch);

  // ---- lava: melts down, then water turns it into stone -----------------------------------
  const vx = 84;
  g.doPower('p_lava', vx + 0.5, s(vx) - 0.5);
  R.lavaPoured = count(g.lava);
  g.step(240);
  let low = 0;
  for (let y = TH - 1; y >= 0; y--) if (sum(g.lava, vx - 14, vx + 14, y, y)) { low = y; break; }
  R.lavaDepth = low - s(vx);
  const lavaMid = count(g.lava);
  let st0 = 0;
  for (let y = s(vx) - 4; y <= s(vx) + 20; y++) for (let x = vx - 14; x <= vx + 14; x++) if (g.tile[x + y * TW] === T_STONE) st0++;
  g.doSpawn('water', vx + 0.5, s(vx) - 3);
  g.step(900);
  let st1 = 0;
  for (let y = s(vx) - 4; y <= s(vx) + 20; y++) for (let x = vx - 14; x <= vx + 14; x++) if (g.tile[x + y * TW] === T_STONE) st1++;
  R.lavaMid = lavaMid; R.lavaLeft = count(g.lava); R.stoneGained = st1 - st0;

  // ---- rain cloud ---------------------------------------------------------------------
  const cx = 118;
  g.doPower('p_shower', cx + 0.5, 0);
  R.showers = g.showers.length;
  let wet = 0;
  for (let k = 0; k < 8; k++) { g.step(15); wet = Math.max(wet, sum(g.water, cx - 9, cx + 9, s(cx) - 3, s(cx) + 6)); }
  R.showerWater = wet;
  g.step(300);
  R.showersGone = g.showers.length === 0;

  // ---- planting -----------------------------------------------------------------------
  const t0 = alive(g.trees), b0 = alive(g.bushes);
  g.doPower('p_tree', 150.5, s(150) - 0.5);
  g.doPower('p_bush', 162.5, s(162) - 0.5);
  g.doPower('p_flower', 168.5, s(168) - 0.5);
  R.tree = alive(g.trees) - t0; R.bush = alive(g.bushes) - b0;
  R.trunk = g.decor[150 + (s(150) - 1) * TW]; R.flower = g.decor[168 + (s(168) - 1) * TW];

  // ---- healing -----------------------------------------------------------------------
  const ant = g.ants.find((a) => !a.dead && a.role === 0);
  ant.hp = 2; ant.hunger = 40;
  g.doPower('p_heal', 0, 0);
  R.healed = ant.hp === ant.maxHp && ant.hunger === 0;

  // ---- erasing -----------------------------------------------------------------------
  g.doSpawn('spider', 176.5, s(176) - 1);
  g.step(1);
  R.spiders = alive(g.spiders);
  g.doPower('p_erase', 176.5, s(176) - 1);
  g.step(1);
  R.spidersAfter = alive(g.spiders);

  // ---- seed spawning -----------------------------------------------------------------
  g.pickTool('spawn'); g.pickSub('seed');
  g.doSpawn('seed', 182.5, s(182) - 1);
  R.seeds = g.items.filter((it) => !it.dead && !it.stored && it.kind === I_SEED && Math.abs(it.x - 182.5) < 2).length;

  // ---- earthquake: loose ground crumbles -----------------------------------------------------
  const soilIn = (cx, cy, r) => { let n = 0; for (let y = Math.floor(cy - r); y <= cy + r; y++) for (let x = Math.floor(cx - r); x <= cx + r; x++) if (x >= 0 && y >= 0 && x < TW && y < TH && Math.hypot(x + 0.5 - cx, y + 0.5 - cy) <= r && y >= g.ground[x] && (g.tile[x + y * TW] === 1 || g.tile[x + y * TW] === 2 || g.tile[x + y * TW] === 6)) n++; return n; };
  const qx = 18.5, qy = s(18), q0 = soilIn(qx, qy, 15);
  g.doPower('p_quake', qx, qy);
  R.quakeOn = g.quakeT > 2 && g.shake > 5;
  g.step(200);
  R.quakeCrater = q0 - soilIn(qx, qy, 15);

  // ---- freeze: a pool turns to ice that can be walked on; lightning shatters it ------------------
  const fx = 200;
  g.doSpawn('water', fx + 0.5, s(fx) - 1);
  g.step(20);
  const inDisc = (arr, cx, cy, r) => { let n = 0; for (let y = Math.floor(cy - r); y <= cy + r; y++) for (let x = Math.floor(cx - r); x <= cx + r; x++) if (x >= 0 && y >= 0 && x < TW && y < TH && Math.hypot(x + 0.5 - cx, y + 0.5 - cy) <= r) n += arr[x + y * TW]; return n; };
  const pool = inDisc(g.water, fx + 0.5, s(fx) - 1, 4.6);
  g.doPower('p_freeze', fx + 0.5, s(fx) - 1);
  R.pool = pool; R.frozen = count(g.ice); R.poolLeft = inDisc(g.water, fx + 0.5, s(fx) - 1, 4.6);
  let top = TH, iceWalk = false;
  for (let y = 0; y < TH; y++) if (g.ice[fx + y * TW]) { if (top === TH) top = y; if (g.walk[fx + (y - 1) * TW]) iceWalk = true; }
  R.iceWalk = iceWalk;
  g.doPower('p_bolt', fx + 0.5, top - 0.5);
  R.iceShattered = R.frozen - count(g.ice);

  // ---- wind: loose food rolls along the surface ------------------------------------------------
  g.doPower('p_wind', 50.5, 0, 1);
  R.wind = g.wind.dir === 1 && g.wind.t > 4;
  const wx0 = 50.5, wy0 = s(50) - 0.6;
  g.spawnItem ? 0 : 0;
  g.doSpawn('berry', wx0, wy0);
  const berry = g.items.filter((it) => !it.dead && !it.stored && Math.abs(it.x - wx0) < 1.5).pop();
  g.step(90);
  R.rolled = berry ? berry.x - wx0 : -1;

  // ---- tornado: wanders, throws things, then dissolves ---------------------------------------------
  g.doPower('p_tornado', 140.5, 0);
  R.tornado = g.tornadoes.length;
  const tx0 = g.tornadoes[0].x;
  g.step(180);
  g.render();      // drawing the funnel
  R.tornadoMoved = Math.abs(g.tornadoes[0].x - tx0);
  g.step(420);
  R.tornadoGone = g.tornadoes.length === 0;

  // ---- volcano: a cone with an open vent that throws lava bombs ----------------------------------------
  const vcx = 225;
  g.doPower('p_volcano', vcx + 0.5, 0);
  let cone = 0;
  for (let x = vcx - 8; x <= vcx + 8; x++) cone = Math.max(cone, g.ground[x] - g.surf[x]);
  R.cone = cone; R.ventLava = sum(g.lava, vcx, vcx + 1, 0, TH - 1);
  let bombMax = 0;
  for (let k = 0; k < 30; k++) { g.step(10); bombMax = Math.max(bombMax, g.bombs.length); if (g.bombs.length) g.render(); }      // drawing while bombs are in flight
  R.bombs = bombMax;
  g.step(400);
  R.bombsGone = g.bombs.length === 0;

  // ---- feast, clone, giant, day / night -----------------------------------------------------------------
  const food0 = g.items.filter((it) => !it.dead && !it.stored).length;
  g.doPower('p_feast', 60.5, 0);
  R.feast = g.items.filter((it) => !it.dead && !it.stored).length - food0;
  g.doSpawn('worker', 30.5, s(30) - 1);
  g.step(2);
  const n0 = g.ants.filter((a) => !a.dead && a.col === 0).length;
  g.doPower('p_clone', 30.5, s(30) - 1);
  R.clones = g.ants.filter((a) => !a.dead && a.col === 0).length - n0;
  g.doPower('p_giant', 30.5, s(30) - 1);
  const giant = g.ants.find((a) => !a.dead && a.big);
  R.giant = giant ? giant.maxHp : 0;
  const wasDay = g.light > 0.5;
  g.doPower('p_daynight', 0, 0);
  g.step(60);
  R.night = wasDay ? g.light < 0.5 : g.light > 0.5;
  g.doPower('p_daynight', 0, 0);
  g.step(60);
  R.day = wasDay ? g.light > 0.5 : g.light < 0.5;

  // ---- storm: heavy rain, wind and lightning for a while -------------------------------------------------
  const bolts0 = g.boltCount;
  g.doPower('p_storm', 0, 0);
  let stormPeak = 0, stormDrops = 0, stormBolts = 0;
  for (let k = 0; k < 360; k++) { g.step(5); stormPeak = Math.max(stormPeak, g.storm); stormDrops = Math.max(stormDrops, g.drops.n); }
  stormBolts = g.boltCount - bolts0;
  R.stormPeak = stormPeak; R.stormDrops = stormDrops; R.stormBolts = stormBolts;
  g.step(300);
  R.stormOver = g.storm < 0.05;

  g.step(120);
  R.hash = hash(g);
  if (log) log(R);
  return R;
}

const first = await loadGame(undefined, { query: '?test&seed=12345' });
let R = null;
script(first.game, (r) => { R = r; });
const { game, errors, canvas, shot } = first;
const { TP } = game.constants;

ok(R.flash >= 0.45 && R.boltCrater >= 3 && R.boltCraterDeep >= 8, `lightning strikes with a flash and leaves a crater (${R.boltCrater} cells at the surface, ${R.boltCraterDeep} underground)`);
ok(R.meteorsInFlight === 1 && R.flight < 400 && R.shake > 3 && R.meteorCrater > 40, `meteor flies in, hits with a shockwave and digs a crater (${R.meteorCrater} cells, ${R.flight} ticks)`);
ok(R.fireLit > 0 && R.fireOut && R.bushDead && R.bushBurnt > 0 && R.scorch > 0, `fire burns the bush (${R.bushBurnt} plant cells), scorches the ground (${R.scorch} cells) and dies out after ${R.burnTicks} ticks`);
ok(R.firePeak < 1500 && R.scorch < 900, `fire stays local (peak ${R.firePeak} burning cells)`);
ok(R.lavaPoured >= 15 && R.lavaDepth >= 3, `lava melts into the ground and flows down (${R.lavaDepth} tiles deep)`);
ok(R.lavaLeft < R.lavaMid && R.stoneGained > 0, `water quenches lava into stone (${R.stoneGained} stone cells, lava ${R.lavaMid} -> ${R.lavaLeft} cells)`);
ok(R.showers === 1 && R.showerWater > 0 && R.showersGone, `rain cloud pours water under it (${R.showerWater} units) and then dissolves`);
ok(R.tree === 1 && R.bush === 1 && R.trunk === 2 && R.flower >= 6, 'tree, bush and flower can be planted');
ok(R.healed, 'healing restores a hurt, hungry ant');
ok(R.spiders === 1 && R.spidersAfter === 0, 'erase removes a spider');
ok(R.seeds >= 1, 'seeds can be dropped as food');
ok(R.quakeOn && R.quakeCrater > 15, `earthquake shakes the ground and crumbles loose soil (${R.quakeCrater} cells)`);
ok(R.pool > 40 && R.frozen > 10 && R.poolLeft === 0 && R.iceWalk, `freeze turns a pool of ${R.pool} units into walkable ice (${R.frozen} cells, left ${R.poolLeft}, walk ${R.iceWalk})`);
ok(R.iceShattered > 3, `lightning shatters the ice (${R.iceShattered} cells)`);
ok(R.wind && R.rolled > 0.5, `wind blows loose food along the surface (${R.rolled.toFixed(1)} tiles)`);
ok(R.tornado === 1 && R.tornadoMoved > 3 && R.tornadoGone, `tornado wanders (${R.tornadoMoved.toFixed(1)} tiles) and dissolves`);
ok(R.cone >= 4 && R.ventLava >= 6 && R.bombs >= 3 && R.bombsGone, `volcano raises a cone (${R.cone} tiles), fills the vent with lava and throws bombs (${R.bombs} in flight)`);
ok(R.feast >= 8, `feast rains food (${R.feast} items)`);
ok(R.clones >= 1 && R.giant >= 40, `clone makes another ant (${R.clones}) and giant turns one into a giant (hp ${R.giant})`);
ok(R.night && R.day, 'day / night switches the sky');
ok(R.stormPeak > 0.95 && R.stormDrops > 60 && R.stormBolts >= 2 && R.stormOver, `storm pours (${R.stormDrops} drops in the air), throws ${R.stormBolts} bolts and passes`);
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

const second = await loadGame(undefined, { query: '?test&seed=12345' });
const R2 = script(second.game, null);
ok(R.hash === R2.hash && second.errors.length === 0, `the whole sequence replays identically from the same seed (${R.hash} = ${R2.hash})`);

// screenshot of the aftermath
game.cam.S = 3.2;
game.cam.x = 80 * TP - canvas.width / 3.2 / 2;
game.cam.y = game.ground[80] * TP - canvas.height / 3.2 * 0.42;
await shot(path.join(OUT_DIR, '06-powers.png'));
done();
