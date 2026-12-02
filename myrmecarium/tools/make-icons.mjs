#!/usr/bin/env node
// Generates the Android launcher icons for the Myrmecarium WebView wrapper.
// Dependency-free: writes PNG files with node:zlib.
//
//   node myrmecarium/tools/make-icons.mjs
//
// Output: myrmecarium/android/app/src/main/res/mipmap-*/ic_launcher.png
//         myrmecarium/android/app/src/main/res/mipmap-*/ic_launcher_foreground.png
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const RES = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../android/app/src/main/res');

/* ---------- tiny PNG encoder ---------- */
const CRC = new Uint32Array(256);
for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; CRC[n] = c >>> 0; }
function crc32(buf) { let c = 0xffffffff; for (let i = 0; i < buf.length; i++) c = CRC[(c ^ buf[i]) & 255] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
function encodePng(w, h, rgba) {
  const stride = w * 4 + 1, raw = Buffer.alloc(stride * h);
  for (let y = 0; y < h; y++) Buffer.from(rgba.buffer, y * w * 4, w * 4).copy(raw, y * stride + 1);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}

/* ---------- pixel art ---------- */
const hex = (h) => [(h >> 16) & 255, (h >> 8) & 255, h & 255];
const SOIL = [0x6e4a2c, 0x7a5433, 0x63412a, 0x5a3a25];
const BACK = [0x3a281c, 0x432e20, 0x33231a, 0x2c1e15];
const GRASS = [0x3f8f3a, 0x4fa544, 0x357d33];
const EDGE = 0x6b4a2e, FLOOR = 0x4c3524;
// soldier ant, same sprite as the game (16 x 9)
const ANT = ['.........k.k..', '........k.k...', '..AAak..hhhh..', '.aaaatthhhhhk.', '.aaaatthhhhhkk', '.aaaatthhhhhk.', '..aaak.k.k.k..', '....k.k..k..k.', '...k..k..k...k'];
const PAL = { a: 0xc8691f, t: 0x9c4a16, h: 0xe58f33, k: 0x6e3410, A: 0xf6b45c };

function makeCanvas(w, h) {
  const px = new Uint8Array(w * h * 4);
  const set = (x, y, c, a = 255) => { if (x < 0 || y < 0 || x >= w || y >= h) return; const i = (x + y * w) * 4; px[i] = c[0]; px[i + 1] = c[1]; px[i + 2] = c[2]; px[i + 3] = a; };
  const rect = (x0, y0, x1, y1, c, a) => { for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) set(x, y, c, a); };
  const noise = (x, y) => { let n = (x * 374761393 + y * 668265263) >>> 0; n = ((n ^ (n >>> 13)) * 1274126177) >>> 0; return (n ^ (n >>> 16)) >>> 0; };
  const ant = (cx, cy, sc) => {
    const ox = Math.round(cx - (ANT[0].length * sc) / 2), oy = Math.round(cy - (ANT.length * sc) / 2);
    for (let y = 0; y < ANT.length; y++) for (let x = 0; x < ANT[y].length; x++) { const ch = ANT[y][x]; if (ch !== '.') rect(ox + x * sc, oy + y * sc, ox + (x + 1) * sc, oy + (y + 1) * sc, hex(PAL[ch])); }
  };
  return { w, h, px, set, rect, noise, ant };
}

// legacy square icon: a cross-section of soil with the ant walking through its gallery
function legacyIcon(size) {
  const c = makeCanvas(size, size);
  const u = size / 48;                                   // 48 px design grid
  const border = Math.max(1, Math.round(2 * u));
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    const edge = x < border || y < border || x >= size - border || y >= size - border;
    c.set(x, y, hex(edge ? EDGE : SOIL[c.noise(x, y) & 3]));
  }
  const top = Math.round(size * 0.27), bot = Math.round(size * 0.74);
  for (let y = top; y < bot; y++) for (let x = border; x < size - border; x++) c.set(x, y, hex(BACK[c.noise(x, y) & 3]));
  for (let x = border; x < size - border; x++) { c.set(x, top, hex(0x24170f)); c.set(x, bot - 1, hex(FLOOR)); }
  for (let x = border; x < size - border; x++) if (c.noise(x, 7) % 3) c.set(x, top - 1, hex(GRASS[c.noise(x, 9) % 3]));
  c.ant(size / 2, (top + bot) / 2 + Math.round(u), Math.max(1, Math.floor((size * 0.6) / ANT[0].length)));
  return encodePng(size, size, c.px);
}

// adaptive foreground: transparent, the ant sits inside the 66 % safe zone
function foregroundIcon(size) {
  const c = makeCanvas(size, size);
  const sc = Math.max(1, Math.floor((size * 0.5) / ANT[0].length));
  const cy = size / 2 + Math.round(size * 0.02);
  c.ant(size / 2, cy, sc);
  const floorY = Math.round(cy + (ANT.length * sc) / 2) + Math.round(size * 0.03);
  for (let x = Math.round(size * 0.2); x < Math.round(size * 0.8); x++) { const a = 255; c.set(x, floorY, hex(FLOOR), a); if (c.noise(x, 3) % 4 === 0) c.set(x, floorY + 1, hex(0x3a281c), a); }
  return encodePng(size, size, c.px);
}

const DENSITIES = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };
let count = 0;
for (const [name, k] of Object.entries(DENSITIES)) {
  const dir = path.join(RES, 'mipmap-' + name);
  fs.mkdirSync(dir, { recursive: true });
  const legacy = Math.round(48 * k), fg = Math.round(108 * k);
  fs.writeFileSync(path.join(dir, 'ic_launcher.png'), legacyIcon(legacy));
  fs.writeFileSync(path.join(dir, 'ic_launcher_foreground.png'), foregroundIcon(fg));
  count += 2;
  console.log(`mipmap-${name}: ic_launcher.png ${legacy}x${legacy}, ic_launcher_foreground.png ${fg}x${fg}`);
}
const any = path.join(RES, 'mipmap-anydpi-v26');
fs.mkdirSync(any, { recursive: true });
fs.writeFileSync(path.join(any, 'ic_launcher.xml'),
  '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@color/ic_launcher_background" />\n    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n</adaptive-icon>\n');
console.log('wrote', count + 1, 'files under', RES);
