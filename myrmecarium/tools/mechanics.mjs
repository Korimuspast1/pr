// Real-life mechanics: the colony runs itself the way a real one does. Every check below
// sets up a situation and watches what the ants do about it, all inside the seeded simulation:
// age polyethism, food sharing, trophic eggs, fungus gardens, honeypots, seed planting, tandem
// running, "nothing here" trails, ventilation, cooling, basking, border patrols, formic acid,
// flood rescue, walking out to die, mould, brood sorting, worker policing, the seasons, nuptial
// flights, colony founding, queen succession, the rival colony's housekeeping and slave raids.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, shot } = await loadGame(undefined, { query: '?test&seed=4242' });
const { TW, TP, TH } = game.constants, C = game.colonies[0], T = game.tasks, R = game.roles, I = game.itemKinds, B = game.broodKinds, CT = game.ctypes;
const workers = () => game.ants.filter((a) => !a.dead && a.col === 0 && a.role === R.WORKER);
const soldiers = () => game.ants.filter((a) => !a.dead && a.col === 0 && a.role === R.SOLDIER);
const liveBrood = () => game.brood.filter((b) => !b.dead);
const chamber = (type, col = 0) => game.chambers.find((c) => c.type === type && c.col === col);
const isSurf = (a) => (a.y | 0) < game.ground[a.x | 0];
const entX = () => (C.entrance >= 0 ? C.entrance % TW : TW >> 1);
const run = (n, each) => { for (let k = 0; k < n; k++) { game.step(1); if (each && each(k)) return true; } return false; };
const until = (n, cond) => run(n, cond);
const loop = (n, cond, each) => { for (let k = 0; k < n; k++) { if (each) each(k); game.step(1); if (cond()) return true; } return false; };      // like until, with something to do before every tick
const setFood = (n) => {      // the first storeroom holds exactly n berries
  const st = chamber(CT.STORAGE);
  for (const it of game.items) if (!it.dead && it.stored && it.ch === st) { it.dead = true; st.occ[game.chIndex(st, it.cell)] = 0; st.n--; }
  for (let k = 0; k < n; k++) game.storeItem(st, I.BERRY, 2, 0);
  game.refreshFields();
};
const makeRoom = (type, w, h) => {      // a colony that has not dug this kind of chamber yet gets one, joined to its first storeroom
  const st = chamber(CT.STORAGE);
  for (const [dx, dy] of [[0, 4], [-w - 2, 4], [w + 2, 4], [0, 9], [-w - 2, 9], [w + 2, 9], [0, 14], [-w - 2, 14], [w + 2, 14]]) {
    const x0 = st.x0 + dx, y0 = st.y1 + dy, x1 = x0 + w - 1, y1 = y0 + h - 1;
    if (x0 < 3 || x1 > TW - 4 || y1 > TH - 12) continue;
    for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) game.digCell(x, y, true);
    const sx = Math.max(x0, Math.min(x1 - 1, st.x0 + 4));
    for (let y = st.y1 + 1; y < y0; y++) for (let x = sx; x <= sx + 1; x++) game.digCell(x, y, true);
    for (let x = Math.min(sx, st.x0 + 1); x <= Math.max(sx + 1, st.x0 + 1); x++) game.digCell(x, st.y1 + 1, true);
    const c = game.addChamber(type, x0, y0, x1, y1, 0);
    game.refreshFields();
    if (c && C.home[c.cells[0]] < 65535) return c;
  }
  return null;
};
const spot = (x, y, minD, maxD) => {      // the middle of a walkable cell in sight of (x, y), minD..maxD away
  for (let dy = -4; dy <= 4; dy++) for (let dx = -4; dx <= 4; dx++) {
    const cx = Math.floor(x) + dx, cy = Math.floor(y) + dy, d = Math.hypot(cx + 0.5 - x, cy + 0.5 - y);
    if (d < minD || d > maxD || !game.walk[cx + cy * TW] || !game.lineWalkable(x, y, cx + 0.5, cy + 0.5)) continue;
    return [cx + 0.5, cy + 0.5];
  }
  return null;
};
const surfOk = (x) => {      // can an ant walk on the surface in column x?
  const top = game.surf[x] - 1;
  for (let y = top; y <= top + 4 && y < TH; y++) if (game.walk[x + y * TW]) return !(game.water[x + y * TW] > 3);
  return false;
};
const reach = (x0, dir, n) => { for (let k = 1; k <= n; k++) if (!surfOk(x0 + dir * k)) return false; return true; };
const decorN = () => { let n = 0; for (let i = 0; i < game.decor.length; i++) if (game.decor[i]) n++; return n; };
const plain = (x) => !isSurf(x) && !x.hang && !x.donor && !x.alate && !x.slave && !x.female;      // an ordinary worker indoors
const indoor = () => {      // a worker inside the nest with nothing in its hands, told to stand still
  const ws = workers().filter((x) => plain(x) && x.age < x.life - 100);
  const w = ws.find((x) => x.task === T.IDLE || x.task === T.REST) || ws[0];
  game.releaseAll(w); game.setTask(w, T.IDLE);
  return w;
};
const ACT = game.acts;
const noDonors = (w, feed = false, keep = []) => {      // nobody but w has food to share; nobody else is hungry; nobody else is on its way to feed
  for (const x of game.ants) {
    if (x.dead || x.col !== 0 || x === w || x.role === R.QUEEN || x.hang || keep.includes(x)) continue;
    x.crop = 0;
    if (feed) x.hunger = 0;
    if (x.task === T.ACT && x.act === ACT.TROPH) { if (x.ref && x.ref.donor === x) x.ref.donor = null; x.ref = null; game.setTask(x, T.IDLE); }
  }
  if (w.donor && w.donor !== w.feeder) w.donor = null;
};
const starve = () => {      // nothing in the storerooms, nothing on the ground, nothing on its way home
  for (const it of game.items) {
    if (it.dead) continue;
    if (it.stored) { it.dead = true; if (it.ch) { it.ch.occ[game.chIndex(it.ch, it.cell)] = 0; it.ch.n--; } }
    else if (it.kind !== I.CORPSE && !(it.plantT > 0)) it.dead = true;
  }
  for (const a of game.ants) if (!a.dead && a.carry && a.task !== T.EAT && a.carry !== I.DIRT && a.carry !== I.BROOD && a.carry !== I.EGG && a.carry !== I.WATER) { a.carry = 0; game.setTask(a, T.IDLE); }
  game.refreshFields();
};
const famine = (n, cond, each) => { for (let k = 0; k < n; k++) { if (k % 60 === 0) starve(); if (each) each(); game.step(1); if (cond()) return true; } return false; };
game.step(600);

