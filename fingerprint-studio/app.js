/* =========================================================================
   FP Studio — иконки отпечатка для OnePlus Nord CE5 / OxygenOS 16
   ========================================================================= */

/* ---------- 60 реальных пресетов Oxygen Customizer ---------- */
const PRESETS = [
  ["Спиральная галактика","неон кольцо космос синий"],
  ["Android (bugdroid)","андроид логотип зелёный"],
  ["Android 11","андроид версия"],
  ["Android 12","андроид версия зелёный"],
  ["Android 13","андроид версия зелёный"],
  ["Android 14","андроид версия оранжевый"],
  ["Android 15","андроид версия зелёный треугольник"],
  ["Android 16","андроид версия квадрат"],
  ["Неоновая шестерня","неон кольцо сегменты голубой"],
  ["Зелёная комета","дуга неон зелёный"],
  ["Пламя дракона","огонь красный дракон"],
  ["Радужная спираль","радуга полосы спираль"],
  ["Неоновый отпечаток","неон розовый фиолет отпечаток"],
  ["Радужные дуги","радуга дуги"],
  ["Классика серая","серый отпечаток классика"],
  ["Сине-фиолетовый неон","неон синий фиолет отпечаток"],
  ["Синий неон в круге","неон синий круг"],
  ["Золотой отпечаток","золото персик отпечаток"],
  ["Бирюзовый неон","бирюза неон зелёный"],
  ["Сине-серый отпечаток","синий серый отпечаток"],
  ["Красный плоский","красный плоский отпечаток"],
  ["XX","логотип xx белый круг"],
  ["Синий портал","сфера космос портал синий"],
  ["Радужное кольцо","кольцо радуга неон"],
  ["Точечное кольцо","кольцо точки бирюза"],
  ["Бирюзовая спираль","спираль бирюза"],
  ["Молния","разряд молния фиолет"],
  ["Губы","губы красный kiss"],
  ["Неоновый треугольник","треугольник неон розовый"],
  ["Пурпурное кольцо","кольцо неон пурпур"],
  ["Голубой треугольник","треугольник голубой неон"],
  ["Цифра 1","один красный кисть"],
  ["Жёлтая спираль в узоре","узор кольцо жёлтый"],
  ["Туманность","космос туманность ядро"],
  ["Геймпад","геймпад игра джойстик красный"],
  ["Иероглиф 家","иероглиф китайский радуга"],
  ["Venom","веном злодей язык"],
  ["Белая волна","белый минимализм волна"],
  ["Белая классика","белый отпечаток классика"],
  ["Кремовая классика","бежевый крем отпечаток"],
  ["Тонкая кремовая","бежевый тонкий отпечаток"],
  ["Оранжево-серый","оранжевый серый отпечаток"],
  ["Золотисто-коричневый","коричневый золото отпечаток"],
  ["Серо-бежевый","серый бежевый отпечаток"],
  ["Белый на чёрном","чёрный круг белый отпечаток"],
  ["Зелёно-голубой неон","неон зелёный голубой отпечаток"],
  ["Фиолетово-оранжевая спираль","фиолет оранжевый спираль"],
  ["Сине-оранжевая спираль","синий оранжевый спираль"],
  ["Белый орнамент","орнамент роза белый круг"],
  ["Зелёная волна","зелёный волна спираль"],
  ["Фиолетово-розовая волна","фиолет розовый волна"],
  ["Сине-фиолетовая волна","синий фиолет волна"],
  ["Пурпурная волна","пурпур розовый волна"],
  ["Синий неон в круге 2","неон синий круг отпечаток"],
  ["Бирюзовый в круге","бирюза круг отпечаток"],
  ["Голубой тонкий","голубой тонкий отпечаток"],
  ["Бирюзово-зелёный жирный","зелёный бирюза жирный"],
  ["Волнистый зелёный","зелёный волнистый отпечаток"],
  ["Фиолетовая галактика","космос фиолет галактика"],
  ["Синяя планета","космос планета сфера синий"]
];

