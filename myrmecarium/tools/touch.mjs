// Simulates the touch / pointer path and the DOM toolbar: one-finger pan, two-finger
// pinch zoom, drag-to-dig, tap-to-inspect and the tool / sub-tool buttons.
import { loadGame, checker } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, canvas, window } = await loadGame(undefined, { query: '?test&seed=12345' });
const { TW } = game.constants, C = game.colonies[0];
const doc = window.document, dpr = canvas.width / window.innerWidth, surface = doc.getElementById('game');
game.step(120);

const fire = (type, id, x, y) => {
  const ev = new window.MouseEvent(type, { bubbles: true, cancelable: true, clientX: x, clientY: y, button: 0 });
  Object.defineProperty(ev, 'pointerId', { value: id });
  surface.dispatchEvent(ev);
};
const client = (wx, wy) => [((wx * 4 - game.cam.x) * game.cam.S) / dpr, ((wy * 4 - game.cam.y) * game.cam.S) / dpr];

// toolbar
const bar = [...doc.getElementById('bar').querySelectorAll('button')];
ok(bar.length === 8 && bar.map((b) => b.dataset.tool).join(',') === 'pan,dig,fill,spawn,beacon,power,weather,inspect' && bar[0].classList.contains('on') && bar.map((b) => b.textContent.trim()).join(' ') === 'ОБЗОР РЫТЬ ЗАСЫП ЗАСЕЛ ПРИКАЗ СИЛА МИР ИНФО', 'bottom toolbar shows the 8 tools in Russian, ОБЗОР active');
ok(doc.getElementById('sub').classList.contains('hide'), 'no sub-toolbar for PAN');
bar[1].click();
ok(bar[1].classList.contains('on') && !bar[0].classList.contains('on') && !doc.getElementById('sub').classList.contains('hide'), 'tapping DIG activates it and opens its options');
const subs = [...doc.getElementById('sub').querySelectorAll('button')];
ok(subs.length === 3 && subs.map((b) => b.textContent.trim()).join('/') === 'МАЛО/СРЕДНЕ/КРУПНО' && subs[1].classList.contains('on'), 'dig options: МАЛО / СРЕДНЕ / КРУПНО, СРЕДНЕ preselected');
subs[2].click();
const subs2 = [...doc.getElementById('sub').querySelectorAll('button')];
ok(subs2[2].classList.contains('on') && !subs2[1].classList.contains('on'), 'tapping an option selects it');
bar[5].click();
const power = [...doc.getElementById('sub').querySelectorAll('button')].map((b) => b.textContent.trim());
ok(['МОЛНИЯ', 'МЕТЕОР', 'ТОЛЧОК', 'ТОРНАДО', 'ГРОЗА', 'ВЕТЕР', 'ОГОНЬ', 'ЛАВА', 'ВУЛКАН', 'МОРОЗ', 'ДОЖДЬ', 'ПИР', 'ДЕРЕВО', 'КУСТ', 'ЦВЕТОК', 'КЛОН', 'ГИГАНТ', 'ИСЦЕЛЕНИЕ', 'СТЕРЕТЬ', 'ДЕНЬ/НОЧЬ'].every((l) => power.includes(l)) && power.length === 20 && power[0] === 'МОЛНИЯ' && doc.getElementById('sub').querySelector('button').classList.contains('on'),
  `POWER options: ${power.length} powers with icons`);
ok([...doc.getElementById('sub').querySelectorAll('button')].every((b) => b.querySelector('img') && /^data:image\/png;base64,/.test(b.querySelector('img').src)), 'every power button has its own icon');
bar[6].click();
const world = [...doc.getElementById('sub').querySelectorAll('button')].map((b) => b.textContent.trim());
ok(world.includes('ДОЖДЬ') && world.includes('СОЛНЕЧНО') && world.includes('5X') && world.includes('ОЧИСТИТЬ') && world.includes('НОВЫЙ МИР') && world.includes('СОБЫТИЯ'), 'WORLD options: weather, speed, events, clear, regenerate');
ok(['РАССВЕТ', 'ПОЛДЕНЬ', 'ЗАКАТ', 'НОЧЬ'].every((l) => world.includes(l)), 'WORLD options: time of day');
bar[7].click();
ok(doc.getElementById('sub').classList.contains('hide'), 'INSPECT has no sub-toolbar');
const dusk = world.indexOf('ЗАКАТ');
bar[6].click();
[...doc.getElementById('sub').querySelectorAll('button')][dusk].click();
ok(Math.abs(game.dayT - 0.73) < 1e-9, 'ЗАКАТ sets the time of day');
bar[0].click();
const snd = doc.getElementById('b-snd'), store = (k) => { try { return window.localStorage.getItem(k); } catch (err) { return null; } };
ok(!!snd && /^data:image\/png;base64,/.test(snd.querySelector('img').src) && !snd.classList.contains('off'), 'speaker button sits in the corner with its own icon, sound on');
snd.click();
ok(snd.classList.contains('off') && game.muted === true && store('myrmecarium.mute') === '1' && snd.getAttribute('aria-label') === 'Звук выключен', 'tapping the speaker mutes the game and remembers it');
snd.click();
ok(!snd.classList.contains('off') && game.muted === false && store('myrmecarium.mute') === '0', 'tapping it again turns the sound back on');
doc.getElementById('b-eye').click();
ok(game.showPhero === true && doc.getElementById('b-eye').classList.contains('on'), 'eye button toggles the pheromone overlay');
doc.getElementById('b-eye').click();
doc.getElementById('b-pause').click();
ok(doc.getElementById('b-pause').classList.contains('on'), 'pause button toggles');
doc.getElementById('b-pause').click();
doc.getElementById('b-help').click();
ok(!doc.getElementById('help').classList.contains('hide'), 'help button reopens the help card');
doc.getElementById('b-ok').click();
ok(doc.getElementById('help').classList.contains('hide'), 'START closes the help card');