// ---- 1. age polyethism: nurses when young, builders in middle life, foragers when old -------------------
{
  const seen = { young: {}, mid: {}, old: {} };
  const add = (cls, t) => { seen[cls][t] = (seen[cls][t] || 0) + 1; };
  const names = Object.fromEntries(Object.entries(T).map(([k, v]) => [v, k]));
  const nurse = new Set(['FETCH', 'FEED', 'EGG', 'TRASH', 'HERD', 'PLANT', 'HANG', 'POLICE', 'BASK', 'WATER']), forage = new Set(['FORAGE', 'TOITEM', 'TOFOOD']);
  let samples = 0;
  game.step(14400);      // let the first workers grow old
  for (let k = 0; k < 400; k++) {
    game.step(30);
    for (const a of workers()) {
      const cls = a.age < 80 ? 'young' : a.age < 240 ? 'mid' : 'old', t = names[a.task];
      samples++;
      if (nurse.has(t)) add(cls, 'house'); else if (forage.has(t)) add(cls, 'forage'); else if (t === 'DIG' || t === 'DIRT') add(cls, 'build');
    }
  }
  const sh = (c, k) => (seen[c][k] || 0);
  const tot = (c) => sh(c, 'house') + sh(c, 'forage') + sh(c, 'build') || 1;
  ok(samples > 1000 && sh('young', 'house') > 0 && sh('mid', 'build') + sh('mid', 'house') > 0 && sh('old', 'forage') > 0, `workers change jobs as they age (young: ${sh('young', 'house')} house / ${sh('young', 'forage')} forage; middle: ${sh('mid', 'build')} build / ${sh('mid', 'house')} house / ${sh('mid', 'forage')} forage; old: ${sh('old', 'forage')} forage / ${sh('old', 'house')} house)`);
  ok(sh('old', 'forage') / tot('old') > sh('young', 'forage') / tot('young'), 'the old workers do most of the foraging, the young ones stay in');
  const w = workers();
  const y = w.find((a) => a.age < 80 && !a.alate && !a.slave), o = w.find((a) => a.age > 240 && !a.hang && !a.slave);
  ok(!!y && !!o && game.antJob(y) === 'YOUNG NURSE' && game.antJob(o) === 'OLD FORAGER', 'the inspector names the job by age');
}

// ---- 2. trophallaxis: a fed worker shares its crop with a hungry nestmate, mouth to mouth ----------------
{
  const inn = workers().filter((x) => plain(x) && x.age < x.life - 60);
  let a = inn[0], b = inn[1], bd = 1e9;
  for (let i = 0; i < inn.length; i++) for (let j = i + 1; j < inn.length; j++) { const d = Math.hypot(inn[i].x - inn[j].x, inn[i].y - inn[j].y); if (d < bd) { bd = d; a = inn[i]; b = inn[j]; } }
  for (const x of game.ants) if (!x.dead && x.col === 0 && x.role !== R.QUEEN) { x.hunger = 0.1; x.crop = 0; }      // only b is hungry, only a has food in its crop
  game.releaseAll(a); game.releaseAll(b); game.setTask(a, T.IDLE); game.setTask(b, T.IDLE);
  const s0 = C.shared;
  b.hunger = 0.65; a.crop = 1; a.hunger = 0.1; a.wait = 0.05; b.wait = 3; a.rest = 0; b.rest = 0;
  let prev = b.hunger, fed = false, gap = 0;
  const shared = loop(2400, () => {
    if (!fed && prev - b.hunger >= 0.5 && b.task !== T.EAT) { fed = true; gap = Math.hypot(a.x - b.x, a.y - b.y); }
    prev = b.hunger;
    return fed;
  }, () => {      // a has nothing else to do but look for a hungry nestmate, and b waits for it
    noDonors(a, true, [b]);
    a.hunger = 0.1; a.crop = 1; a.rest = 0;
    if (a.task !== T.IDLE && (a.task !== T.ACT || a.act !== ACT.TROPH)) { game.releaseAll(a); game.setTask(a, T.IDLE); a.wait = 0.05; }
    if (b.task !== T.IDLE) { game.releaseAll(b); game.setTask(b, T.IDLE); b.wait = 1; }
    if (b.hunger < 0.6) b.hunger = 0.65;
  });
  ok(shared && fed && b.hunger < 0.05 && a.crop === 0 && gap < 2.5 && C.shared > s0, `a fed worker shares its crop with a hungry nestmate, mouth to mouth (${C.shared - s0} shared, ${gap.toFixed(1)} tiles apart; the hungry one went from 0.65 to ${b.hunger.toFixed(2)})`);
}