const STOCK = [
  ["ring","Ring","Кольцо с подсветкой — фирменная для OOS 15/16"],
  ["ripple","Ripple","Волны расходятся от пальца"],
  ["stripe","Stripe","Светящиеся полосы"],
  ["cosmos","Cosmos","Звёзды по орбите"],
  ["energy","Energy","Лучи энергии"],
  ["fireworks","Fireworks","Фейерверк"],
  ["magic","Magic","Искры-блики"],
  ["wormhole","Wormhole","Туннель-червоточина"],
  ["none","Нет","Иконка без анимации"]
];

/* ---------- состояние ---------- */
const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];

const state = {
  src: "preset",
  preset: 0,
  glyph: "⚡",
  glyphColor: "#ffffff",
  glyphSize: 62,
  glyphRot: 0,
  glyphGlow: 18,
  ringWidth: 0,
  glyphY: 0,
  glyphBold: true,
  scale: 100,
  alpha: 100,
  posY: 0,
  dim: 0,
  anim: "pulse",
  wall: "oos16",
  fileImg: null,
  fileScale: 100,
  fileRot: 0
};

let favs = new Set();
try { favs = new Set(JSON.parse(localStorage.getItem("fpstudio.favs") || "[]")); } catch (e) {}

const imgCache = new Array(PRESETS.length).fill(null);
function presetImg(i) {
  if (!imgCache[i]) {
    const im = new Image();
    im.src = "assets/presets/fp-" + String(i).padStart(2, "0") + ".webp";
    im.onload = () => (imgCache[i]._ok = true);
    imgCache[i] = im;
  }
  return imgCache[i];
}

/* ---------- отрисовка ---------- */
const canvas = $("#iconCanvas");
const ctx = canvas.getContext("2d");

function drawScene(c, S, t) {
  c.clearRect(0, 0, S, S);
  const u = S / 512;

  let animScale = 1, animRot = 0, animAlpha = 1;
  if (t != null) {
    if (state.anim === "pulse") animScale = 1 + 0.055 * Math.sin(t * 3.1);
    else if (state.anim === "breathe") { animScale = 1 + 0.09 * Math.sin(t * 1.7); animAlpha = 0.78 + 0.22 * Math.sin(t * 1.7); }
    else if (state.anim === "spin") animRot = t * 0.7;
  }

  const alpha = (state.alpha / 100) * animAlpha;
  const sc = (state.scale / 100) * animScale;

  c.save();
  c.translate(S / 2, S / 2 + state.posY * u);
  c.rotate((animRot + ((state.src === "text" ? state.glyphRot : state.src === "file" ? state.fileRot : 0)) * Math.PI) / 180);
  c.scale(sc, sc);
  c.globalAlpha = alpha;

  /* подложка */
  if (state.dim > 0) {
    const g = c.createRadialGradient(0, 0, S * 0.1, 0, 0, S * 0.46);
    g.addColorStop(0, "rgba(0,0,0," + (state.dim / 100) * 0.85 + ")");
    g.addColorStop(1, "rgba(0,0,0,0)");
    c.fillStyle = g;
    c.beginPath(); c.arc(0, 0, S * 0.46, 0, Math.PI * 2); c.fill();
  }

  if (state.src === "preset") {
    const im = presetImg(state.preset);
    const d = S * 0.92;
    if (im && (im.complete || im.naturalWidth)) {
      c.imageSmoothingQuality = "high";
      c.drawImage(im, -d / 2, -d / 2, d, d);
    } else {
      c.strokeStyle = "rgba(255,255,255,.35)"; c.lineWidth = 3 * u;
      c.beginPath(); c.arc(0, 0, S * 0.3, 0, Math.PI * 2); c.stroke();
    }
  } else if (state.src === "text") {
    const yOff = state.glyphY * u;
    const col = state.glyphColor;
    if (state.ringWidth > 0) {
      c.save();
      c.shadowColor = col; c.shadowBlur = state.glyphGlow * 1.6 * u;
      c.strokeStyle = col; c.lineWidth = state.ringWidth * u;
      c.beginPath(); c.arc(0, yOff, S * 0.40, 0, Math.PI * 2); c.stroke();
      c.restore();
    }
    const base = S * 0.46 * (state.glyphSize / 62);
    const weight = state.glyphBold ? 800 : 500;
    const fam = '"Segoe UI Emoji","Apple Color Emoji","Noto Color Emoji",system-ui,sans-serif';
    let fs = base;
    c.font = weight + " " + fs + "px " + fam;
    const w = c.measureText(state.glyph || " ").width;
    if (w > S * 0.84) { fs = fs * (S * 0.84) / w; c.font = weight + " " + fs + "px " + fam; }
    c.save();
    c.textAlign = "center"; c.textBaseline = "middle";
    if (state.glyphGlow > 0) { c.shadowColor = col; c.shadowBlur = state.glyphGlow * 2 * u; }
    c.fillStyle = col;
    c.fillText(state.glyph || "?", 0, yOff + fs * 0.04);
    c.restore();
  } else if (state.src === "file" && state.fileImg) {
    const im = state.fileImg;
    const max = S * 0.92;
    const k = Math.min(max / im.width, max / im.height) * (state.fileScale / 100);
    const w = im.width * k, h = im.height * k;
    c.imageSmoothingQuality = "high";
    c.drawImage(im, -w / 2, -h / 2, w, h);
  } else {
    c.strokeStyle = "rgba(255,255,255,.25)"; c.lineWidth = 3 * u;
    c.beginPath(); c.arc(0, 0, S * 0.3, 0, Math.PI * 2); c.stroke();
  }

  c.restore();
}

