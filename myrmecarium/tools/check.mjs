// Static checks on the single-file game: it must be self-contained (no external
// scripts, styles, fonts or images), its inline script must parse, and every name the
// script uses must be declared: the script is strict, so a name that is never declared
// is a ReferenceError in the browser and the game never starts.
import fs from 'node:fs';
import vm from 'node:vm';
import * as espree from 'espree';
import * as eslintScope from 'eslint-scope';
import globals from 'globals';
import { GAME_HTML, checker } from './harness.mjs';

const { ok, done } = checker();
const html = fs.readFileSync(GAME_HTML, 'utf8');

ok(/^<!DOCTYPE html>/i.test(html.trim()), 'starts with an HTML5 doctype');
ok((html.match(/<script\b/gi) || []).length === 1 && !/<script[^>]+src=/i.test(html), 'exactly one inline script, no external script');
ok(!/<link\b/i.test(html), 'no external stylesheets / preloads');
ok(!/<img[^>]+src=["'](?!data:)/i.test(html), 'no external images');
const urls = [...html.matchAll(/(?:src|href)\s*=\s*["'](https?:)?\/\/[^"']+/gi)].map((m) => m[0]);
ok(urls.length === 0, 'no remote src/href references' + (urls.length ? ': ' + urls.join(', ') : ''));
ok(!/@import|url\(\s*["']?https?:/i.test(html), 'no remote CSS imports');
ok(!/\bfetch\s*\(|XMLHttpRequest|importScripts/.test(html), 'no network calls in the script');

const m = html.match(/<script>([\s\S]*)<\/script>/);
ok(!!m, 'inline script found');
try {
  new vm.Script(m[1], { filename: 'index.html<script>' });
  ok(true, 'inline script parses (' + m[1].length + ' chars)');
} catch (err) {
  ok(false, 'inline script parses: ' + err.message);
}
{
  const ast = espree.parse(m[1], { ecmaVersion: 'latest', sourceType: 'script', loc: true, range: true });
  const scopes = eslintScope.analyze(ast, { ecmaVersion: 'latest', sourceType: 'script', nodejsScope: false, impliedStrict: false, ignoreEval: true, optimistic: false, directive: false });
  const known = new Set([...Object.keys(globals.browser), ...Object.keys(globals.es2024)]);
  const undeclared = scopes.globalScope.through.filter((r) => !r.resolved && !known.has(r.identifier.name)).map((r) => r.identifier.name + ' (line ' + r.identifier.loc.start.line + ')');
  ok(undeclared.length === 0, 'every name the script uses is declared' + (undeclared.length ? ': undeclared ' + [...new Set(undeclared)].join(', ') : ' (browser and language globals only)'));
}
ok(/name="viewport"[^>]*width=device-width/.test(html), 'mobile viewport meta tag');
console.log('file size', (html.length / 1024).toFixed(1), 'KiB');
done();
