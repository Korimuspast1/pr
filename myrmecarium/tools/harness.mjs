// Headless loader for the single-file game: runs its inline script inside jsdom and
// backs every <canvas> with a real 2D context from @napi-rs/canvas, so the simulation
// and the renderer can be exercised without a browser.
//
//   npm install      (jsdom + @napi-rs/canvas)
//   node smoke.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { JSDOM } from 'jsdom';
import { createCanvas } from '@napi-rs/canvas';

export const HERE = path.dirname(fileURLToPath(import.meta.url));
export const GAME_HTML = path.resolve(HERE, '../index.html');
export const OUT_DIR = process.env.MYRM_OUT || path.join(HERE, 'out');

const BASELINE = new Map();      // window -> the global names it had before the game script ran
export function implicitGlobals() {      // names the game script has added to the global object
  // The script is strict, so a browser refuses to run an assignment to a variable that was never
  // declared ("ReferenceError: x is not defined") and the game never starts. jsdom lets it through
  // and quietly creates a global, so every suite looks for those names when it is done.
  const out = new Set();
  for (const w of BASELINE.keys()) for (const n of Object.getOwnPropertyNames(w)) if (!BASELINE.get(w).has(n) && n !== '__game') out.add(n);
  return [...out];
}

export async function loadGame(htmlPath = GAME_HTML, { width = 360, height = 780, dpr = 3, query = '?test' } = {}) {
  const html = fs.readFileSync(htmlPath, 'utf8');
  const dom = new JSDOM(html, { url: 'https://localhost/' + query, runScripts: 'outside-only', pretendToBeVisual: true });
  const { window } = dom;
  Object.defineProperty(window, 'innerWidth', { value: width, configurable: true });
  Object.defineProperty(window, 'innerHeight', { value: height, configurable: true });
  Object.defineProperty(window, 'devicePixelRatio', { value: dpr, configurable: true });
  const ctxCache = new WeakMap(), ctxEl = new WeakMap();
  const sync = (el) => {
    const c = ctxCache.get(el);
    if (c && (c.width !== el.width || c.height !== el.height)) { c.width = el.width || 300; c.height = el.height || 150; }
    return c;
  };
  window.HTMLCanvasElement.prototype.getContext = function (type) {
    if (type !== '2d') return null;
    let c = ctxCache.get(this);
    if (!c) { c = createCanvas(300, 150); ctxCache.set(this, c); }
    sync(this);
    const ctx = c.getContext('2d');
    ctxEl.set(ctx, this);
    if (!ctx.__wrapped) {
      const origDraw = ctx.drawImage.bind(ctx);
      ctx.drawImage = (img, ...rest) => { sync(ctxEl.get(ctx)); const src = ctxCache.get(img); if (src) sync(img); return origDraw(src || img, ...rest); };
      for (const k of ['fillRect', 'strokeRect', 'clearRect', 'getImageData', 'putImageData', 'setTransform', 'fill', 'stroke']) {
        const f = ctx[k].bind(ctx);
        ctx[k] = (...rest) => { sync(ctxEl.get(ctx)); return f(...rest); };
      }
      ctx.__wrapped = true;
    }
    return ctx;
  };
  window.HTMLCanvasElement.prototype.toDataURL = function (...a) { const c = sync(this); return c ? c.toDataURL(...a) : ''; };
  const script = html.match(/<script>([\s\S]*)<\/script>/)[1];
  const errors = [];
  window.addEventListener('error', (e) => errors.push(String((e.error && e.error.stack) || e.message)));
  BASELINE.set(window, new Set(Object.getOwnPropertyNames(window)));
  const t0 = Date.now();
  window.eval(script);
  const game = window.__game;
  const canvas = window.document.getElementById('game').getContext('2d').canvas;
  return {
    window, game, errors, canvas, bootMs: Date.now() - t0,
    async shot(file, scale = 1) {
      game.render();
      let c = window.document.getElementById('game').getContext('2d').canvas;
      if (scale !== 1) { c = createCanvas(canvas.width * scale, canvas.height * scale); const g = c.getContext('2d'); g.imageSmoothingEnabled = false; g.drawImage(canvas, 0, 0, c.width, c.height); }
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, await c.encode('png'));
    },
  };
}

export function checker() {
  let failed = 0;
  const ok = (cond, msg) => { if (!cond) { failed++; console.log('FAIL', msg); } else console.log('ok  ', msg); return cond; };
  return { ok, done() {
    const extra = implicitGlobals();
    if (extra.length) { failed++; console.log('FAIL no undeclared variables (strict mode): the game script created the global(s) ' + extra.join(', ') + ', which a browser refuses to run'); }
    else console.log('ok   no undeclared variables (strict mode)');
    console.log(failed ? `${failed} CHECK(S) FAILED` : 'ALL CHECKS PASSED');
    process.exit(failed ? 1 : 0);
  } };
}