/* ---------- анимация ---------- */
let raf = null, t0 = performance.now();
function loop(now) {
  const t = (now - t0) / 1000;
  drawScene(ctx, 512, state.anim === "none" ? null : t);
  raf = requestAnimationFrame(loop);
}
function kick() {
  if (state.anim !== "none" && !raf) { t0 = performance.now(); raf = requestAnimationFrame(loop); }
  if (state.anim === "none") { drawScene(ctx, 512, null); }
}
function redraw() { if (state.anim === "none") drawScene(ctx, 512, null); }

/* ---------- вкладки ---------- */
$$("#tabs .tab").forEach(b => b.addEventListener("click", () => {
  $$("#tabs .tab").forEach(x => x.classList.toggle("on", x === b));
  $$(".panel").forEach(p => p.classList.toggle("on", p.id === "tab-" + b.dataset.tab));
  window.scrollTo({ top: 0, behavior: "smooth" });
}));

/* ---------- источник ---------- */
$$("#srcSeg button").forEach(b => b.addEventListener("click", () => {
  state.src = b.dataset.src;
  $$("#srcSeg button").forEach(x => x.classList.toggle("on", x === b));
  ["preset", "text", "file"].forEach(s => $("#src-" + s).classList.toggle("hidden", s !== state.src));
  updateExportNote();
  kick();
}));

/* ---------- лента пресетов ---------- */
const strip = $("#presetStrip");
PRESETS.forEach((p, i) => {
  const b = document.createElement("button");
  b.innerHTML = '<img alt="" loading="lazy" src="assets/presets/fp-' + String(i).padStart(2, "0") + '.webp">';
  b.addEventListener("click", () => setPreset(i));
  strip.appendChild(b);
});

function setPreset(i, silent) {
  state.preset = i;
  state.src = "preset";
  $$("#srcSeg button").forEach(x => x.classList.toggle("on", x.dataset.src === "preset"));
  ["preset", "text", "file"].forEach(s => $("#src-" + s).classList.toggle("hidden", s !== "preset"));
  $$("#presetStrip button").forEach((b, k) => b.classList.toggle("on", k === i));
  const sc = strip.children[i];
  if (sc) sc.scrollIntoView({ block: "nearest", inline: "center", behavior: "smooth" });
  $("#presetName").textContent = "Пресет " + String(i + 1).padStart(2, "0") + " · " + PRESETS[i][0];
  $("#btnFav").textContent = favs.has(i) ? "★ Избранное" : "☆ Избранное";
  updateExportNote();
  if (!silent) toast("Пресет " + (i + 1) + " · " + PRESETS[i][0]);
  kick();
}