// ---- 3. trophic eggs: with an empty storeroom a worker lays an egg for the queen -------------------------
{
  const q = C.queen, t0 = C.trophic;
  starve();
  q.hunger = 0.9;
  const laid = famine(3600, () => q.hunger < 0.05, () => { if (q.hunger < 0.85) q.hunger = 0.9; });      // she stays hungry until the egg arrives
  ok(laid && C.trophic > t0, `with nothing in the stores a worker lays a trophic egg for the queen (${C.trophic - t0} laid, queen hunger ${q.hunger.toFixed(2)})`);
  setFood(14); game.step(30);
}

// ---- 4. the fungus garden: leaves are carried in, the garden grows, and it is eaten ------------------------
{
  const gardens = () => game.chambers.filter((c) => c.type === CT.FUNGUS && c.col === 0);
  if (!gardens().length) makeRoom(CT.FUNGUS, 10, 4);
  const e = entX();
  for (let k = 0; k < 6; k++) game.spawnItem(I.LEAF, e + 14 + k * 2.5, game.surf[e + 14 + ((k * 2) | 0)] - 0.6);
  const totals = () => { let lb = 0, f = 0; for (const ch of gardens()) for (let k = 0; k < ch.cap; k++) { lb += game.leafBits[ch.cells[k]]; f += game.fungus[ch.cells[k]]; } return [lb, f]; };
  let leafMax = 0, fungMax = 0;
  until(9000, () => { const [lb, f] = totals(); leafMax = Math.max(leafMax, lb); fungMax = Math.max(fungMax, f); return f >= 120; });
  ok(C.leafIn > 0 && leafMax > 0, `foragers carry leaves into the fungus garden (${C.leafIn} leaves delivered)`);
  ok(fungMax >= 60, `leaf fragments are turned into fungus (${fungMax} units in the garden)`);
  ok(game.fungusFood() > 0, `the garden counts as food for the colony (${game.fungusFood().toFixed(1)} food units)`);
  // a hungry worker with nothing in the stores eats from the garden
  const w = indoor(), e0 = w.eaten;
  let took = false;
  const ate = famine(3600, () => { if (w.task === T.EAT && w.st === 1 && w.carry === I.FUNGUS) took = true; return w.eaten > e0; }, () => { noDonors(w, true); if (w.hunger < 0.85) w.hunger = 0.9; });
  ok(ate && took && w.hunger < 0.1, `a hungry worker eats from the fungus garden (${game.fungusFood().toFixed(1)} food units in the garden)`);
  setFood(14); game.step(30);
}

// ---- 5. honeypots: a well-fed worker hangs from the ceiling and stores nectar for the colony ----------------
{
  if (!chamber(CT.HONEY)) makeRoom(CT.HONEY, 6, 4);
  game.step(40);
  setFood(16);
  const hung = until(12000, () => C.repletes > 0);
  const pot = game.ants.find((a) => !a.dead && a.hang);
  const pc = pot ? game.chamberAt(pot.cell) : null;
  ok(hung && pot && pc && pc.type === CT.HONEY && Math.abs(pot.y - (pc.y0 + 0.4)) < 0.2, `a well-fed worker becomes a honeypot and hangs from the ceiling (${C.repletes} honeypot)`);
  // nectar goes into the honeypot
  const e = entX();
  for (let k = 0; k < 3; k++) game.spawnItem(I.HONEY, e + 9.5 + k, game.surf[e + 9 + k] - 0.6);
  const fed0 = C.fed;
  const fed = until(6000, () => C.fed > fed0);
  ok(fed, `nectar is carried to the honeypot (${C.fed - fed0} feeds)`);
  // and a hungry worker with an empty storeroom drinks from it
  game.fungus.fill(0); game.leafBits.fill(0);      // nothing left in the garden: the honeypot is the only food
  const cropSum = () => game.ants.filter((a) => !a.dead && a.hang).reduce((s, a) => s + a.crop, 0);
  const c0 = cropSum();
  const w = indoor(), e0 = w.eaten;
  let lo = c0;
  const ate = famine(3600, () => { lo = Math.min(lo, cropSum()); return w.eaten > e0; }, () => { noDonors(w, true); if (w.hunger < 0.85) w.hunger = 0.9; });
  ok(ate && lo < c0, `a hungry worker drinks from the honeypot when the storeroom is empty (${c0} -> ${lo} shares in the honeypots)`);
  setFood(14); game.step(30);
}

// ---- 6. seeds: the elaiosome is eaten in the granary, the seed is carried out to the midden and sprouts ------
{
  const st = chamber(CT.STORAGE);
  for (let k = 0; k < 4; k++) game.storeItem(st, I.SEED, 2, 0);
  const seeds = game.items.filter((it) => !it.dead && it.stored && it.ch === st && it.kind === I.SEED).slice(-4);
  seeds.forEach((it, k) => { it.germ = 2 + k; });
  game.refreshFields();
  const p0 = C.planted;
  let carried = false, germinated = false;
  const cols = new Set();
  const planted = until(15000, () => {
    if (game.ants.some((a) => !a.dead && a.task === T.PLANT && a.carry === I.SEED && isSurf(a))) carried = true;
    for (const it of game.items) if (!it.dead && it.plantT > 0) { germinated = true; cols.add(it.x | 0); }
    return C.planted > p0;
  });
  const grew = [...cols].some((x) => game.decor[x + (game.surf[x] - 1) * TW] > 0);
  ok(carried && germinated, 'a seed whose elaiosome has been eaten is carried out of the nest to the midden');
  ok(planted && grew, `the seed sprouts where the ants left it: the colony has planted a plant (${C.planted - p0})`);
}

