// Boots the game headlessly, renders frames and runs a short simulation.
import path from 'node:path';
import { loadGame, checker, OUT_DIR } from './harness.mjs';

const { ok, done } = checker();
const { game, errors, canvas, bootMs, shot } = await loadGame(undefined, { query: '?test&seed=12345' });
const C = game.colonies[0];
console.log('boot ms', bootMs, 'canvas', canvas.width + 'x' + canvas.height);
ok(game && typeof game.step === 'function', 'game exposes its test hook');
ok(canvas.width === 1080 && canvas.height === 2340, 'canvas matches a 9:16 phone at 3x (' + canvas.width + 'x' + canvas.height + ')');
ok(C.pop >= 15 && C.nW > 0 && C.nS > 0 && !!C.queen, `colony starts with a queen, workers and soldiers (pop ${C.pop})`);
ok(game.chambers.length >= 3, 'queen, storage and nursery chambers exist (' + game.chambers.length + ')');
ok(game.trees.length > 0 && game.bushes.length > 0, 'surface foliage generated');
await shot(path.join(OUT_DIR, '01-start.png'));

const t0 = Date.now();
game.step(600);
const ms = Date.now() - t0;
console.log('600 ticks in', ms, 'ms');
ok(errors.length === 0, 'no runtime errors: ' + errors.join(' | '));
ok(game.tick === 600 && C.pop > 0, 'simulation advanced to tick ' + game.tick + ', pop ' + C.pop);
ok(game.ants.every((a) => Number.isFinite(a.x) && Number.isFinite(a.y) && game.walk[a.cell]), 'every ant stands on a walkable cell');
await shot(path.join(OUT_DIR, '02-after600.png'));
done();