/* ---------- текст ---------- */
$("#glyphInput").addEventListener("input", e => { state.glyph = e.target.value; redraw(); });
$$("#glyphChips button").forEach(b => b.addEventListener("click", () => {
  state.glyph = b.textContent; $("#glyphInput").value = b.textContent; redraw();
}));
$("#glyphSize").addEventListener("input", e => { state.glyphSize = +e.target.value; redraw(); });
$("#glyphRot").addEventListener("input", e => { state.glyphRot = +e.target.value; redraw(); });
$("#glyphGlow").addEventListener("input", e => { state.glyphGlow = +e.target.value; redraw(); });
$("#ringWidth").addEventListener("input", e => { state.ringWidth = +e.target.value; redraw(); });
$("#glyphY").addEventListener("input", e => { state.glyphY = +e.target.value; redraw(); });
$("#glyphBold").addEventListener("change", e => { state.glyphBold = e.target.checked; redraw(); });
$$("#swatches .sw").forEach(b => b.addEventListener("click", () => {
  $$("#swatches .sw").forEach(x => x.classList.toggle("on", x === b));
  state.glyphColor = b.dataset.c; redraw();
}));
$("#glyphColor").addEventListener("input", e => {
  state.glyphColor = e.target.value;
  $$("#swatches .sw").forEach(x => x.classList.remove("on"));
  e.target.closest(".sw").classList.add("on");
  redraw();
});

/* ---------- файл ---------- */
$("#fileInput").addEventListener("change", e => {
  const f = e.target.files && e.target.files[0];
  if (!f) return;
  const r = new FileReader();
  r.onload = () => {
    const im = new Image();
    im.onload = () => { state.fileImg = im; kick(); toast("Картинка загружена"); };
    im.onerror = () => toast("Не удалось прочитать картинку");
    im.src = r.result;
  };
  r.readAsDataURL(f);
});
$("#fileScale").addEventListener("input", e => { state.fileScale = +e.target.value; redraw(); });
$("#fileRot").addEventListener("input", e => { state.fileRot = +e.target.value; redraw(); });
$("#btnClearFile").addEventListener("click", () => {
  state.fileImg = null; $("#fileInput").value = ""; redraw(); toast("Картинка убрана");
});

/* ---------- общие ---------- */
$("#scale").addEventListener("input", e => { state.scale = +e.target.value; redraw(); });
$("#alpha").addEventListener("input", e => { state.alpha = +e.target.value; redraw(); });
$("#posY").addEventListener("input", e => { state.posY = +e.target.value; redraw(); });
$("#dim").addEventListener("input", e => { state.dim = +e.target.value; redraw(); });
$("#anim").addEventListener("change", e => {
  state.anim = e.target.value;
  if (state.anim === "none" && raf) { cancelAnimationFrame(raf); raf = null; }
  kick();
});
$("#wallSel").addEventListener("change", e => { $("#phone").dataset.wall = e.target.value; });

/* ---------- избранное ---------- */
function saveFavs() { try { localStorage.setItem("fpstudio.favs", JSON.stringify([...favs])); } catch (e) {} }
$("#btnFav").addEventListener("click", () => {
  const i = state.src === "preset" ? state.preset : -1;
  if (i < 0) { toast("Избранное работает для пресетов"); return; }
  favs.has(i) ? favs.delete(i) : favs.add(i);
  saveFavs(); setPreset(i, true); renderCatalog();
  toast(favs.has(i) ? "Добавлено в избранное" : "Убрано из избранного");
});

/* ---------- разблокировка ---------- */
function playUnlock() {
  const s = $("#splash");
  s.classList.remove("go"); void s.offsetWidth; s.classList.add("go");
  $("#phone").style.transition = "filter .5s, transform .5s";
  $("#phone").style.filter = "brightness(1.6) blur(2px)";
  setTimeout(() => { $("#phone").style.filter = ""; }, 620);
}
$("#btnUnlock").addEventListener("click", playUnlock);
$("#sensorZone").addEventListener("click", playUnlock);
$("#phone").addEventListener("click", e => { if (e.target.closest(".sensor")) return; });