// one finger = camera drag
game.centerOnNest();
game.render();
const cam0 = { x: game.cam.x, y: game.cam.y, S: game.cam.S };
fire('pointerdown', 1, 180, 400);
fire('pointermove', 1, 140, 380);
fire('pointermove', 1, 120, 360);
fire('pointerup', 1, 120, 360);
const ex = (60 * dpr) / cam0.S, ey = (40 * dpr) / cam0.S;      // the world follows the finger
ok(Math.abs(game.cam.x - cam0.x - ex) < 0.01 && Math.abs(game.cam.y - cam0.y - ey) < 0.01 && game.cam.S === cam0.S, `one-finger drag pans the camera (${(game.cam.x - cam0.x).toFixed(1)}, ${(game.cam.y - cam0.y).toFixed(1)})`);

// two fingers = pinch zoom (and no tool action)
game.pickTool('dig');
const S0 = game.cam.S;
const air0 = Array.from(game.tile).reduce((n, v) => n + (v ? 0 : 1), 0);
fire('pointerdown', 1, 120, 390);
fire('pointerdown', 2, 240, 390);
fire('pointermove', 1, 60, 390);
fire('pointermove', 2, 300, 390);
const S1 = game.cam.S;
fire('pointerup', 2, 300, 390);
fire('pointerup', 1, 60, 390);
const air1 = Array.from(game.tile).reduce((n, v) => n + (v ? 0 : 1), 0);
ok(S1 > S0 * 1.5, `two-finger pinch zooms in (x${S0.toFixed(2)} -> x${S1.toFixed(2)})`);
ok(air1 === air0, 'pinching never triggers the active tool');

// a plain tap with DIG still digs
game.centerOnNest(); game.render();
const [tx, ty] = client((C.entrance % TW) + 16.5, ((C.entrance / TW) | 0) + 9.5);
const airBefore = Array.from(game.tile).reduce((n, v) => n + (v ? 0 : 1), 0);
fire('pointerdown', 1, tx, ty);
fire('pointerup', 1, tx + 1, ty);
const airAfter = Array.from(game.tile).reduce((n, v) => n + (v ? 0 : 1), 0);
ok(airAfter > airBefore, `a tap with DIG digs (${airAfter - airBefore} cells)`);
game.centerOnNest(); game.render();
game.cam.S = S0; game.render();

// one finger with DIG = tunnel along the drag
game.pickTool('dig'); game.pickSub('d2');
const [sx, sy] = client((C.entrance % TW) - 14.5, ((C.entrance / TW) | 0) + 8.5);
fire('pointerdown', 1, sx, sy);
for (let k = 1; k <= 12; k++) fire('pointermove', 1, sx + k * 3, sy);
fire('pointerup', 1, sx + 36, sy);
const wx = (camX) => (camX * dpr) / game.cam.S + game.cam.x;
let dug = 0, solid = 0;
for (let k = 0; k <= 12; k++) { const t = game.tile[((wx(sx + k * 3) / 4) | 0) + (((sy * dpr) / game.cam.S + game.cam.y) / 4 | 0) * TW]; if (t === 0) dug++; else solid++; }
ok(dug >= 12 && solid === 0, `dragging with DIG carves a tunnel (${dug}/13 cells open)`);
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

// tap with PAN = inspect the ant under the finger
game.pickTool('pan');
game.step(30);
const ant = game.ants.find((a) => a.col === 0 && a.role === 0 && !a.dead);
const [ax, ay] = client(ant.x, ant.y);
fire('pointerdown', 3, ax, ay);
fire('pointerup', 3, ax, ay);
ok(game.selected === ant && !doc.getElementById('inspect').classList.contains('hide'), 'tapping an ant with PAN opens the inspector');
doc.getElementById('in-close').click();
ok(game.selected === null && doc.getElementById('inspect').classList.contains('hide'), 'inspector close button works');
done();
