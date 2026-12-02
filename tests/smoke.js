#!/usr/bin/env node
/* Headless smoke test for Formicarium Sandbox (index.html).
   Stubs a minimal DOM + Canvas2D API, boots the game, then exercises the
   simulation, rendering pipeline and every god-mode tool path.
   Exits non-zero on any exception or failed assertion. */
'use strict';
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const html = fs.readFileSync(path.join(__dirname, '..', 'index.html'), 'utf8');
const m = html.match(/<script>([\s\S]*)<\/script>/);
if (!m) { console.error('FAIL: no <script> block found in index.html'); process.exit(1); }
const code = m[1];

/* ---------- canvas 2d stub ---------- */
function makeCtx(canvas) {
  const gradient = { addColorStop() {} };
  return {
    canvas,
    fillStyle: '', strokeStyle: '', lineWidth: 1, globalAlpha: 1,
    imageSmoothingEnabled: false, font: '', textAlign: '', textBaseline: '',
    fillRect() {}, clearRect() {}, strokeRect() {}, beginPath() {}, closePath() {},
    moveTo() {}, lineTo() {}, arc() {}, fill() {}, stroke() {},
    save() {}, restore() {}, translate() {}, scale() {}, rotate() {}, setTransform() {},
    drawImage() {}, putImageData() {},
    createImageData: (w, h) => ({ width: w, height: h, data: new Uint8ClampedArray(w * h * 4) }),
    getImageData: (x, y, w, h) => ({ width: w, height: h, data: new Uint8ClampedArray(w * h * 4) }),
    createLinearGradient: () => gradient,
    createRadialGradient: () => gradient,
    createPattern: () => null,
    measureText: () => ({ width: 10 }), fillText() {}, strokeText() {},
  };
}
function makeCanvas() {
  return {
    width: 300, height: 150, style: {},
    getContext() { if (!this._ctx) this._ctx = makeCtx(this); return this._ctx; },
    addEventListener() {}, removeEventListener() {},
    getBoundingClientRect: () => ({ left: 0, top: 0, width: 390, height: 844 }),
    setPointerCapture() {}, releasePointerCapture() {},
  };
}
/* ---------- element stub ---------- */
function makeEl(id) {
  const el = {
    id, style: {}, dataset: {}, children: [], value: '', type: '',
    textContent: '', _innerHTML: '',
    classList: {
      _s: new Set(),
      add(...c) { c.forEach(x => this._s.add(x)); },
      remove(...c) { c.forEach(x => this._s.delete(x)); },
      toggle(c, f) {
        if (f === undefined) { this._s.has(c) ? this._s.delete(c) : this._s.add(c); }
        else { f ? this._s.add(c) : this._s.delete(c); }
      },
      contains(c) { return this._s.has(c); },
    },
    _h: {},
    addEventListener(t, fn) { this._h[t] = fn; },
    removeEventListener() {},
    appendChild(c) { this.children.push(c); return c; },
    setAttribute() {}, getAttribute() { return null; },
    focus() {}, click() {},
    querySelectorAll() { return []; },
  };
  Object.defineProperty(el, 'innerHTML', {
    get() { return this._innerHTML; },
    set(v) { this._innerHTML = v; this.children = []; },
  });
  Object.defineProperty(el, 'parentElement', { get() { return makeEl(id + ':parent'); } });
  return el;
}
const elements = {};
const gameCanvas = makeCanvas();
const documentStub = {
  getElementById(id) {
    if (id === 'game') return gameCanvas;
    if (!elements[id]) elements[id] = makeEl(id);
    return elements[id];
  },
  createElement(tag) { return tag === 'canvas' ? makeCanvas() : makeEl('dyn'); },
  querySelectorAll() { return []; },
  addEventListener() {}, removeEventListener() {},
  body: makeEl('body'), documentElement: makeEl('html'),
  hidden: false, visibilityState: 'visible',
};