/* ---------- случайный ---------- */
$("#btnRandom").addEventListener("click", () => {
  const pick = Math.floor(Math.random() * 3);
  if (pick === 0) setPreset(Math.floor(Math.random() * PRESETS.length));
  else if (pick === 1) {
    const pool = ["⚡","✦","∞","☄","❤","☠","ॐ","ᛝ","Ψ","☾","⚑","✧","⌘","∆","☄","☯","✹","❂","⌬","⚛"];
    state.glyph = pool[Math.floor(Math.random() * pool.length)];
    $("#glyphInput").value = state.glyph;
    state.glyphColor = ["#ffffff","#6ee7ff","#ffd166","#ff5d8f","#a78bfa","#4ade80"][Math.floor(Math.random() * 6)];
    state.ringWidth = Math.random() > 0.5 ? 8 : 0;
    $("#ringWidth").value = state.ringWidth;
    state.src = "text";
    $$("#srcSeg button").forEach(x => x.classList.toggle("on", x.dataset.src === "text"));
    ["preset","text","file"].forEach(s => $("#src-" + s).classList.toggle("hidden", s !== "text"));
    kick();
  } else {
    state.src = "preset";
    const pal = ["#ffffff","#6ee7ff","#ffd166","#ff5d8f"];
    state.dim = Math.random() > 0.6 ? 35 : 0; $("#dim").value = state.dim;
    state.glyphColor = pal[Math.floor(Math.random() * pal.length)];
    setPreset(Math.floor(Math.random() * PRESETS.length));
  }
});

/* ---------- каталог ---------- */
let favOnly = false, q = "";
function renderCatalog() {
  const g = $("#catalogGrid"); g.innerHTML = "";
  PRESETS.forEach((p, i) => {
    if (favOnly && !favs.has(i)) return;
    if (q && !(p[0] + " " + p[1] + " " + i).toLowerCase().includes(q)) return;
    const cell = document.createElement("div");
    cell.className = "cell" + (state.src === "preset" && state.preset === i ? " sel" : "");
    cell.innerHTML =
      '<img loading="lazy" alt="" src="assets/presets/fp-' + String(i).padStart(2, "0") + '.webp">' +
      '<span class="nm">' + String(i + 1).padStart(2, "0") + " · " + p[0] + '</span>' +
      '<button class="fav' + (favs.has(i) ? " on" : "") + '" aria-label="в избранное">' + (favs.has(i) ? "★" : "☆") + '</button>';
    cell.addEventListener("click", () => { setPreset(i, true); switchTab("studio"); });
    cell.querySelector(".fav").addEventListener("click", e => {
      e.stopPropagation();
      favs.has(i) ? favs.delete(i) : favs.add(i);
      saveFavs(); renderCatalog();
    });
    g.appendChild(cell);
  });
  if (!g.children.length) g.innerHTML = '<p class="note">Ничего не найдено.</p>';
}
function switchTab(name) {
  const b = $$("#tabs .tab").find(x => x.dataset.tab === name);
  if (b) b.click();
}
$("#search").addEventListener("input", e => { q = e.target.value.trim().toLowerCase(); renderCatalog(); });
$("#btnFavFilter").addEventListener("click", e => {
  favOnly = !favOnly;
  e.target.textContent = favOnly ? "★ Все иконки" : "☆ Только избранное";
  renderCatalog();
});

