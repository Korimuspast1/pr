// The sound engine: nothing is loaded, every sound is synthesised with WebAudio. A fake
// AudioContext stands in for the browser's, so the suite can count what the game plays.
import { loadGame, checker } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, window } = await loadGame(undefined, { query: '?test&seed=12345' });
const doc = window.document, bar = [...doc.getElementById('bar').querySelectorAll('button')], snd = doc.getElementById('b-snd');
const made = { ctx: 0, osc: 0, noise: 0, started: 0, loop: 0, targets: [] };
const param = () => ({ value: 0, setValueAtTime() {}, exponentialRampToValueAtTime() {}, setTargetAtTime(v) { made.targets.push(v); } });
class FakeAudioContext {
  constructor() { made.ctx++; this.state = 'running'; this.sampleRate = 8000; this.currentTime = 0; this.destination = {}; }
  resume() { this.state = 'running'; }
  suspend() { this.state = 'suspended'; }
  createGain() { return { gain: param(), connect() {} }; }
  createOscillator() { made.osc++; return { type: '', frequency: param(), connect() {}, start() { made.started++; }, stop() {} }; }
  createBufferSource() { made.noise++; return { buffer: null, loop: false, connect() {}, start() { made.started++; if (this.loop && !this.counted) { this.counted = true; made.loop++; } }, stop() {} }; }
  createBiquadFilter() { return { type: '', frequency: param(), Q: param(), connect() {} }; }
  createBuffer(ch, len) { const d = new Float32Array(len); return { getChannelData() { return d; } }; }
}
Object.defineProperty(window, 'AudioContext', { value: FakeAudioContext, configurable: true });      // (not a plain assignment: the suite watches for new globals)
const C = game.colonies[0], ex = C.entrance % game.constants.TW, ey = (C.entrance / game.constants.TW) | 0;
const nodes = () => made.osc + made.noise;

// ---- nothing plays before the first touch (browsers would refuse it anyway) -----------------------------
game.step(300); game.quake(ex, ey); game.explode(ex, ey + 3, 2, false);
ok(made.ctx === 0 && nodes() === 0, 'the game is silent until the player touches the screen');

// ---- a tap starts the audio and the buttons click -----------------------------------------------------------
bar[1].click();
ok(made.ctx === 1 && made.osc >= 1 && game.audioState === 'running', `the first tap starts the audio and the tool button clicks (${made.ctx} context, ${made.osc} oscillators)`);
ok(made.loop === 2, 'the rain and cricket loops are ready but silent');

// ---- the world makes noise --------------------------------------------------------------------------------------
let n0 = nodes();
game.explode(ex, ey + 4, 2, false);
ok(nodes() > n0, 'an explosion rumbles');
n0 = nodes();
game.quake(ex, ey);
ok(nodes() > n0, 'an earthquake rumbles');
n0 = nodes();
game.spawnAnt(game.roles.WORKER, 0, ex + 0.5, ey + 0.5);
ok(nodes() > n0, 'spawning an ant pops');
n0 = nodes();
game.startStorm(5); game.toggleDayNight();
ok(nodes() >= n0 + 2, 'a storm howls and the day / night switch chimes');
await new Promise((r) => setTimeout(r, 150));      // let the last dig sound age out of the thinning window
n0 = nodes();
for (let k = 0; k < 40; k++) game.sfx('dig');
ok(nodes() - n0 === 1, `a burst of identical sounds is thinned to one (${nodes() - n0} of 40 played)`);
n0 = nodes();
game.sfx('no-such-sound');
ok(nodes() === n0 && errors.length === 0, 'an unknown sound name is ignored');

// ---- the speaker button mutes and unmutes ------------------------------------------------------------------------
n0 = nodes();
snd.click();
ok(game.muted === true && game.audioState === 'suspended' && snd.classList.contains('off'), 'the speaker button mutes the game');
game.explode(ex, ey + 4, 2, false); game.quake(ex, ey); game.sfx('thunder');
ok(nodes() === n0, 'nothing plays while it is muted');
snd.click();
ok(game.muted === false && game.audioState === 'running' && !snd.classList.contains('off'), 'the speaker button brings the sound back');
n0 = nodes();
game.sfx('thunder');
ok(nodes() > n0, 'and the world is audible again');

// ---- ambience: rain while it rains, crickets at night -----------------------------------------------------------------
game.setWeather('rain', true);
game.step(900);
game.ambience();
let last2 = made.targets.slice(-2);
ok(last2[0] > 0.05 && last2[1] === 0, `rain is heard while it rains, crickets are quiet by day (rain ${last2[0].toFixed(2)}, crickets ${last2[1]})`);
game.setWeather('sunny', true);
game.dayT = 0.5;      // noon
game.step(900);
game.ambience();
last2 = made.targets.slice(-2);
ok(last2[0] < 0.01 && last2[1] === 0, `the rain fades when the sky clears (rain ${last2[0].toFixed(3)}, crickets ${last2[1]})`);
game.dayT = 0.9;      // night
game.step(2);
game.ambience();
ok(made.targets.slice(-1)[0] > 0, 'crickets start when night falls');
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));

delete window.AudioContext;      // (the stand-in must not look like a global the game leaked)
done();