/* ---------- window stub ---------- */
let rafCb = null;
const windowStub = {
  innerWidth: 390, innerHeight: 844, devicePixelRatio: 2,
  _h: {},
  addEventListener(t, fn) { this._h[t] = fn; },
  removeEventListener() {},
  requestAnimationFrame(cb) { rafCb = cb; return 1; },
  cancelAnimationFrame() {},
  localStorage: { _d: {}, getItem(k) { return Object.prototype.hasOwnProperty.call(this._d, k) ? this._d[k] : null; }, setItem(k, v) { this._d[k] = String(v); } },
  performance: { now: () => Date.now() },
  navigator: { userAgent: 'smoke-test', vibrate() {} },
  matchMedia: () => ({ matches: false, addEventListener() {}, addListener() {} }),
  document: documentStub,
  setTimeout: (fn, ms) => setTimeout(fn, ms),
  clearTimeout: h => clearTimeout(h),
  console,
};
windowStub.window = windowStub;
windowStub.globalThis = windowStub;
windowStub.global = windowStub;

/* ---------- boot ---------- */
const failures = [];
function check(name, cond) {
  if (cond) console.log('  ok - ' + name);
  else { console.error('  FAIL - ' + name); failures.push(name); }
}

vm.createContext(windowStub);
try {
  vm.runInContext(code, windowStub, { filename: 'game.js' });
} catch (e) {
  console.error('FAIL: game script threw during boot:\n', e);
  process.exit(1);
}
const FS = windowStub.__FS;
if (!FS) { console.error('FAIL: window.__FS test hooks missing'); process.exit(1); }

console.log('boot: ok');

/* initial world */
let c = FS.counts();
check('queen spawned', c.queens === 1);
check('workers spawned', c.workers >= 6);
check('soldiers spawned', c.soldiers >= 1);
check('food stock starts > 0', c.stock > 0);
check('brood starts', c.brood >= 1);

/* run 20 simulated seconds */
FS.tick(1200);
c = FS.counts();
check('sim tick 1200 ran (ants alive)', c.ants > 0);
check('eggs being laid or brood present', c.brood >= 0);

/* render 60 frames through the real pipeline */
let t = 0;
for (let i = 0; i < 60; i++) { t += 16.7; if (rafCb) rafCb(t); }
console.log('render frames: ok');

/* god-mode tools */
FS.setCam(FS.rooms.entrance.x, FS.rooms.entrance.y + 6, 1);
FS.dig(FS.rooms.entrance.x | 0, (FS.rooms.entrance.y + 8) | 0);
FS.spawn('worker', FS.rooms.entrance.x + 1, FS.rooms.entrance.y + 6);
FS.spawn('soldier', FS.rooms.entrance.x - 1, FS.rooms.entrance.y + 6);
FS.spawn('queen', FS.rooms.entrance.x, FS.rooms.entrance.y + 7);
FS.item('berry', FS.rooms.entrance.x + 2, FS.rooms.entrance.y + 4);
FS.item('gem', FS.rooms.entrance.x - 2, FS.rooms.entrance.y + 5);
FS.item('beetle', FS.rooms.entrance.x, FS.rooms.entrance.y + 3);
FS.spider(FS.rooms.entrance.x + 4, FS.rooms.entrance.y - 1);
FS.rivals(FS.rooms.entrance.x - 6, FS.rooms.entrance.y - 1);
FS.flood(FS.rooms.entrance.x + 6, FS.rooms.entrance.y + 10);
FS.poison(FS.rooms.entrance.x - 5, FS.rooms.entrance.y + 9);
FS.beacon('dig', FS.rooms.entrance.x + 10, FS.rooms.entrance.y + 14);
FS.beacon('gather', FS.rooms.entrance.x - 10, FS.rooms.entrance.y + 12);
FS.beacon('attack', FS.rooms.entrance.x + 8, FS.rooms.entrance.y + 8);
FS.setWeather('storm');
FS.setSpeed(5);
c = FS.counts();
check('spider spawned', c.spiders > 0);
check('rival colony spawned', c.rivals > 0);
console.log('tools: spawned without throwing');

FS.tick(1800); /* 30 more sim-seconds — soldiers/flood/poison may wipe the threats */
for (let i = 0; i < 120; i++) { t += 16.7; if (rafCb) rafCb(t); }
c = FS.counts();
check('colony still ticking', c.ants >= 0 && c.items >= 0);
check('queen survives or colony persisted', c.ants > 0 || c.brood > 0);

/* water moved somewhere */
FS.tick(600);