/* ---------- штатные ---------- */
function stockFx(kind) {
  const ring = '<div class="dot"></div>';
  if (kind === "ring") return ring;
  if (kind === "none") return '<div class="dot" style="opacity:.35"></div>';
  if (kind === "ripple") return "<i></i><i style='animation-delay:-.7s'></i><i style='animation-delay:-1.4s'></i>" +
    '<div class="dot" style="opacity:.4"></div>';
  if (kind === "stripe") return "<i></i><i style='animation-delay:-.28s'></i><i style='animation-delay:-.56s'></i>";
  if (kind === "cosmos") {
    let h = "";
    for (let i = 0; i < 8; i++)
      h += "<i style='animation-delay:-" + (i * 0.75).toFixed(2) + "s;animation-duration:" + (4.5 + i * 0.45).toFixed(2) + "s'></i>";
    return h + '<div class="dot" style="opacity:.45"></div>';
  }
  if (kind === "energy") {
    let h = "";
    for (let i = 0; i < 8; i++)
      h += "<div class='ray' style='transform:rotate(" + (i * 45) + "deg)'><i style='animation-delay:-" + (i * 0.18).toFixed(2) + "s'></i></div>";
    return h + '<div class="dot" style="opacity:.5"></div>';
  }
  if (kind === "fireworks") {
    let h = ""; const n = 10;
    for (let i = 0; i < n; i++) {
      const a = (i / n) * Math.PI * 2;
      const x = Math.round(Math.cos(a) * 30), y = Math.round(Math.sin(a) * 30);
      h += "<i style='--dx:" + x + "px;--dy:" + y + "px;animation-delay:-" + (i * 0.08).toFixed(2) + "s'></i>";
    }
    return h + '<div class="dot" style="opacity:.4"></div>';
  }
  if (kind === "magic") {
    const ch = ["✦", "✧", "✶", "✷", "❋"];
    let h = "";
    for (let i = 0; i < 5; i++)
      h += "<i style='left:" + (14 + i * 18) + "%;top:" + (16 + ((i * 41) % 60)) + "%;animation-delay:-" + (i * 0.3).toFixed(2) + "s'>" + ch[i] + "</i>";
    return h + '<div class="dot" style="opacity:.4"></div>';
  }
  if (kind === "wormhole") return "<i></i><i style='animation-delay:-.8s'></i><i style='animation-delay:-1.6s'></i>";
  return ring;
}
const sg = $("#stockGrid");
STOCK.forEach(s => {
  const d = document.createElement("div");
  d.className = "stockcard";
  d.innerHTML = '<div class="fx" data-fx="' + s[0] + '">' + stockFx(s[0]) + '</div>' +
    '<div class="nm">' + s[1] + '</div><div class="sub">' + s[2] + '</div>';
  sg.appendChild(d);
});

/* ---------- экспорт ---------- */
function updateExportNote() {
  const n = $("#exportNote");
  if (!n) return;
  if (state.src === "preset")
    n.textContent = "Это готовый пресет №" + (state.preset + 1) + " из Oxygen Customizer — его не надо скачивать, он уже есть в модуле. PNG пригодится, если хочешь поставить его как «свою картинку».";
  else if (state.src === "text")
    n.textContent = "Символ: «" + state.glyph + "». Прозрачный PNG 512×512 — именно такой файл принимает Oxygen Customizer (Custom image). Эмодзи сохраняются в своих цветах.";
  else
    n.textContent = state.fileImg ? "Твоя картинка обрезана в квадрат 512×512 с прозрачным фоном — готова для Oxygen Customizer." : "Сначала выбери картинку.";
}
function renderExportCanvas() {
  const S = 512, c = document.createElement("canvas");
  c.width = c.height = S;
  const old = state.anim; state.anim = "none";
  drawScene(c.getContext("2d"), S, null);
  state.anim = old;
  return c;
}
function fileBaseName() {
  if (state.src === "preset") return "fpstudio-preset-" + String(state.preset + 1).padStart(2, "0");
  if (state.src === "file") return "fpstudio-custom";
  const g = (state.glyph || "icon").replace(/[^\p{L}\p{N}]+/gu, "-").replace(/^-+|-+$/g, "");
  return "fpstudio-" + (g || "icon");
}
function toBlob() {
  return new Promise(res => renderExportCanvas().toBlob(b => res(b), "image/png"));
}
async function doDownload() {
  const blob = await toBlob();
  const name = fileBaseName() + ".png";
  if (window.AndroidBridge && window.AndroidBridge.savePng) {
    const r = await renderExportCanvas().toDataURL("image/png");
    const ok = window.AndroidBridge.savePng(r, name);
    toast(ok === true || ok === "true" ? "Сохранено в Загрузки" : "Сохранено");
    return;
  }
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob); a.download = name;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 4000);
  toast("Скачано: " + name);
}
$("#btnDownload").addEventListener("click", doDownload);

