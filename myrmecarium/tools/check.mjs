// Static checks on the single-file game: it must be self-contained (no external
// scripts, styles, fonts or images) and its inline script must parse.
import fs from 'node:fs';
import vm from 'node:vm';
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
ok(/name="viewport"[^>]*width=device-width/.test(html), 'mobile viewport meta tag');
console.log('file size', (html.length / 1024).toFixed(1), 'KiB');
done();