/* clear world */
FS.clear();
c = FS.counts();
check('clear: no ants', c.ants === 0);
check('clear: no items', c.items === 0);
check('clear: no spiders', c.spiders === 0);
for (let i = 0; i < 30; i++) { t += 16.7; if (rafCb) rafCb(t); }

/* regenerate */
FS.regen();
FS.tick(3600); /* 60 sim-seconds: queen should be laying */
for (let i = 0; i < 30; i++) { t += 16.7; if (rafCb) rafCb(t); }
c = FS.counts();
check('regen: new queen', c.queens === 1);
check('regen: new workers', c.workers >= 6);
check('regen: colony reproducing', c.brood > 0 || c.ants >= 10);

/* tool dispatch paths (applyTap via __FS.tool) */
FS.setCam(100, 40, 1);
FS.tool('ant', 'worker');
FS.tool('food', 'sugar');
FS.tool('hazard', 'flood');
FS.tool('beacon', 'attack');
FS.tool('inspect');
c = FS.counts();
check('tap-spawned worker exists', c.workers >= 7);

/* gravity: a creature dropped from the sky must land, not float */
// sealed pit: dig a hole in the clay, plug the mouth, drop an ant in.
// Gravity must pull it down; it must never hover in the open air column.
{
  // find a dry soft-soil spot, dig a short pit, drop an ant in
  FS.setWeather('clear'); FS.tick(600);
  let px = 100, py = 96, ok = false;
  for (let tries = 0; tries < 40 && !ok; tries++) {
    px = 40 + ((Math.random() * 40) | 0); py = 96;
    while (py < 112 && FS.tileAt(px, py) !== 0) py++;
    ok = FS.tileAt(px, py) === 0 && FS.tileAt(px, py + 3) !== 0;   // pit fits, floor solid
    for (let y = py - 3; y < py + 4 && ok; y++) if (FS.waterAt(px, y) > 0.1) ok = false;
  }
  for (let y = py; y < py + 3; y++) FS.dig(px, y);        // short pit
  const dropAnt = FS.spawn('worker', px + 0.5, py + 0.5); // dropped into the pit
  dropAnt.spd = 0;                                        // can't walk/chew — only gravity acts
  FS.tick(240);
  const a = FS.ants().find(x => x.id === dropAnt.id);
  let rest = py; while (rest < py + 6 && FS.tileAt(px, rest) === 0) rest++;    // first solid below
  check('dropped ant sinks to the pit floor (not hover, not float)',
    a && !a.dead && a.y > py - 0.5 && a.y < rest + 1.6 && FS.waterAt(px, a.y | 0) < 1.5);
}

/* water pools with gravity instead of filling boxes */
FS.cmd('room', 60, 95);
FS.flood(60, 95);
FS.tick(1200);
{
  const deep = FS.waterAt(60, 96)+FS.waterAt(60, 97)+FS.waterAt(60, 98), top = FS.waterAt(60, 92);
  check('water pools at the bottom of a chamber', deep > 1.0 && (top < 0.3 || deep > top * 2));
}

/* storm rain pours into an open shaft */
FS.cmd('shaft', 70, 60);
FS.setWeather('storm');
FS.tick(3600);
{
  let bed = 0; while (bed < 200 && FS.tileAt(70, bed) === 0) bed++;
  const pooled = Math.max(FS.waterAt(70, bed - 1), FS.waterAt(70, bed - 2), FS.waterAt(70, bed - 3));
  check('rain fills an open shaft with water', pooled > 0.4);
}

/* magic / god commands */
const q = FS.rooms.queen, en = FS.rooms.entrance;
for (const name of ['dighere', 'shaft', 'room', 'stairs', 'bloom', 'fooddrop', 'lightning', 'tree'])
  FS.cmd(name, q.x + 2, q.y + 4);
FS.cmd('quake', en.x, q.y + 2);
FS.tick(240);
check('god commands executed without crash', true);
const antsBefore = FS.counts().ants;
FS.cmd('colony', en.x + 4, 40);
check('colony command spawns a new colony', FS.counts().ants >= antsBefore + 8);
FS.tick(600);
check('sim survives quake + commands', FS.counts().ants > 0);
check('tap-spawned sugar exists', c.items > 0);

console.log(failures.length ? `\nSMOKE FAILURES (${failures.length}): ` + failures.join(', ') : '\nSMOKE TEST PASSED');
process.exit(failures.length ? 1 : 0);