/* кнопка «поставить» — только внутри APK */
if (window.AndroidBridge && window.AndroidBridge.openOxygenCustomizer) {
  $("#apkRow").classList.remove("hidden");
  $("#btnOpenOC").addEventListener("click", () => {
    const ok = window.AndroidBridge.openOxygenCustomizer();
    if (ok !== true && ok !== "true")
      toast("Oxygen Customizer не установлен — смотри вкладку «Установка»");
  });
}
async function doShare() {
  const blob = await toBlob();
  const name = fileBaseName() + ".png";
  const file = new File([blob], name, { type: "image/png" });
  if (window.AndroidBridge && window.AndroidBridge.sharePng) {
    const r = await renderExportCanvas().toDataURL("image/png");
    window.AndroidBridge.sharePng(r, name);
    return;
  }
  if (navigator.canShare && navigator.canShare({ files: [file] })) {
    try { await navigator.share({ files: [file], title: "FP Studio", text: "Иконка отпечатка" }); }
    catch (e) { /* отмена */ }
  } else {
    toast("Шаринг недоступен — скачиваю");
    doDownload();
  }
}
$("#btnShare").addEventListener("click", doShare);
$("#btnShareTop").addEventListener("click", doShare);

/* ---------- лайтбокс ---------- */
const lb = $("#lightbox");
$("#lbFav").addEventListener("click", () => {
  const i = +$("#lbImg").dataset.i;
  favs.has(i) ? favs.delete(i) : favs.add(i);
  saveFavs(); renderCatalog();
  $("#lbFav").textContent = favs.has(i) ? "★ В избранном" : "☆ В избранное";
});
$("#lbUse").addEventListener("click", () => {
  setPreset(+$("#lbImg").dataset.i, true);
  lb.classList.add("hidden");
  switchTab("studio");
});
lb.addEventListener("click", e => { if (e.target === lb) lb.classList.add("hidden"); });
document.addEventListener("keydown", e => { if (e.key === "Escape") lb.classList.add("hidden"); });
function openLightbox(i) {
  const im = $("#lbImg");
  im.src = "assets/presets/fp-" + String(i).padStart(2, "0") + ".webp";
  im.dataset.i = i;
  $("#lbName").textContent = String(i + 1).padStart(2, "0") + " · " + PRESETS[i][0];
  $("#lbFav").textContent = favs.has(i) ? "★ В избранном" : "☆ В избранное";
  lb.classList.remove("hidden");
}
/* долгий тап / двойной тап по превью в студии — увеличить */
let lastTap = 0;
$("#iconCanvas").addEventListener("click", () => {
  const now = Date.now();
  if (now - lastTap < 300 && state.src === "preset") openLightbox(state.preset);
  lastTap = now;
});

/* ---------- тост ---------- */
let toastTimer = null;
function toast(msg) {
  const t = $("#toast");
  t.textContent = msg; t.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add("hidden"), 1900);
}

/* ---------- часы ---------- */
function tick() {
  const d = new Date();
  const hh = String(d.getHours()).padStart(2, "0"), mm = String(d.getMinutes()).padStart(2, "0");
  $("#clockTime").textContent = hh + ":" + mm;
  $("#sbTime").textContent = hh + ":" + mm;
  const days = ["воскресенье","понедельник","вторник","среда","четверг","пятница","суббота"];
  const mon = ["января","февраля","марта","апреля","мая","июня","июля","августа","сентября","октября","ноября","декабря"];
  $("#clockDate").textContent = days[d.getDay()] + ", " + d.getDate() + " " + mon[d.getMonth()];
}
tick(); setInterval(tick, 15000);

/* ---------- старт ---------- */
presetImg(0);
setPreset(0, true);
renderCatalog();
kick();
window.addEventListener("load", () => { if (state.src === "preset") presetImg(state.preset); kick(); });
