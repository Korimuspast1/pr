// Rain is physical: every drop falls from the sky and stops at the first solid tile
// in its column. A roof (or an overhang) therefore keeps everything under it dry,
// while open ground and open shafts get wet. A hole in the roof lets the rain in.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, canvas, shot } = await loadGame(undefined, { query: '?test&seed=12345' });
const { TW, TH, TP, T_AIR, T_STONE } = game.constants;
const C = game.colonies[0];
game.step(60);

const waterAt = (x, y) => game.water[x + y * TW];
const sumWater = (x0, x1, y0, y1) => { let n = 0; for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) n += waterAt(x, y); return n; };
const dropsIn = (x0, x1, y0, y1) => { let n = 0; const d = game.drops; for (let k = 0; k < d.n; k++) { const x = d.x[k] | 0, y = d.y[k] | 0; if (x >= x0 && x <= x1 && y >= y0 && y <= y1) n++; } return n; };
const view = (wx, wy, S) => { game.cam.S = S; game.cam.x = wx * TP - canvas.width / S / 2; game.cam.y = wy * TP - canvas.height / S / 2; game.render(); };

// ---- find an open, flat building site away from the nest ---------------------------
let x0 = -1;
for (let x = 12; x < TW - 34 && x0 < 0; x++) {
  let good = true;
  for (let k = 0; k < 20; k++) {
    const xx = x + k;
    if (game.rainY[xx] !== game.surf[xx] || game.surf[xx] !== game.ground[xx] || Math.abs(game.ground[xx] - game.ground[x]) > 2) good = false;
  }
  if (good && Math.abs(x + 10 - (C.entrance % TW)) > 34) x0 = x;
}
ok(x0 > 0, `found an open building site at x=${x0}`);
let g = 0;
for (let x = x0; x <= x0 + 19; x++) g = Math.max(g, game.ground[x]);
const x1 = x0 + 19, top = g - 8;

// ---- build a house: two walls and a stone roof --------------------------------------
for (let x = x0; x <= x1; x++) game.setTile(x, top, T_STONE);
for (let y = top + 1; y < game.ground[x0]; y++) game.setTile(x0, y, T_STONE);
for (let y = top + 1; y < game.ground[x1]; y++) game.setTile(x1, y, T_STONE);
let rainYok = true;
for (let x = x0 + 1; x < x1; x++) if (game.rainY[x] !== top) rainYok = false;
ok(rainYok && game.rainY[x0] === top && game.rainY[x1] === top, 'the roof is the first solid tile under the sky in every column of the house');
ok(game.surf[x0 + 5] === game.ground[x0 + 5] && game.surf[x0 + 5] > top + 2, 'the roof high above the ground does not change the ground line');

// ---- rain ---------------------------------------------------------------------------
game.setWeather('rain', true);
let inside = 0, dropsInside = 0, roofWater = 0, outside = 0, dropsSeen = 0;
for (let k = 0; k < 100; k++) {
  game.step(30);
  inside = Math.max(inside, sumWater(x0 + 1, x1 - 1, top + 1, g - 1));
  dropsInside = Math.max(dropsInside, dropsIn(x0 + 1, x1 - 1, top + 1, g - 1));
  roofWater = Math.max(roofWater, sumWater(x0, x1, top - 1, top - 1));
  outside = Math.max(outside, sumWater(x0 - 12, x0 - 2, g - 2, g - 1));
  dropsSeen = Math.max(dropsSeen, game.drops.n);
  if (k === 40) { view((x0 + x1) / 2, g - 4, 5); await shot(path.join(OUT_DIR, '05-roof-rain.png')); }
}
ok(dropsSeen > 20, `rain falls as real drops (${dropsSeen} in the air at once)`);
ok(roofWater > 0, `rain lands on top of the roof (${roofWater} units standing on it)`);
ok(outside > 0, `open ground beside the house gets wet (${outside} units)`);
ok(dropsInside === 0, 'no drop ever enters the house');
ok(inside === 0, 'the inside of the house stays completely dry');

// ---- a hole in the roof lets the rain in --------------------------------------------
const xh = x0 + 9;
game.setTile(xh, top, T_AIR);
ok(game.rainY[xh] === game.surf[xh] && game.rainY[xh - 1] === top && game.rainY[xh + 1] === top, 'a hole in the roof reopens that one column');
let underHole = 0, upperDry = 0;
for (let k = 0; k < 60; k++) {
  game.step(30);
  underHole = Math.max(underHole, sumWater(xh, xh, top + 1, g - 1));
  upperDry = Math.max(upperDry, sumWater(x0 + 1, xh - 4, top + 1, top + 3));
}
ok(underHole > 0, `rain falls through the hole and wets the floor below (${underHole} units)`);
ok(upperDry === 0, 'the rest of the room stays dry');
game.setTile(xh, top, T_STONE);

// ---- a roof over the nest entrance keeps the shaft dry --------------------------------
const e = C.entrance % TW, ry = game.surf[e] - 6;
for (let x = e - 5; x <= e + 5; x++) game.setTile(x, ry, T_STONE);
let shaft = 0, elsewhere = 0, dropsInShaft = 0;
for (let k = 0; k < 80; k++) {
  game.step(30);
  shaft = Math.max(shaft, sumWater(e - 1, e + 1, ry + 1, ry + 12));
  dropsInShaft = Math.max(dropsInShaft, dropsIn(e - 1, e + 1, ry + 1, ry + 12));
  elsewhere = Math.max(elsewhere, sumWater(0, TW - 1, 0, TH - 1));
}
ok(dropsInShaft === 0 && elsewhere > 0, `a roof over the entrance stops every drop (${elsewhere} units of rain water elsewhere)`);
ok(shaft < 60, `only a little runoff from higher ground reaches the shaft (${shaft} units)`);

ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));
done();