// ---- 7. tandem running: a forager that knows where the food is leads a nestmate there -----------------------
{
  const e = entX();
  let dir = 1, dist = 16;
  if (!reach(e, 1, 16)) { if (reach(e, -1, 16)) dir = -1; else if (reach(e, 1, 9)) dist = 9; else if (reach(e, -1, 9)) { dir = -1; dist = 9; } else throw new Error('no walkable stretch of surface for the tandem run'); }
  const fx = e + dir * dist;
  for (const it of game.items) if (!it.dead && !it.stored && it.kind !== I.CORPSE && Math.abs(it.x - e) < 30) it.dead = true;      // nothing else lies on the way
  const inn = workers().filter(plain);
  let lead = inn[0], mate = inn[1], bd = 1e9;
  for (let i = 0; i < inn.length; i++) for (let j = i + 1; j < inn.length; j++) { const d = Math.hypot(inn[i].x - inn[j].x, inn[i].y - inn[j].y); if (d < bd) { bd = d; lead = inn[i]; mate = inn[j]; } }
  game.releaseAll(lead); game.releaseAll(mate); game.setTask(lead, T.IDLE); game.setTask(mate, T.IDLE);
  lead.site = fx; lead.gx = fx; lead.gy = game.surf[fx] - 0.6;
  const follower = game.startTandem(lead);
  ok(!!follower && lead.task === T.TANDEM && follower.task === T.TANDEM, 'a forager that knows the way takes a nestmate along');
  if (!follower) throw new Error('no follower for the tandem');
  const sleepers = workers().filter((x) => x !== lead && x !== follower);      // the rest of the colony stays in: no other forager is out on the surface
  for (const x of sleepers) { game.releaseAll(x); game.setTask(x, T.REST); }
  game.step(2);
  for (const x of sleepers) if (!x.dead && x.task === T.REST) x.wait = 60;
  let maxGap = 0, n = 0, dropped = false;
  const mine = [];      // the berries that wait at the site are the only food on the way: a leaf or a berry that drops near the entrance must not end the run
  until(6000, () => {
    for (const it of game.items) if (!it.dead && !it.stored && it.kind !== I.CORPSE && !mine.includes(it) && Math.hypot(it.x - lead.x, it.y - lead.y) < 6) it.dead = true;
    if (!dropped && isSurf(lead) && Math.abs(lead.x - fx) < 2.5) {      // the food is there when the pair arrives
      dropped = true;
      for (let k = 0; k < 3; k++) { const bx = fx + k * 0.7; mine.push(game.spawnItem(I.BERRY, bx, game.surf[bx | 0] - 0.6)); }
    }
    if (lead.task !== T.TANDEM || follower.task !== T.TANDEM) return true;
    if (isSurf(lead)) { n++; maxGap = Math.max(maxGap, Math.hypot(lead.x - follower.x, lead.y - follower.y)); }
    return false;
  });
  ok(n > 30 && maxGap < 7, `the follower keeps close behind its leader (${n} ticks on the surface, never more than ${maxGap.toFixed(1)} tiles behind)`);
  ok(follower.site === fx, 'at the food the follower learns the place for next time');
  for (const x of sleepers) if (!x.dead && x.task === T.REST) x.wait = 0;      // the colony wakes up again
  game.step(10);
}

// ---- 8. a trail that leads nowhere is marked, and the forager forgets the place -----------------------------
{
  const bare = () => { for (const it of game.items) if (!it.dead && !it.stored && it.kind !== I.CORPSE && !(it.plantT > 0)) it.dead = true; };      // nothing to eat on the ground
  const e = entX();
  const f = workers().find((a) => !isSurf(a) && !a.hang && !a.alate) || workers()[0];
  game.releaseAll(f); game.setTask(f, T.FORAGE);
  f.x = e + 2.5; f.y = game.surf[e + 2] - 0.5; f.cell = (e + 2) + ((f.y | 0) * TW); f.tx = f.x; f.ty = f.y; f.arrived = true; f.path = null;
  f.st = 1; f.goal = 0; f.wdir = 1; f.site = e + 14; f.useSite = true;
  let marks = 0, forgot = false, peak = 0;
  until(3600, () => {
    bare(); f.useSite = f.site >= 0; if (f.site < 0) forgot = true;
    let m = 0; for (let i = 0; i < game.phNo.v.length; i++) if (game.phNo.v[i] > 0.3) m++;
    marks = Math.max(marks, m); peak = Math.max(peak, game.phNo.v[f.cell]);
    return forgot && marks > 0;
  });
  ok(forgot && marks > 0, `a forager that finds nothing where it fed last time marks the trail as empty and forgets the place (${marks} marked cells, ${peak.toFixed(1)} at the spot)`);
}

// ---- 9. ventilation: stale air makes the colony dig a chimney, fresh air makes it close one ------------------
{
  let vented = false, co2Before = 0, co2After = 0;
  game.co2 = 1.4; game.step(30); co2Before = C.co2;
  vented = until(9000, () => C.vents.length > 0);
  game.step(1800); co2After = C.co2;
  ok(vented && co2After < co2Before - 0.2, `stale air makes the colony dig a ventilation shaft (CO2 ${co2Before.toFixed(2)}% -> ${co2After.toFixed(2)}%, ${C.vents.length} shaft)`);
  const plugged0 = C.plugged, v0 = C.vents.length;
  let plugged = false;
  for (let k = 0; k < 9000 && !plugged; k++) { game.co2 = 0.05; game.step(1); plugged = C.plugged > plugged0; }      // fresh air is blown in
  ok(plugged && C.vents.length === v0 - 1, `when the air is fresh again a worker plugs a shaft (${C.plugged - plugged0} plugged)`);
}

// ---- 10. cooling: in a hot nest workers carry water in and let it evaporate ---------------------------------
{
  const e = entX(), wx = e - 12;
  const wy = game.surf[wx];
  for (let y = wy; y <= wy + 1; y++) for (let x = wx - 1; x <= wx + 1; x++) game.digCell(x, y, true);
  const fill = () => { for (let x = wx - 1; x <= wx + 1; x++) for (let y = wy; y <= wy + 1; y++) game.setWater(x + y * TW, 6); };
  fill(); game.nestT = 31; game.step(30);
  let waterers = 0, cooled = false;
  for (let k = 0; k < 9000 && !(cooled && waterers > 0); k++) { if (k % 60 === 0) fill(); game.nestT = 31; game.step(1); waterers = Math.max(waterers, C.waterers); if (C.evap > 0) cooled = true; }
  ok(waterers > 0 && cooled, `in a hot nest workers carry water in and let it evaporate (${waterers} water carriers, evaporation ${C.evap.toFixed(1)})`);
  game.nestT = 22;
}

// ---- 11. basking: on a mild sunny day pupae are carried out into the sun ------------------------------------
{
  game.day = 1; game.dayT = 0.5; game.setWeather('sunny', true);
  const nu = chamber(CT.NURSERY), q = C.queen;
  const pupae = [];      // there are pupae in the nursery, and a young nurse has nothing else to do
  for (let k = 0; k < 3; k++) {
    const b = game.layEgg(q);
    if (!b) break;
    b.kind = B.PUPA; b.t = 5; b.fed = true;
    let cell = -1;
    for (let i = 0; i < nu.cap; i++) if (!nu.occ[i]) { cell = nu.cells[i]; break; }
    if (cell >= 0) game.moveBrood(b, cell, nu);
    pupae.push(b);
  }
  const nurse = workers().find((a) => a.age < 80 && plain(a) && !isSurf(a)) || workers().find((a) => a.age < 80 && !a.alate);
  if (nurse) { game.releaseAll(nurse); game.setTask(nurse, T.IDLE); nurse.wait = 0.3; nurse.rest = 0; nurse.hunger = 0.2; }
  let b = null, t0 = 0, k0 = 0, t1 = 0, k1 = 0, out = false;
  loop(9000, () => {      // a pupa is carried out and set down in the sun
    const x = liveBrood().find((y) => y.basking && y.held);
    if (!b && x) { b = x; t0 = x.t; k0 = game.tick; }
    if (b && !b.basking) { t1 = b.t; k1 = game.tick; return true; }
    return false;
  }, () => {
    if (game.dayT > 0.62) game.dayT = 0.45;      // it stays midday
    for (const p of pupae) if (!p.dead && !p.held && p.kind === B.PUPA) p.t = 5;      // they wait for a carrier
    if (nurse && !nurse.dead && nurse.task !== T.IDLE && nurse.task !== T.BASK) { game.releaseAll(nurse); game.setTask(nurse, T.IDLE); nurse.wait = 0.3; }
    if (nurse && !nurse.dead) { nurse.rest = 0; if (nurse.hunger > 0.7) nurse.hunger = 0.2; }
  });
  if (b) out = (k1 - k0) > 300;
  const rate = b ? (t0 - t1) / ((k1 - k0) / 60) : 0;
  ok(!!b && out, `on a mild sunny day a worker carries a pupa out into the sun (${b ? ((k1 - k0) / 60).toFixed(0) : 0}s outside)`);
  ok(!!b && out && rate > 2, `the pupa develops faster in the warmth (${rate.toFixed(1)}x as fast: ${t0.toFixed(1)}s -> ${t1.toFixed(1)}s left in ${((k1 - k0) / 60).toFixed(1)}s)`);
  game.setWeather('cloudy', true);
}

// ---- 12. territory: soldiers patrol the border and mark it -------------------------------------------------
{
  const t0 = C.terr;
  let patrol = 0, far = 0;
  until(9000, () => { patrol = Math.max(patrol, C.patrol); for (const a of soldiers()) if (a.patrol && isSurf(a) && Math.abs(a.x - entX()) > 12) far++; return patrol > 0 && far > 0; });
  let marks = 0;
  for (let i = 0; i < game.phHome.v.length; i++) if (game.phHome.v[i] > 0.2) marks++;
  ok(patrol > 0 && far > 0, `soldiers walk the border of the territory (${patrol} on patrol at once)`);
  ok(marks > 10 && C.terr >= t0, `the border is marked with the colony's odour and grows with the colony (${marks} marked cells, ${t0.toFixed(0)} -> ${C.terr.toFixed(0)} tiles)`);
}

// ---- 13. formic acid: a soldier sprays its target and whatever stands beside it -----------------------------
{
  const cands = soldiers().filter((a) => !isSurf(a) && a.task !== T.FIGHT && spot(a.x, a.y, 1.9, 2.4));
  const s = cands.find((a) => !a.big) || cands[0];
  const p0 = s ? spot(s.x, s.y, 1.9, 2.4) : null;
  let p1 = null;
  if (s && p0) {      // the second ant stands just behind the first, out of the soldier's reach
    const dx = p0[0] - s.x, dy = p0[1] - s.y, d = Math.hypot(dx, dy);
    for (const ang of [0, 0.5, -0.5, 1, -1, 1.6, -1.6]) {
      const c = Math.cos(ang), sn = Math.sin(ang), x = p0[0] + (dx * c - dy * sn) / d * 1.2, y = p0[1] + (dx * sn + dy * c) / d * 1.2;
      if (game.walk[(x | 0) + (y | 0) * TW] && game.d2(s, { x, y }) > 2.25) { p1 = [x, y]; break; }
    }
  }
  const busy = game.ants.filter((o) => !o.dead && o.col === 0 && o !== s && o.role !== R.QUEEN);
  for (const o of busy) o.cd = 60;      // nobody else bites or sprays while it happens
  for (const o of soldiers()) if (o !== s) { game.setTask(o, T.REST); o.wait = 60; }
  const foes = [];
  if (s && p0 && p1) for (const p of [p0, p1]) { const f = game.spawnAnt(R.WORKER, 1, p[0], p[1]); f.task = T.IDLE; f.wait = 30; f.hp = f.maxHp = 40; foes.push(f); }
  if (s && foes.length) { s.acid = 3; s.cd = 0; s.ref = foes[0]; game.setTask(s, T.FIGHT); }
  const a0 = C.acid, hp0 = foes.map((f) => f.hp);
  const sprayed = until(300, () => C.acid > a0);
  const d0 = hp0[0] - foes[0].hp, d1 = hp0[1] - foes[1].hp;
  ok(!!s && sprayed && s.acid < 3 && d0 >= 5 && d1 >= 2 && d1 < d0, `a soldier sprays formic acid: the target takes ${d0}, the ant beside it ${d1}`);
  for (const f of foes) game.killAnt(f);
  for (const o of busy) o.cd = 0;
  if (s) { s.ref = null; game.setTask(s, T.GUARD); }
  game.step(120);
}

// ---- 14. flooding: brood is carried to dry ground, and so is the queen ---------------------------------------
{
  const nu = chamber(CT.NURSERY), q = C.queen;
  for (let k = liveBrood().filter((b) => b.ch && b.ch.type === CT.NURSERY).length; k < 3; k++) {      // the nursery of a healthy colony is never empty
    const b = game.layEgg(q);
    if (!b) break;
    b.kind = B.LARVA; b.t = 60; b.fed = true;
    for (let i = 0; i < nu.cap; i++) if (!nu.occ[i]) { game.moveBrood(b, nu.cells[i], nu); break; }
  }
  const inNursery = liveBrood().filter((b) => b.ch && b.ch.type === CT.NURSERY);
  const need = Math.min(3, inNursery.length);
  const wet = Array.from(nu.cells), saved = new Set();
  let noticed = false, carried = false;
  loop(5400, () => saved.size >= need, () => {      // the water keeps coming into the nursery
    for (const c of wet) game.setWater(c, 3);
    if (C.flood > 0) noticed = true;
    for (const a of game.ants) if (!a.dead && a.task === T.RESCUE && a.carry === I.BROOD && a.carryRef) { carried = true; saved.add(a.carryRef.id); }
  });
  for (const c of wet) game.setWater(c, 0);
  const dryNow = [...saved].every((id) => { const b = game.brood.find((x) => x.id === id); return !b || b.dead || !(game.water[b.cell] > 0); });
  ok(noticed, 'flooded brood is noticed');
  ok(carried && saved.size >= need && dryNow && game.brood.every((b) => b.dead || b.col !== 0 || b.wet < 30), `workers carry the flooded brood up to dry ground (${saved.size} of ${inNursery.length} carried out)`);
  const qc = game.chamberAt(q.cell) || { x0: (q.x | 0) - 3, y0: (q.y | 0) - 1, x1: (q.x | 0) + 3, y1: (q.y | 0) + 1 };      // wherever she is
  const inBox = () => q.x >= qc.x0 && q.x <= qc.x1 + 1 && q.y >= qc.y0 && q.y <= qc.y1 + 1;
  let fled = false, out = false, outFor = 0;
  loop(5400, () => {
    if (q.fleeing) fled = true;
    out = !inBox() && game.water[q.cell] === 0;
    outFor = out ? outFor + 1 : 0;
    return fled && outFor > 120;
  }, () => { if (inBox()) for (let y = qc.y0; y <= qc.y1; y++) for (let x = qc.x0; x <= qc.x1; x++) game.setWater(x + y * TW, 3); });      // the water keeps coming in until she has been led out
  ok(fled && out && !q.dead && game.water[q.cell] === 0, `a queen whose chamber floods is led up to dry ground (fled ${fled}, out of the chamber ${out}, alive ${!q.dead})`);
  for (let c = 0; c < game.walk.length; c++) if (game.walk[c] && ((c / TW) | 0) >= game.ground[c % TW]) game.setWater(c, 0);      // the flood is over
}

// ---- 15. the dead: an old ant walks out to die, and a crowded damp midden grows mould -----------------------
{
  const cands = workers().filter((a) => !isSurf(a) && !a.out && !a.alate && !a.hang && !a.slave && !a.female && a.age < a.life - 80 && a.hp >= 8).sort((p, q2) => C.home[p.cell] - C.home[q2.cell]);
  const w = cands[0];      // one of the ants nearest the entrance: it has time to get out
  w.age = w.life - 39; w.hunger = 0.2; w.rest = 0; w.donor = null; game.releaseAll(w); game.setTask(w, T.IDLE); w.wait = 0.05;
  const before = new Set(game.items.filter((it) => it.kind === I.CORPSE).map((it) => it.id));
  let walked = false, died = false, corpse = null, at = null;
  loop(7200, () => {
    if (!w.dead && w.out) walked = true;
    if (w.dead) {
      died = true;
      corpse = game.items.find((it) => !it.dead && it.kind === I.CORPSE && !before.has(it.id) && Math.hypot(it.x - w.x, it.y - w.y) < 1.5) || null;
      if (corpse) at = [corpse.x, corpse.y];
      return true;
    }
    return false;
  }, () => {      // it is neither tired nor hungry, and it has no other business: sooner or later it decides to leave
    if (w.dead || w.task === T.DIE) return;
    w.rest = 0; w.donor = null; if (w.hunger > 0.7) w.hunger = 0.2;
    if (w.task !== T.IDLE) { game.releaseAll(w); game.setTask(w, T.IDLE); w.wait = 0.1; }
  });
  const outside = !!corpse && corpse.y < game.ground[corpse.x | 0];
  ok(walked && died && outside, `an ant at the end of its life walks out of the nest and dies outside (walked ${walked}, died ${died}, body outside ${outside})`);
  game.step(600);
  ok(!!corpse && !corpse.dead && !corpse.taken && !corpse.stored && corpse.x === at[0] && corpse.y === at[1], 'the body is left where it fell, not carried back');
  const tr = chamber(CT.TRASH);
  if (tr) {
    for (let k = 0; k < tr.cap * 0.8; k++) game.storeItem(tr, I.CORPSE, 0, 0);
    game.humid = 0.9; game.step(600);
    ok(C.mould > 0, `a crowded, damp midden grows mould (${C.mould})`);
  }
}

// ---- 16. brood sorting: eggs, larvae and pupae are kept in separate piles -----------------------------------
{
  let carried = false, sum = 0, n = 0;
  for (let k = 0; k < 200; k++) {
    game.step(30);
    if (game.ants.some((a) => !a.dead && a.task === T.EGG && a.carry === I.BROOD)) carried = true;
    let sorted = 0, total = 0;
    for (const b of liveBrood()) if (b.col === 0 && b.ch && b.ch.type === CT.NURSERY && !b.held) { total++; if (game.cellInZone(b.ch, b.cell, b.kind)) sorted++; }
    if (total) { sum += sorted / total; n++; }
  }
  const frac = n ? sum / n : 0;
  ok(carried && n > 20 && frac > 0.7, `eggs, larvae and pupae are sorted into separate piles (${(frac * 100).toFixed(0)}% in their own third on average over ${n} samples)`);
}

// ---- 17. a queenless colony: workers lay eggs, and other workers police them --------------------------------
{
  const q = C.queen;
  for (const a of game.ants) if (a.alate) game.killAnt(a);      // nobody to take the throne meanwhile
  game.ventOn = false;
  game.killAnt(q); game.step(60);
  let laid = 0, policed = 0, male = false;
  until(14000, () => { laid = Math.max(laid, C.workerEggs); policed = Math.max(policed, C.policed); if (game.ants.some((a) => !a.dead && a.male)) male = true; return policed > 0 && (male || C.workerEggs > 0); });
  ok(laid > 0, `without a queen the workers lay eggs (${laid})`);
  ok(policed > 0, `other workers find those eggs and eat them (${C.policed} policed)`);
  ok(!game.colonies[0].queen, 'the colony knows it has no queen');
}

// ---- 18. the year: winter is for sleeping, spring wakes the colony -------------------------------------------
{
  const qc = chamber(CT.QUEEN);
  const q = qc ? game.spawnAnt(R.QUEEN, 0, qc.x0 + 5, qc.y0 + 2) : null;
  const seen = [];
  for (let d = 1; d <= game.year; d++) { game.day = d; seen.push(game.seasons[game.seasonOf()]); }
  ok(!!q && !q.dead && seen.join(' ') === 'SPRING SPRING SUMMER SUMMER AUTUMN AUTUMN WINTER WINTER', `the year turns through four seasons (${seen.join(' ')})`);
  game.day = game.year - 1; game.setWeather('cloudy', true);      // the first day of winter, under a grey sky
  const slept = until(5400, () => C.diapause);
  game.step(1500);
  ok(slept && game.seasons[C.season] === 'WINTER', `when the tank gets cold the colony gathers for the winter (tank ${game.tempC.toFixed(0)}C, nest ${game.nestT.toFixed(0)}C)`);
  ok(C.plug && C.resting > C.pop * 0.4, `the entrance is plugged with soil and most of the colony sleeps (${C.resting} of ${C.pop})`);
  game.day = 1; game.lampOn = true; game.dayT = 0.5;
  const woke = until(5400, () => !C.diapause);
  game.step(2700);
  ok(woke && !C.plug && C.resting < C.pop * 0.4, `spring and the heat lamp wake it up again (${C.resting} of ${C.pop} asleep)`);
  game.lampOn = false;
}

await shot(path.join(OUT_DIR, '13-mechanics.png'));

// ---- 19. the nuptial flight: winged ants leave, a mated princess founds a colony, a princess takes the throne --
const second = await loadGame(undefined, { query: '?test&seed=777' });
{
  const G = second.game, C2 = G.colonies[0], q2 = C2.queen;
  const untilG = (n, cond) => { for (let k = 0; k < n; k++) { G.step(1); if (cond()) return true; } return false; };
  G.step(300);
  const alates = [];
  for (let k = 0; k < 8; k++) { const a = G.spawnAnt(R.WORKER, 0, q2.x + (k % 4) * 0.4 - 0.6, q2.y + ((k / 4) | 0) * 0.4); a.alate = true; a.wings = true; a.female = k < 6; a.life = 900; alates.push(a); }
  G.dayT = 0.45; G.setWeather('sunny', true);
  G.step(600);
  ok(alates.every((a) => !a.dead && !G.isSurface(a) && a.task !== T.FLY), 'winged ants wait inside the nest until the day of the flight');
  // the lid is shut: they fly up, turn back, and nobody leaves
  G.humid = 0.9;
  let flewUp = false;
  const flew = untilG(900, () => C2.flights > 0);
  untilG(3600, () => { if (alates.some((a) => a.flying && a.y < 40)) flewUp = true; return false; });
  ok(flew && flewUp && alates.filter((a) => !a.dead).length >= 6 && !G.colonies[1].queen, `with the lid shut the winged ants fly up and come back down (${C2.flights} flight, ${alates.filter((a) => !a.dead).length} of ${alates.length} still there)`);
  // the lid is open: this time they leave, and a mated princess starts a colony of her own
  G.ventOn = true; C2.flightCool = 0; C2.flight = 0; G.dayT = 0.45; G.humid = 0.9;
  const founded = untilG(9000, () => !!G.colonies[1].queen);
  const pq = G.colonies[1].queen;
  const fem = alates.filter((a) => a.female);
  untilG(9000, () => !G.ants.some((a) => !a.dead && a.flying));      // the others come down too
  ok(founded && !!pq && pq.role === R.QUEEN && alates.includes(pq) && G.brood.some((b) => !b.dead && b.col === 1), `with the lid open they leave, and a mated princess digs a chamber and starts a colony of her own (females left: ${fem.filter((a) => !a.dead).length}, princesses: ${fem.filter((a) => a.princess).length}, of which flying: ${fem.filter((a) => !a.dead && a.flying).length}, new queen: ${!!pq})`);
  ok(alates.filter((a) => !a.female).every((a) => a.dead), 'the males leave the tank for good');
  // a queenless nest: the next princess that lands takes the throne
  G.killAnt(q2); G.step(60);
  const more = [];
  for (let k = 0; k < 6; k++) { const a = G.spawnAnt(R.WORKER, 0, q2.x + (k % 3) * 0.4 - 0.4, q2.y + ((k / 3) | 0) * 0.4); a.alate = true; a.wings = true; a.female = true; a.life = 900; more.push(a); }
  C2.flightCool = 0; C2.flight = 0; G.dayT = 0.45; G.humid = 0.9;
  const took = untilG(9000, () => !!C2.queen);
  const nq = C2.queen;
  ok(took && !!nq && nq.role === R.QUEEN && more.includes(nq), `a princess that lands in a queenless nest takes the throne (flights ${C2.flights}, alive ${more.filter((a) => !a.dead).length}, flying ${more.filter((a) => a.flying).length}, new queen ${!!nq})`);
  // a prosperous colony raises winged reproductives
  const q3 = C2.queen || G.spawnAnt(R.QUEEN, 0, q2.x, q2.y);
  C2.pop = 60; C2.foodN = 20; C2.flightCool = 0;
  const royal = [];
  for (let k = 0; k < 40; k++) { const b = G.layEgg(q3); if (b && b.royal) royal.push(b); }
  if (royal[0]) { royal[0].dead = true; G.hatch(royal[0]); }
  ok(royal.length > 0 && G.ants.some((a) => !a.dead && a.alate && a.wings), `a prosperous colony raises winged princes and princesses (${royal.length} royal eggs)`);
}

// ---- 20. the rival colony: it keeps house like any other, and a strong colony raids it for slaves ------------
const third = await loadGame(undefined, { query: '?test&seed=31337' });
{
  const G = third.game, C3 = G.colonies[0], e3 = C3.entrance % TW, IK = G.itemKinds, BK = G.broodKinds;
  const untilG = (n, cond) => { for (let k = 0; k < n; k++) { G.step(1); if (cond()) return true; } return false; };
  G.step(3600);
  const rx = e3 + 70 < TW - 14 ? e3 + 70 : e3 - 70;
  G.spawnRival(rx, G.ground[rx]);
  const RC = G.colonies[1], rq = RC.queen, RL = G.roles;      // RC: the rival colony, RL: the roles
  const rivals = () => G.ants.filter((a) => !a.dead && a.col === 1);
  ok(!!rq && rivals().length >= 10 && Math.abs(rx - e3) >= 60, `a rival colony settles ${Math.abs(rx - e3)} tiles away (${rivals().length} ants)`);
  for (const a of G.ants) if (!a.dead && a.col === 0 && a.role === RL.SOLDIER) G.killAnt(a);      // no raids while the rival's housekeeping is watched
  rq.hunger = 1.0;
  const larva = G.layEgg(rq); larva.kind = BK.LARVA; larva.t = 30; larva.fed = false;
  G.step(60);
  const kept = untilG(3600, () => rq.hunger < 0.5 && larva.fed);
  ok(kept, `the rival colony feeds its own queen and its brood (queen hunger ${rq.hunger.toFixed(2)}, larva fed ${larva.fed}, rival stores ${RC.foodN}/${RC.foodSrc}, workers ${RC.nW})`);
  for (const a of rivals()) if (a.role === RL.SOLDIER) G.killAnt(a);
  for (let k = 0; k < 6; k++) { const b = G.layEgg(rq); b.kind = BK.PUPA; b.t = 240; b.fed = true; }
  for (let k = 0; k < 8; k++) G.spawnAnt(R.SOLDIER, 0, e3 + 0.5 + (k % 4) * 0.6, G.ground[e3] - 0.5 - ((k / 4) | 0) * 0.4);      // the home colony's army
  G.step(60);
  let raids = 0;
  const raided = untilG(18000, () => {      // the rival stays the weaker nest, and out of the home territory
    if (G.tick % 300 === 0) { C3.terr = 18; const ws = rivals().filter((a) => a.role === RL.WORKER); for (let k = 6; k < ws.length; k++) G.killAnt(ws[k]); }
    if (!rq.dead && RC.broodN < 4) { const b = G.layEgg(rq); if (b) { b.kind = BK.PUPA; b.t = 300; b.fed = true; } }      // the rival always has brood to lose
    raids = Math.max(raids, C3.raiders);
    return C3.stolen > 0;
  });
  ok(raided, `a strong colony raids its neighbour and carries off its brood (${C3.stolen} stolen, ${raids} raiders at once, rival brood ${RC.broodN}, pop ${C3.pop}/${RC.pop})`);
  for (const b of G.brood) if (!b.dead && b.slave && b.col === 0 && b.kind === BK.PUPA) b.t = 10;      // the stolen pupa is about to hatch
  const slave = untilG(3600, () => G.ants.some((a) => !a.dead && a.slave));
  ok(slave, `a stolen pupa hatches in the raiders' nest as a slave worker (${G.ants.filter((a) => !a.dead && a.slave).length})`);
}

const allErrors = [...errors, ...second.errors, ...third.errors];
ok(allErrors.length === 0, `no runtime errors: ${allErrors.slice(0, 3).join(' | ')}`);
done();
