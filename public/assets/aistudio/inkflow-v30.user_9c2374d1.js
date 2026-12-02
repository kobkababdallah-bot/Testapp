// ==UserScript==
// @name         InkFlow
// @namespace    https://inkflow.local/
// @version      4.1.1
// @description  Zero-lag S Pen & stylus web annotation with native finger scrolling for Microsoft Edge on Android tablets.
// @author       InkFlow
// @match        *://*/*
// @match        file:///*
// @noframes
// @run-at       document-end
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_deleteValue
// @grant        GM_registerMenuCommand
// ==/UserScript==
(() => {
'use strict';
if (window.__INKFLOW_LOADED__) return;
window.__INKFLOW_LOADED__ = true;
const PREFS_KEY = 'inkflow_prefs_v1';
const PAGE_KEY_PREFIX = 'inkflow_page_v1_';
const TILE_SIZE = 512;
const CHUNK_SIZE = 32;
const MIN_CANVAS_SCALE = 0.35;
const MAX_CANVAS_SCALE = 5.0;
const TWO_PI = Math.PI * 2;
const COLOR_SLOT_COUNT = 4;
const DEFAULT_UPPER_ORDER = ['pen', 'highlighter', 'eraser', 'size', 'colors'];
const DEFAULT_LOWER_ORDER = ['undo', 'redo', 'clearAll', 'settings', 'collapseAll', 'power'];
const ALL_TOOLBAR_IDS = DEFAULT_UPPER_ORDER.concat(DEFAULT_LOWER_ORDER);
const DEFAULT_RADIAL_ORDER = ['color0', 'color1', 'color2', 'color3', 'clearAll'];
const PEN_STYLE_DEFS = [
{ id: 'fountain', label: 'Fountain', code: 0, desc: 'Expressive metal nib with calligraphic pressure' },
{ id: 'ballpoint', label: 'Ballpoint', code: 1, desc: 'Crisp everyday pen with steady controlled flow' },
{ id: 'monoline', label: 'Monoline', code: 2, desc: 'Uniform technical width for diagrams & math' },
{ id: 'calligraphy', label: 'Calligraphy', code: 3, desc: 'Angled flat chisel nib: bold downs, crisp ups' },
{ id: 'brush', label: 'Brush', code: 4, desc: 'Elastic soft tip with pointed whip tapers' },
{ id: 'pencil', label: 'Pencil', code: 5, desc: 'Textured graphite grain with S Pen tilt shading' },
];
const VALID_PEN_STYLES = new Set(PEN_STYLE_DEFS.map((p) => p.id));
const PEN_STYLE_TO_CODE = Object.fromEntries(PEN_STYLE_DEFS.map((p) => [p.id, p.code]));
const CODE_TO_PEN_STYLE = Object.fromEntries(PEN_STYLE_DEFS.map((p) => [p.code, p.id]));
const DEFAULT_PREFS = {
enabled: true,
stylusOnly: true,
autoSave: true,
hapticsEnabled: true,
activeTool: 'pen',
lastWritingTool: 'pen',
penStyle: 'fountain',
penSize: 1.8,
maxPressureSize: 14.0,
zoomAdaptiveSize: true,
pressureEnabled: true,
pressureSensitivity: 80,
pressureGrowth: 50,
pressureFloor: 3,
calligraphyAngle: -38,
pencilTiltShading: true,
pencilGrain: 65,
smoothing: 14,
highlighterSize: 22,
highlighterOpacity: 36,
eraserMode: 'stroke',
eraserSize: 20,
holdToEraseEnabled: true,
holdToEraseMs: 700,
holdTremorPx: 8.5,
hoverRingHideMs: 120,
scribbleToEraseEnabled: true,
scribbleMinReversals: 3,
scribbleEraseMode: 'stroke',
threeFingerCanvasScroll: true,
twoFingerZoom: true,
canvasScrollSpeed: 100,
penColors: [
{ hex: '#1A1A1F', alpha: 1.0 },
{ hex: '#1D4ED8', alpha: 1.0 },
{ hex: '#DC2626', alpha: 1.0 },
{ hex: '#16A34A', alpha: 1.0 },
],
penColorIndex: 0,
highlighterColors: [
{ hex: '#FACC15', alpha: 1.0 },
{ hex: '#4ADE80', alpha: 1.0 },
{ hex: '#F472B6', alpha: 1.0 },
{ hex: '#60A5FA', alpha: 1.0 },
],
highlighterColorIndex: 0,
colorTab: 'grid',
colorFormat: 'hex',
toolbarOrientation: 'vertical',
toolbarXRatio: 1.0,
toolbarYRatio: 0.24,
lowerCollapsed: false,
allCollapsed: false,
autoCollapseEnabled: true,
autoCollapseMs: 5000,
radialHoverHideMs: 420,
radialRadiusPx: 82,
edgeTabTransparency: 15,
dragHoldMs: 280,
toolbarOpacity: 90,
stylusPrediction: true,
maxDpr: 2.0,
maxHistory: 60,
autoSaveDebounceMs: 1200,
upperOrder: DEFAULT_UPPER_ORDER.slice(),
lowerOrder: DEFAULT_LOWER_ORDER.slice(),
radialOrder: DEFAULT_RADIAL_ORDER.slice(),
};
const GRID_SWATCHES = [
'#111114', '#374151', '#6B7280', '#9CA3AF', '#D1D5DB', '#FFFFFF',
'#991B1B', '#DC2626', '#EF4444', '#F97316', '#F59E0B', '#FACC15',
'#166534', '#16A34A', '#22C55E', '#4ADE80', '#14B8A6', '#06B6D4',
'#1E3A8A', '#1D4ED8', '#2563EB', '#3B82F6', '#6366F1', '#8B5CF6',
'#581C87', '#7E22CE', '#A855F7', '#D946EF', '#EC4899', '#F472B6',
];
const Store = {
get(key, fallback) {
try {
if (typeof GM_getValue === 'function') {
const val = GM_getValue(key, undefined);
if (val !== undefined) return val;
}
} catch (_) {}
try {
const raw = window.localStorage.getItem(key);
if (raw !== null) return JSON.parse(raw);
} catch (_) {}
return fallback;
},
set(key, value) {
try {
if (typeof GM_setValue === 'function') {
GM_setValue(key, value);
return;
}
} catch (_) {}
try {
window.localStorage.setItem(key, JSON.stringify(value));
} catch (_) {}
},
del(key) {
try {
if (typeof GM_deleteValue === 'function') {
GM_deleteValue(key);
return;
}
} catch (_) {}
try {
window.localStorage.removeItem(key);
} catch (_) {}
},
};
function loadPrefs() {
const saved = Store.get(PREFS_KEY, null);
const merged = Object.assign({}, DEFAULT_PREFS, saved && typeof saved === 'object' ? saved : {});
const normalizePalette = (savedArr, fallbackArr) => {
const out = [];
if (Array.isArray(savedArr)) {
for (let i = 0; i < savedArr.length && out.length < COLOR_SLOT_COUNT; i++) {
const item = savedArr[i];
if (item && typeof item.hex === 'string') {
out.push({ hex: item.hex, alpha: clamp(Number(item.alpha ?? 1), 0, 1) });
}
}
}
for (let i = out.length; i < COLOR_SLOT_COUNT; i++) {
out.push(Object.assign({}, fallbackArr[i]));
}
return out;
};
merged.penColors = normalizePalette(merged.penColors, DEFAULT_PREFS.penColors);
merged.highlighterColors = normalizePalette(merged.highlighterColors, DEFAULT_PREFS.highlighterColors);
merged.penColorIndex = clampInt(merged.penColorIndex, 0, COLOR_SLOT_COUNT - 1);
merged.highlighterColorIndex = clampInt(merged.highlighterColorIndex, 0, COLOR_SLOT_COUNT - 1);
const numOr = (v, def) => (v !== undefined && v !== null && Number.isFinite(Number(v)) ? Number(v) : def);
merged.hapticsEnabled = merged.hapticsEnabled !== false;
if (!VALID_PEN_STYLES.has(merged.penStyle)) merged.penStyle = 'fountain';
merged.penSize = clamp(numOr(merged.penSize, DEFAULT_PREFS.penSize), 0.6, 20.0);
merged.maxPressureSize = clamp(numOr(merged.maxPressureSize, DEFAULT_PREFS.maxPressureSize), 3.0, 32.0);
merged.zoomAdaptiveSize = merged.zoomAdaptiveSize !== false;
merged.pressureSensitivity = clamp(numOr(merged.pressureSensitivity, DEFAULT_PREFS.pressureSensitivity), 0, 100);
merged.pressureGrowth = clamp(numOr(merged.pressureGrowth, DEFAULT_PREFS.pressureGrowth), 0, 100);
merged.pressureFloor = clampInt(numOr(merged.pressureFloor, DEFAULT_PREFS.pressureFloor), 0, 25);
merged.calligraphyAngle = clampInt(numOr(merged.calligraphyAngle, DEFAULT_PREFS.calligraphyAngle), -75, 75);
merged.pencilTiltShading = merged.pencilTiltShading !== false;
merged.pencilGrain = clampInt(numOr(merged.pencilGrain, DEFAULT_PREFS.pencilGrain), 20, 100);
merged.smoothing = clamp(numOr(merged.smoothing, DEFAULT_PREFS.smoothing), 0, 50);
merged.highlighterSize = clampInt(numOr(merged.highlighterSize, DEFAULT_PREFS.highlighterSize), 8, 64);
merged.highlighterOpacity = clampInt(numOr(merged.highlighterOpacity, DEFAULT_PREFS.highlighterOpacity), 10, 85);
merged.eraserSize = clampInt(numOr(merged.eraserSize, DEFAULT_PREFS.eraserSize), 6, 80);
merged.holdToEraseMs = clamp(Math.round(numOr(merged.holdToEraseMs, 700) / 50) * 50, 250, 1500);
merged.holdTremorPx = clamp(numOr(merged.holdTremorPx, DEFAULT_PREFS.holdTremorPx), 3, 20);
merged.hoverRingHideMs = clampInt(numOr(merged.hoverRingHideMs, DEFAULT_PREFS.hoverRingHideMs), 60, 500);
merged.scribbleToEraseEnabled = merged.scribbleToEraseEnabled !== false;
merged.scribbleMinReversals = clampInt(numOr(merged.scribbleMinReversals, DEFAULT_PREFS.scribbleMinReversals), 2, 4);
merged.scribbleEraseMode = merged.scribbleEraseMode === 'partial' ? 'partial' : 'stroke';
const rawCanvasMove = saved && saved.threeFingerCanvasScroll !== undefined ? saved.threeFingerCanvasScroll : (saved && saved.twoFingerCanvasScroll !== undefined ? saved.twoFingerCanvasScroll : DEFAULT_PREFS.threeFingerCanvasScroll);
merged.threeFingerCanvasScroll = rawCanvasMove !== false;
delete merged.twoFingerCanvasScroll;
merged.twoFingerZoom = merged.twoFingerZoom !== false;
merged.canvasScrollSpeed = clampInt(numOr(merged.canvasScrollSpeed, DEFAULT_PREFS.canvasScrollSpeed), 50, 200);
merged.autoCollapseEnabled = merged.autoCollapseEnabled !== false;
merged.autoCollapseMs = clampInt(numOr(merged.autoCollapseMs, 5000), 250, 60000);
merged.radialHoverHideMs = clampInt(numOr(merged.radialHoverHideMs, DEFAULT_PREFS.radialHoverHideMs), 150, 2500);
merged.radialRadiusPx = clampInt(numOr(merged.radialRadiusPx, DEFAULT_PREFS.radialRadiusPx), 64, 120);
merged.edgeTabTransparency = clampInt(numOr(merged.edgeTabTransparency, DEFAULT_PREFS.edgeTabTransparency), 0, 100);
merged.dragHoldMs = clampInt(numOr(merged.dragHoldMs, DEFAULT_PREFS.dragHoldMs), 150, 700);
merged.toolbarOpacity = clampInt(numOr(merged.toolbarOpacity, DEFAULT_PREFS.toolbarOpacity), 40, 100);
merged.stylusPrediction = merged.stylusPrediction !== false;
const rawDpr = numOr(merged.maxDpr, DEFAULT_PREFS.maxDpr);
merged.maxDpr = rawDpr <= 1.2 ? 1.0 : rawDpr <= 1.75 ? 1.5 : 2.0;
merged.maxHistory = clampInt(numOr(merged.maxHistory, DEFAULT_PREFS.maxHistory), 15, 150);
merged.autoSaveDebounceMs = clampInt(numOr(merged.autoSaveDebounceMs, DEFAULT_PREFS.autoSaveDebounceMs), 300, 5000);
merged.toolbarOrientation = merged.toolbarOrientation === 'horizontal' ? 'horizontal' : 'vertical';
const rawX = saved && saved.toolbarXRatio !== undefined ? saved.toolbarXRatio : (saved && saved.dockSide === 'left' ? 0.0 : 1.0);
const rawY = saved && saved.toolbarYRatio !== undefined ? saved.toolbarYRatio : (saved && saved.dockTopRatio !== undefined ? saved.dockTopRatio : 0.24);
merged.toolbarXRatio = clamp(numOr(rawX, 1.0), 0.0, 1.0);
merged.toolbarYRatio = clamp(numOr(rawY, 0.24), 0.0, 1.0);
delete merged.dockSide;
delete merged.dockTopRatio;
const validSet = new Set(ALL_TOOLBAR_IDS);
const seen = new Set();
const cleanList = (arr) => {
if (!Array.isArray(arr)) return [];
const out = [];
for (let i = 0; i < arr.length; i++) {
const id = arr[i];
if (validSet.has(id) && !seen.has(id)) {
seen.add(id);
out.push(id);
}
}
return out;
};
const up = cleanList(merged.upperOrder);
const lo = cleanList(merged.lowerOrder);
for (let i = 0; i < DEFAULT_UPPER_ORDER.length; i++) {
if (!seen.has(DEFAULT_UPPER_ORDER[i])) up.push(DEFAULT_UPPER_ORDER[i]);
}
for (let i = 0; i < DEFAULT_LOWER_ORDER.length; i++) {
if (!seen.has(DEFAULT_LOWER_ORDER[i])) lo.push(DEFAULT_LOWER_ORDER[i]);
}
merged.upperOrder = up;
merged.lowerOrder = lo;
const validRadial = new Set(DEFAULT_RADIAL_ORDER);
const seenRadial = new Set();
const radOrder = [];
if (Array.isArray(merged.radialOrder)) {
for (let i = 0; i < merged.radialOrder.length; i++) {
const id = merged.radialOrder[i];
if (validRadial.has(id) && !seenRadial.has(id)) {
seenRadial.add(id);
radOrder.push(id);
}
}
}
for (let i = 0; i < DEFAULT_RADIAL_ORDER.length; i++) {
if (!seenRadial.has(DEFAULT_RADIAL_ORDER[i])) radOrder.push(DEFAULT_RADIAL_ORDER[i]);
}
merged.radialOrder = radOrder;
return merged;
}
let prefsSaveTimer = null;
function savePrefs() {
if (prefsSaveTimer) clearTimeout(prefsSaveTimer);
prefsSaveTimer = setTimeout(() => {
prefsSaveTimer = null;
Store.set(PREFS_KEY, prefs);
}, 150);
}
function flushPrefsSync() {
if (prefsSaveTimer) {
clearTimeout(prefsSaveTimer);
prefsSaveTimer = null;
Store.set(PREFS_KEY, prefs);
}
}
function getPageKey() {
let key = window.location.origin + window.location.pathname;
if (window.location.pathname === '/watch') {
const v = new URLSearchParams(window.location.search).get('v');
if (v) key += '?v=' + v;
}
return PAGE_KEY_PREFIX + key;
}
const SVG_NS = 'http://www.w3.org/2000/svg';
function applyHostStyles(el, styles) {
for (const [prop, val] of Object.entries(styles)) {
el.style.setProperty(prop, val, 'important');
}
}
function applyShadowStyles(shadow, cssRules) {
try {
if (typeof CSSStyleSheet === 'function' && 'adoptedStyleSheets' in shadow) {
const sheet = new CSSStyleSheet();
sheet.replaceSync(cssRules);
shadow.adoptedStyleSheets = [sheet];
return;
}
} catch (_) {}
const style = document.createElement('style');
style.textContent = cssRules;
shadow.appendChild(style);
}
function createSvgIcon(def) {
const svg = document.createElementNS(SVG_NS, 'svg');
svg.setAttribute('viewBox', '0 0 24 24');
svg.setAttribute('width', String(def.w));
svg.setAttribute('height', String(def.h));
svg.setAttribute('aria-hidden', 'true');
if (def.fillOnly) {
svg.setAttribute('fill', 'currentColor');
} else {
svg.setAttribute('fill', 'none');
svg.setAttribute('stroke', 'currentColor');
svg.setAttribute('stroke-width', String(def.sw || 1.8));
svg.setAttribute('stroke-linecap', 'round');
svg.setAttribute('stroke-linejoin', 'round');
}
for (let i = 0; i < def.els.length; i++) {
const [tag, attrs] = def.els[i];
const node = document.createElementNS(SVG_NS, tag);
for (const [k, v] of Object.entries(attrs)) {
node.setAttribute(k, String(v));
}
svg.appendChild(node);
}
return svg;
}
function getOverlayMountRoot() {
const fs = document.fullscreenElement || document.webkitFullscreenElement;
if (fs && fs.nodeType === 1) {
const tag = fs.tagName ? fs.tagName.toUpperCase() : '';
if (tag !== 'VIDEO' && tag !== 'IMG' && tag !== 'IFRAME' && tag !== 'CANVAS') {
return fs;
}
}
return document.documentElement;
}
function clamp(v, min, max) {
return v < min ? min : v > max ? max : v;
}
function clampInt(v, min, max) {
const n = Math.round(Number(v));
if (!Number.isFinite(n)) return min;
return n < min ? min : n > max ? max : n;
}
function hexToRgb(hex) {
if (typeof hex !== 'string') return { r: 26, g: 26, b: 31 };
let h = hex.trim().replace(/^#/, '');
if (h.length === 3) {
h = h[0] + h[0] + h[1] + h[1] + h[2] + h[2];
}
if (h.length < 6) return { r: 26, g: 26, b: 31 };
const num = parseInt(h.slice(0, 6), 16);
if (Number.isNaN(num)) return { r: 26, g: 26, b: 31 };
return {
r: (num >> 16) & 255,
g: (num >> 8) & 255,
b: num & 255,
};
}
function rgbToHex(r, g, b) {
const toHex = (n) => clampInt(n, 0, 255).toString(16).padStart(2, '0');
return ('#' + toHex(r) + toHex(g) + toHex(b)).toUpperCase();
}
function rgbToHsv(r, g, b) {
const rn = r / 255;
const gn = g / 255;
const bn = b / 255;
const max = Math.max(rn, gn, bn);
const min = Math.min(rn, gn, bn);
const d = max - min;
let h = 0;
if (d !== 0) {
if (max === rn) h = ((gn - bn) / d) % 6;
else if (max === gn) h = (bn - rn) / d + 2;
else h = (rn - gn) / d + 4;
h *= 60;
if (h < 0) h += 360;
}
const s = max === 0 ? 0 : d / max;
return { h, s, v: max };
}
function hsvToRgb(h, s, v) {
const hh = ((h % 360) + 360) % 360;
const c = v * s;
const x = c * (1 - Math.abs(((hh / 60) % 2) - 1));
const m = v - c;
let r = 0, g = 0, b = 0;
if (hh < 60) { r = c; g = x; b = 0; }
else if (hh < 120) { r = x; g = c; b = 0; }
else if (hh < 180) { r = 0; g = c; b = x; }
else if (hh < 240) { r = 0; g = x; b = c; }
else if (hh < 300) { r = x; g = 0; b = c; }
else { r = c; g = 0; b = x; }
return {
r: Math.round((r + m) * 255),
g: Math.round((g + m) * 255),
b: Math.round((b + m) * 255),
};
}
function parseColorCode(str) {
const s = String(str || '').trim();
if (!s) return null;
const hexMatch = s.match(/^#?([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/);
if (hexMatch) {
let h = hexMatch[1];
let alpha = null;
if (h.length === 3) {
h = h[0] + h[0] + h[1] + h[1] + h[2] + h[2];
} else if (h.length === 8) {
alpha = parseInt(h.slice(6, 8), 16) / 255;
h = h.slice(0, 6);
}
return { hex: ('#' + h).toUpperCase(), alpha };
}
const rgbMatch = s.match(/^(?:rgba?\s*\(\s*)?(\d{1,3})\s*[,\s]\s*(\d{1,3})\s*[,\s]\s*(\d{1,3})(?:\s*[,/]\s*([0-9.]+%?))?\s*\)?$/i);
if (rgbMatch) {
const r = clampInt(rgbMatch[1], 0, 255);
const g = clampInt(rgbMatch[2], 0, 255);
const b = clampInt(rgbMatch[3], 0, 255);
let alpha = null;
if (rgbMatch[4] !== undefined) {
const rawA = rgbMatch[4];
alpha = rawA.endsWith('%') ? clamp(parseFloat(rawA) / 100, 0, 1) : clamp(parseFloat(rawA), 0, 1);
}
return { hex: rgbToHex(r, g, b), alpha };
}
return null;
}
function rgbaCss(hex, alpha) {
const { r, g, b } = hexToRgb(hex);
return `rgba(${r}, ${g}, ${b}, ${clamp(alpha, 0, 1).toFixed(3)})`;
}
const prefs = loadPrefs();
let currentPageKey = getPageKey();
let strokes = [];
let undoStack = [];
let redoStack = [];
let hasRealPressure = false;
function getActiveColorSlot(toolOverride) {
const t = toolOverride || (prefs.activeTool === 'eraser' ? prefs.lastWritingTool : prefs.activeTool);
if (t === 'highlighter') {
return prefs.highlighterColors[prefs.highlighterColorIndex];
}
return prefs.penColors[prefs.penColorIndex];
}
function getActivePalette(toolOverride) {
const t = toolOverride || (prefs.activeTool === 'eraser' ? prefs.lastWritingTool : prefs.activeTool);
if (t === 'highlighter') {
return { list: prefs.highlighterColors, indexKey: 'highlighterColorIndex', tool: 'highlighter' };
}
return { list: prefs.penColors, indexKey: 'penColorIndex', tool: 'pen' };
}
function triggerHaptic(ms) {
if (!prefs.hapticsEnabled) return;
try {
if (navigator.vibrate) navigator.vibrate(ms || 14);
} catch (_) {}
}
function trimHistoryStacks() {
const cap = clampInt(prefs.maxHistory, 15, 150);
if (undoStack.length > cap) undoStack.splice(0, undoStack.length - cap);
if (redoStack.length > cap) redoStack.splice(0, redoStack.length - cap);
}
function pushUndoSnapshot() {
undoStack.push(strokes.slice());
trimHistoryStacks();
if (redoStack.length > 0) redoStack = [];
updateHistoryButtons();
}
function expandStrokeChunk(stroke, segIdx) {
if (segIdx < 1) return;
const pts = stroke.pts;
const prev = pts[segIdx - 1];
const curr = pts[segIdx];
const pad = (prev.r > curr.r ? prev.r : curr.r) + 8;
const x0 = prev.x < curr.x ? prev.x : curr.x;
const x1 = prev.x > curr.x ? prev.x : curr.x;
const y0 = prev.y < curr.y ? prev.y : curr.y;
const y1 = prev.y > curr.y ? prev.y : curr.y;
const cOff = ((segIdx - 1) >> 5) * 4;
let ch = stroke.chunks;
if (!ch) stroke.chunks = ch = [];
if (cOff >= ch.length) {
ch[cOff] = x0 - pad;
ch[cOff + 1] = y0 - pad;
ch[cOff + 2] = x1 + pad;
ch[cOff + 3] = y1 + pad;
} else {
if (x0 - pad < ch[cOff]) ch[cOff] = x0 - pad;
if (y0 - pad < ch[cOff + 1]) ch[cOff + 1] = y0 - pad;
if (x1 + pad > ch[cOff + 2]) ch[cOff + 2] = x1 + pad;
if (y1 + pad > ch[cOff + 3]) ch[cOff + 3] = y1 + pad;
}
}
function computeStrokeBounds(stroke) {
const pts = stroke.pts;
if (!pts || pts.length === 0) {
stroke.minX = stroke.minY = stroke.maxX = stroke.maxY = 0;
stroke.maxR = 1;
stroke.chunks = null;
return stroke;
}
let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity, maxR = 1;
const n = pts.length;
const buildChunks = n > CHUNK_SIZE;
const chunks = buildChunks ? new Array((((n - 2) >> 5) + 1) * 4) : null;
if (buildChunks) {
for (let k = 0; k < chunks.length; k += 4) {
chunks[k] = Infinity; chunks[k + 1] = Infinity; chunks[k + 2] = -Infinity; chunks[k + 3] = -Infinity;
}
}
for (let i = 0; i < n; i++) {
const p = pts[i];
const pr = p.r;
if (pr > maxR) maxR = pr;
const r = pr + 1.5;
if (p.x - r < minX) minX = p.x - r;
if (p.y - r < minY) minY = p.y - r;
if (p.x + r > maxX) maxX = p.x + r;
if (p.y + r > maxY) maxY = p.y + r;
if (buildChunks && i > 0) {
const prev = pts[i - 1];
const pad = (prev.r > pr ? prev.r : pr) + 8;
const cOff = ((i - 1) >> 5) * 4;
const lx = (prev.x < p.x ? prev.x : p.x) - pad;
const ly = (prev.y < p.y ? prev.y : p.y) - pad;
const hx = (prev.x > p.x ? prev.x : p.x) + pad;
const hy = (prev.y > p.y ? prev.y : p.y) + pad;
if (lx < chunks[cOff]) chunks[cOff] = lx;
if (ly < chunks[cOff + 1]) chunks[cOff + 1] = ly;
if (hx > chunks[cOff + 2]) chunks[cOff + 2] = hx;
if (hy > chunks[cOff + 3]) chunks[cOff + 3] = hy;
}
}
stroke.minX = minX;
stroke.minY = minY;
stroke.maxX = maxX;
stroke.maxY = maxY;
stroke.maxR = maxR;
stroke.chunks = chunks;
return stroke;
}
const DEFAULT_NIB_ANGLE = (-35 * Math.PI) / 180;
const PENCIL_TILE_SIZE = 128;
let pencilGrainField = null;
const pencilCanvasCache = new Map();
const ctxPatternCache = new WeakMap();
const sharedPatternMatrix = typeof DOMMatrix === 'function' ? new DOMMatrix() : null;
function getPencilGrainField() {
if (pencilGrainField) return pencilGrainField;
const size = PENCIL_TILE_SIZE;
const raw = new Float32Array(size * size);
let seed = 0x5f3759df;
for (let i = 0; i < raw.length; i++) {
seed ^= seed << 13;
seed ^= seed >>> 17;
seed ^= seed << 5;
raw[i] = ((seed >>> 0) % 10000) / 10000;
}
const field = new Float32Array(size * size);
for (let y = 0; y < size; y++) {
const ym = ((y - 1 + size) % size) * size;
const y0 = y * size;
const yp = ((y + 1) % size) * size;
for (let x = 0; x < size; x++) {
const xm = (x - 1 + size) % size;
const xp = (x + 1) % size;
const fine = raw[y0 + x];
const coarse = (raw[ym + x] + raw[yp + x] + raw[y0 + xm] + raw[y0 + xp]) * 0.25;
const ridge = 0.5 + 0.5 * Math.sin((y * 0.49) + (raw[y0 + x] * 1.4));
field[y0 + x] = fine * 0.62 + coarse * 0.26 + ridge * 0.12;
}
}
pencilGrainField = field;
return field;
}
function getPencilFillStyle(ctx, hex, grainPct, offsetX, offsetY) {
const gBucket = clampInt(Math.round((grainPct ?? 65) / 5) * 5, 20, 100);
const key = `${hex.toUpperCase()}_${gBucket}`;
let tileCanvas = pencilCanvasCache.get(key);
if (!tileCanvas) {
const size = PENCIL_TILE_SIZE;
tileCanvas = document.createElement('canvas');
tileCanvas.width = size;
tileCanvas.height = size;
const pctx = tileCanvas.getContext('2d');
const img = pctx.createImageData(size, size);
const data = img.data;
const { r, g, b } = hexToRgb(hex);
const field = getPencilGrainField();
const contrast = clamp(gBucket / 100, 0.2, 1.0);
const threshold = 0.16 + contrast * 0.30;
const softness = 0.34 - contrast * 0.10;
for (let i = 0; i < field.length; i++) {
const v = field[i];
let a = clamp((v - threshold) / softness, 0, 1);
a = a * a * (3 - 2 * a);
const alphaByte = Math.round(clamp(a * (0.94 - contrast * 0.08), 0, 1) * 255);
const o = i * 4;
data[o] = r;
data[o + 1] = g;
data[o + 2] = b;
data[o + 3] = alphaByte;
}
pctx.putImageData(img, 0, 0);
if (pencilCanvasCache.size >= 12) {
const oldestKey = pencilCanvasCache.keys().next().value;
const oldC = pencilCanvasCache.get(oldestKey);
if (oldC) { oldC.width = 0; oldC.height = 0; }
pencilCanvasCache.delete(oldestKey);
}
pencilCanvasCache.set(key, tileCanvas);
}
let patMap = ctxPatternCache.get(ctx);
if (!patMap) {
patMap = new Map();
ctxPatternCache.set(ctx, patMap);
}
let pattern = patMap.get(key);
if (!pattern) {
pattern = ctx.createPattern(tileCanvas, 'repeat');
if (pattern) {
if (patMap.size >= 12) {
patMap.delete(patMap.keys().next().value);
}
patMap.set(key, pattern);
}
}
if (pattern && sharedPatternMatrix && typeof pattern.setTransform === 'function') {
try {
sharedPatternMatrix.e = -offsetX;
sharedPatternMatrix.f = -offsetY;
pattern.setTransform(sharedPatternMatrix);
} catch (_) {}
}
return pattern || hex;
}
function normalizeRawPressure(rawPressure) {
const pMin = clamp((prefs.pressureFloor ?? 3) / 100, 0, 0.25);
const g = clamp((prefs.pressureGrowth ?? 50) / 100, 0, 1);
const pMax = Math.max(pMin + 0.14, 0.82 - 0.48 * g);
return clamp((rawPressure - pMin) / (pMax - pMin), 0, 1);
}
function shapePressureCurve(normP, growthNorm, style) {
let baseExp = 2.75;
if (style === 'ballpoint') baseExp = 2.95;
else if (style === 'brush') baseExp = 2.35;
else if (style === 'pencil') baseExp = 2.55;
const exp = baseExp * Math.pow(0.30, growthNorm);
const linFloor = style === 'brush' ? 0.10 : 0.06;
return linFloor * normP + (1 - linFloor) * Math.pow(normP, exp);
}
function computeStrokeRadius(strokeMeta, normPressure, velocity, dx, dy, tiltX, tiltY, distFromStart) {
const zScale = strokeMeta.sizeScale > 0 ? strokeMeta.sizeScale : 1.0;
const baseSize = strokeMeta.size;
if (strokeMeta.tool === 'highlighter') {
return Math.max(0.35 * zScale, baseSize * 0.5);
}
const style = strokeMeta.style || 'fountain';
if (style === 'monoline') {
return Math.max(0.15 * zScale, baseSize * 0.5);
}
const sens = prefs.pressureEnabled ? prefs.pressureSensitivity / 100 : 0;
const growthNorm = clamp((prefs.pressureGrowth ?? 50) / 100, 0, 1);
const pClamped = clamp(normPressure, 0, 1);
const rawCeiling = clamp(prefs.maxPressureSize || 14.0, 3.0, 32.0) * zScale;
if (style === 'calligraphy') {
const nibBase = Math.max(2.0 * zScale, baseSize * 1.45);
if (sens <= 0.001) {
return Math.max(0.20 * zScale, nibBase * 0.5);
}
const curved = shapePressureCurve(pClamped, growthNorm, 'fountain');
const spanScale = clamp(sens / 0.8, 0, 1);
const maxNib = Math.max(nibBase * 1.65, Math.min(rawCeiling * 1.10, nibBase + 7.5 * zScale));
const nibLen = nibBase + (maxNib - nibBase) * spanScale * curved * 0.72;
return Math.max(0.25 * zScale, nibLen * 0.5);
}
const dNorm = distFromStart / zScale;
if (style === 'pencil') {
let diameter = baseSize;
if (sens > 0.001) {
const spanScale = clamp(sens / 0.8, 0, 1);
const curved = shapePressureCurve(pClamped, growthNorm, 'pencil');
const pencilMax = Math.max(baseSize * 2.1, Math.min(rawCeiling * 0.65, baseSize + 5.5 * zScale));
diameter = baseSize + (pencilMax - baseSize) * spanScale * curved;
}
if (prefs.pencilTiltShading) {
const tiltMag = Math.hypot(tiltX || 0, tiltY || 0);
if (tiltMag > 20) {
const tiltFrac = clamp((tiltMag - 20) / 38, 0, 1);
const tiltMult = 1 + tiltFrac * tiltFrac * 2.2;
diameter *= tiltMult;
}
}
const entryMult = dNorm < 3 ? 0.88 + 0.12 * (dNorm / 3) : 1.0;
return Math.max(0.16 * zScale, Math.min(rawCeiling * 1.2, diameter) * 0.5 * entryMult);
}
if (sens <= 0.001) {
const entryMult = dNorm < 3.5 ? 0.90 + 0.10 * (dNorm / 3.5) : 1.0;
return Math.max(0.14 * zScale, baseSize * 0.5 * entryMult);
}
const spanScale = clamp(sens / 0.8, 0, 1);
let maxSize = baseSize < rawCeiling ? rawCeiling : baseSize * 1.35;
if (sens > 0.8) {
maxSize *= 1 + 0.15 * ((sens - 0.8) / 0.2);
}
if (style === 'ballpoint') {
const curved = shapePressureCurve(pClamped, growthNorm, 'ballpoint');
const bpMax = baseSize + (maxSize - baseSize) * 0.52;
const velMult = 1 - clamp((velocity - 0.65) / 3.4, 0, 1) * 0.04;
const diameter = (baseSize + (bpMax - baseSize) * spanScale * curved) * velMult;
const entryMult = dNorm < 3.0 ? 0.90 + 0.10 * (dNorm / 3.0) : 1.0;
return Math.max(0.15 * zScale, diameter * 0.5 * entryMult);
}
if (style === 'brush') {
const curved = shapePressureCurve(pClamped, growthNorm, 'brush');
const brushMax = maxSize * 1.12;
const velMult = 1 - clamp((velocity - 0.55) / 2.8, 0, 1) * 0.12;
const diameter = (baseSize + (brushMax - baseSize) * spanScale * curved) * velMult;
const entryMult = dNorm < 12 ? 0.28 + 0.72 * Math.sin((dNorm / 12) * Math.PI * 0.5) : 1.0;
return Math.max(0.12 * zScale, diameter * 0.5 * entryMult);
}
let curved = shapePressureCurve(pClamped, growthNorm, 'fountain');
const midWeight = Math.sin(curved * Math.PI);
let nibAngle = DEFAULT_NIB_ANGLE;
if ((tiltX || tiltY) && (Math.abs(tiltX) > 2 || Math.abs(tiltY) > 2)) {
const tiltRad = Math.atan2(tiltY, tiltX);
const delta = Math.sin(tiltRad - DEFAULT_NIB_ANGLE);
nibAngle = DEFAULT_NIB_ANGLE + delta * 0.28;
}
let nibDelta = 0;
const minDirSq = 0.25 * zScale * zScale;
if (dx * dx + dy * dy > minDirSq) {
const dir = Math.atan2(dy, dx);
const perp = Math.abs(Math.sin(dir - nibAngle));
nibDelta = (perp - 0.5) * 0.22 * midWeight;
}
const velDelta = -clamp((velocity - 0.5) / 3.0, 0, 1) * 0.07 * midWeight;
curved = clamp(curved + nibDelta + velDelta, 0, 1);
const diameter = baseSize + (maxSize - baseSize) * spanScale * curved;
const entryMult = dNorm < 4.5 ? 0.78 + 0.22 * (dNorm / 4.5) : 1.0;
return Math.max(0.14 * zScale, diameter * 0.5 * entryMult);
}
function appendQuadCW(ctx, x0, y0, x1, y1, x2, y2, x3, y3) {
const area2 =
(x0 * y1 - x1 * y0) +
(x1 * y2 - x2 * y1) +
(x2 * y3 - x3 * y2) +
(x3 * y0 - x0 * y3);
if (area2 >= 0) {
ctx.moveTo(x0, y0);
ctx.lineTo(x1, y1);
ctx.lineTo(x2, y2);
ctx.lineTo(x3, y3);
} else {
ctx.moveTo(x0, y0);
ctx.lineTo(x3, y3);
ctx.lineTo(x2, y2);
ctx.lineTo(x1, y1);
}
ctx.closePath();
}
function appendChiselNibCW(ctx, x, y, halfLen, cosA, sinA) {
const hl = halfLen > 0.12 ? halfLen : 0.12;
const ht = Math.max(0.14, hl * 0.16);
const lx = hl * cosA;
const ly = hl * sinA;
const tx = -ht * sinA;
const ty = ht * cosA;
appendQuadCW(
ctx,
x - lx - tx, y - ly - ty,
x + lx - tx, y + ly - ty,
x + lx + tx, y + ly + ty,
x - lx + tx, y - ly + ty
);
}
function appendChiselSegmentCW(ctx, x0, y0, r0, x1, y1, r1, cosA, sinA) {
const hl0 = r0 > 0.12 ? r0 : 0.12;
const hl1 = r1 > 0.12 ? r1 : 0.12;
const ax0 = x0 - hl0 * cosA;
const ay0 = y0 - hl0 * sinA;
const bx0 = x0 + hl0 * cosA;
const by0 = y0 + hl0 * sinA;
const ax1 = x1 - hl1 * cosA;
const ay1 = y1 - hl1 * sinA;
const bx1 = x1 + hl1 * cosA;
const by1 = y1 + hl1 * sinA;
appendQuadCW(ctx, ax0, ay0, bx0, by0, bx1, by1, ax1, ay1);
appendChiselNibCW(ctx, x1, y1, hl1, cosA, sinA);
const dx = x1 - x0;
const dy = y1 - y0;
if (dx * dx + dy * dy > 0.04) {
const ht0 = Math.max(0.14, hl0 * 0.16);
const ht1 = Math.max(0.14, hl1 * 0.16);
const nx = -sinA;
const ny = cosA;
appendQuadCW(
ctx,
x0 - ht0 * nx, y0 - ht0 * ny,
x0 + ht0 * nx, y0 + ht0 * ny,
x1 + ht1 * nx, y1 + ht1 * ny,
x1 - ht1 * nx, y1 - ht1 * ny
);
}
}
function appendCircleCW(ctx, x, y, r) {
const rr = r > 0.10 ? r : 0.10;
ctx.moveTo(x + rr, y);
ctx.arc(x, y, rr, 0, TWO_PI, false);
}
function appendCapsuleCW(ctx, x0, y0, r0, x1, y1, r1) {
const rr0 = r0 > 0.10 ? r0 : 0.10;
const rr1 = r1 > 0.10 ? r1 : 0.10;
const dx = x1 - x0;
const dy = y1 - y0;
const d2 = dx * dx + dy * dy;
appendCircleCW(ctx, x1, y1, rr1);
if (d2 < 0.0004) return;
const d = Math.sqrt(d2);
const dr = rr0 - rr1;
if (Math.abs(dr) >= d - 0.001) return;
const invD = 1 / d;
const ux = dx * invD;
const uy = dy * invD;
const cosA = clamp(dr * invD, -1, 1);
const sinA = Math.sqrt(Math.max(0, 1 - cosA * cosA));
const cosM = ux * cosA + uy * sinA;
const sinM = uy * cosA - ux * sinA;
const cosP = ux * cosA - uy * sinA;
const sinP = uy * cosA + ux * sinA;
ctx.moveTo(x0 + rr0 * cosM, y0 + rr0 * sinM);
ctx.lineTo(x1 + rr1 * cosM, y1 + rr1 * sinM);
ctx.lineTo(x1 + rr1 * cosP, y1 + rr1 * sinP);
ctx.lineTo(x0 + rr0 * cosP, y0 + rr0 * sinP);
ctx.closePath();
}
function appendStrokeSlice(ctx, stroke, fromIdx, toIdx, offsetX, offsetY) {
const pts = stroke.pts;
if (!pts || pts.length === 0) return;
const start = Math.max(0, fromIdx);
const end = Math.min(pts.length - 1, toIdx);
const isChisel = stroke.tool === 'pen' && stroke.style === 'calligraphy';
const isBrush = stroke.tool === 'pen' && stroke.style === 'brush';
const subdivDist = isBrush ? 3 : 4;
if (isChisel) {
const nibRad = typeof stroke.nibAngle === 'number' ? stroke.nibAngle : (-38 * Math.PI) / 180;
const cosA = Math.cos(nibRad);
const sinA = Math.sin(nibRad);
if (start === 0) {
const p0 = pts[0];
appendChiselNibCW(ctx, p0.x - offsetX, p0.y - offsetY, p0.r, cosA, sinA);
}
for (let i = Math.max(1, start); i <= end; i++) {
const prev = pts[i - 1];
const curr = pts[i];
const x0 = prev.x - offsetX;
const y0 = prev.y - offsetY;
const x1 = curr.x - offsetX;
const y1 = curr.y - offsetY;
const dx = x1 - x0;
const dy = y1 - y0;
const dist = Math.hypot(dx, dy);
if (i >= 2 && dist > 3.5) {
const pPrev = pts[i - 2];
const px = pPrev.x - offsetX;
const py = pPrev.y - offsetY;
const cx = x0 + (x0 - px) * 0.22 + dx * 0.38;
const cy = y0 + (y0 - py) * 0.22 + dy * 0.38;
const steps = Math.min(5, Math.ceil(dist / 4));
let lx = x0, ly = y0, lr = prev.r;
for (let s = 1; s <= steps; s++) {
const t = s / steps;
const omt = 1 - t;
const nx = omt * omt * x0 + 2 * omt * t * cx + t * t * x1;
const ny = omt * omt * y0 + 2 * omt * t * cy + t * t * y1;
const nr = prev.r + (curr.r - prev.r) * t;
appendChiselSegmentCW(ctx, lx, ly, lr, nx, ny, nr, cosA, sinA);
lx = nx;
ly = ny;
lr = nr;
}
} else {
appendChiselSegmentCW(ctx, x0, y0, prev.r, x1, y1, curr.r, cosA, sinA);
}
}
return;
}
if (start === 0) {
const p0 = pts[0];
appendCircleCW(ctx, p0.x - offsetX, p0.y - offsetY, p0.r);
}
for (let i = Math.max(1, start); i <= end; i++) {
const prev = pts[i - 1];
const curr = pts[i];
const x0 = prev.x - offsetX;
const y0 = prev.y - offsetY;
const x1 = curr.x - offsetX;
const y1 = curr.y - offsetY;
const dx = x1 - x0;
const dy = y1 - y0;
const dist = Math.hypot(dx, dy);
if (i >= 2 && dist > subdivDist) {
const pPrev = pts[i - 2];
const px = pPrev.x - offsetX;
const py = pPrev.y - offsetY;
const cx = x0 + (x0 - px) * 0.22 + dx * 0.38;
const cy = y0 + (y0 - py) * 0.22 + dy * 0.38;
const steps = Math.min(isBrush ? 5 : 4, Math.ceil(dist / (isBrush ? 4 : 5)));
let lx = x0, ly = y0, lr = prev.r;
for (let s = 1; s <= steps; s++) {
const t = s / steps;
const omt = 1 - t;
const nx = omt * omt * x0 + 2 * omt * t * cx + t * t * x1;
const ny = omt * omt * y0 + 2 * omt * t * cy + t * t * y1;
const nr = prev.r + (curr.r - prev.r) * t;
appendCapsuleCW(ctx, lx, ly, lr, nx, ny, nr);
lx = nx;
ly = ny;
lr = nr;
}
} else {
appendCapsuleCW(ctx, x0, y0, prev.r, x1, y1, curr.r);
}
}
}
function appendStrokeSliceClipped(ctx, stroke, offsetX, offsetY, clipMinX, clipMinY, clipMaxX, clipMaxY) {
const pts = stroke.pts;
const n = pts ? pts.length : 0;
if (n === 0) return;
const isChisel = stroke.tool === 'pen' && stroke.style === 'calligraphy';
const isBrush = stroke.tool === 'pen' && stroke.style === 'brush';
const subdivDist = isChisel ? 3.5 : isBrush ? 3 : 4;
const nibRad = isChisel ? (typeof stroke.nibAngle === 'number' ? stroke.nibAngle : (-38 * Math.PI) / 180) : 0;
const cosA = isChisel ? Math.cos(nibRad) : 0;
const sinA = isChisel ? Math.sin(nibRad) : 0;
const p0 = pts[0];
const p0x = p0.x - offsetX;
const p0y = p0.y - offsetY;
if (p0x + p0.r + 3 >= clipMinX && p0x - p0.r - 3 <= clipMaxX && p0y + p0.r + 3 >= clipMinY && p0y - p0.r - 3 <= clipMaxY) {
if (isChisel) appendChiselNibCW(ctx, p0x, p0y, p0.r, cosA, sinA);
else appendCircleCW(ctx, p0x, p0y, p0.r);
}
if (n < 2) return;
const emitRange = (fromI, toI) => {
for (let i = fromI; i <= toI; i++) {
const prev = pts[i - 1];
const curr = pts[i];
const x0 = prev.x - offsetX;
const y0 = prev.y - offsetY;
const x1 = curr.x - offsetX;
const y1 = curr.y - offsetY;
const pad = (prev.r > curr.r ? prev.r : curr.r) + 8;
if ((x0 > x1 ? x0 : x1) + pad < clipMinX || (x0 < x1 ? x0 : x1) - pad > clipMaxX) continue;
if ((y0 > y1 ? y0 : y1) + pad < clipMinY || (y0 < y1 ? y0 : y1) - pad > clipMaxY) continue;
const dx = x1 - x0;
const dy = y1 - y0;
const dist = Math.hypot(dx, dy);
if (i >= 2 && dist > subdivDist) {
const pPrev = pts[i - 2];
const px = pPrev.x - offsetX;
const py = pPrev.y - offsetY;
const cx = x0 + (x0 - px) * 0.22 + dx * 0.38;
const cy = y0 + (y0 - py) * 0.22 + dy * 0.38;
const steps = isChisel
? Math.min(5, Math.ceil(dist / 4))
: Math.min(isBrush ? 5 : 4, Math.ceil(dist / (isBrush ? 4 : 5)));
let lx = x0, ly = y0, lr = prev.r;
for (let s = 1; s <= steps; s++) {
const t = s / steps;
const omt = 1 - t;
const nx = omt * omt * x0 + 2 * omt * t * cx + t * t * x1;
const ny = omt * omt * y0 + 2 * omt * t * cy + t * t * y1;
const nr = prev.r + (curr.r - prev.r) * t;
if (isChisel) appendChiselSegmentCW(ctx, lx, ly, lr, nx, ny, nr, cosA, sinA);
else appendCapsuleCW(ctx, lx, ly, lr, nx, ny, nr);
lx = nx;
ly = ny;
lr = nr;
}
} else if (isChisel) {
appendChiselSegmentCW(ctx, x0, y0, prev.r, x1, y1, curr.r, cosA, sinA);
} else {
appendCapsuleCW(ctx, x0, y0, prev.r, x1, y1, curr.r);
}
}
};
const chunks = stroke.chunks;
if (chunks && chunks.length >= 4 && n > CHUNK_SIZE) {
const wMinX = clipMinX + offsetX;
const wMinY = clipMinY + offsetY;
const wMaxX = clipMaxX + offsetX;
const wMaxY = clipMaxY + offsetY;
const numChunks = chunks.length >> 2;
for (let c = 0; c < numChunks; c++) {
const co = c * 4;
if (chunks[co + 2] < wMinX || chunks[co] > wMaxX || chunks[co + 3] < wMinY || chunks[co + 1] > wMaxY) continue;
const fromI = (c << 5) + 1;
const toI = Math.min(n - 1, (c + 1) << 5);
if (fromI <= toI) emitRange(fromI, toI);
}
const coveredEnd = numChunks << 5;
if (coveredEnd < n - 1) emitRange(coveredEnd + 1, n - 1);
} else {
emitRange(1, n - 1);
}
}
function resolveStrokeFill(ctx, stroke, offsetX, offsetY) {
if (stroke.tool === 'pen' && stroke.style === 'pencil') {
return getPencilFillStyle(ctx, stroke.color, stroke.grain ?? 65, offsetX, offsetY);
}
return stroke.color;
}
function isUniformStrokeStyle(stroke) {
return stroke.tool === 'highlighter' || (stroke.tool === 'pen' && stroke.style === 'monoline');
}
function renderUniformStrokePath(ctx, stroke, fromIdx, toIdx, offsetX, offsetY) {
const pts = stroke.pts;
const n = pts.length;
const start = Math.max(0, fromIdx);
const end = Math.min(n - 1, toIdx);
const lw = Math.max(0.25, (pts[0].r || stroke.size * 0.5) * 2);
ctx.strokeStyle = stroke.color;
ctx.lineWidth = lw;
ctx.lineCap = 'round';
ctx.lineJoin = 'round';
ctx.beginPath();
if (end <= start) {
const p = pts[start];
const x = p.x - offsetX, y = p.y - offsetY;
ctx.moveTo(x, y);
ctx.lineTo(x + 0.01, y);
ctx.stroke();
return;
}
const s0 = start > 0 ? start - 1 : 0;
ctx.moveTo(pts[s0].x - offsetX, pts[s0].y - offsetY);
for (let i = s0 + 1; i <= end; i++) {
const p = pts[i];
if (i < end) {
const nx = pts[i + 1];
const mx = (p.x + nx.x) * 0.5 - offsetX;
const my = (p.y + nx.y) * 0.5 - offsetY;
ctx.quadraticCurveTo(p.x - offsetX, p.y - offsetY, mx, my);
} else {
ctx.lineTo(p.x - offsetX, p.y - offsetY);
}
}
ctx.stroke();
}
function renderFullStroke(ctx, stroke, offsetX, offsetY) {
const pts = stroke.pts;
if (!pts || pts.length === 0) return;
ctx.save();
const isPencil = stroke.tool === 'pen' && stroke.style === 'pencil';
const alpha = stroke.opacity * (isPencil ? 0.90 : 1.0);
ctx.globalAlpha = alpha;
if (isUniformStrokeStyle(stroke)) {
renderUniformStrokePath(ctx, stroke, 0, pts.length - 1, offsetX, offsetY);
ctx.restore();
return;
}
ctx.fillStyle = resolveStrokeFill(ctx, stroke, offsetX, offsetY);
const n = pts.length;
if (!isPencil && alpha >= 0.995 && n > 64) {
const BATCH = 48;
for (let s = 0; s < n; s += BATCH) {
const e = Math.min(n - 1, s + BATCH);
ctx.beginPath();
appendStrokeSlice(ctx, stroke, s === 0 ? 0 : s, e, offsetX, offsetY);
ctx.fill('nonzero');
}
} else {
ctx.beginPath();
appendStrokeSlice(ctx, stroke, 0, n - 1, offsetX, offsetY);
ctx.fill('nonzero');
}
ctx.restore();
}
function renderStrokeClipped(ctx, stroke, offsetX, offsetY, clipMinX, clipMinY, clipMaxX, clipMaxY) {
const pts = stroke.pts;
if (!pts || pts.length === 0) return;
ctx.save();
const isPencil = stroke.tool === 'pen' && stroke.style === 'pencil';
const alpha = stroke.opacity * (isPencil ? 0.90 : 1.0);
ctx.globalAlpha = alpha;
if (isUniformStrokeStyle(stroke)) {
renderUniformStrokePath(ctx, stroke, 0, pts.length - 1, offsetX, offsetY);
ctx.restore();
return;
}
ctx.fillStyle = resolveStrokeFill(ctx, stroke, offsetX, offsetY);
ctx.beginPath();
appendStrokeSliceClipped(ctx, stroke, offsetX, offsetY, clipMinX, clipMinY, clipMaxX, clipMaxY);
ctx.fill('nonzero');
ctx.restore();
}
function applyExitTaper(stroke) {
if (stroke.tool === 'highlighter') return;
if (stroke.style === 'monoline' || stroke.style === 'calligraphy') return;
const pts = stroke.pts;
if (pts.length < 4) return;
const zScale = stroke.sizeScale > 0 ? stroke.sizeScale : 1.0;
let taperLen = 9 * zScale;
let minScale = 0.55;
if (stroke.style === 'ballpoint') {
taperLen = 4.5 * zScale;
minScale = 0.78;
} else if (stroke.style === 'brush') {
taperLen = 18 * zScale;
minScale = 0.22;
} else if (stroke.style === 'pencil') {
taperLen = 7 * zScale;
minScale = 0.62;
}
let accum = 0;
let startIdx = pts.length - 1;
for (let i = pts.length - 1; i >= 1; i--) {
accum += Math.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y);
startIdx = i;
if (accum >= taperLen) break;
}
if (accum < 2.5 * zScale) return;
let walked = 0;
const minR = 0.10 * zScale;
for (let i = pts.length - 1; i >= startIdx; i--) {
if (i < pts.length - 1) {
walked += Math.hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y);
}
const ratio = clamp(walked / taperLen, 0, 1);
pts[i].r = Math.max(minR, pts[i].r * (minScale + (1 - minScale) * ratio));
}
}
function distPointToSegSq(px, py, ax, ay, bx, by) {
const abx = bx - ax;
const aby = by - ay;
const lenSq = abx * abx + aby * aby;
if (lenSq < 1e-6) {
const dx = px - ax;
const dy = py - ay;
return dx * dx + dy * dy;
}
const t = clamp(((px - ax) * abx + (py - ay) * aby) / lenSq, 0, 1);
const cx = ax + t * abx;
const cy = ay + t * aby;
const dx = px - cx;
const dy = py - cy;
return dx * dx + dy * dy;
}
function orient2d(ax, ay, bx, by, cx, cy) {
return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
}
function segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy) {
const o1 = orient2d(ax, ay, bx, by, cx, cy);
const o2 = orient2d(ax, ay, bx, by, dx, dy);
const o3 = orient2d(cx, cy, dx, dy, ax, ay);
const o4 = orient2d(cx, cy, dx, dy, bx, by);
return (o1 * o2 < 0) && (o3 * o4 < 0);
}
function distSegToSegSq(ax, ay, bx, by, cx, cy, dx, dy) {
if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0;
return Math.min(
distPointToSegSq(ax, ay, cx, cy, dx, dy),
distPointToSegSq(bx, by, cx, cy, dx, dy),
distPointToSegSq(cx, cy, ax, ay, bx, by),
distPointToSegSq(dx, dy, ax, ay, bx, by)
);
}
let scrollContainer = null;
let scrollContainerRect = { left: 0, top: 0 };
let scrollContainerRectDirty = true;
let rejectedScrollTargets = new WeakSet();
let isFullscreenPageMode = false;
let pageHost = null;
let tileStage = null;
let lastPageHostMode = null;
let lastStageTx = NaN;
let lastStageTy = NaN;
let lastStageScale = NaN;
let scrollDetectedForPage = false;
let canvasScrollX = 0;
let canvasScrollY = 0;
let canvasScale = 1.0;
let viewportMetaZoomCache = null;
let pageRejectedNativeZoom = false;
let nativeZoomConfirmedForPage = false;
let canvasExtent = { minX: 0, maxX: 0, minY: 0, maxY: 0 };
let strokesBounds = { count: 0, minX: Infinity, minY: Infinity, maxX: -Infinity, maxY: -Infinity };
let cachedVw = Math.max(240, window.innerWidth || 800);
let cachedVh = Math.max(240, window.innerHeight || 600);
let cachedNaturalW = cachedVw;
let cachedNaturalH = cachedVh;
let naturalBoundsDirty = true;
let fixedWindowScrollBound = false;
let canvasMomentumRaf = 0;
let canvasResetAnimRaf = 0;
let multiTouchLockActive = false;
let activeScrollLock = null;
let abortMultiTouchCanvas = () => {};
function refreshViewportCache() {
cachedVw = Math.max(240, window.innerWidth || 800);
cachedVh = Math.max(240, window.innerHeight || 600);
naturalBoundsDirty = true;
scrollContainerRectDirty = true;
viewportMetaZoomCache = null;
rejectedScrollTargets = new WeakSet();
}
function parseViewportMetaAllowsZoom() {
if (viewportMetaZoomCache !== null) return viewportMetaZoomCache;
let allowed = true;
try {
const metas = document.getElementsByTagName('meta');
let lastContent = '';
for (let i = 0; i < metas.length; i++) {
const name = metas[i].getAttribute('name');
if (name && name.toLowerCase() === 'viewport') {
const c = metas[i].getAttribute('content');
if (c) lastContent = c;
}
}
if (lastContent) {
const lower = lastContent.toLowerCase();
const usMatch = lower.match(/(?:^|[\s,;])user-scalable\s*=\s*([^\s,;]+)/);
if (usMatch && (usMatch[1] === 'no' || usMatch[1] === '0' || usMatch[1] === 'false')) {
allowed = false;
}
if (allowed) {
const maxMatch = lower.match(/(?:^|[\s,;])maximum-scale\s*=\s*([0-9.]+)/);
if (maxMatch) {
const maxS = parseFloat(maxMatch[1]);
if (Number.isFinite(maxS) && maxS <= 1.05) {
allowed = false;
}
}
}
}
} catch (_) {}
viewportMetaZoomCache = allowed;
return allowed;
}
let touchActionCacheEl = null;
let touchActionCacheAt = 0;
let touchActionCacheOk = true;
function elementTouchActionAllowsPinch(el) {
if (!el || el.nodeType !== 1) return true;
const now = performance.now();
if (el === touchActionCacheEl && now - touchActionCacheAt < 200) {
return touchActionCacheOk;
}
let ok = true;
let cur = el;
let depth = 0;
while (cur && depth < 14) {
if (cur !== pageHost && cur !== liveHost && cur !== uiHost) {
const ta = window.getComputedStyle(cur).touchAction;
if (ta && ta !== 'auto' && ta !== 'manipulation' && ta.indexOf('pinch-zoom') === -1) {
ok = false;
break;
}
}
if (cur === document.documentElement) break;
cur = cur.parentElement;
depth++;
}
touchActionCacheEl = el;
touchActionCacheAt = now;
touchActionCacheOk = ok;
return ok;
}
function isPageZoomAllowed(hintTarget) {
const vv = window.visualViewport;
if (vv && typeof vv.scale === 'number' && Math.abs(vv.scale - 1) > 0.03) return true;
if (isFullscreenPageMode) return false;
if (pageRejectedNativeZoom) return false;
if (!parseViewportMetaAllowsZoom()) return false;
if (hintTarget && !elementTouchActionAllowsPinch(hintTarget)) return false;
return true;
}
function ensureNaturalBounds() {
if (!naturalBoundsDirty) return;
naturalBoundsDirty = false;
const docEl = document.documentElement;
const body = document.body;
cachedNaturalW = Math.max(cachedVw, docEl ? docEl.scrollWidth : 0, body ? body.scrollWidth : 0);
cachedNaturalH = Math.max(cachedVh, docEl ? docEl.scrollHeight : 0, body ? body.scrollHeight : 0);
}
function resetStrokesBounds() {
strokesBounds.count = 0;
strokesBounds.minX = Infinity;
strokesBounds.minY = Infinity;
strokesBounds.maxX = -Infinity;
strokesBounds.maxY = -Infinity;
}
function includeStrokeInBounds(st) {
strokesBounds.count++;
if (st.minX < strokesBounds.minX) strokesBounds.minX = st.minX;
if (st.minY < strokesBounds.minY) strokesBounds.minY = st.minY;
if (st.maxX > strokesBounds.maxX) strokesBounds.maxX = st.maxX;
if (st.maxY > strokesBounds.maxY) strokesBounds.maxY = st.maxY;
}
function resetCanvasExtentToViewport() {
canvasExtent.minX = 0;
canvasExtent.maxX = cachedVw;
canvasExtent.minY = 0;
canvasExtent.maxY = cachedVh;
}
function expandCanvasExtent(minX, minY, maxX, maxY) {
if (canvasExtent.maxX <= canvasExtent.minX || canvasExtent.maxY <= canvasExtent.minY) {
resetCanvasExtentToViewport();
}
if (minX < canvasExtent.minX) canvasExtent.minX = minX;
if (minY < canvasExtent.minY) canvasExtent.minY = minY;
if (maxX > canvasExtent.maxX) canvasExtent.maxX = maxX;
if (maxY > canvasExtent.maxY) canvasExtent.maxY = maxY;
}
function recomputeCanvasExtentFromContent() {
resetStrokesBounds();
const worldVw = cachedVw / canvasScale;
const worldVh = cachedVh / canvasScale;
let minX = Math.min(0, canvasScrollX);
let maxX = Math.max(cachedVw, canvasScrollX + worldVw);
let minY = Math.min(0, canvasScrollY);
let maxY = Math.max(cachedVh, canvasScrollY + worldVh);
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
includeStrokeInBounds(st);
if (st.minX < minX) minX = st.minX;
if (st.maxX > maxX) maxX = st.maxX;
if (st.minY < minY) minY = st.minY;
if (st.maxY > maxY) maxY = st.maxY;
}
canvasExtent.minX = minX;
canvasExtent.maxX = maxX;
canvasExtent.minY = minY;
canvasExtent.maxY = maxY;
}
function isCanvasExpanded() {
return (
Math.abs(canvasScale - 1) > 0.005 ||
Math.abs(canvasScrollX) > 0.5 ||
Math.abs(canvasScrollY) > 0.5 ||
canvasExtent.minX < -2 ||
canvasExtent.minY < -2 ||
canvasExtent.maxX > cachedVw + 2 ||
canvasExtent.maxY > cachedVh + 2
);
}
function isCandidateScrollContainer(el) {
if (!el || el === document.documentElement || el === window || el === document) return false;
if (el.nodeType !== 1) return false;
if (el === pageHost || el === liveHost || el === uiHost) return false;
if (rejectedScrollTargets.has(el)) return false;
const cw = el.clientWidth;
const ch = el.clientHeight;
if (cw < cachedVw * 0.55 || ch < cachedVh * 0.55) {
rejectedScrollTargets.add(el);
return false;
}
const scrollY = el.scrollHeight > ch + 20;
const scrollX = el.scrollWidth > cw + 20;
if (!scrollY && !scrollX) return false;
const style = window.getComputedStyle(el);
const oy = style.overflowY;
const ox = style.overflowX;
const canScrollY = scrollY && (oy === 'auto' || oy === 'scroll' || oy === 'overlay');
const canScrollX = scrollX && (ox === 'auto' || ox === 'scroll' || ox === 'overlay');
if (!canScrollY && !canScrollX) {
rejectedScrollTargets.add(el);
return false;
}
return true;
}
function findNearestScrollableAncestor(el) {
if (!el || el.nodeType !== 1) return null;
let cur = el;
let depth = 0;
while (cur && cur !== document.documentElement && cur !== document.body && depth < 12) {
if (cur !== pageHost && cur !== liveHost && cur !== uiHost && cur !== scrollContainer) {
const canY = cur.scrollHeight > cur.clientHeight + 8;
const canX = cur.scrollWidth > cur.clientWidth + 8;
if (canY || canX) {
const style = window.getComputedStyle(cur);
const oy = style.overflowY;
const ox = style.overflowX;
if (
(canY && (oy === 'auto' || oy === 'scroll' || oy === 'overlay')) ||
(canX && (ox === 'auto' || ox === 'scroll' || ox === 'overlay'))
) {
return cur;
}
}
}
cur = cur.parentElement;
depth++;
}
return null;
}
function detectScrollContainer(hintEl) {
if (window.scrollY > 1 || window.scrollX > 1) {
setScrollContainer(null);
return;
}
if (hintEl && hintEl.nodeType === 1) {
let cur = hintEl;
while (cur && cur !== document.documentElement) {
if (isCandidateScrollContainer(cur)) {
setScrollContainer(cur);
return;
}
cur = cur.parentElement;
}
}
const htmlStyle = window.getComputedStyle(document.documentElement);
if ((htmlStyle.overflowY === 'hidden' || htmlStyle.overflow === 'hidden') && document.body) {
if (isCandidateScrollContainer(document.body)) {
setScrollContainer(document.body);
return;
}
}
}
function hasStrokesOutsideNaturalBounds() {
if (strokesBounds.count === 0) return false;
if (strokesBounds.minX < -4 || strokesBounds.minY < -4) return true;
if (strokesBounds.maxX <= cachedVw + 4 && strokesBounds.maxY <= cachedVh + 4) return false;
ensureNaturalBounds();
return strokesBounds.maxX > cachedNaturalW + 4 || strokesBounds.maxY > cachedNaturalH + 4;
}
function shouldUseFixedPageHost() {
if (
isFullscreenPageMode ||
!!scrollContainer ||
multiTouchLockActive ||
!!canvasMomentumRaf ||
!!canvasResetAnimRaf ||
Math.abs(canvasScale - 1) > 0.005 ||
Math.abs(canvasScrollX) > 0.5 ||
Math.abs(canvasScrollY) > 0.5
) {
return true;
}
if (hasStrokesOutsideNaturalBounds()) return true;
return false;
}
function syncFixedWindowScrollListener(need) {
if (need && !fixedWindowScrollBound) {
fixedWindowScrollBound = true;
window.addEventListener('scroll', syncFixedStageTransform, { passive: true });
} else if (!need && fixedWindowScrollBound) {
fixedWindowScrollBound = false;
window.removeEventListener('scroll', syncFixedStageTransform);
}
}
function syncFixedStageTransform() {
if (!tileStage || lastPageHostMode !== 'fixed') return;
if (scrollContainer && !document.contains(scrollContainer)) {
setScrollContainer(null);
return;
}
const offset = getPageOffset();
const s = Math.round(canvasScale * 10000) / 10000;
const sx = Math.round(-offset.x * s * 100) / 100;
const sy = Math.round(-offset.y * s * 100) / 100;
if (sx !== lastStageTx || sy !== lastStageTy || s !== lastStageScale) {
lastStageTx = sx;
lastStageTy = sy;
lastStageScale = s;
tileStage.style.transform = `translate3d(${sx}px, ${sy}px, 0) scale3d(${s}, ${s}, 1)`;
}
if (hasHibernatedTiles) scheduleVisibleTileSync();
}
function updatePageHostMode(force) {
if (!pageHost) return;
const nextMode = shouldUseFixedPageHost() ? 'fixed' : 'absolute';
if (force || lastPageHostMode !== nextMode) {
lastPageHostMode = nextMode;
lastStageTx = NaN;
lastStageTy = NaN;
lastStageScale = NaN;
if (nextMode === 'fixed') {
pageHost.setAttribute('data-mode', 'fixed');
applyHostStyles(pageHost, {
position: 'fixed',
top: '0',
left: '0',
right: '0',
bottom: '0',
width: '100%',
height: '100%',
overflow: 'hidden',
'z-index': '2147483645',
});
} else {
pageHost.removeAttribute('data-mode');
pageHost.style.removeProperty('right');
pageHost.style.removeProperty('bottom');
applyHostStyles(pageHost, {
position: 'absolute',
top: '0',
left: '0',
width: '0',
height: '0',
overflow: 'visible',
'z-index': '2147483645',
});
if (tileStage) {
tileStage.style.transform = '';
}
}
}
syncFixedWindowScrollListener(nextMode === 'fixed' && !scrollContainer);
if (nextMode === 'fixed') {
syncFixedStageTransform();
}
}
function setScrollContainer(nextEl) {
if (scrollContainer === nextEl) {
if (scrollContainer) syncFixedStageTransform();
return;
}
if (scrollContainer) {
scrollContainer.removeEventListener('scroll', syncFixedStageTransform);
}
scrollContainer = nextEl;
scrollContainerRectDirty = true;
if (scrollContainer) {
scrollContainer.addEventListener('scroll', syncFixedStageTransform, { passive: true });
}
updatePageHostMode();
}
const _nativeOffset = { x: 0, y: 0 };
const _pageOffset = { x: 0, y: 0 };
function getNativePageOffset() {
if (scrollContainer && document.contains(scrollContainer)) {
if (scrollContainerRectDirty) {
const rect = scrollContainer.getBoundingClientRect();
scrollContainerRect.left = rect.left;
scrollContainerRect.top = rect.top;
scrollContainerRectDirty = false;
}
if (activeScrollLock && activeScrollLock.container === scrollContainer) {
_nativeOffset.x = activeScrollLock.contX - scrollContainerRect.left;
_nativeOffset.y = activeScrollLock.contY - scrollContainerRect.top;
} else {
_nativeOffset.x = scrollContainer.scrollLeft - scrollContainerRect.left;
_nativeOffset.y = scrollContainer.scrollTop - scrollContainerRect.top;
}
return _nativeOffset;
}
if (activeScrollLock) {
_nativeOffset.x = activeScrollLock.winX;
_nativeOffset.y = activeScrollLock.winY;
} else {
_nativeOffset.x = window.scrollX || window.pageXOffset || 0;
_nativeOffset.y = window.scrollY || window.pageYOffset || 0;
}
return _nativeOffset;
}
function getPageOffset() {
const base = getNativePageOffset();
_pageOffset.x = base.x + canvasScrollX;
_pageOffset.y = base.y + canvasScrollY;
return _pageOffset;
}
function cancelCanvasScrollMotion() {
if (canvasMomentumRaf) {
cancelAnimationFrame(canvasMomentumRaf);
canvasMomentumRaf = 0;
}
if (canvasResetAnimRaf) {
cancelAnimationFrame(canvasResetAnimRaf);
canvasResetAnimRaf = 0;
}
}
function setCanvasView(nextX, nextY, nextScale) {
const s = nextScale === undefined ? canvasScale : clamp(nextScale, MIN_CANVAS_SCALE, MAX_CANVAS_SCALE);
const rs = Math.abs(s - 1) < 0.002 ? 1.0 : s;
const cx = clamp(nextX, -1000000, 1000000);
const cy = clamp(nextY, -1000000, 1000000);
const rx = Math.abs(cx) < 0.5 ? 0 : cx;
const ry = Math.abs(cy) < 0.5 ? 0 : cy;
const wasExpanded = isCanvasExpanded();
const changed =
Math.abs(rx - canvasScrollX) >= 0.05 ||
Math.abs(ry - canvasScrollY) >= 0.05 ||
Math.abs(rs - canvasScale) >= 0.0005;
canvasScrollX = rx;
canvasScrollY = ry;
canvasScale = rs;
expandCanvasExtent(rx, ry, rx + cachedVw / rs, ry + cachedVh / rs);
if (changed) {
if (lastPageHostMode === 'fixed' && (rx !== 0 || ry !== 0 || rs !== 1.0)) {
syncFixedStageTransform();
} else {
updatePageHostMode(false);
}
}
if (!wasExpanded && isCanvasExpanded()) {
updateHistoryButtons();
}
}
function startCanvasScrollMomentum(initialVelX, initialVelY) {
cancelCanvasScrollMotion();
const maxV = 4.5 / canvasScale;
let vx = clamp(initialVelX, -maxV, maxV);
let vy = clamp(initialVelY, -maxV, maxV);
if (Math.hypot(vx, vy) * canvasScale < 0.12) return;
let lastT = performance.now();
const step = (now) => {
canvasMomentumRaf = 0;
const dt = clamp(now - lastT, 4, 40);
lastT = now;
setCanvasView(canvasScrollX + vx * dt, canvasScrollY + vy * dt, canvasScale);
const decay = Math.pow(0.92, dt / 16.67);
vx *= decay;
vy *= decay;
if (Math.hypot(vx, vy) * canvasScale >= 0.03) {
canvasMomentumRaf = requestAnimationFrame(step);
} else {
updatePageHostMode(false);
evictFarOffscreenTiles();
}
};
canvasMomentumRaf = requestAnimationFrame(step);
}
function snapCanvasScaleToOneSmooth(anchorX, anchorY) {
cancelCanvasScrollMotion();
const startS = canvasScale;
const startX = canvasScrollX;
const startY = canvasScrollY;
const targetX = startX + anchorX / startS - anchorX;
const targetY = startY + anchorY / startS - anchorY;
const startT = performance.now();
const dur = 115;
const tick = (now) => {
canvasResetAnimRaf = 0;
const t = clamp((now - startT) / dur, 0, 1);
const ease = 1 - Math.pow(1 - t, 3);
setCanvasView(
startX + (targetX - startX) * ease,
startY + (targetY - startY) * ease,
startS + (1 - startS) * ease
);
if (t < 1) {
canvasResetAnimRaf = requestAnimationFrame(tick);
} else {
updatePageHostMode(false);
evictFarOffscreenTiles();
scheduleZoomTileRefresh();
}
};
canvasResetAnimRaf = requestAnimationFrame(tick);
}
function resetCanvasScrollSmooth() {
cancelCanvasScrollMotion();
if (Math.hypot(canvasScrollX, canvasScrollY) <= 0.5 && Math.abs(canvasScale - 1) <= 0.005) {
setCanvasView(0, 0, 1.0);
return;
}
const startX = canvasScrollX;
const startY = canvasScrollY;
const startS = canvasScale;
const startT = performance.now();
const dist = Math.hypot(startX, startY) + Math.abs(startS - 1) * 300;
const dur = clamp(180 + dist * 0.04, 180, 340);
const tick = (now) => {
canvasResetAnimRaf = 0;
const t = clamp((now - startT) / dur, 0, 1);
const ease = 1 - Math.pow(1 - t, 3);
setCanvasView(startX * (1 - ease), startY * (1 - ease), startS + (1 - startS) * ease);
if (t < 1) {
canvasResetAnimRaf = requestAnimationFrame(tick);
} else {
updatePageHostMode(false);
evictFarOffscreenTiles();
scheduleZoomTileRefresh();
}
};
canvasResetAnimRaf = requestAnimationFrame(tick);
}
function resetCanvasToOriginalScreen() {
cancelCanvasScrollMotion();
canvasScrollX = 0;
canvasScrollY = 0;
canvasScale = 1.0;
pageRejectedNativeZoom = false;
nativeZoomConfirmedForPage = false;
resetCanvasExtentToViewport();
updatePageHostMode(true);
}
const tiles = new Map();
let tileAccessTick = 0;
let hasHibernatedTiles = false;
let visibleTileSyncRaf = 0;
let visibleTileScrollBound = false;
let zoomLodTimer = null;
let zoomLodRaf = 0;
function tileKey(tx, ty) {
return `${tx},${ty}`;
}
function getVisualViewportScale() {
const vv = window.visualViewport;
return vv && typeof vv.scale === 'number' && vv.scale > 0.1 ? vv.scale : 1;
}
function getEffectiveZoom() {
return Math.max(1, getVisualViewportScale() * canvasScale);
}
function getTargetTileDpr() {
const base = Math.min(window.devicePixelRatio || 1, prefs.maxDpr || 2.0);
const raw = clamp(base * getEffectiveZoom(), base, 4.0);
return Math.round(raw * 4) / 4;
}
function getMaxActiveTiles() {
const dpr = getTargetTileDpr();
return dpr >= 3.2 ? 14 : dpr >= 2.4 ? 22 : dpr >= 1.8 ? 32 : dpr >= 1.3 ? 48 : 64;
}
function getVisibleWorldRect() {
const offset = getPageOffset();
const vv = window.visualViewport;
const invS = 1 / canvasScale;
if (vv && vv.width > 50 && vv.height > 50) {
return {
minX: offset.x + vv.offsetLeft * invS,
minY: offset.y + vv.offsetTop * invS,
maxX: offset.x + (vv.offsetLeft + vv.width) * invS,
maxY: offset.y + (vv.offsetTop + vv.height) * invS,
};
}
return {
minX: offset.x,
minY: offset.y,
maxX: offset.x + cachedVw * invS,
maxY: offset.y + cachedVh * invS,
};
}
function syncVisibleTileScrollListener(need) {
if (need && !visibleTileScrollBound) {
visibleTileScrollBound = true;
window.addEventListener('scroll', scheduleVisibleTileSync, { passive: true });
} else if (!need && visibleTileScrollBound) {
visibleTileScrollBound = false;
window.removeEventListener('scroll', scheduleVisibleTileSync);
}
}
function resizeTileDpr(tile, nextDpr) {
const pxSize = Math.round(TILE_SIZE * nextDpr);
tile.dpr = nextDpr;
tile.penCanvas.width = pxSize;
tile.penCanvas.height = pxSize;
tile.penCtx.setTransform(nextDpr, 0, 0, nextDpr, 0, 0);
if (tile.hlCanvas) {
tile.hlCanvas.width = pxSize;
tile.hlCanvas.height = pxSize;
tile.hlCtx.setTransform(nextDpr, 0, 0, nextDpr, 0, 0);
}
redrawTile(tile.tx, tile.ty);
}
function runZoomLodStep() {
zoomLodRaf = 0;
if (isPointerActive || multiTouchLockActive || canvasMomentumRaf || canvasResetAnimRaf || tiles.size === 0) return;
const targetDpr = getTargetTileDpr();
const vr = getVisibleWorldRect();
const pad = TILE_SIZE * 0.25;
let updated = 0;
let moreLeft = false;
for (const tile of tiles.values()) {
const vis = tile.left + TILE_SIZE >= vr.minX - pad && tile.left <= vr.maxX + pad && tile.top + TILE_SIZE >= vr.minY - pad && tile.top <= vr.maxY + pad;
if (!vis) continue;
if (Math.abs(tile.dpr - targetDpr) >= 0.24) {
if (updated < 2) {
resizeTileDpr(tile, targetDpr);
updated++;
} else {
moreLeft = true;
break;
}
}
}
if (moreLeft) {
zoomLodRaf = requestAnimationFrame(runZoomLodStep);
} else {
evictFarOffscreenTiles();
}
}
function scheduleZoomTileRefresh() {
if (tiles.size === 0) return;
if (zoomLodTimer) clearTimeout(zoomLodTimer);
if (zoomLodRaf) { cancelAnimationFrame(zoomLodRaf); zoomLodRaf = 0; }
zoomLodTimer = setTimeout(() => {
zoomLodTimer = null;
if (!isPointerActive && !multiTouchLockActive && !canvasMomentumRaf && !canvasResetAnimRaf) {
zoomLodRaf = requestAnimationFrame(runZoomLodStep);
}
}, 150);
}
function evictFarOffscreenTiles() {
if (multiTouchLockActive || canvasMomentumRaf || canvasResetAnimRaf) return;
const budget = getMaxActiveTiles();
const baseDpr = Math.min(window.devicePixelRatio || 1, prefs.maxDpr || 2.0);
const vr = getVisibleWorldRect();
const padW = Math.max(cachedVw / canvasScale, vr.maxX - vr.minX);
const padH = Math.max(cachedVh / canvasScale, vr.maxY - vr.minY);
const keepMinX = vr.minX - padW;
const keepMaxX = vr.maxX + padW;
const keepMinY = vr.minY - padH;
const keepMaxY = vr.maxY + padH;
const candidates = [];
for (const tile of tiles.values()) {
const right = tile.left + TILE_SIZE;
const bottom = tile.top + TILE_SIZE;
if (right < keepMinX || tile.left > keepMaxX || bottom < keepMinY || tile.top > keepMaxY) {
if (tile.dpr > baseDpr + 0.35) {
releaseTile(tile.key, tile);
hasHibernatedTiles = true;
continue;
}
candidates.push(tile);
}
}
if (tiles.size > budget && candidates.length > 0) {
candidates.sort((a, b) => a.lastUsed - b.lastUsed);
const toDrop = Math.min(candidates.length, tiles.size - Math.max(10, Math.floor(budget * 0.78)));
for (let i = 0; i < toDrop; i++) {
releaseTile(candidates[i].key, candidates[i]);
hasHibernatedTiles = true;
}
}
if (hasHibernatedTiles) syncVisibleTileScrollListener(true);
}
function syncVisibleTiles() {
visibleTileSyncRaf = 0;
if (!hasHibernatedTiles || strokes.length === 0) return;
const offset = getPageOffset();
const worldVw = cachedVw / canvasScale;
const worldVh = cachedVh / canvasScale;
const vMinX = offset.x - TILE_SIZE * 0.5;
const vMaxX = offset.x + worldVw + TILE_SIZE * 0.5;
const vMinY = offset.y - TILE_SIZE * 0.5;
const vMaxY = offset.y + worldVh + TILE_SIZE * 0.5;
const missing = new Map();
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
if (st.maxX < vMinX || st.minX > vMaxX || st.maxY < vMinY || st.minY > vMaxY) continue;
const sx = Math.floor(Math.max(st.minX, vMinX) / TILE_SIZE);
const ex = Math.floor(Math.min(st.maxX, vMaxX) / TILE_SIZE);
const sy = Math.floor(Math.max(st.minY, vMinY) / TILE_SIZE);
const ey = Math.floor(Math.min(st.maxY, vMaxY) / TILE_SIZE);
for (let ty = sy; ty <= ey; ty++) {
for (let tx = sx; tx <= ex; tx++) {
const k = tileKey(tx, ty);
const existing = tiles.get(k);
if (existing) {
existing.lastUsed = ++tileAccessTick;
} else if (!missing.has(k)) {
missing.set(k, [tx, ty]);
}
}
}
}
if (missing.size > 0) {
let built = 0;
for (const [tx, ty] of missing.values()) {
redrawTile(tx, ty);
built++;
if (built >= 6) break;
}
if (missing.size > built) {
scheduleVisibleTileSync();
} else {
evictFarOffscreenTiles();
}
}
}
function scheduleVisibleTileSync() {
if (!hasHibernatedTiles || visibleTileSyncRaf) return;
visibleTileSyncRaf = requestAnimationFrame(syncVisibleTiles);
}
function initPageHost() {
pageHost = document.createElement('inkflow-page');
pageHost.id = 'inkflow-page-host';
applyHostStyles(pageHost, {
display: 'block',
position: 'absolute',
top: '0',
left: '0',
width: '0',
height: '0',
overflow: 'visible',
'pointer-events': 'none',
visibility: 'visible',
opacity: '1',
'z-index': '2147483645',
isolation: 'isolate',
transform: 'translateZ(0)',
contain: 'style',
});
const shadow = pageHost.attachShadow({ mode: 'open' });
applyShadowStyles(
shadow,
`:host{all:initial !important;display:block !important;position:absolute !important;top:0 !important;left:0 !important;width:0 !important;height:0 !important;overflow:visible !important;pointer-events:none !important;visibility:visible !important;opacity:1 !important;z-index:2147483645 !important;isolation:isolate !important;transform:translateZ(0) !important;contain:style !important}:host([data-mode="fixed"]){position:fixed !important;top:0 !important;left:0 !important;right:0 !important;bottom:0 !important;width:100% !important;height:100% !important;overflow:hidden !important}.stage{position:absolute;top:0;left:0;transform-origin:0 0;-webkit-backface-visibility:hidden;backface-visibility:hidden;pointer-events:none}:host([data-mode="fixed"]) .stage{will-change:transform}.tile{position:absolute;pointer-events:none;contain:strict}.tile canvas{position:absolute;top:0;left:0;width:100%;height:100%;display:block;pointer-events:none}.tile canvas.hl{opacity:var(--if-hl-opacity,0.36)}`
);
tileStage = document.createElement('div');
tileStage.className = 'stage';
shadow.appendChild(tileStage);
getOverlayMountRoot().appendChild(pageHost);
}
function releaseTile(key, tile) {
if (!tile) return;
if (tile.penCanvas) {
tile.penCanvas.width = 0;
tile.penCanvas.height = 0;
}
if (tile.hlCanvas) {
tile.hlCanvas.width = 0;
tile.hlCanvas.height = 0;
}
tile.wrap.remove();
tiles.delete(key);
}
function releaseAllTiles() {
if (visibleTileSyncRaf) {
cancelAnimationFrame(visibleTileSyncRaf);
visibleTileSyncRaf = 0;
}
hasHibernatedTiles = false;
syncVisibleTileScrollListener(false);
for (const [key, tile] of tiles.entries()) {
if (tile.penCanvas) {
tile.penCanvas.width = 0;
tile.penCanvas.height = 0;
}
if (tile.hlCanvas) {
tile.hlCanvas.width = 0;
tile.hlCanvas.height = 0;
}
tile.wrap.remove();
tiles.delete(key);
}
}
function releaseTileHighlighter(tile) {
if (!tile || !tile.hlCanvas) return;
tile.hlCanvas.width = 0;
tile.hlCanvas.height = 0;
tile.hlCanvas.remove();
tile.hlCanvas = null;
tile.hlCtx = null;
}
let lastPreallocTx = NaN;
let lastPreallocTy = NaN;
let lastPreallocHl = false;
function applyRenderDprChange() {
if (liveCanvasBacked) ensureLiveCanvasBacked(true);
const targetDpr = getTargetTileDpr();
for (const tile of tiles.values()) {
if (Math.abs(tile.dpr - targetDpr) > 0.05) {
resizeTileDpr(tile, targetDpr);
}
}
evictFarOffscreenTiles();
}
function ensureTile(tx, ty, needHighlighter) {
const key = tileKey(tx, ty);
let tile = tiles.get(key);
if (!tile) {
const dpr = getTargetTileDpr();
const pxSize = Math.round(TILE_SIZE * dpr);
const left = tx * TILE_SIZE;
const top = ty * TILE_SIZE;
const wrap = document.createElement('div');
wrap.className = 'tile';
wrap.style.left = `${left}px`;
wrap.style.top = `${top}px`;
wrap.style.width = `${TILE_SIZE}px`;
wrap.style.height = `${TILE_SIZE}px`;
const penCanvas = document.createElement('canvas');
penCanvas.width = pxSize;
penCanvas.height = pxSize;
const penCtx = penCanvas.getContext('2d', { alpha: true });
penCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
wrap.appendChild(penCanvas);
tileStage.appendChild(wrap);
tile = {
key,
tx,
ty,
left,
top,
dpr,
lastUsed: ++tileAccessTick,
wrap,
penCanvas,
penCtx,
hlCanvas: null,
hlCtx: null,
};
tiles.set(key, tile);
} else {
tile.lastUsed = ++tileAccessTick;
}
if (needHighlighter && !tile.hlCanvas) {
const hlCanvas = document.createElement('canvas');
hlCanvas.className = 'hl';
hlCanvas.width = Math.round(TILE_SIZE * tile.dpr);
hlCanvas.height = Math.round(TILE_SIZE * tile.dpr);
const hlCtx = hlCanvas.getContext('2d', { alpha: true });
hlCtx.setTransform(tile.dpr, 0, 0, tile.dpr, 0, 0);
tile.wrap.insertBefore(hlCanvas, tile.penCanvas);
tile.hlCanvas = hlCanvas;
tile.hlCtx = hlCtx;
}
return tile;
}
function getTileRangeForRect(minX, minY, maxX, maxY) {
return [
Math.floor(minX / TILE_SIZE),
Math.floor(maxX / TILE_SIZE),
Math.floor(minY / TILE_SIZE),
Math.floor(maxY / TILE_SIZE),
];
}
function preallocateTilesForRect(minX, minY, maxX, maxY, isHighlighter) {
const sx = Math.floor(minX / TILE_SIZE);
const ex = Math.floor(maxX / TILE_SIZE);
const sy = Math.floor(minY / TILE_SIZE);
const ey = Math.floor(maxY / TILE_SIZE);
if (sx === ex && sy === ey && sx === lastPreallocTx && sy === lastPreallocTy && (!isHighlighter || lastPreallocHl)) {
return;
}
for (let ty = sy; ty <= ey; ty++) {
for (let tx = sx; tx <= ex; tx++) {
const existing = tiles.get(tileKey(tx, ty));
if (existing) {
existing.lastUsed = ++tileAccessTick;
if (!isHighlighter || existing.hlCanvas) continue;
}
ensureTile(tx, ty, isHighlighter);
}
}
if (sx === ex && sy === ey) {
lastPreallocTx = sx;
lastPreallocTy = sy;
lastPreallocHl = isHighlighter;
} else {
lastPreallocTx = NaN;
lastPreallocTy = NaN;
}
}
function commitStrokeToTiles(stroke) {
computeStrokeBounds(stroke);
includeStrokeInBounds(stroke);
expandCanvasExtent(stroke.minX, stroke.minY, stroke.maxX, stroke.maxY);
updatePageHostMode(false);
const isHl = stroke.tool === 'highlighter';
const targetDpr = getTargetTileDpr();
const [sx, ex, sy, ey] = getTileRangeForRect(stroke.minX, stroke.minY, stroke.maxX, stroke.maxY);
for (let ty = sy; ty <= ey; ty++) {
for (let tx = sx; tx <= ex; tx++) {
const tile = ensureTile(tx, ty, isHl);
if (targetDpr - tile.dpr >= 0.25) {
resizeTileDpr(tile, targetDpr);
} else {
const ctx = isHl ? tile.hlCtx : tile.penCtx;
renderFullStroke(ctx, stroke, tile.left, tile.top);
}
}
}
if (tiles.size > getMaxActiveTiles()) evictFarOffscreenTiles();
}
function redrawTile(tx, ty) {
const key = tileKey(tx, ty);
const tile = tiles.get(key);
const tileLeft = tx * TILE_SIZE;
const tileRight = tileLeft + TILE_SIZE;
const tileTop = ty * TILE_SIZE;
const tileBottom = tileTop + TILE_SIZE;
let hasAny = false;
let hasHl = false;
const relevant = [];
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
if (st.maxX >= tileLeft && st.minX <= tileRight && st.maxY >= tileTop && st.minY <= tileBottom) {
relevant.push(st);
hasAny = true;
if (st.tool === 'highlighter') hasHl = true;
}
}
if (!hasAny) {
releaseTile(key, tile);
return;
}
const activeTile = ensureTile(tx, ty, hasHl);
if (!hasHl && activeTile.hlCanvas) {
releaseTileHighlighter(activeTile);
}
activeTile.penCtx.save();
activeTile.penCtx.setTransform(1, 0, 0, 1, 0, 0);
activeTile.penCtx.clearRect(0, 0, activeTile.penCanvas.width, activeTile.penCanvas.height);
activeTile.penCtx.restore();
activeTile.penCtx.setTransform(activeTile.dpr, 0, 0, activeTile.dpr, 0, 0);
if (activeTile.hlCanvas) {
activeTile.hlCtx.save();
activeTile.hlCtx.setTransform(1, 0, 0, 1, 0, 0);
activeTile.hlCtx.clearRect(0, 0, activeTile.hlCanvas.width, activeTile.hlCanvas.height);
activeTile.hlCtx.restore();
activeTile.hlCtx.setTransform(activeTile.dpr, 0, 0, activeTile.dpr, 0, 0);
}
for (let i = 0; i < relevant.length; i++) {
const st = relevant[i];
const ctx = st.tool === 'highlighter' ? activeTile.hlCtx : activeTile.penCtx;
renderFullStroke(ctx, st, tileLeft, tileTop);
}
}
function redrawTileClipped(tx, ty, clipMinX, clipMinY, clipMaxX, clipMaxY, dirtyPen, dirtyHl) {
const key = tileKey(tx, ty);
let tile = tiles.get(key);
const tileLeft = tx * TILE_SIZE;
const tileRight = tileLeft + TILE_SIZE;
const tileTop = ty * TILE_SIZE;
const tileBottom = tileTop + TILE_SIZE;
let anyInTile = false;
let anyHlInTile = false;
const penHits = dirtyPen ? [] : null;
const hlHits = dirtyHl ? [] : null;
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
if (st.maxX < tileLeft || st.minX > tileRight || st.maxY < tileTop || st.minY > tileBottom) continue;
anyInTile = true;
if (st.tool === 'highlighter') anyHlInTile = true;
if (st.maxX < clipMinX || st.minX > clipMaxX || st.maxY < clipMinY || st.minY > clipMaxY) continue;
if (st.tool === 'highlighter') {
if (hlHits) hlHits.push(st);
} else {
if (penHits) penHits.push(st);
}
}
if (!anyInTile) {
releaseTile(key, tile);
return;
}
if (!tile) {
redrawTile(tx, ty);
return;
}
tile.lastUsed = ++tileAccessTick;
if (anyHlInTile && !tile.hlCanvas) {
ensureTile(tx, ty, true);
redrawTile(tx, ty);
return;
}
if (!anyHlInTile && tile.hlCanvas) {
releaseTileHighlighter(tile);
}
const cx = Math.max(0, Math.floor(clipMinX - tileLeft));
const cy = Math.max(0, Math.floor(clipMinY - tileTop));
const cx2 = Math.min(TILE_SIZE, Math.ceil(clipMaxX - tileLeft));
const cy2 = Math.min(TILE_SIZE, Math.ceil(clipMaxY - tileTop));
const cw = cx2 - cx;
const ch = cy2 - cy;
if (cw <= 0 || ch <= 0) return;
if (penHits) {
const ctx = tile.penCtx;
ctx.save();
ctx.setTransform(tile.dpr, 0, 0, tile.dpr, 0, 0);
ctx.beginPath();
ctx.rect(cx, cy, cw, ch);
ctx.clip();
ctx.clearRect(cx, cy, cw, ch);
for (let i = 0; i < penHits.length; i++) {
renderStrokeClipped(ctx, penHits[i], tileLeft, tileTop, cx, cy, cx2, cy2);
}
ctx.restore();
}
if (hlHits && tile.hlCtx) {
const ctx = tile.hlCtx;
ctx.save();
ctx.setTransform(tile.dpr, 0, 0, tile.dpr, 0, 0);
ctx.beginPath();
ctx.rect(cx, cy, cw, ch);
ctx.clip();
ctx.clearRect(cx, cy, cw, ch);
for (let i = 0; i < hlHits.length; i++) {
renderStrokeClipped(ctx, hlHits[i], tileLeft, tileTop, cx, cy, cx2, cy2);
}
ctx.restore();
}
}
function redrawDirtyRect(minX, minY, maxX, maxY, dirtyPen, dirtyHl) {
if ((!dirtyPen && !dirtyHl) || minY > maxY || minX > maxX) return;
const [sx, ex, sy, ey] = getTileRangeForRect(minX, minY, maxX, maxY);
for (let ty = sy; ty <= ey; ty++) {
for (let tx = sx; tx <= ex; tx++) {
redrawTileClipped(tx, ty, minX, minY, maxX, maxY, dirtyPen, dirtyHl);
}
}
}
function redrawStrokeDiff(prevList, nextList) {
if (nextList.length === 0) {
releaseAllTiles();
return;
}
if (prevList.length === 0) {
redrawAllTiles();
return;
}
const prevSet = new Set(prevList);
const nextSet = new Set(nextList);
let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
let dirtyPen = false, dirtyHl = false, diffCount = 0;
const mark = (st) => {
diffCount++;
if (st.minX - 2 < minX) minX = st.minX - 2;
if (st.minY - 2 < minY) minY = st.minY - 2;
if (st.maxX + 2 > maxX) maxX = st.maxX + 2;
if (st.maxY + 2 > maxY) maxY = st.maxY + 2;
if (st.tool === 'highlighter') dirtyHl = true;
else dirtyPen = true;
};
for (let i = 0; i < prevList.length; i++) {
if (!nextSet.has(prevList[i])) mark(prevList[i]);
}
for (let i = 0; i < nextList.length; i++) {
if (!prevSet.has(nextList[i])) mark(nextList[i]);
}
if (diffCount === 0) return;
const [sx, ex, sy, ey] = getTileRangeForRect(minX, minY, maxX, maxY);
if ((ex - sx + 1) * (ey - sy + 1) > 16) {
redrawAllTiles();
} else {
redrawDirtyRect(minX, minY, maxX, maxY, dirtyPen, dirtyHl);
}
}
function redrawAllTiles() {
if (strokes.length === 0) {
releaseAllTiles();
return;
}
const offset = getPageOffset();
const budget = getMaxActiveTiles();
const worldVw = cachedVw / canvasScale;
const worldVh = cachedVh / canvasScale;
const vMinX = offset.x - worldVw;
const vMaxX = offset.x + worldVw * 2;
const vMinY = offset.y - worldVh;
const vMaxY = offset.y + worldVh * 2;
const needed = new Map();
for (const tile of tiles.values()) {
needed.set(tile.key, [tile.tx, tile.ty]);
}
let skippedOffscreen = false;
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
const [sx, ex, sy, ey] = getTileRangeForRect(st.minX, st.minY, st.maxX, st.maxY);
for (let ty = sy; ty <= ey; ty++) {
for (let tx = sx; tx <= ex; tx++) {
const k = tileKey(tx, ty);
if (needed.has(k)) continue;
if (needed.size >= budget) {
const tl = tx * TILE_SIZE;
const tt = ty * TILE_SIZE;
if (tl + TILE_SIZE < vMinX || tl > vMaxX || tt + TILE_SIZE < vMinY || tt > vMaxY) {
skippedOffscreen = true;
continue;
}
}
needed.set(k, [tx, ty]);
}
}
}
if (skippedOffscreen) {
hasHibernatedTiles = true;
syncVisibleTileScrollListener(true);
}
for (const [tx, ty] of needed.values()) {
redrawTile(tx, ty);
}
evictFarOffscreenTiles();
}
let liveHost = null;
let captureEl = null;
let liveCanvas = null;
let liveCtx = null;
let predCanvas = null;
let predCtx = null;
let predVisible = false;
let predBoxSize = 96;
let predDpr = 1;
let eraserRingEl = null;
let eraserRingVisible = false;
let eraserRingSize = -1;
let eraserRingClientX = 0;
let eraserRingClientY = 0;
let liveRect = { left: 0, top: 0, width: 1, height: 1 };
let liveScaleX = 1;
let liveScaleY = 1;
function initLiveHost() {
liveHost = document.createElement('inkflow-live');
liveHost.id = 'inkflow-live-host';
applyHostStyles(liveHost, {
display: 'block',
position: 'fixed',
top: '0',
left: '0',
right: '0',
bottom: '0',
width: '100%',
height: '100%',
overflow: 'hidden',
'z-index': '2147483646',
'pointer-events': 'none',
visibility: 'visible',
opacity: '1',
isolation: 'isolate',
transform: 'translateZ(0)',
contain: 'layout style',
});
const shadow = liveHost.attachShadow({ mode: 'open' });
applyShadowStyles(
shadow,
`:host{all:initial !important;display:block !important;position:fixed !important;top:0 !important;left:0 !important;right:0 !important;bottom:0 !important;width:100% !important;height:100% !important;overflow:hidden !important;visibility:visible !important;opacity:1 !important;pointer-events:none !important;z-index:2147483646 !important;isolation:isolate !important;transform:translateZ(0) !important;contain:layout style !important}#capture{position:absolute;top:0;left:0;right:0;bottom:0;width:100%;height:100%;pointer-events:none;touch-action:auto;user-select:none;-webkit-user-select:none}#live-canvas{position:absolute;top:0;left:0;width:100%;height:100%;display:block;pointer-events:none}#pred-canvas{position:absolute;top:0;left:0;width:96px;height:96px;display:none;pointer-events:none;will-change:transform}#eraser-ring{position:absolute;top:0;left:0;display:none;border-radius:50%;box-sizing:border-box;pointer-events:none;border:1.5px solid rgba(255,255,255,0.92);box-shadow:0 0 0 1px rgba(0,0,0,0.72),inset 0 0 0 1px rgba(0,0,0,0.42);background:rgba(255,255,255,0.08);contain:layout style}#eraser-ring.visible{display:block;will-change:transform}`
);
captureEl = document.createElement('div');
captureEl.id = 'capture';
liveCanvas = document.createElement('canvas');
liveCanvas.id = 'live-canvas';
predCanvas = document.createElement('canvas');
predCanvas.id = 'pred-canvas';
eraserRingEl = document.createElement('div');
eraserRingEl.id = 'eraser-ring';
shadow.appendChild(captureEl);
shadow.appendChild(liveCanvas);
shadow.appendChild(predCanvas);
shadow.appendChild(eraserRingEl);
getOverlayMountRoot().appendChild(liveHost);
liveCanvas.width = 1;
liveCanvas.height = 1;
predCanvas.width = 1;
predCanvas.height = 1;
liveCtx = liveCanvas.getContext('2d', { alpha: true });
predCtx = predCanvas.getContext('2d', { alpha: true });
}
let liveRectDirty = true;
let liveCanvasDirty = true;
let liveCanvasBacked = false;
let liveBoundsActive = false;
let liveMinX = 0;
let liveMinY = 0;
let liveMaxX = 0;
let liveMaxY = 0;
let activeLiveFillStyle = '#1A1A1F';
function clearPredCanvas() {
if (!predVisible || !predCanvas) return;
predVisible = false;
predCanvas.style.display = 'none';
if (predCtx) {
predCtx.setTransform(1, 0, 0, 1, 0, 0);
predCtx.clearRect(0, 0, predCanvas.width, predCanvas.height);
}
}
function resetLiveBounds() {
liveBoundsActive = false;
liveMinX = Infinity;
liveMinY = Infinity;
liveMaxX = -Infinity;
liveMaxY = -Infinity;
clearPredCanvas();
}
function expandLiveBounds(x, y, pad) {
const lx = x - pad;
const ly = y - pad;
const hx = x + pad;
const hy = y + pad;
if (!liveBoundsActive) {
liveBoundsActive = true;
liveMinX = lx;
liveMinY = ly;
liveMaxX = hx;
liveMaxY = hy;
} else {
if (lx < liveMinX) liveMinX = lx;
if (ly < liveMinY) liveMinY = ly;
if (hx > liveMaxX) liveMaxX = hx;
if (hy > liveMaxY) liveMaxY = hy;
}
}
function syncLiveRect(force) {
if (!liveCanvas) return false;
if (!force && !liveRectDirty) return true;
const vv = window.visualViewport;
if (vv && vv.width > 50 && vv.height > 50 && (vv.scale > 1.02 || vv.offsetLeft !== 0 || vv.offsetTop !== 0)) {
const l = Math.floor(vv.offsetLeft);
const t = Math.floor(vv.offsetTop);
const w = Math.ceil(vv.width + (vv.offsetLeft - l)) + 1;
const h = Math.ceil(vv.height + (vv.offsetTop - t)) + 1;
liveCanvas.style.left = `${l}px`;
liveCanvas.style.top = `${t}px`;
liveCanvas.style.width = `${w}px`;
liveCanvas.style.height = `${h}px`;
liveRect = { left: l, top: t, width: w, height: h };
liveRectDirty = false;
return true;
}
liveCanvas.style.left = '0px';
liveCanvas.style.top = '0px';
liveCanvas.style.width = '100%';
liveCanvas.style.height = '100%';
const rect = liveCanvas.getBoundingClientRect();
if (rect.width < 1 || rect.height < 1) return false;
liveRect = rect;
liveRectDirty = false;
return true;
}
function ensureLiveCanvasBacked(force) {
if (!liveCanvas || !liveCtx) return;
if (!force && liveCanvasBacked && !liveCanvasDirty && !liveRectDirty) return;
if (!syncLiveRect(force || liveRectDirty || liveCanvasDirty)) return;
liveCanvasBacked = true;
liveCanvasDirty = false;
const baseDpr = Math.min(window.devicePixelRatio || 1, prefs.maxDpr || 2.0);
const vvScale = getVisualViewportScale();
const effDpr = clamp(baseDpr * Math.max(1, vvScale), baseDpr, 4.5);
const targetW = Math.max(1, Math.min(4096, Math.round(liveRect.width * effDpr)));
const targetH = Math.max(1, Math.min(4096, Math.round(liveRect.height * effDpr)));
if (liveCanvas.width !== targetW || liveCanvas.height !== targetH) {
liveCanvas.width = targetW;
liveCanvas.height = targetH;
resetLiveBounds();
}
liveScaleX = liveCanvas.width / liveRect.width;
liveScaleY = liveCanvas.height / liveRect.height;
liveCtx.setTransform(liveScaleX, 0, 0, liveScaleY, 0, 0);
}
function releaseLiveCanvasBuffer() {
if (!liveCanvas || isPointerActive || !liveCanvasBacked) return;
liveCanvas.width = 1;
liveCanvas.height = 1;
if (predCanvas) { predCanvas.width = 1; predCanvas.height = 1; predDpr = 0; }
liveCanvasBacked = false;
liveCanvasDirty = true;
resetLiveBounds();
}
function clearLiveCanvas(full) {
if (!liveCtx || !liveCanvas || !liveCanvasBacked) {
resetLiveBounds();
return;
}
if (!full && liveBoundsActive) {
const cx = Math.max(0, Math.floor(liveMinX) - 6);
const cy = Math.max(0, Math.floor(liveMinY) - 6);
const cw = Math.min(liveRect.width, Math.ceil(liveMaxX) + 6) - cx;
const ch = Math.min(liveRect.height, Math.ceil(liveMaxY) + 6) - cy;
if (cw > 0 && ch > 0) {
liveCtx.setTransform(liveScaleX, 0, 0, liveScaleY, 0, 0);
liveCtx.clearRect(cx, cy, cw, ch);
}
resetLiveBounds();
return;
}
liveCtx.save();
liveCtx.setTransform(1, 0, 0, 1, 0, 0);
liveCtx.clearRect(0, 0, liveCanvas.width, liveCanvas.height);
liveCtx.restore();
liveCtx.setTransform(liveScaleX, 0, 0, liveScaleY, 0, 0);
resetLiveBounds();
}
function updateEraserRing(clientX, clientY) {
if (!eraserRingEl) return;
const size = prefs.eraserSize;
if (size !== eraserRingSize) {
eraserRingSize = size;
eraserRingEl.style.width = `${size}px`;
eraserRingEl.style.height = `${size}px`;
}
eraserRingClientX = clientX;
eraserRingClientY = clientY;
const half = size * 0.5;
eraserRingEl.style.transform = `translate3d(${clientX - half}px, ${clientY - half}px, 0)`;
if (!eraserRingVisible) {
eraserRingVisible = true;
eraserRingEl.classList.add('visible');
}
}
function hideEraserRing() {
if (!eraserRingEl || !eraserRingVisible) return;
eraserRingVisible = false;
eraserRingEl.classList.remove('visible');
}
let captureArmed = false;
let hoverRingTimer = null;
function cancelHoverRingTimer() {
if (hoverRingTimer) {
clearTimeout(hoverRingTimer);
hoverRingTimer = null;
}
}
function scheduleHoverRingHide() {
cancelHoverRingTimer();
hoverRingTimer = setTimeout(() => {
hoverRingTimer = null;
if (!isPointerActive) {
hideEraserRing();
}
}, clampInt(prefs.hoverRingHideMs, 60, 500));
}
function onActiveStylusTouchMove(e) {
if (!isPointerActive) return;
if (isEventInUI(e)) return;
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
function armCapture() {
if (!prefs.enabled || !captureEl) return;
if (!captureArmed) {
captureArmed = true;
captureEl.style.pointerEvents = 'auto';
captureEl.style.touchAction = 'none';
window.addEventListener('touchmove', onActiveStylusTouchMove, { capture: true, passive: false });
}
}
function disarmCapture() {
cancelHoverRingTimer();
if (captureArmed && captureEl) {
captureArmed = false;
captureEl.style.pointerEvents = 'none';
captureEl.style.touchAction = 'auto';
window.removeEventListener('touchmove', onActiveStylusTouchMove, { capture: true });
}
}
let isPointerActive = false;
let activePointerId = null;
let activeMode = null;
let tempEraseActive = false;
let tempErasePrevTool = null;
let eraseDirtySnapshot = false;
let lastErasePageX = 0;
let lastErasePageY = 0;
let currentStroke = null;
let liveOriginPageX = 0;
let liveOriginPageY = 0;
let liveStrokeScale = 1.0;
let liveStrokeVvScale = 1.0;
let activeEraseModeOverride = null;
let smoothX = 0;
let smoothY = 0;
let smoothP = 0.5;
let lastSampleTime = 0;
let strokeStartTime = 0;
let strokeDistAccum = 0;
let holdTimer = null;
let holdOriginClientX = 0;
let holdOriginClientY = 0;
let holdLatestClientX = 0;
let holdLatestClientY = 0;
let suppressNativeUntil = 0;
function isEventInUI(e) {
if (!uiHost) return false;
if (e.target === uiHost) return true;
if (typeof e.composedPath === 'function') {
const path = e.composedPath();
for (let i = 0; i < path.length; i++) {
if (path[i] === uiHost) return true;
}
}
return false;
}
function isWritingPointer(e) {
if (e.pointerType === 'touch') return false;
if (e.pointerType === 'pen') return true;
if (e.pointerType === 'mouse' && !prefs.stylusOnly) return true;
return false;
}
function isHardwareEraser(e) {
if (e.pointerType !== 'pen') return false;
return e.button === 5 || (e.buttons & 32) !== 0 || e.button === 2 || (e.buttons & 2) !== 0;
}
function cancelHoldTimer() {
if (holdTimer) {
clearTimeout(holdTimer);
holdTimer = null;
}
}
function triggerSilentHoldToErase() {
holdTimer = null;
if (!isPointerActive || activeMode !== 'draw') return;
currentStroke = null;
scribbleTracker = null;
clearLiveCanvas();
triggerHaptic(14);
tempEraseActive = true;
tempErasePrevTool = prefs.activeTool;
activeMode = 'erase';
activeEraseModeOverride = null;
eraseDirtySnapshot = false;
updateToolButtonStates('eraser');
updateEraserRing(holdLatestClientX, holdLatestClientY);
const offset = getPageOffset();
const px = offset.x + holdLatestClientX / canvasScale;
const py = offset.y + holdLatestClientY / canvasScale;
lastErasePageX = px;
lastErasePageY = py;
performEraseSegment(px, py, px, py);
}
function blurFocusedInput() {
const ae = document.activeElement;
if (!ae || ae === document.body || ae === document.documentElement) return;
if (uiHost && (ae === uiHost || uiHost.contains(ae))) return;
try {
ae.blur();
} catch (_) {}
}
function getNormalizedPressure(e) {
if (e.pointerType === 'pen') {
const p = e.pressure;
if (p > 0 && (p !== 0.5 || hasRealPressure)) {
hasRealPressure = true;
return normalizeRawPressure(p);
}
if (p > 0) return normalizeRawPressure(p);
}
return 0;
}
let scribbleTracker = null;
function initScribbleTracker(px, py, t0, tool, style) {
if (!prefs.scribbleToEraseEnabled || tool !== 'pen' || strokes.length === 0) return null;
return {
ax: px, ay: py, at: t0,
ux: 0, uy: 0, hasDir: false,
px, py, pt: t0, peakProj: 0,
legs: [],
disabled: false,
isPencil: style === 'pencil',
lastLiveCheckPts: 0,
};
}
function getScribbleZoomAdapt(effZoom) {
return clamp(Math.pow(Math.max(0.25, effZoom), 0.42), 0.72, 1.85);
}
function evalScribbleLegs(allLegs, totalLen, strokeT0, effZoom, strokeSize, minRev) {
const needLegs = minRev + 1;
if (allLegs.length < needLegs) return null;
const invS = 1 / Math.max(0.2, effZoom);
const zScale = getScribbleZoomAdapt(effZoom);
const uUnit = invS * zScale;
let runStart = allLegs.length - 1;
while (runStart > 0) {
const a = allLegs[runStart - 1], b = allLegs[runStart];
if (a.ux * b.ux + a.uy * b.uy <= -0.74) runStart--;
else break;
}
const runCount = allLegs.length - runStart;
if (runCount < needLegs) return null;
let runLen = 0;
for (let i = runStart; i < allLegs.length; i++) runLen += allLegs[i].len;
if (runLen < totalLen * 0.72) return null;
const win = allLegs.slice(-needLegs);
const lenW = win.length;
let dotSum = 0;
for (let i = 1; i < lenW; i++) {
dotSum += win[i - 1].ux * win[i].ux + win[i - 1].uy * win[i].uy;
}
if (dotSum / (lenW - 1) > -0.85) return null;
let cLen = 0;
let cMinX = Infinity, cMinY = Infinity, cMaxX = -Infinity, cMaxY = -Infinity;
for (let i = 0; i < lenW; i++) {
const l = win[i];
cLen += l.len;
if (l.x0 < cMinX) cMinX = l.x0; if (l.x1 < cMinX) cMinX = l.x1;
if (l.x0 > cMaxX) cMaxX = l.x0; if (l.x1 > cMaxX) cMaxX = l.x1;
if (l.y0 < cMinY) cMinY = l.y0; if (l.y1 < cMinY) cMinY = l.y1;
if (l.y0 > cMaxY) cMaxY = l.y0; if (l.y1 > cMaxY) cMaxY = l.y1;
}
const avgLeg = cLen / lenW;
if (avgLeg < 18 * uUnit) return null;
const cDur = Math.max(1, win[lenW - 1].t1 - win[0].t0);
const totalDur = Math.max(1, win[lenW - 1].t1 - strokeT0);
if (totalDur > 2100 || cDur > 1500) return null;
const minSpeedDip = 0.28 * clamp(Math.pow(Math.max(0.25, effZoom), 0.22), 0.78, 1.35);
if ((cLen * effZoom) / cDur < minSpeedDip) return null;
const cDiag = Math.max(1e-3, Math.hypot(cMaxX - cMinX, cMaxY - cMinY));
if (cDiag < 20 * uUnit) return null;
const minDens = minRev <= 2 ? 2.30 : minRev === 3 ? 2.70 : 3.10;
if (cLen / cDiag < minDens) return null;
let xPos = 0, xNeg = 0;
for (let i = 0; i < lenW; i++) {
const ldx = win[i].x1 - win[i].x0;
if (ldx > 1.0 * uUnit) xPos++;
else if (ldx < -1.0 * uUnit) xNeg++;
}
const netX = Math.abs(win[lenW - 1].x1 - win[0].x0);
if ((xPos >= lenW - 1 && xNeg === 0 && netX >= 12 * uUnit) || (xNeg >= lenW - 1 && xPos === 0 && netX >= 12 * uUnit)) return null;
const ux0 = win[0].ux, uy0 = win[0].uy;
const px0 = -uy0, py0 = ux0;
const xPad = 2.0 * uUnit;
const maxPerpGap = Math.max(12.0 * uUnit, avgLeg * 0.44);
let xOvHits = 0;
for (let i = 0; i < lenW - 2; i++) {
const a = win[i], b = win[i + 2];
const ax0 = a.x0 < a.x1 ? a.x0 : a.x1, ax1 = a.x0 > a.x1 ? a.x0 : a.x1;
const bx0 = b.x0 < b.x1 ? b.x0 : b.x1, bx1 = b.x0 > b.x1 ? b.x0 : b.x1;
if (ax1 + xPad >= bx0 && bx1 + xPad >= ax0) xOvHits++;
const pa0 = a.x0 * ux0 + a.y0 * uy0, pa1 = a.x1 * ux0 + a.y1 * uy0;
const pb0 = b.x0 * ux0 + b.y0 * uy0, pb1 = b.x1 * ux0 + b.y1 * uy0;
const loA = pa0 < pa1 ? pa0 : pa1, hiA = pa0 > pa1 ? pa0 : pa1;
const loB = pb0 < pb1 ? pb0 : pb1, hiB = pb0 > pb1 ? pb0 : pb1;
const ov = (hiA < hiB ? hiA : hiB) - (loA > loB ? loA : loB);
const minSpan = Math.max(1e-3, Math.min(hiA - loA, hiB - loB));
if (ov < minSpan * 0.45) return null;
const maP = ((a.x0 + a.x1) * 0.5) * px0 + ((a.y0 + a.y1) * 0.5) * py0;
const mbP = ((b.x0 + b.x1) * 0.5) * px0 + ((b.y0 + b.y1) * 0.5) * py0;
if (Math.abs(mbP - maP) > maxPerpGap) return null;
}
if (xOvHits === 0) return null;
const m0x = (win[0].x0 + win[0].x1) * 0.5, m0y = (win[0].y0 + win[0].y1) * 0.5;
const m1x = (win[lenW - 1].x0 + win[lenW - 1].x1) * 0.5, m1y = (win[lenW - 1].y0 + win[lenW - 1].y1) * 0.5;
const driftRatio = Math.hypot(m1x - m0x, m1y - m0y) / avgLeg;
if (driftRatio > 0.85) return null;
if (driftRatio > 0.35) {
let pSum = 0, pCnt = 0, nSum = 0, nCnt = 0;
for (let i = 0; i < lenW; i++) {
const ldx = win[i].x1 - win[i].x0;
if (ldx > 1.0 * uUnit) { pSum += ldx; pCnt++; }
else if (ldx < -1.0 * uUnit) { nSum -= ldx; nCnt++; }
}
if (!pCnt || !nCnt) return null;
const pAvg = pSum / pCnt, nAvg = nSum / nCnt;
const loS = pAvg < nAvg ? pAvg : nAvg, hiS = pAvg > nAvg ? pAvg : nAvg;
if (loS < hiS * 0.42) return null;
}
const hitPad = Math.min(5.5 * invS, Math.max(2.5 * invS, strokeSize * 0.75));
const corePad = 2.0 * invS;
const sMinX = cMinX - hitPad, sMaxX = cMaxX + hitPad, sMinY = cMinY - hitPad, sMaxY = cMaxY + hitPad;
const candidates = [];
for (let i = 0; i < strokes.length; i++) {
const t = strokes[i];
if (t.maxX < sMinX || t.minX > sMaxX || t.maxY < sMinY || t.minY > sMaxY) continue;
candidates.push(i);
}
if (candidates.length === 0) return null;
const hitSet = new Set();
let legsHitting = 0, legsCrossing = 0, legsCore = 0;
for (let li = 0; li < lenW; li++) {
const l = win[li];
const lMinX = (l.x0 < l.x1 ? l.x0 : l.x1) - hitPad;
const lMaxX = (l.x0 > l.x1 ? l.x0 : l.x1) + hitPad;
const lMinY = (l.y0 < l.y1 ? l.y0 : l.y1) - hitPad;
const lMaxY = (l.y0 > l.y1 ? l.y0 : l.y1) + hitPad;
const tx0 = l.x0 + (l.x1 - l.x0) * 0.14, ty0 = l.y0 + (l.y1 - l.y0) * 0.14;
const tx1 = l.x1 - (l.x1 - l.x0) * 0.14, ty1 = l.y1 - (l.y1 - l.y0) * 0.14;
let legHit = false, legCross = false, legCore = false;
for (let ci = 0; ci < candidates.length; ci++) {
const idx = candidates[ci];
const target = strokes[idx];
if (target.maxX < lMinX || target.minX > lMaxX || target.maxY < lMinY || target.minY > lMaxY) continue;
const tPts = target.pts;
let hit = false, crossed = false, core = false;
if (tPts.length === 1) {
const p = tPts[0];
const th = hitPad + p.r;
if (distPointToSegSq(p.x, p.y, tx0, ty0, tx1, ty1) <= th * th) {
hit = true; crossed = true; core = true;
}
} else {
for (let j = 1; j < tPts.length; j++) {
const a = tPts[j - 1], b = tPts[j];
const rMax = a.r > b.r ? a.r : b.r;
const pad = hitPad + rMax;
if ((a.x > b.x ? a.x : b.x) + pad < lMinX || (a.x < b.x ? a.x : b.x) - pad > lMaxX) continue;
if ((a.y > b.y ? a.y : b.y) + pad < lMinY || (a.y < b.y ? a.y : b.y) - pad > lMaxY) continue;
if (segmentsIntersect(l.x0, l.y0, l.x1, l.y1, a.x, a.y, b.x, b.y)) {
hit = true; crossed = true; core = true; break;
}
const d2 = distSegToSegSq(tx0, ty0, tx1, ty1, a.x, a.y, b.x, b.y);
const cPad = corePad + rMax;
if (d2 <= cPad * cPad) {
hit = true; core = true;
} else if (d2 <= pad * pad) {
hit = true;
}
}
}
if (hit) {
hitSet.add(idx);
legHit = true;
if (crossed) legCross = true;
if (core) legCore = true;
}
}
if (legHit) legsHitting++;
if (legCross) legsCrossing++;
if (legCore) legsCore++;
}
const minHitLegs = minRev <= 2 ? 2 : 3;
if (hitSet.size === 0 || legsHitting < minHitLegs || legsHitting / lenW < 0.70) return null;
if (legsCrossing < 2 && legsCore < minHitLegs) return null;
return hitSet;
}
function commitScribbleErase(hitSet, scribLegs, liveClientX, liveClientY, continueErasing) {
const scribMode = prefs.scribbleEraseMode === 'partial' ? 'partial' : 'stroke';
if (scribMode === 'partial' && scribLegs && scribLegs.length > 0) {
const effZoom = Math.max(0.2, (liveStrokeScale || canvasScale || 1) * (liveStrokeVvScale || 1));
const effInvS = 1 / effZoom;
const scribEr = Math.max((prefs.eraserSize * 0.5) * effInvS, 9 * effInvS);
eraseDirtySnapshot = false;
const scribSegs = [];
for (let i = 0; i < scribLegs.length; i++) {
const l = scribLegs[i];
scribSegs.push(l.x0, l.y0, l.x1, l.y1);
}
performEraseBatch(scribSegs, scribLegs.length, 'partial', scribEr);
flushEraseRepaint();
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
clearLiveCanvas();
updateHistoryButtons();
triggerHaptic(16);
scheduleAutoSave();
} else {
pushUndoSnapshot();
const remaining = [];
let dMinX = Infinity, dMinY = Infinity, dMaxX = -Infinity, dMaxY = -Infinity;
let dirtyPen = false, dirtyHl = false;
for (let i = 0; i < strokes.length; i++) {
const target = strokes[i];
if (hitSet.has(i)) {
if (target.minX - 2 < dMinX) dMinX = target.minX - 2;
if (target.minY - 2 < dMinY) dMinY = target.minY - 2;
if (target.maxX + 2 > dMaxX) dMaxX = target.maxX + 2;
if (target.maxY + 2 > dMaxY) dMaxY = target.maxY + 2;
if (target.tool === 'highlighter') dirtyHl = true;
else dirtyPen = true;
} else {
remaining.push(target);
}
}
strokes = remaining;
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
redrawDirtyRect(dMinX, dMinY, dMaxX, dMaxY, dirtyPen, dirtyHl);
clearLiveCanvas();
updateHistoryButtons();
triggerHaptic(16);
scheduleAutoSave();
}
if (continueErasing) {
cancelHoldTimer();
currentStroke = null;
scribbleTracker = null;
tempEraseActive = true;
tempErasePrevTool = prefs.activeTool;
activeEraseModeOverride = scribMode;
activeMode = 'erase';
eraseDirtySnapshot = true;
updateToolButtonStates('eraser');
updateEraserRing(liveClientX, liveClientY);
const offset = getPageOffset();
lastErasePageX = offset.x + liveClientX / canvasScale;
lastErasePageY = offset.y + liveClientY / canvasScale;
}
}
function feedScribbleTracker(tr, x, y, now, tiltX, tiltY, effZoom, strokeSize, clientX, clientY) {
if (!tr || tr.disabled) return false;
if (tr.isPencil && prefs.pencilTiltShading && Math.hypot(tiltX || 0, tiltY || 0) >= 24) {
tr.disabled = true;
return false;
}
if (now - strokeStartTime > 2100 || tr.legs.length > 10) {
tr.disabled = true;
return false;
}
const uUnit = getScribbleZoomAdapt(effZoom) / Math.max(0.2, effZoom);
const minLeg = 11.0 * uUnit;
const minRev = clampInt(prefs.scribbleMinReversals, 2, 4);
const dx = x - tr.ax, dy = y - tr.ay;
const dist = Math.hypot(dx, dy);
if (!tr.hasDir) {
if (dist >= minLeg) {
tr.ux = dx / dist; tr.uy = dy / dist;
tr.hasDir = true;
tr.px = x; tr.py = y; tr.pt = now; tr.peakProj = dist;
}
return false;
}
const proj = dx * tr.ux + dy * tr.uy;
if (proj > tr.peakProj) {
tr.peakProj = proj;
tr.px = x; tr.py = y; tr.pt = now;
const dp = Math.hypot(tr.px - tr.ax, tr.py - tr.ay);
if (dp >= minLeg) {
tr.ux = (tr.px - tr.ax) / dp;
tr.uy = (tr.py - tr.ay) / dp;
}
if (tr.legs.length >= minRev && dp >= 20 * uUnit && currentStroke && currentStroke.pts.length - tr.lastLiveCheckPts >= 3) {
tr.lastLiveCheckPts = currentStroke.pts.length;
const cand = tr.legs.slice();
cand.push({ x0: tr.ax, y0: tr.ay, x1: tr.px, y1: tr.py, ux: tr.ux, uy: tr.uy, len: dp, t0: tr.at, t1: tr.pt });
const hitSet = evalScribbleLegs(cand, strokeDistAccum, strokeStartTime, effZoom, strokeSize, minRev);
if (hitSet) {
commitScribbleErase(hitSet, cand, clientX, clientY, true);
return true;
}
}
} else {
const bdx = x - tr.px, bdy = y - tr.py;
const bdist = Math.hypot(bdx, bdy);
const balong = -(bdx * tr.ux + bdy * tr.uy);
if (bdist >= minLeg && balong >= minLeg * 0.60) {
const ll = Math.hypot(tr.px - tr.ax, tr.py - tr.ay);
if (ll >= minLeg) {
tr.legs.push({ x0: tr.ax, y0: tr.ay, x1: tr.px, y1: tr.py, ux: tr.ux, uy: tr.uy, len: ll, t0: tr.at, t1: tr.pt });
if (tr.legs.length >= minRev + 1) {
const hitSet = evalScribbleLegs(tr.legs, strokeDistAccum, strokeStartTime, effZoom, strokeSize, minRev);
if (hitSet) {
commitScribbleErase(hitSet, tr.legs, clientX, clientY, true);
return true;
}
}
}
tr.ax = tr.px; tr.ay = tr.py; tr.at = tr.pt;
tr.ux = bdx / bdist; tr.uy = bdy / bdist;
tr.px = x; tr.py = y; tr.pt = now; tr.peakProj = bdist;
}
}
return false;
}
function tryScribbleOnPenUp(stroke, tr) {
if (!tr || tr.disabled || stroke.tool !== 'pen' || strokes.length === 0) return false;
const effZoom = Math.max(0.2, (liveStrokeScale || canvasScale || 1) * (liveStrokeVvScale || 1));
const minLeg = 11.0 * getScribbleZoomAdapt(effZoom) / effZoom;
const minRev = clampInt(prefs.scribbleMinReversals, 2, 4);
if (tr.hasDir) {
const ll = Math.hypot(tr.px - tr.ax, tr.py - tr.ay);
if (ll >= minLeg) {
tr.legs.push({ x0: tr.ax, y0: tr.ay, x1: tr.px, y1: tr.py, ux: tr.ux, uy: tr.uy, len: ll, t0: tr.at, t1: tr.pt });
}
}
if (tr.legs.length < minRev + 1) return false;
const hitSet = evalScribbleLegs(tr.legs, strokeDistAccum, strokeStartTime, effZoom, stroke.size, minRev);
if (!hitSet) return false;
commitScribbleErase(hitSet, tr.legs, 0, 0, false);
return true;
}
function beginStroke(e) {
const tool = prefs.activeTool;
const slot = getActiveColorSlot(tool);
const offset = getPageOffset();
liveOriginPageX = offset.x;
liveOriginPageY = offset.y;
liveStrokeScale = canvasScale;
liveStrokeVvScale = getVisualViewportScale();
const effZoom = Math.max(0.2, liveStrokeScale * liveStrokeVvScale);
const sizeScale = prefs.zoomAdaptiveSize ? clamp(1 / effZoom, 0.18, 2.5) : 1.0;
const px = offset.x + e.clientX / liveStrokeScale;
const py = offset.y + e.clientY / liveStrokeScale;
const pCurved = getNormalizedPressure(e);
smoothX = px;
smoothY = py;
smoothP = pCurved;
lastSampleTime = e.timeStamp || performance.now();
strokeStartTime = lastSampleTime;
strokeDistAccum = 0;
const style = tool === 'pen' ? prefs.penStyle : 'uniform';
const rawSize = tool === 'highlighter' ? prefs.highlighterSize : prefs.penSize;
const meta = {
tool,
style,
size: rawSize * sizeScale,
sizeScale,
color: slot.hex,
opacity: clamp(slot.alpha, 0, 1),
nibAngle: style === 'calligraphy' ? (prefs.calligraphyAngle * Math.PI) / 180 : undefined,
grain: style === 'pencil' ? prefs.pencilGrain : undefined,
pts: [],
minX: px,
minY: py,
maxX: px,
maxY: py,
};
const r0 = computeStrokeRadius(meta, smoothP, 0, 0, 0, e.tiltX || 0, e.tiltY || 0, 0);
meta.pts.push({ x: px, y: py, r: r0 });
currentStroke = meta;
scribbleTracker = initScribbleTracker(px, py, lastSampleTime, tool, style);
lastPreallocTx = NaN;
lastPreallocTy = NaN;
const prePad = Math.max(r0, (prefs.maxPressureSize || 14) * sizeScale * 0.5) + 16 * sizeScale;
preallocateTilesForRect(px - prePad, py - prePad, px + prePad, py + prePad, tool === 'highlighter');
const hlOpacity = clamp((prefs.highlighterOpacity ?? 36) / 100, 0.1, 0.85);
const pencilOpacity = tool === 'pen' && style === 'pencil' ? 0.90 : 1.0;
const liveOpacity = tool === 'highlighter' ? hlOpacity * meta.opacity : meta.opacity * pencilOpacity;
liveCanvas.style.opacity = String(liveOpacity);
if (predCanvas) predCanvas.style.opacity = String(liveOpacity);
clearLiveCanvas(false);
const s = liveStrokeScale;
const ox = liveOriginPageX + liveRect.left / s;
const oy = liveOriginPageY + liveRect.top / s;
liveCtx.setTransform(liveScaleX * s, 0, 0, liveScaleY * s, 0, 0);
activeLiveFillStyle = resolveStrokeFill(liveCtx, meta, ox, oy);
if (isUniformStrokeStyle(meta)) {
liveCtx.globalAlpha = 1.0;
renderUniformStrokePath(liveCtx, meta, 0, 0, ox, oy);
} else {
liveCtx.fillStyle = activeLiveFillStyle;
liveCtx.globalAlpha = 1.0;
liveCtx.beginPath();
appendStrokeSlice(liveCtx, meta, 0, 0, ox, oy);
liveCtx.fill('nonzero');
}
expandLiveBounds((px - ox) * s, (py - oy) * s, (r0 + 3) * s);
cancelHoldTimer();
if (prefs.holdToEraseEnabled && e.pointerType === 'pen') {
holdOriginClientX = e.clientX;
holdOriginClientY = e.clientY;
holdLatestClientX = e.clientX;
holdLatestClientY = e.clientY;
holdTimer = setTimeout(triggerSilentHoldToErase, prefs.holdToEraseMs);
}
}
function renderPredTip(tip, tx1, ty1, ox, oy, s, isChisel) {
if (!predCanvas || !predCtx || !currentStroke) return;
const tx0 = tip.x - ox;
const ty0 = tip.y - oy;
const x0Css = tx0 * s, y0Css = ty0 * s;
const x1Css = tx1 * s, y1Css = ty1 * s;
const pad = Math.ceil((tip.r + 4) * s);
const left = Math.floor((x0Css < x1Css ? x0Css : x1Css) - pad);
const top = Math.floor((y0Css < y1Css ? y0Css : y1Css) - pad);
const needW = Math.ceil((x0Css > x1Css ? x0Css : x1Css) + pad) - left;
const needH = Math.ceil((y0Css > y1Css ? y0Css : y1Css) + pad) - top;
const box = Math.max(96, needW, needH);
const baseDpr = Math.min(window.devicePixelRatio || 1, prefs.maxDpr || 2.0);
const dpr = clamp(baseDpr * Math.max(1, getVisualViewportScale()), baseDpr, 4.0);
if (box !== predBoxSize || Math.abs(dpr - predDpr) > 0.05 || predCanvas.width <= 1) {
predBoxSize = box;
predDpr = dpr;
predCanvas.style.width = `${box}px`;
predCanvas.style.height = `${box}px`;
predCanvas.width = Math.round(box * dpr);
predCanvas.height = Math.round(box * dpr);
}
predCtx.setTransform(1, 0, 0, 1, 0, 0);
predCtx.clearRect(0, 0, predCanvas.width, predCanvas.height);
predCtx.setTransform(dpr * s, 0, 0, dpr * s, -left * dpr, -top * dpr);
predCtx.globalAlpha = 1.0;
if (isUniformStrokeStyle(currentStroke)) {
predCtx.strokeStyle = currentStroke.color;
predCtx.lineWidth = Math.max(0.25, tip.r * 2);
predCtx.lineCap = 'round';
predCtx.beginPath();
predCtx.moveTo(tx0, ty0);
predCtx.lineTo(tx1, ty1);
predCtx.stroke();
} else {
predCtx.fillStyle = activeLiveFillStyle;
predCtx.beginPath();
if (isChisel) {
const nibRad = typeof currentStroke.nibAngle === 'number' ? currentStroke.nibAngle : (-38 * Math.PI) / 180;
appendChiselSegmentCW(predCtx, tx0, ty0, tip.r, tx1, ty1, tip.r, Math.cos(nibRad), Math.sin(nibRad));
} else {
appendCapsuleCW(predCtx, tx0, ty0, tip.r, tx1, ty1, tip.r);
}
predCtx.fill('nonzero');
}
predCanvas.style.transform = `translate3d(${left + liveRect.left}px,${top + liveRect.top}px,0)`;
if (!predVisible) {
predVisible = true;
predCanvas.style.display = 'block';
}
}
function processDrawEvents(events, predictedEvent) {
if (!currentStroke) return;
const pts = currentStroke.pts;
const baseSmooth = prefs.smoothing / 100;
const smoothSetting =
currentStroke.tool === 'pen' && (currentStroke.style === 'monoline' || currentStroke.style === 'brush')
? Math.min(0.56, baseSmooth + 0.08)
: baseSmooth;
const isPencil = currentStroke.tool === 'pen' && currentStroke.style === 'pencil';
const isChisel = currentStroke.tool === 'pen' && currentStroke.style === 'calligraphy';
const isUniform = isUniformStrokeStyle(currentStroke);
const prevIdx = pts.length - 1;
const tremorLimit = clamp(prefs.holdTremorPx ?? 8.5, 3, 20);
const s = liveStrokeScale;
const invS = 1 / s;
const ox = liveOriginPageX + liveRect.left * invS;
const oy = liveOriginPageY + liveRect.top * invS;
let added = false;
let lastVel = 0;
const anchorPt = pts[prevIdx];
const axCss = (anchorPt.x - ox) * s;
const ayCss = (anchorPt.y - oy) * s;
const arCss = (anchorPt.r + 6) * s;
let dirtyMinX = axCss - arCss;
let dirtyMinY = ayCss - arCss;
let dirtyMaxX = axCss + arCss;
let dirtyMaxY = ayCss + arCss;
for (let i = 0; i < events.length; i++) {
const ev = events[i];
if (holdTimer) {
holdLatestClientX = ev.clientX;
holdLatestClientY = ev.clientY;
const moveDist = Math.hypot(ev.clientX - holdOriginClientX, ev.clientY - holdOriginClientY) * liveStrokeVvScale;
if (moveDist > tremorLimit) {
cancelHoldTimer();
}
}
const rawX = liveOriginPageX + ev.clientX * invS;
const rawY = liveOriginPageY + ev.clientY * invS;
const now = ev.timeStamp || performance.now();
const dt = Math.max(0.5, now - lastSampleTime);
const rawDx = rawX - smoothX;
const rawDy = rawY - smoothY;
const rawDist = Math.hypot(rawDx, rawDy);
const effS = s * liveStrokeVvScale;
const velocity = (rawDist * effS) / dt;
let nx = rawX;
let ny = rawY;
if (smoothSetting > 0.001) {
const speedFactor = clamp((velocity - 0.25) / 1.6, 0, 1);
const effSmooth = smoothSetting * (1.25 - 1.15 * speedFactor);
const alpha = clamp(1 - effSmooth, 0.35, 1.0);
nx = smoothX + (rawX - smoothX) * alpha;
ny = smoothY + (rawY - smoothY) * alpha;
}
const pTarget = getNormalizedPressure(ev);
const tau = pTarget >= smoothP ? 10 : 16;
const pK = 1 - Math.exp(-Math.min(dt, 40) / tau);
const nextP = smoothP + (pTarget - smoothP) * pK;
const dx = nx - smoothX;
const dy = ny - smoothY;
const stepDist = Math.hypot(dx, dy);
if (stepDist * effS < 0.75 && Math.abs(nextP - smoothP) < 0.012) {
continue;
}
smoothX = nx;
smoothY = ny;
smoothP = nextP;
lastSampleTime = now;
strokeDistAccum += stepDist;
lastVel = velocity;
const r = computeStrokeRadius(
currentStroke,
smoothP,
velocity,
dx,
dy,
ev.tiltX || 0,
ev.tiltY || 0,
strokeDistAccum
);
pts.push({ x: nx, y: ny, r });
if (isPencil) expandStrokeChunk(currentStroke, pts.length - 1);
if (scribbleTracker && !scribbleTracker.disabled) {
if (feedScribbleTracker(scribbleTracker, nx, ny, now, ev.tiltX || 0, ev.tiltY || 0, effS, currentStroke.size, ev.clientX, ev.clientY)) {
return;
}
}
const lx = (nx - ox) * s;
const ly = (ny - oy) * s;
const pad = (r + 8) * s;
expandLiveBounds(lx, ly, pad);
if (lx - pad < dirtyMinX) dirtyMinX = lx - pad;
if (ly - pad < dirtyMinY) dirtyMinY = ly - pad;
if (lx + pad > dirtyMaxX) dirtyMaxX = lx + pad;
if (ly + pad > dirtyMaxY) dirtyMaxY = ly + pad;
added = true;
}
if (!added) {
if (predVisible) clearPredCanvas();
return;
}
liveCtx.setTransform(liveScaleX * s, 0, 0, liveScaleY * s, 0, 0);
liveCtx.globalAlpha = 1.0;
if (isUniform) {
renderUniformStrokePath(liveCtx, currentStroke, prevIdx + 1, pts.length - 1, ox, oy);
} else if (isPencil) {
liveCtx.fillStyle = activeLiveFillStyle;
const cx = Math.max(0, Math.floor(dirtyMinX));
const cy = Math.max(0, Math.floor(dirtyMinY));
const cw = Math.min(liveRect.width, Math.ceil(dirtyMaxX)) - cx;
const ch = Math.min(liveRect.height, Math.ceil(dirtyMaxY)) - cy;
if (cw > 0 && ch > 0) {
const ux = cx * invS, uy = cy * invS, uw = cw * invS, uh = ch * invS;
liveCtx.save();
liveCtx.beginPath();
liveCtx.rect(ux, uy, uw, uh);
liveCtx.clip();
liveCtx.clearRect(ux, uy, uw, uh);
liveCtx.beginPath();
appendStrokeSliceClipped(liveCtx, currentStroke, ox, oy, ux, uy, ux + uw, uy + uh);
liveCtx.fill('nonzero');
liveCtx.restore();
}
} else {
liveCtx.fillStyle = activeLiveFillStyle;
liveCtx.beginPath();
appendStrokeSlice(liveCtx, currentStroke, prevIdx + 1, pts.length - 1, ox, oy);
liveCtx.fill('nonzero');
}
if (predictedEvent && prefs.stylusPrediction && !isPencil && lastVel >= 0.32 && pts.length >= 2) {
const tip = pts[pts.length - 1];
const tx0 = tip.x - ox;
const ty0 = tip.y - oy;
let tx1 = (predictedEvent.clientX - liveRect.left) * invS;
let ty1 = (predictedEvent.clientY - liveRect.top) * invS;
const pdx = tx1 - tx0;
const pdy = ty1 - ty0;
const pDist = Math.hypot(pdx, pdy);
const minPred = 1.5 * invS;
const maxPred = 16 * invS;
if (pDist >= minPred) {
if (pDist > maxPred) {
const k = maxPred / pDist;
tx1 = tx0 + pdx * k;
ty1 = ty0 + pdy * k;
}
renderPredTip(tip, tx1, ty1, ox, oy, s, isChisel);
} else if (predVisible) {
clearPredCanvas();
}
} else if (predVisible) {
clearPredCanvas();
}
}
function finishStroke() {
cancelHoldTimer();
const tr = scribbleTracker;
scribbleTracker = null;
if (!currentStroke) {
clearLiveCanvas();
return;
}
const st = currentStroke;
currentStroke = null;
if (tryScribbleOnPenUp(st, tr)) {
return;
}
applyExitTaper(st);
pushUndoSnapshot();
strokes.push(st);
commitStrokeToTiles(st);
clearLiveCanvas();
scheduleAutoSave();
}
let eraseDirty = {
pending: false,
minX: Infinity,
minY: Infinity,
maxX: -Infinity,
maxY: -Infinity,
pen: false,
hl: false,
rafId: 0,
};
function markEraseDirty(minX, minY, maxX, maxY, isHl) {
if (minX < eraseDirty.minX) eraseDirty.minX = minX;
if (minY < eraseDirty.minY) eraseDirty.minY = minY;
if (maxX > eraseDirty.maxX) eraseDirty.maxX = maxX;
if (maxY > eraseDirty.maxY) eraseDirty.maxY = maxY;
if (isHl) eraseDirty.hl = true;
else eraseDirty.pen = true;
eraseDirty.pending = true;
}
function flushEraseRepaint() {
if (eraseDirty.rafId) {
cancelAnimationFrame(eraseDirty.rafId);
eraseDirty.rafId = 0;
}
if (!eraseDirty.pending) return;
const minX = eraseDirty.minX;
const minY = eraseDirty.minY;
const maxX = eraseDirty.maxX;
const maxY = eraseDirty.maxY;
const dirtyPen = eraseDirty.pen;
const dirtyHl = eraseDirty.hl;
eraseDirty.pending = false;
eraseDirty.minX = Infinity;
eraseDirty.minY = Infinity;
eraseDirty.maxX = -Infinity;
eraseDirty.maxY = -Infinity;
eraseDirty.pen = false;
eraseDirty.hl = false;
redrawDirtyRect(minX, minY, maxX, maxY, dirtyPen, dirtyHl);
}
function scheduleEraseRepaint() {
if (!eraseDirty.pending || eraseDirty.rafId) return;
eraseDirty.rafId = requestAnimationFrame(() => {
eraseDirty.rafId = 0;
flushEraseRepaint();
});
}
function ensureEraseSnapshot() {
if (!eraseDirtySnapshot) {
pushUndoSnapshot();
eraseDirtySnapshot = true;
}
}
const eraseSegBuf = [];
function performEraseBatch(segs, segCount, modeOverride, radiusOverride) {
if (strokes.length === 0 || segCount <= 0) return;
const effMode = modeOverride || activeEraseModeOverride || prefs.eraserMode;
const er = radiusOverride !== undefined ? radiusOverride : (prefs.eraserSize * 0.5) / canvasScale;
let batchMinX = Infinity, batchMinY = Infinity, batchMaxX = -Infinity, batchMaxY = -Infinity;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
const x0 = segs[o], y0 = segs[o + 1], x1 = segs[o + 2], y1 = segs[o + 3];
const lx = x0 < x1 ? x0 : x1;
const hx = x0 > x1 ? x0 : x1;
const ly = y0 < y1 ? y0 : y1;
const hy = y0 > y1 ? y0 : y1;
if (lx < batchMinX) batchMinX = lx;
if (hx > batchMaxX) batchMaxX = hx;
if (ly < batchMinY) batchMinY = ly;
if (hy > batchMaxY) batchMaxY = hy;
}
batchMinX -= er;
batchMaxX += er;
batchMinY -= er;
batchMaxY += er;
let modified = false;
if (effMode === 'stroke') {
const remaining = [];
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
if (st.maxX < batchMinX || st.minX > batchMaxX || st.maxY < batchMinY || st.minY > batchMaxY) {
remaining.push(st);
continue;
}
let hit = false;
const pts = st.pts;
if (pts.length === 1) {
const p = pts[0];
const threshSq = (er + p.r) * (er + p.r);
for (let s = 0; s < segCount; s++) {
const o = s * 4;
if (distPointToSegSq(p.x, p.y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= threshSq) {
hit = true;
break;
}
}
} else {
for (let j = 1; j < pts.length && !hit; j++) {
const a = pts[j - 1];
const b = pts[j];
const rMax = a.r > b.r ? a.r : b.r;
const pad = er + rMax;
const pMinX = (a.x < b.x ? a.x : b.x) - pad;
const pMaxX = (a.x > b.x ? a.x : b.x) + pad;
if (pMaxX < batchMinX || pMinX > batchMaxX) continue;
const pMinY = (a.y < b.y ? a.y : b.y) - pad;
const pMaxY = (a.y > b.y ? a.y : b.y) + pad;
if (pMaxY < batchMinY || pMinY > batchMaxY) continue;
const threshSq = pad * pad;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
const x0 = segs[o], y0 = segs[o + 1], x1 = segs[o + 2], y1 = segs[o + 3];
if ((x0 < x1 ? x1 : x0) < pMinX || (x0 < x1 ? x0 : x1) > pMaxX) continue;
if ((y0 < y1 ? y1 : y0) < pMinY || (y0 < y1 ? y0 : y1) > pMaxY) continue;
if (distSegToSegSq(x0, y0, x1, y1, a.x, a.y, b.x, b.y) <= threshSq) {
hit = true;
break;
}
}
}
}
if (hit) {
ensureEraseSnapshot();
modified = true;
markEraseDirty(st.minX - 2, st.minY - 2, st.maxX + 2, st.maxY + 2, st.tool === 'highlighter');
} else {
remaining.push(st);
}
}
if (modified) {
strokes = remaining;
updateHistoryButtons();
scheduleEraseRepaint();
scheduleAutoSave();
}
return;
}
const nextStrokes = [];
const subStep = Math.max(2.5, er * 0.35);
const subStepSq = subStep * subStep;
for (let i = 0; i < strokes.length; i++) {
const st = strokes[i];
if (st.maxX < batchMinX || st.minX > batchMaxX || st.maxY < batchMinY || st.minY > batchMaxY) {
nextStrokes.push(st);
continue;
}
const pts = st.pts;
let strokeTouched = false;
for (let j = 0; j < pts.length && !strokeTouched; j++) {
if (j === 0 && pts.length === 1) {
const t = er + pts[0].r * 0.5;
const tSq = t * t;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
if (distPointToSegSq(pts[0].x, pts[0].y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= tSq) {
strokeTouched = true;
break;
}
}
} else if (j > 0) {
const a = pts[j - 1];
const b = pts[j];
const rMax = a.r > b.r ? a.r : b.r;
const t = er + rMax * 0.5;
const pMinX = (a.x < b.x ? a.x : b.x) - t;
const pMaxX = (a.x > b.x ? a.x : b.x) + t;
if (pMaxX < batchMinX || pMinX > batchMaxX) continue;
const pMinY = (a.y < b.y ? a.y : b.y) - t;
const pMaxY = (a.y > b.y ? a.y : b.y) + t;
if (pMaxY < batchMinY || pMinY > batchMaxY) continue;
const tSq = t * t;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
if (distSegToSegSq(segs[o], segs[o + 1], segs[o + 2], segs[o + 3], a.x, a.y, b.x, b.y) <= tSq) {
strokeTouched = true;
break;
}
}
}
}
if (!strokeTouched) {
nextStrokes.push(st);
continue;
}
const densePts = [pts[0]];
for (let j = 1; j < pts.length; j++) {
const a = pts[j - 1];
const b = pts[j];
const dx = b.x - a.x;
const dy = b.y - a.y;
const segDistSq = dx * dx + dy * dy;
if (segDistSq > subStepSq) {
const rMax = a.r > b.r ? a.r : b.r;
const tPad = er + rMax + 4;
const pMinX = (a.x < b.x ? a.x : b.x) - tPad;
const pMaxX = (a.x > b.x ? a.x : b.x) + tPad;
const pMinY = (a.y < b.y ? a.y : b.y) - tPad;
const pMaxY = (a.y > b.y ? a.y : b.y) + tPad;
if (pMaxX >= batchMinX && pMinX <= batchMaxX && pMaxY >= batchMinY && pMinY <= batchMaxY) {
let near = false;
const tPadSq = tPad * tPad;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
if (distSegToSegSq(segs[o], segs[o + 1], segs[o + 2], segs[o + 3], a.x, a.y, b.x, b.y) <= tPadSq) {
near = true;
break;
}
}
if (near) {
const steps = Math.ceil(Math.sqrt(segDistSq) / subStep);
for (let k = 1; k < steps; k++) {
const f = k / steps;
densePts.push({
x: a.x + dx * f,
y: a.y + dy * f,
r: a.r + (b.r - a.r) * f,
});
}
}
}
}
densePts.push(b);
}
const pieces = [];
let curPiece = [];
let erasedAny = false;
const pad = (st.maxR || st.size || 6) + 12;
let dMinX = batchMinX - pad;
let dMinY = batchMinY - pad;
let dMaxX = batchMaxX + pad;
let dMaxY = batchMaxY + pad;
const expandRemovedPt = (pt) => {
const pr = pt.r + 4;
if (pt.x - pr < dMinX) dMinX = pt.x - pr;
if (pt.y - pr < dMinY) dMinY = pt.y - pr;
if (pt.x + pr > dMaxX) dMaxX = pt.x + pr;
if (pt.y + pr > dMaxY) dMaxY = pt.y + pr;
};
for (let j = 0; j < densePts.length; j++) {
const p = densePts[j];
const thresh = er + p.r * 0.45;
let isErased = false;
if (p.x + thresh >= batchMinX && p.x - thresh <= batchMaxX && p.y + thresh >= batchMinY && p.y - thresh <= batchMaxY) {
const threshSq = thresh * thresh;
for (let s = 0; s < segCount; s++) {
const o = s * 4;
if (distPointToSegSq(p.x, p.y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= threshSq) {
isErased = true;
break;
}
}
}
if (isErased) {
erasedAny = true;
expandRemovedPt(p);
if (curPiece.length >= 2) {
pieces.push(curPiece);
} else if (curPiece.length === 1) {
expandRemovedPt(curPiece[0]);
}
curPiece = [];
} else {
curPiece.push(p);
}
}
if (curPiece.length >= 2 || (pts.length === 1 && curPiece.length === 1)) {
pieces.push(curPiece);
} else if (curPiece.length === 1) {
expandRemovedPt(curPiece[0]);
}
if (!erasedAny) {
nextStrokes.push(st);
continue;
}
ensureEraseSnapshot();
modified = true;
markEraseDirty(
Math.max(st.minX - 2, dMinX),
Math.max(st.minY - 2, dMinY),
Math.min(st.maxX + 2, dMaxX),
Math.min(st.maxY + 2, dMaxY),
st.tool === 'highlighter'
);
for (let k = 0; k < pieces.length; k++) {
const splitStroke = computeStrokeBounds({
tool: st.tool,
style: st.style,
size: st.size,
color: st.color,
opacity: st.opacity,
nibAngle: st.nibAngle,
grain: st.grain,
pts: pieces[k],
minX: 0,
minY: 0,
maxX: 0,
maxY: 0,
maxR: 1,
});
nextStrokes.push(splitStroke);
}
}
if (modified) {
strokes = nextStrokes;
updateHistoryButtons();
scheduleEraseRepaint();
scheduleAutoSave();
}
}
function performEraseSegment(x0, y0, x1, y1) {
eraseSegBuf[0] = x0;
eraseSegBuf[1] = y0;
eraseSegBuf[2] = x1;
eraseSegBuf[3] = y1;
performEraseBatch(eraseSegBuf, 1);
}
function endActivePointer() {
cancelHoldTimer();
if (activeMode === 'draw') {
finishStroke();
} else if (activeMode === 'erase') {
flushEraseRepaint();
if (eraseDirtySnapshot) {
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
}
}
if (tempEraseActive) {
tempEraseActive = false;
const restore = tempErasePrevTool || prefs.lastWritingTool || 'pen';
tempErasePrevTool = null;
prefs.activeTool = restore;
updateToolButtonStates(restore);
hideEraserRing();
}
const prevId = activePointerId;
isPointerActive = false;
activePointerId = null;
activeMode = null;
activeEraseModeOverride = null;
eraseDirtySnapshot = false;
if (prevId !== null && captureEl && captureEl.releasePointerCapture) {
try {
if (!captureEl.hasPointerCapture || captureEl.hasPointerCapture(prevId)) {
captureEl.releasePointerCapture(prevId);
}
} catch (_) {}
}
disarmCapture();
if (prefs.activeTool !== 'eraser') {
hideEraserRing();
} else {
scheduleHoverRingHide();
}
suppressNativeUntil = performance.now() + 260;
}
function attachInputListeners() {
const activeTouchPointers = new Set();
const touchPointerMap = new Map();
const touchInfoMap = new Map();
let isDispatchingSyntheticCancel = false;
let cancelledPointerIds = new Set();
let capturedTouchPointerIds = [];
let preTouchVideoRates = null;
let videoRateGuardActive = false;
let videoRateGuardTimer = null;
const getDeepTarget = (e) => {
if (typeof e.composedPath === 'function') {
const path = e.composedPath();
if (path && path.length > 0 && path[0] && path[0].nodeType === 1) return path[0];
}
return e.target && e.target.nodeType === 1 ? e.target : document.body || document.documentElement;
};
const snapshotVideoPlaybackRates = () => {
const vids = document.getElementsByTagName('video');
if (!vids || vids.length === 0) {
preTouchVideoRates = null;
return;
}
const map = new Map();
for (let i = 0; i < vids.length; i++) {
const v = vids[i];
if (v && Number.isFinite(v.playbackRate)) {
map.set(v, v.playbackRate);
}
}
preTouchVideoRates = map.size > 0 ? map : null;
};
const onProtectedVideoRateChange = (e) => {
if (!videoRateGuardActive || !preTouchVideoRates) return;
const v = e.target;
if (!v || !preTouchVideoRates.has(v)) return;
const savedRate = preTouchVideoRates.get(v);
if (Math.abs(v.playbackRate - savedRate) > 0.01) {
try { v.playbackRate = savedRate; } catch (_) {}
}
};
const disarmVideoRateGuard = () => {
if (videoRateGuardTimer) {
clearTimeout(videoRateGuardTimer);
videoRateGuardTimer = null;
}
if (videoRateGuardActive) {
videoRateGuardActive = false;
document.removeEventListener('ratechange', onProtectedVideoRateChange, { capture: true });
if (preTouchVideoRates) {
for (const v of preTouchVideoRates.keys()) {
try { v.removeEventListener('ratechange', onProtectedVideoRateChange); } catch (_) {}
}
}
}
preTouchVideoRates = null;
};
const armVideoRateGuard = () => {
if (videoRateGuardTimer) {
clearTimeout(videoRateGuardTimer);
videoRateGuardTimer = null;
}
if (!preTouchVideoRates) snapshotVideoPlaybackRates();
if (!preTouchVideoRates || preTouchVideoRates.size === 0) return;
if (!videoRateGuardActive) {
videoRateGuardActive = true;
document.addEventListener('ratechange', onProtectedVideoRateChange, { capture: true });
for (const v of preTouchVideoRates.keys()) {
try { v.addEventListener('ratechange', onProtectedVideoRateChange, { passive: true }); } catch (_) {}
}
}
for (const [v, savedRate] of preTouchVideoRates.entries()) {
if (v && document.contains(v) && Math.abs(v.playbackRate - savedRate) > 0.01) {
try { v.playbackRate = savedRate; } catch (_) {}
}
}
};
const scheduleVideoRateGuardRelease = (delayMs) => {
if (!videoRateGuardActive) return;
if (videoRateGuardTimer) clearTimeout(videoRateGuardTimer);
videoRateGuardTimer = setTimeout(() => {
videoRateGuardTimer = null;
if (!multiTouchLockActive) disarmVideoRateGuard();
}, delayMs || 1000);
};
const releaseCapturedTouchPointers = () => {
if (capturedTouchPointerIds.length === 0) return;
const ids = capturedTouchPointerIds;
capturedTouchPointerIds = [];
if (!captureEl || !captureEl.releasePointerCapture) return;
for (let i = 0; i < ids.length; i++) {
try {
if (!captureEl.hasPointerCapture || captureEl.hasPointerCapture(ids[i])) {
captureEl.releasePointerCapture(ids[i]);
}
} catch (_) {}
}
};
const engageCanvasTouchCapture = () => {
if (!captureEl) return;
captureEl.style.pointerEvents = 'auto';
captureEl.style.touchAction = 'none';
if (captureEl.setPointerCapture) {
for (const pid of activeTouchPointers) {
if (capturedTouchPointerIds.indexOf(pid) !== -1) continue;
try {
captureEl.setPointerCapture(pid);
capturedTouchPointerIds.push(pid);
} catch (_) {}
}
}
};
const cancelPageFingersSynthetic = () => {
armVideoRateGuard();
isDispatchingSyntheticCancel = true;
try {
for (const [pid, pInfo] of touchPointerMap.entries()) {
if (cancelledPointerIds.has(pid)) continue;
cancelledPointerIds.add(pid);
if (pInfo && pInfo.target && pInfo.target.isConnected && typeof PointerEvent === 'function') {
const pMoveInit = {
bubbles: true,
cancelable: false,
composed: true,
pointerId: pid,
pointerType: 'touch',
isPrimary: !!pInfo.isPrimary,
clientX: pInfo.clientX + 64,
clientY: pInfo.clientY + 64,
screenX: pInfo.screenX + 64,
screenY: pInfo.screenY + 64,
};
const pCancelInit = {
bubbles: true,
cancelable: false,
composed: true,
pointerId: pid,
pointerType: 'touch',
isPrimary: !!pInfo.isPrimary,
clientX: pInfo.clientX,
clientY: pInfo.clientY,
screenX: pInfo.screenX,
screenY: pInfo.screenY,
};
pInfo.target.dispatchEvent(new PointerEvent('pointermove', pMoveInit));
pInfo.target.dispatchEvent(new PointerEvent('pointercancel', pCancelInit));
pInfo.target.dispatchEvent(new PointerEvent('pointerout', pCancelInit));
}
}
for (const tInfo of touchInfoMap.values()) {
if (!tInfo || tInfo.cancelled || !tInfo.target || !tInfo.target.isConnected) continue;
tInfo.cancelled = true;
let dispatched = false;
if (typeof Touch === 'function' && typeof TouchEvent === 'function') {
try {
const movedTouch = new Touch({
identifier: tInfo.identifier,
target: tInfo.target,
clientX: tInfo.clientX + 64,
clientY: tInfo.clientY + 64,
screenX: tInfo.screenX + 64,
screenY: tInfo.screenY + 64,
pageX: tInfo.pageX + 64,
pageY: tInfo.pageY + 64,
});
tInfo.target.dispatchEvent(
new TouchEvent('touchmove', {
bubbles: true,
cancelable: false,
composed: true,
touches: [movedTouch],
targetTouches: [movedTouch],
changedTouches: [movedTouch],
})
);
const cancelTouch = new Touch({
identifier: tInfo.identifier,
target: tInfo.target,
clientX: tInfo.clientX,
clientY: tInfo.clientY,
screenX: tInfo.screenX,
screenY: tInfo.screenY,
pageX: tInfo.pageX,
pageY: tInfo.pageY,
});
tInfo.target.dispatchEvent(
new TouchEvent('touchcancel', {
bubbles: true,
cancelable: false,
composed: true,
touches: [],
targetTouches: [],
changedTouches: [cancelTouch],
})
);
dispatched = true;
} catch (_) {}
}
if (!dispatched) {
tInfo.target.dispatchEvent(new Event('touchcancel', { bubbles: true, cancelable: false, composed: true }));
}
}
} catch (_) {
} finally {
isDispatchingSyntheticCancel = false;
}
};
const cancelPageFingersGesture = () => {
engageCanvasTouchCapture();
cancelPageFingersSynthetic();
};
window.addEventListener('pointerdown', (e) => {
if (isDispatchingSyntheticCancel) return;
if (isEventInUI(e)) {
hideEraserRing();
if (captureArmed) disarmCapture();
return;
}
if (activePopover) {
closePopover();
}
if (radialOpen && !radialPinnedByTouch) {
closeRadialMenu();
}
if (arrangeMode) {
setArrangeMode(false);
}
if (!prefs.enabled) return;
if (e.pointerType === 'touch') {
if (e.isPrimary && !multiTouchLockActive) {
activeTouchPointers.clear();
touchPointerMap.clear();
cancelledPointerIds.clear();
disarmVideoRateGuard();
}
activeTouchPointers.add(e.pointerId);
if (isPointerActive || multiTouchLockActive) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
if (!isPointerActive && multiTouchLockActive) {
engageCanvasTouchCapture();
}
return;
}
const count = activeTouchPointers.size;
if (count >= 3 && prefs.threeFingerCanvasScroll) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
multiTouchLockActive = true;
cancelPageFingersGesture();
return;
}
if (count === 2) {
touchPointerMap.set(e.pointerId, {
pointerId: e.pointerId,
isPrimary: false,
target: getDeepTarget(e),
clientX: e.clientX,
clientY: e.clientY,
screenX: e.screenX,
screenY: e.screenY,
pageX: e.pageX,
pageY: e.pageY,
});
armVideoRateGuard();
if (prefs.twoFingerZoom) {
const allowNativeZoom =
Math.abs(canvasScale - 1) <= 0.015 && isPageZoomAllowed(e.target);
if (!allowNativeZoom) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
multiTouchLockActive = true;
cancelPageFingersGesture();
}
}
return;
}
touchPointerMap.set(e.pointerId, {
pointerId: e.pointerId,
isPrimary: true,
target: getDeepTarget(e),
clientX: e.clientX,
clientY: e.clientY,
screenX: e.screenX,
screenY: e.screenY,
pageX: e.pageX,
pageY: e.pageY,
});
suppressNativeUntil = 0;
hideEraserRing();
if (captureArmed) disarmCapture();
return;
}
if (!isWritingPointer(e)) return;
if (e.pointerType === 'mouse' && e.button !== 0) return;
if (multiTouchLockActive) abortMultiTouchCanvas(false);
cancelCanvasScrollMotion();
e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
suppressNativeUntil = performance.now() + 450;
blurFocusedInput();
if (!scrollDetectedForPage && !scrollContainer && window.scrollY === 0 && window.scrollX === 0 && document.elementsFromPoint) {
scrollDetectedForPage = true;
const stack = document.elementsFromPoint(e.clientX, e.clientY);
for (let i = 0; i < stack.length; i++) {
const el = stack[i];
if (el !== liveHost && el !== pageHost && el !== uiHost) {
detectScrollContainer(el);
break;
}
}
}
ensureHostsMounted();
checkUrlChange();
armCapture();
try {
if (captureEl && captureEl.setPointerCapture) {
captureEl.setPointerCapture(e.pointerId);
}
} catch (_) {}
isPointerActive = true;
activePointerId = e.pointerId;
const hwErase = isHardwareEraser(e);
if (hwErase || prefs.activeTool === 'eraser') {
if (liveRectDirty) syncLiveRect(false);
activeMode = 'erase';
activeEraseModeOverride = null;
eraseDirtySnapshot = false;
if (hwErase && prefs.activeTool !== 'eraser') {
tempEraseActive = true;
tempErasePrevTool = prefs.activeTool;
updateToolButtonStates('eraser');
}
updateEraserRing(e.clientX, e.clientY);
const offset = getPageOffset();
const px = offset.x + e.clientX / canvasScale;
const py = offset.y + e.clientY / canvasScale;
lastErasePageX = px;
lastErasePageY = py;
performEraseSegment(px, py, px, py);
} else {
ensureLiveCanvasBacked(false);
hideEraserRing();
activeMode = 'draw';
beginStroke(e);
}
}, { capture: true, passive: false });
window.addEventListener('pointermove', (e) => {
if (isDispatchingSyntheticCancel) return;
if (!isPointerActive) {
if (e.pointerType === 'touch') {
if (multiTouchLockActive) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
return;
}
const isPen = e.pointerType === 'pen';
const isMouse = e.pointerType === 'mouse';
if (!isPen && !isMouse) return;
if (radialOpen && !radialPinnedByTouch && !isDraggingRadialOrb && activePopover !== 'color') {
if (isPointInRadialZone(e.clientX, e.clientY)) {
keepRadialAliveOnHover();
} else {
scheduleRadialClose(prefs.radialHoverHideMs);
}
}
if (!prefs.enabled) return;
const needRing = isPen
? prefs.activeTool === 'eraser' || isHardwareEraser(e)
: !prefs.stylusOnly && prefs.activeTool === 'eraser';
if (!needRing) {
if (eraserRingVisible) hideEraserRing();
return;
}
if (isEventInUI(e)) {
hideEraserRing();
return;
}
if (liveRectDirty) syncLiveRect(false);
updateEraserRing(e.clientX, e.clientY);
if (isPen) scheduleHoverRingHide();
return;
}
if (!prefs.enabled) return;
if (e.pointerType === 'touch') {
e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
return;
}
if (e.pointerId !== activePointerId) return;
e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
const coalesced = typeof e.getCoalescedEvents === 'function' ? e.getCoalescedEvents() : null;
const list = coalesced && coalesced.length > 0 ? coalesced : [e];
if (activeMode === 'draw') {
let predictedEv = null;
if (prefs.stylusPrediction && typeof e.getPredictedEvents === 'function') {
const predList = e.getPredictedEvents();
if (predList && predList.length > 0) predictedEv = predList[0];
}
processDrawEvents(list, predictedEv);
} else if (activeMode === 'erase') {
const lastEv = list[list.length - 1];
updateEraserRing(lastEv.clientX, lastEv.clientY);
const offset = getPageOffset();
const invS = 1 / canvasScale;
let segCount = 0;
for (let i = 0; i < list.length; i++) {
const ev = list[i];
const px = offset.x + ev.clientX * invS;
const py = offset.y + ev.clientY * invS;
const o = segCount * 4;
eraseSegBuf[o] = lastErasePageX;
eraseSegBuf[o + 1] = lastErasePageY;
eraseSegBuf[o + 2] = px;
eraseSegBuf[o + 3] = py;
segCount++;
lastErasePageX = px;
lastErasePageY = py;
}
performEraseBatch(eraseSegBuf, segCount);
}
}, { capture: true, passive: false });
window.addEventListener('pointerup', (e) => {
if (isDispatchingSyntheticCancel) return;
if (e.pointerType === 'touch') {
activeTouchPointers.delete(e.pointerId);
touchPointerMap.delete(e.pointerId);
if (multiTouchLockActive || cancelledPointerIds.size > 0) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
if (activeTouchPointers.size === 0) {
cancelledPointerIds.clear();
touchInfoMap.clear();
}
} else if (activeTouchPointers.size === 0) {
touchInfoMap.clear();
scheduleVideoRateGuardRelease(450);
}
return;
}
if (!isPointerActive || e.pointerId !== activePointerId) return;
e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
endActivePointer();
}, { capture: true, passive: false });
window.addEventListener('pointercancel', (e) => {
if (isDispatchingSyntheticCancel) return;
if (e.pointerType === 'touch') {
activeTouchPointers.delete(e.pointerId);
touchPointerMap.delete(e.pointerId);
if (activeTouchPointers.size === 0 && !multiTouchLockActive) {
cancelledPointerIds.clear();
touchInfoMap.clear();
scheduleVideoRateGuardRelease(450);
}
return;
}
if (!isPointerActive || e.pointerId !== activePointerId) return;
endActivePointer();
}, { capture: true, passive: false });
if (captureEl) {
captureEl.addEventListener('lostpointercapture', (e) => {
if (isPointerActive && e.pointerId === activePointerId) {
endActivePointer();
}
});
}
const onPenLeave = (e) => {
if (!isPointerActive && (e.pointerType === 'pen' || e.pointerType === 'mouse')) {
hideEraserRing();
}
};
window.addEventListener('pointerleave', onPenLeave, { capture: true, passive: true });
document.addEventListener('pointerleave', onPenLeave, { capture: true, passive: true });
window.addEventListener('pointerout', (e) => {
if (isDispatchingSyntheticCancel) return;
if (!isPointerActive && e.pointerType === 'pen' && !e.relatedTarget) {
hideEraserRing();
}
}, { capture: true, passive: true });
let canvasGestureState = null;
let canvasTouchListenersAttached = false;
let passiveZoomProbe = null;
let passiveZoomListenersAttached = false;
let initialGestureSnap = null;
let leakedScrollTailTimer = null;
const clearLeakedScrollTail = () => {
if (leakedScrollTailTimer) {
clearTimeout(leakedScrollTailTimer);
leakedScrollTailTimer = null;
}
if (activeScrollLock && !multiTouchLockActive) {
unlockNativePageScroll(true);
}
};
const enforceLockedPageScroll = () => {
if (!activeScrollLock) return;
const lk = activeScrollLock;
const curWinX = window.scrollX || window.pageXOffset || 0;
const curWinY = window.scrollY || window.pageYOffset || 0;
if (Math.abs(curWinX - lk.winX) > 0.5 || Math.abs(curWinY - lk.winY) > 0.5) {
try { window.scrollTo(lk.winX, lk.winY); } catch (_) {}
}
if (lk.container && document.contains(lk.container)) {
if (Math.abs(lk.container.scrollLeft - lk.contX) > 0.5) lk.container.scrollLeft = lk.contX;
if (Math.abs(lk.container.scrollTop - lk.contY) > 0.5) lk.container.scrollTop = lk.contY;
}
if (lk.innerEl && document.contains(lk.innerEl)) {
if (Math.abs(lk.innerEl.scrollLeft - lk.innerX) > 0.5) lk.innerEl.scrollLeft = lk.innerX;
if (Math.abs(lk.innerEl.scrollTop - lk.innerY) > 0.5) lk.innerEl.scrollTop = lk.innerY;
}
if (lastPageHostMode === 'fixed') {
syncFixedStageTransform();
}
};
const onFrozenPageScroll = () => {
if (!activeScrollLock) return;
enforceLockedPageScroll();
};
const lockNativePageScroll = (hintTarget) => {
if (leakedScrollTailTimer) {
clearTimeout(leakedScrollTailTimer);
leakedScrollTailTimer = null;
}
if (activeScrollLock) return;
const now = performance.now();
const curWinX = window.scrollX || window.pageXOffset || 0;
const curWinY = window.scrollY || window.pageYOffset || 0;
const cont = scrollContainer && document.contains(scrollContainer) ? scrollContainer : null;
const curContX = cont ? cont.scrollLeft : 0;
const curContY = cont ? cont.scrollTop : 0;
const innerHint =
initialGestureSnap && initialGestureSnap.target && document.contains(initialGestureSnap.target)
? initialGestureSnap.target
: hintTarget;
const innerEl = findNearestScrollableAncestor(innerHint) || null;
const curInnerX = innerEl ? innerEl.scrollLeft : 0;
const curInnerY = innerEl ? innerEl.scrollTop : 0;
let lockWinX = curWinX;
let lockWinY = curWinY;
let lockContX = curContX;
let lockContY = curContY;
let rewound = false;
if (initialGestureSnap && now - initialGestureSnap.time < 320) {
if (Math.abs(curWinY - initialGestureSnap.winY) < 90 && Math.abs(curWinX - initialGestureSnap.winX) < 90) {
lockWinX = initialGestureSnap.winX;
lockWinY = initialGestureSnap.winY;
if (lockWinX !== curWinX || lockWinY !== curWinY) rewound = true;
}
if (
cont &&
initialGestureSnap.container === cont &&
Math.abs(curContY - initialGestureSnap.contY) < 90 &&
Math.abs(curContX - initialGestureSnap.contX) < 90
) {
lockContX = initialGestureSnap.contX;
lockContY = initialGestureSnap.contY;
if (lockContX !== curContX || lockContY !== curContY) rewound = true;
}
}
const saveAndLockOverscroll = (el) => {
if (!el) return null;
const val = el.style.getPropertyValue('overscroll-behavior');
const prio = el.style.getPropertyPriority('overscroll-behavior');
el.style.setProperty('overscroll-behavior', 'none', 'important');
return { el, val, prio };
};
const lockedEls = [
saveAndLockOverscroll(document.documentElement),
saveAndLockOverscroll(document.body),
saveAndLockOverscroll(cont),
saveAndLockOverscroll(innerEl),
].filter(Boolean);
activeScrollLock = {
winX: lockWinX,
winY: lockWinY,
container: cont,
contX: lockContX,
contY: lockContY,
innerEl,
innerX: curInnerX,
innerY: curInnerY,
lockedEls,
};
document.addEventListener('scroll', onFrozenPageScroll, { capture: true, passive: true });
window.addEventListener('scroll', onFrozenPageScroll, { passive: true });
if (rewound) {
enforceLockedPageScroll();
}
};
const unlockNativePageScroll = (immediate) => {
if (!activeScrollLock) return;
if (!immediate) {
if (leakedScrollTailTimer) clearTimeout(leakedScrollTailTimer);
leakedScrollTailTimer = setTimeout(() => {
leakedScrollTailTimer = null;
unlockNativePageScroll(true);
}, 160);
return;
}
const lk = activeScrollLock;
activeScrollLock = null;
document.removeEventListener('scroll', onFrozenPageScroll, { capture: true });
window.removeEventListener('scroll', onFrozenPageScroll);
for (let i = 0; i < lk.lockedEls.length; i++) {
const rec = lk.lockedEls[i];
if (!rec.el || !document.contains(rec.el)) continue;
if (rec.val) {
rec.el.style.setProperty('overscroll-behavior', rec.val, rec.prio);
} else {
rec.el.style.removeProperty('overscroll-behavior');
}
}
};
const detachPassiveZoomProbe = () => {
passiveZoomProbe = null;
if (!passiveZoomListenersAttached) return;
passiveZoomListenersAttached = false;
window.removeEventListener('touchmove', onPassiveZoomMove, { capture: true });
window.removeEventListener('touchend', onPassiveZoomEnd, { capture: true });
window.removeEventListener('touchcancel', onPassiveZoomEnd, { capture: true });
};
const onPassiveZoomMove = (e) => {
if (!passiveZoomProbe || e.touches.length !== 2) return;
const vvScale = window.visualViewport ? window.visualViewport.scale : 1;
if (Math.abs(vvScale - passiveZoomProbe.startVpScale) >= 0.015) {
nativeZoomConfirmedForPage = true;
pageRejectedNativeZoom = false;
detachPassiveZoomProbe();
return;
}
const t0 = e.touches[0];
const t1 = e.touches[1];
const dist = Math.hypot(t1.clientX - t0.clientX, t1.clientY - t0.clientY);
const midX = (t0.clientX + t1.clientX) * 0.5;
const midY = (t0.clientY + t1.clientY) * 0.5;
const outward = dist - passiveZoomProbe.startDist;
const pan = Math.hypot(midX - passiveZoomProbe.startMidX, midY - passiveZoomProbe.startMidY);
if (outward > passiveZoomProbe.maxOutward) passiveZoomProbe.maxOutward = outward;
if (pan > passiveZoomProbe.maxPan) passiveZoomProbe.maxPan = pan;
};
const onPassiveZoomEnd = (e) => {
if (!passiveZoomProbe) {
detachPassiveZoomProbe();
return;
}
const vvScale = window.visualViewport ? window.visualViewport.scale : 1;
if (Math.abs(vvScale - passiveZoomProbe.startVpScale) >= 0.015) {
nativeZoomConfirmedForPage = true;
pageRejectedNativeZoom = false;
detachPassiveZoomProbe();
return;
}
if (e.touches.length < 2) {
const snap = passiveZoomProbe;
detachPassiveZoomProbe();
if (
!nativeZoomConfirmedForPage &&
snap.startVpScale >= 0.98 &&
snap.startVpScale <= 1.02 &&
snap.maxOutward >= 110 &&
snap.maxOutward > snap.maxPan * 1.5
) {
requestAnimationFrame(() => {
const postScale = window.visualViewport ? window.visualViewport.scale : 1;
if (!nativeZoomConfirmedForPage && Math.abs(postScale - snap.startVpScale) < 0.015) {
pageRejectedNativeZoom = true;
}
});
}
}
};
const attachCanvasTouchListeners = () => {
if (canvasTouchListenersAttached) return;
canvasTouchListenersAttached = true;
window.addEventListener('touchmove', onCanvasTouchMove, { capture: true, passive: false });
window.addEventListener('touchend', onCanvasTouchEnd, { capture: true, passive: false });
window.addEventListener('touchcancel', onCanvasTouchEnd, { capture: true, passive: false });
};
const detachCanvasTouchListeners = () => {
if (!canvasTouchListenersAttached) return;
canvasTouchListenersAttached = false;
window.removeEventListener('touchmove', onCanvasTouchMove, { capture: true });
window.removeEventListener('touchend', onCanvasTouchEnd, { capture: true });
window.removeEventListener('touchcancel', onCanvasTouchEnd, { capture: true });
};
const releaseCanvasGestureSession = (keepMomentum) => {
const st = canvasGestureState;
canvasGestureState = null;
multiTouchLockActive = false;
detachCanvasTouchListeners();
detachPassiveZoomProbe();
releaseCapturedTouchPointers();
if (!isPointerActive && captureEl) {
captureEl.style.pointerEvents = 'none';
captureEl.style.touchAction = 'auto';
}
const leaked = !!(st && st.leakedNativeScroll);
unlockNativePageScroll(!leaked);
scheduleVideoRateGuardRelease(1000);
if (st && st.wasZoom && Math.abs(canvasScale - 1) < 0.045) {
snapCanvasScaleToOneSmooth(st.lastMidX, st.lastMidY);
return;
}
if (st && st.moved && keepMomentum && st.wasPan) {
startCanvasScrollMomentum(st.velocityX, st.velocityY);
return;
}
updatePageHostMode(false);
evictFarOffscreenTiles();
if (st && st.wasZoom) scheduleZoomTileRefresh();
};
abortMultiTouchCanvas = (keepMomentum) => {
activeTouchPointers.clear();
touchPointerMap.clear();
touchInfoMap.clear();
cancelledPointerIds.clear();
detachPassiveZoomProbe();
if (canvasGestureState || multiTouchLockActive) {
releaseCanvasGestureSession(!!keepMomentum);
} else {
clearLeakedScrollTail();
}
if (!keepMomentum) disarmVideoRateGuard();
};
const getTwoTouches = (touches, state) => {
let t0 = null, t1 = null;
for (let i = 0; i < touches.length; i++) {
const t = touches[i];
if (t.identifier === state.id0) t0 = t;
else if (t.identifier === state.id1) t1 = t;
}
if (!t0 || !t1) {
t0 = touches[0];
t1 = touches[1];
}
return [t0, t1];
};
const getThreeTouches = (touches, state) => {
let t0 = null, t1 = null, t2 = null;
for (let i = 0; i < touches.length; i++) {
const t = touches[i];
if (t.identifier === state.id0) t0 = t;
else if (t.identifier === state.id1) t1 = t;
else if (t.identifier === state.id2) t2 = t;
}
if (!t0 || !t1 || !t2) {
t0 = touches[0];
t1 = touches[1];
t2 = touches[2];
}
return [t0, t1, t2];
};
const onCanvasTouchMove = (e) => {
if (isDispatchingSyntheticCancel) return;
if (!canvasGestureState || isPointerActive || !prefs.enabled) {
releaseCanvasGestureSession(false);
return;
}
const st = canvasGestureState;
if (e.cancelable) {
e.preventDefault();
} else {
st.leakedNativeScroll = true;
enforceLockedPageScroll();
}
e.stopImmediatePropagation();
e.stopPropagation();
if (st.mode === 'cooldown') return;
if (st.mode === 'canvas-pan-3f') {
if (e.touches.length < 3) {
st.mode = 'cooldown';
suppressNativeUntil = performance.now() + 280;
if (st.moved) {
startCanvasScrollMomentum(st.velocityX, st.velocityY);
}
return;
}
const [t0, t1, t2] = getThreeTouches(e.touches, st);
const midX = (t0.clientX + t1.clientX + t2.clientX) / 3;
const midY = (t0.clientY + t1.clientY + t2.clientY) / 3;
const stepDx = midX - st.lastMidX;
const stepDy = midY - st.lastMidY;
const now = e.timeStamp || performance.now();
const dt = Math.max(4, now - st.lastTime);
st.lastMidX = midX;
st.lastMidY = midY;
st.lastTime = now;
const mult = clamp((prefs.canvasScrollSpeed ?? 100) / 100, 0.5, 2.0);
const deltaWorldX = (-stepDx * mult) / canvasScale;
const deltaWorldY = (-stepDy * mult) / canvasScale;
if (Math.hypot(stepDx, stepDy) > 0.25) {
st.moved = true;
st.velocityX = 0.62 * st.velocityX + 0.38 * (deltaWorldX / dt);
st.velocityY = 0.62 * st.velocityY + 0.38 * (deltaWorldY / dt);
}
setCanvasView(canvasScrollX + deltaWorldX, canvasScrollY + deltaWorldY, canvasScale);
return;
}
if (st.mode === 'canvas-zoom-2f') {
if (e.touches.length < 2) {
st.mode = 'cooldown';
suppressNativeUntil = performance.now() + 260;
return;
}
const [t0, t1] = getTwoTouches(e.touches, st);
const midX = (t0.clientX + t1.clientX) * 0.5;
const midY = (t0.clientY + t1.clientY) * 0.5;
const rawDist = Math.max(10, Math.hypot(t1.clientX - t0.clientX, t1.clientY - t0.clientY));
const dist =
Math.abs(rawDist - st.smoothDist) < 8
? st.smoothDist * 0.55 + rawDist * 0.45
: rawDist;
st.smoothDist = dist;
const ratio = dist / Math.max(10, st.lastDist);
const nextScale = clamp(canvasScale * ratio, MIN_CANVAS_SCALE, MAX_CANVAS_SCALE);
const nextX = canvasScrollX + st.lastMidX / canvasScale - midX / nextScale;
const nextY = canvasScrollY + st.lastMidY / canvasScale - midY / nextScale;
st.lastMidX = midX;
st.lastMidY = midY;
st.lastDist = dist;
st.lastTime = e.timeStamp || performance.now();
st.moved = true;
setCanvasView(nextX, nextY, nextScale);
}
};
const onCanvasTouchEnd = (e) => {
if (isDispatchingSyntheticCancel) return;
if (multiTouchLockActive) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
if (e.touches.length === 0) {
activeTouchPointers.clear();
touchPointerMap.clear();
touchInfoMap.clear();
cancelledPointerIds.clear();
}
const st = canvasGestureState;
if (!st) {
detachCanvasTouchListeners();
return;
}
if (e.type === 'touchcancel' || e.touches.length === 0) {
const shouldGlide = e.type === 'touchend' && st.mode === 'canvas-pan-3f' && st.moved;
suppressNativeUntil = performance.now() + 280;
releaseCanvasGestureSession(shouldGlide);
return;
}
if (st.mode === 'canvas-pan-3f' && e.touches.length < 3) {
st.mode = 'cooldown';
suppressNativeUntil = performance.now() + 280;
if (st.moved) {
startCanvasScrollMomentum(st.velocityX, st.velocityY);
}
return;
}
if (st.mode === 'canvas-zoom-2f' && e.touches.length < 2) {
st.mode = 'cooldown';
suppressNativeUntil = performance.now() + 260;
}
};
const recordTouchSnapshot = (t, target) => {
touchInfoMap.set(t.identifier, {
identifier: t.identifier,
target,
clientX: t.clientX,
clientY: t.clientY,
screenX: t.screenX,
screenY: t.screenY,
pageX: t.pageX,
pageY: t.pageY,
cancelled: false,
});
};
const onTouchStartGuard = (e) => {
if (isDispatchingSyntheticCancel) return;
if (isEventInUI(e)) return;
if (isPointerActive) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
return;
}
if (e.touches.length === e.changedTouches.length && (canvasGestureState || multiTouchLockActive)) {
canvasGestureState = null;
multiTouchLockActive = false;
cancelledPointerIds.clear();
touchInfoMap.clear();
detachCanvasTouchListeners();
detachPassiveZoomProbe();
releaseCapturedTouchPointers();
unlockNativePageScroll(true);
if (!isPointerActive && captureEl) {
captureEl.style.pointerEvents = 'none';
captureEl.style.touchAction = 'auto';
}
updatePageHostMode(false);
}
if (canvasGestureState && canvasGestureState.mode === 'cooldown') {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
return;
}
const nTouches = e.touches.length;
if (nTouches === 1) {
cancelCanvasScrollMotion();
clearLeakedScrollTail();
detachPassiveZoomProbe();
touchInfoMap.clear();
const t0 = e.touches[0];
recordTouchSnapshot(t0, getDeepTarget(e));
const cont = scrollContainer && document.contains(scrollContainer) ? scrollContainer : null;
initialGestureSnap = {
time: performance.now(),
target: e.target,
winX: window.scrollX || window.pageXOffset || 0,
winY: window.scrollY || window.pageYOffset || 0,
container: cont,
contX: cont ? cont.scrollLeft : 0,
contY: cont ? cont.scrollTop : 0,
canvasScrollX,
canvasScrollY,
canvasScale,
};
return;
}
if (nTouches === 2 && prefs.enabled) {
const t0 = e.touches[0];
const t1 = e.touches[1];
const deepTarget = getDeepTarget(e);
if (!touchInfoMap.has(t0.identifier)) recordTouchSnapshot(t0, deepTarget);
if (!touchInfoMap.has(t1.identifier)) recordTouchSnapshot(t1, deepTarget);
if (!prefs.twoFingerZoom) return;
const allowNativeZoom =
Math.abs(canvasScale - 1) <= 0.015 && isPageZoomAllowed(e.target);
if (allowNativeZoom) {
armVideoRateGuard();
if (!nativeZoomConfirmedForPage) {
const startVpScale = window.visualViewport ? window.visualViewport.scale : 1;
if (startVpScale > 1.03) {
nativeZoomConfirmedForPage = true;
} else {
passiveZoomProbe = {
startDist: Math.max(10, Math.hypot(t1.clientX - t0.clientX, t1.clientY - t0.clientY)),
startMidX: (t0.clientX + t1.clientX) * 0.5,
startMidY: (t0.clientY + t1.clientY) * 0.5,
startVpScale,
maxOutward: 0,
maxPan: 0,
};
if (!passiveZoomListenersAttached) {
passiveZoomListenersAttached = true;
window.addEventListener('touchmove', onPassiveZoomMove, { capture: true, passive: true });
window.addEventListener('touchend', onPassiveZoomEnd, { capture: true, passive: true });
window.addEventListener('touchcancel', onPassiveZoomEnd, { capture: true, passive: true });
}
}
}
return;
}
let leaked = false;
if (e.cancelable) {
e.preventDefault();
} else {
leaked = true;
}
e.stopImmediatePropagation();
e.stopPropagation();
cancelCanvasScrollMotion();
if (activePopover) closePopover();
if (radialOpen && !radialPinnedByTouch) closeRadialMenu();
if (arrangeMode) setArrangeMode(false);
const midX = (t0.clientX + t1.clientX) * 0.5;
const midY = (t0.clientY + t1.clientY) * 0.5;
const startDist = Math.max(10, Math.hypot(t1.clientX - t0.clientX, t1.clientY - t0.clientY));
multiTouchLockActive = true;
updatePageHostMode(false);
cancelPageFingersGesture();
lockNativePageScroll(e.target);
canvasGestureState = {
mode: 'canvas-zoom-2f',
wasPan: false,
wasZoom: true,
id0: t0.identifier,
id1: t1.identifier,
lastMidX: midX,
lastMidY: midY,
lastDist: startDist,
smoothDist: startDist,
lastTime: e.timeStamp || performance.now(),
velocityX: 0,
velocityY: 0,
moved: false,
leakedNativeScroll: leaked,
};
attachCanvasTouchListeners();
return;
}
if (nTouches === 3 && prefs.enabled && prefs.threeFingerCanvasScroll) {
let leaked = false;
if (e.cancelable) {
e.preventDefault();
} else {
leaked = true;
}
e.stopImmediatePropagation();
e.stopPropagation();
detachPassiveZoomProbe();
cancelCanvasScrollMotion();
if (activePopover) closePopover();
if (radialOpen && !radialPinnedByTouch) closeRadialMenu();
if (arrangeMode) setArrangeMode(false);
if (
canvasGestureState &&
canvasGestureState.mode === 'canvas-zoom-2f' &&
initialGestureSnap &&
performance.now() - initialGestureSnap.time < 320 &&
Math.abs(canvasScale - initialGestureSnap.canvasScale) <= initialGestureSnap.canvasScale * 0.12
) {
setCanvasView(
initialGestureSnap.canvasScrollX,
initialGestureSnap.canvasScrollY,
initialGestureSnap.canvasScale
);
}
const t0 = e.touches[0];
const t1 = e.touches[1];
const t2 = e.touches[2];
const midX = (t0.clientX + t1.clientX + t2.clientX) / 3;
const midY = (t0.clientY + t1.clientY + t2.clientY) / 3;
multiTouchLockActive = true;
updatePageHostMode(false);
cancelPageFingersGesture();
lockNativePageScroll(e.target);
canvasGestureState = {
mode: 'canvas-pan-3f',
wasPan: true,
wasZoom: false,
id0: t0.identifier,
id1: t1.identifier,
id2: t2.identifier,
lastMidX: midX,
lastMidY: midY,
lastTime: e.timeStamp || performance.now(),
velocityX: 0,
velocityY: 0,
moved: false,
leakedNativeScroll: leaked,
};
attachCanvasTouchListeners();
return;
}
if (nTouches >= 4 && multiTouchLockActive) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
};
window.addEventListener('touchstart', onTouchStartGuard, { capture: true, passive: false });
window.addEventListener('blur', () => {
if (isPointerActive) endActivePointer();
abortMultiTouchCanvas(false);
disarmCapture();
hideEraserRing();
if (!radialPinnedByTouch) closeRadialMenu();
});
const guardNative = (e) => {
if (isDispatchingSyntheticCancel) return;
if (!prefs.enabled) return;
if (isEventInUI(e)) return;
if (isPointerActive || multiTouchLockActive || performance.now() < suppressNativeUntil) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
};
window.addEventListener('mousedown', guardNative, { capture: true, passive: false });
window.addEventListener('mouseup', guardNative, { capture: true, passive: false });
window.addEventListener('click', guardNative, { capture: true, passive: false });
window.addEventListener('dblclick', guardNative, { capture: true, passive: false });
window.addEventListener('auxclick', guardNative, { capture: true, passive: false });
window.addEventListener('dragstart', guardNative, { capture: true, passive: false });
window.addEventListener('selectstart', guardNative, { capture: true, passive: false });
window.addEventListener('contextmenu', guardNative, { capture: true, passive: false });
window.addEventListener('focusin', (e) => {
if (!prefs.enabled) return;
if (isEventInUI(e)) return;
if (isPointerActive || performance.now() < suppressNativeUntil) {
try {
if (e.target && typeof e.target.blur === 'function') e.target.blur();
} catch (_) {}
}
}, { capture: true });
document.addEventListener('scroll', (e) => {
const target = e.target;
if (target === document || target === document.documentElement) {
if (scrollContainer) setScrollContainer(null);
return;
}
if (target && target.nodeType === 1) {
if (target === scrollContainer) {
syncFixedStageTransform();
} else if (window.scrollY === 0 && window.scrollX === 0 && isCandidateScrollContainer(target)) {
setScrollContainer(target);
}
}
}, { capture: true, passive: true });
let lastObservedVvScale = getVisualViewportScale();
const onViewportChange = () => {
refreshViewportCache();
liveRectDirty = true;
liveCanvasDirty = true;
if (liveCanvasBacked) ensureLiveCanvasBacked(true);
expandCanvasExtent(canvasScrollX, canvasScrollY, canvasScrollX + cachedVw / canvasScale, canvasScrollY + cachedVh / canvasScale);
syncUiViewport(true);
if (lastPageHostMode === 'fixed') syncFixedStageTransform();
if (hasHibernatedTiles) scheduleVisibleTileSync();
scheduleZoomTileRefresh();
};
window.addEventListener('resize', onViewportChange, { passive: true });
if (window.visualViewport) {
window.visualViewport.addEventListener('resize', () => {
const nw = Math.max(240, window.innerWidth || 800);
const nh = Math.max(240, window.innerHeight || 600);
const vvS = getVisualViewportScale();
const scaleChanged = Math.abs(vvS - lastObservedVvScale) > 0.02;
lastObservedVvScale = vvS;
if (scaleChanged) { nativeZoomConfirmedForPage = true; pageRejectedNativeZoom = false; }
syncUiViewport(false);
if (nw === cachedVw && nh === cachedVh) {
liveRectDirty = true;
liveCanvasDirty = true;
scrollContainerRectDirty = true;
if (scaleChanged) scheduleZoomTileRefresh();
return;
}
onViewportChange();
}, { passive: true });
window.visualViewport.addEventListener('scroll', () => {
syncUiViewport(false);
liveRectDirty = true;
liveCanvasDirty = true;
scrollContainerRectDirty = true;
if (getVisualViewportScale() > 1.08) scheduleZoomTileRefresh();
}, { passive: true });
}
window.addEventListener('keydown', (e) => {
if (e.key === 'Escape') {
if (activePopover) {
e.preventDefault();
closePopover();
return;
}
if (radialOpen) {
e.preventDefault();
closeRadialMenu();
return;
}
if (arrangeMode) {
e.preventDefault();
setArrangeMode(false);
return;
}
}
if (e.altKey && !e.ctrlKey && !e.metaKey && (e.key === 's' || e.key === 'S')) {
e.preventDefault();
togglePower();
return;
}
const active = document.activeElement;
const inEditable =
active &&
(active.tagName === 'INPUT' ||
active.tagName === 'TEXTAREA' ||
active.isContentEditable ||
(uiHost && active === uiHost && uiShadow && uiShadow.activeElement && uiShadow.activeElement.tagName === 'INPUT'));
if (inEditable) return;
if ((e.ctrlKey || e.metaKey) && !e.altKey) {
const k = e.key.toLowerCase();
if (k === 'z' && !e.shiftKey) {
if (undoStack.length > 0) {
e.preventDefault();
doUndo();
}
} else if (k === 'y' || (k === 'z' && e.shiftKey)) {
if (redoStack.length > 0) {
e.preventDefault();
doRedo();
}
}
}
});
}
function doUndo() {
if (undoStack.length === 0) return;
const prev = strokes;
redoStack.push(prev.slice());
trimHistoryStacks();
strokes = undoStack.pop();
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
redrawStrokeDiff(prev, strokes);
updateHistoryButtons();
scheduleAutoSave();
}
function doRedo() {
if (redoStack.length === 0) return;
const prev = strokes;
undoStack.push(prev.slice());
trimHistoryStacks();
strokes = redoStack.pop();
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
redrawStrokeDiff(prev, strokes);
updateHistoryButtons();
scheduleAutoSave();
}
function clearAllStrokes() {
const hadStrokes = strokes.length > 0;
const hadExpansion = isCanvasExpanded();
if (!hadStrokes && !hadExpansion) return;
flushEraseRepaint();
if (hadStrokes) {
pushUndoSnapshot();
strokes = [];
resetStrokesBounds();
releaseAllTiles();
}
resetCanvasToOriginalScreen();
updateHistoryButtons();
if (hadStrokes) scheduleAutoSave();
}
function togglePower() {
prefs.enabled = !prefs.enabled;
if (!prefs.enabled) {
if (isPointerActive) endActivePointer();
abortMultiTouchCanvas(false);
disarmCapture();
hideEraserRing();
closePopover();
closeRadialMenu();
}
updatePowerButtonState();
savePrefs();
}
function serializeStrokes(list) {
return list.map((st) => {
const flat = new Array(st.pts.length * 3);
for (let i = 0; i < st.pts.length; i++) {
const p = st.pts[i];
flat[i * 3] = Math.round(p.x * 20) / 20;
flat[i * 3 + 1] = Math.round(p.y * 20) / 20;
flat[i * 3 + 2] = Math.round(p.r * 100) / 100;
}
const rec = {
t: st.tool === 'highlighter' ? 1 : 0,
y: PEN_STYLE_TO_CODE[st.style] ?? 0,
s: st.size,
c: st.color,
o: Math.round(st.opacity * 1000) / 1000,
p: flat,
};
if (st.style === 'calligraphy' && typeof st.nibAngle === 'number') {
rec.a = Math.round(st.nibAngle * 1000) / 1000;
}
if (st.style === 'pencil' && typeof st.grain === 'number') {
rec.g = Math.round(st.grain);
}
return rec;
});
}
function deserializeStrokes(raw) {
if (!Array.isArray(raw)) return [];
const out = [];
for (let i = 0; i < raw.length; i++) {
const item = raw[i];
if (!item || !Array.isArray(item.p) || item.p.length < 3) continue;
const pts = [];
for (let j = 0; j + 2 < item.p.length; j += 3) {
pts.push({ x: item.p[j], y: item.p[j + 1], r: item.p[j + 2] });
}
const style = CODE_TO_PEN_STYLE[item.y] || 'fountain';
out.push(
computeStrokeBounds({
tool: item.t === 1 ? 'highlighter' : 'pen',
style,
size: Number(item.s) || 3,
color: typeof item.c === 'string' ? item.c : '#1A1A1F',
opacity: clamp(Number(item.o ?? 1), 0, 1),
nibAngle: style === 'calligraphy' && typeof item.a === 'number' ? item.a : style === 'calligraphy' ? (-38 * Math.PI) / 180 : undefined,
grain: style === 'pencil' && typeof item.g === 'number' ? clampInt(item.g, 20, 100) : style === 'pencil' ? 65 : undefined,
pts,
minX: 0,
minY: 0,
maxX: 0,
maxY: 0,
})
);
}
return out;
}
let autoSaveTimer = null;
let pageDirty = false;
let pageHadSavedData = false;
function scheduleAutoSave(isRetry) {
if (!isRetry) pageDirty = true;
if (!prefs.autoSave) return;
if (autoSaveTimer) clearTimeout(autoSaveTimer);
const delay = clampInt(prefs.autoSaveDebounceMs, 300, 5000);
autoSaveTimer = setTimeout(() => {
autoSaveTimer = null;
if (isPointerActive || multiTouchLockActive || canvasMomentumRaf) {
scheduleAutoSave(true);
return;
}
if (typeof window.requestIdleCallback === 'function') {
window.requestIdleCallback(() => {
if (!isPointerActive && !multiTouchLockActive && !canvasMomentumRaf) flushPageSave();
else scheduleAutoSave(true);
}, { timeout: 1500 });
} else {
flushPageSave();
}
}, delay);
}
function flushPageSave() {
if (autoSaveTimer) {
clearTimeout(autoSaveTimer);
autoSaveTimer = null;
}
if (!prefs.autoSave || !pageDirty) return;
pageDirty = false;
if (strokes.length === 0) {
if (pageHadSavedData) {
Store.del(currentPageKey);
pageHadSavedData = false;
}
} else {
Store.set(currentPageKey, serializeStrokes(strokes));
pageHadSavedData = true;
}
}
function loadPageStrokes() {
if (eraseDirty.rafId) {
cancelAnimationFrame(eraseDirty.rafId);
eraseDirty.rafId = 0;
}
eraseDirty.pending = false;
cancelCanvasScrollMotion();
canvasScrollX = 0;
canvasScrollY = 0;
canvasScale = 1.0;
pageRejectedNativeZoom = false;
nativeZoomConfirmedForPage = false;
viewportMetaZoomCache = null;
resetCanvasExtentToViewport();
scrollDetectedForPage = false;
currentPageKey = getPageKey();
undoStack = [];
redoStack = [];
pageDirty = false;
if (!prefs.autoSave) {
strokes = [];
pageHadSavedData = false;
resetStrokesBounds();
updatePageHostMode(false);
redrawAllTiles();
updateHistoryButtons();
return;
}
const saved = Store.get(currentPageKey, null);
strokes = deserializeStrokes(saved);
pageHadSavedData = strokes.length > 0;
recomputeCanvasExtentFromContent();
updatePageHostMode(false);
redrawAllTiles();
updateHistoryButtons();
}
function checkUrlChange() {
const nextKey = getPageKey();
if (nextKey === currentPageKey) return;
flushPageSave();
loadPageStrokes();
}
let reorderWindowStart = 0;
let reorderCount = 0;
function ensureHostsMounted() {
const docEl = document.documentElement;
if (!docEl) return;
const mountRoot = getOverlayMountRoot();
const nextFsMode = mountRoot !== docEl;
if (nextFsMode !== isFullscreenPageMode) {
isFullscreenPageMode = nextFsMode;
}
const needPage = pageHost && pageHost.parentNode !== mountRoot;
const needLive = liveHost && liveHost.parentNode !== mountRoot;
const needUi = uiHost && uiHost.parentNode !== mountRoot;
const needAttach = needPage || needLive || needUi;
if (needAttach) {
if (needPage) mountRoot.appendChild(pageHost);
if (needLive) mountRoot.appendChild(liveHost);
if (needUi || (uiHost && mountRoot.lastElementChild !== uiHost)) mountRoot.appendChild(uiHost);
liveRectDirty = true;
liveCanvasDirty = true;
if (liveCanvasBacked) ensureLiveCanvasBacked(true);
syncUiViewport(true);
updatePageHostMode(true);
return;
}
if (!isPointerActive && !multiTouchLockActive && uiHost && mountRoot.lastElementChild !== uiHost) {
const now = performance.now();
if (now - reorderWindowStart > 1000) {
reorderWindowStart = now;
reorderCount = 0;
}
if (reorderCount < 8) {
reorderCount++;
mountRoot.appendChild(uiHost);
}
}
updatePageHostMode(false);
}
function setupNavigationSync() {
window.addEventListener('popstate', checkUrlChange);
window.addEventListener('hashchange', checkUrlChange);
window.addEventListener('yt-navigate-finish', () => {
checkUrlChange();
ensureHostsMounted();
});
if (window.navigation && typeof window.navigation.addEventListener === 'function') {
try {
window.navigation.addEventListener('navigatesuccess', () => {
checkUrlChange();
ensureHostsMounted();
});
} catch (_) {}
}
const origPush = history.pushState;
const origReplace = history.replaceState;
if (typeof origPush === 'function') {
history.pushState = function (...args) {
const res = origPush.apply(this, args);
checkUrlChange();
return res;
};
}
if (typeof origReplace === 'function') {
history.replaceState = function (...args) {
const res = origReplace.apply(this, args);
checkUrlChange();
return res;
};
}
const onFullscreen = () => {
ensureHostsMounted();
requestAnimationFrame(() => {
liveRectDirty = true;
liveCanvasDirty = true;
if (liveCanvasBacked) ensureLiveCanvasBacked(true);
clampToolbarPosition();
});
};
document.addEventListener('fullscreenchange', onFullscreen);
document.addEventListener('webkitfullscreenchange', onFullscreen);
if (typeof MutationObserver === 'function' && document.documentElement) {
let healQueued = false;
const obs = new MutationObserver(() => {
if (healQueued || isPointerActive || multiTouchLockActive) return;
const root = getOverlayMountRoot();
if (
(pageHost && pageHost.parentNode !== root) ||
(liveHost && liveHost.parentNode !== root) ||
(uiHost && uiHost.parentNode !== root) ||
(uiHost && root === document.documentElement && root.lastElementChild !== uiHost)
) {
healQueued = true;
requestAnimationFrame(() => {
healQueued = false;
ensureHostsMounted();
});
}
});
obs.observe(document.documentElement, { childList: true });
}
window.addEventListener('pagehide', () => {
flushPageSave();
flushPrefsSync();
});
document.addEventListener('visibilitychange', () => {
if (document.visibilityState === 'hidden') {
abortMultiTouchCanvas(false);
cancelAutoCollapseTimer();
releaseLiveCanvasBuffer();
flushPageSave();
flushPrefsSync();
} else {
checkUrlChange();
ensureHostsMounted();
resetAutoCollapseTimer();
}
});
}
const ICONS = {
grip: {
w: 16, h: 16, fillOnly: true,
els: [
['circle', { cx: 9, cy: 8, r: 1.5 }],
['circle', { cx: 15, cy: 8, r: 1.5 }],
['circle', { cx: 9, cy: 14, r: 1.5 }],
['circle', { cx: 15, cy: 14, r: 1.5 }],
],
},
fountain: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M12 19l7-7 3 3-7 7-3-3z' }],
['path', { d: 'M18 13l-1.5-7.5L2 2l3.5 14.5L13 18l5-5z' }],
['path', { d: 'M2 2l7.586 7.586' }],
['circle', { cx: 11, cy: 11, r: 1.6, fill: 'currentColor', stroke: 'none' }],
],
},
ballpoint: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M17 3a2.83 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5L17 3z' }],
['path', { d: 'M15 5l4 4' }],
],
},
monoline: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M12 3v12' }],
['path', { d: 'M9 6h6' }],
['path', { d: 'M9.5 15l2.5 6 2.5-6z' }],
['line', { x1: 4, y1: 21, x2: 20, y2: 21 }],
],
},
calligraphy: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M20.2 3.8a2.5 2.5 0 0 0-3.5 0L6.5 14l-3 6.5 6.5-3 10.2-10.2a2.5 2.5 0 0 0 0-3.5z' }],
['path', { d: 'M7 13.5l3.5 3.5' }],
['path', { d: 'M3.5 20.5l3.2-1.5' }],
],
},
brush: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M18.37 2.63L14 7l-1.59-1.59a2 2 0 0 0-2.82 0L8 7l9 9 1.59-1.59a2 2 0 0 0 0-2.82L17 10l4.37-4.37a2.12 2.12 0 1 0-3-3z' }],
['path', { d: 'M9 8c-2 3-4 3.5-7 4l8 10c2-1 6-5 6-7' }],
],
},
pencil: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z' }],
['path', { d: 'M13.5 6.5l4 4' }],
['path', { d: 'M5.5 15.5l3 3' }],
],
},
closeX: {
w: 15, h: 15, sw: 2.3,
els: [
['line', { x1: 18, y1: 6, x2: 6, y2: 18 }],
['line', { x1: 6, y1: 6, x2: 18, y2: 18 }],
],
},
highlighter: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M9 11l-6 6v3h9l3-3' }],
['path', { d: 'M22 12l-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4' }],
],
},
eraser: {
w: 19, h: 19, sw: 1.8,
els: [
['path', { d: 'M20 20H7L3 16a2.12 2.12 0 0 1 0-3l9.5-9.5a2.12 2.12 0 0 1 3 0l5 5a2.12 2.12 0 0 1 0 3L13 19' }],
['path', { d: 'M6.5 10.5l7 7' }],
],
},
chevronUp: {
w: 16, h: 16, sw: 2.2,
els: [['polyline', { points: '18 15 12 9 6 15' }]],
},
undo: {
w: 18, h: 18, sw: 1.9,
els: [
['path', { d: 'M9 14L4 9l5-5' }],
['path', { d: 'M4 9h10.5a5.5 5.5 0 0 1 0 11H11' }],
],
},
redo: {
w: 18, h: 18, sw: 1.9,
els: [
['path', { d: 'M15 14l5-5-5-5' }],
['path', { d: 'M20 9H9.5a5.5 5.5 0 0 0 0 11H13' }],
],
},
settings: {
w: 18, h: 18, sw: 1.8,
els: [
['circle', { cx: 12, cy: 12, r: 3 }],
['path', { d: 'M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.85 1 1.51 1H21a2 2 0 0 1 0 4h-.09c-.66 0-1.25.4-1.51 1z' }],
],
},
collapseAll: {
w: 18, h: 18, sw: 1.9,
els: [
['polyline', { points: '13 17 18 12 13 7' }],
['polyline', { points: '6 17 11 12 6 7' }],
],
},
power: {
w: 18, h: 18, sw: 2,
els: [
['path', { d: 'M18.36 6.64a9 9 0 1 1-12.73 0' }],
['line', { x1: 12, y1: 2, x2: 12, y2: 12 }],
],
},
expandTab: {
w: 15, h: 15, sw: 2.4,
els: [['polyline', { points: '15 18 9 12 15 6' }]],
},
check: {
w: 18, h: 18, sw: 2.4,
els: [['polyline', { points: '20 6 9 17 4 12' }]],
},
clearAll: {
w: 18, h: 18, sw: 1.85,
els: [
['polyline', { points: '3 6 5 6 21 6' }],
['path', { d: 'M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6' }],
['path', { d: 'M10 11v6' }],
['path', { d: 'M14 11v6' }],
['path', { d: 'M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2' }],
],
},
};
let uiHost = null;
let uiShadow = null;
let uiViewportEl = null;
let uiVvLeft = 0;
let uiVvTop = 0;
let uiVvScale = 1;
let uiVw = Math.max(240, window.innerWidth || 800);
let uiVh = Math.max(240, window.innerHeight || 600);
let pillEl = null;
let edgeTabEl = null;
let edgeExpandEl = null;
let radialMenuEl = null;
let popoverEl = null;
let activePopover = null;
let arrangeMode = false;
let isDraggingIcon = false;
let isDraggingPill = false;
let autoCollapseTimer = null;
let radialOpen = false;
let radialPinnedByTouch = false;
let radialCloseTimer = null;
let radialCenterX = 0;
let radialCenterY = 0;
let isDraggingRadialOrb = false;
let draggingRadialId = null;
let radialSlotCoords = [];
let suppressRadialClickUntil = 0;
let suppressToolbarClickUntil = 0;
let currentPenBtnIcon = null;
let currentEdgeTabIcon = null;
const uiRefs = {
upperSection: null,
dividerEl: null,
penBtn: null,
hlBtn: null,
eraserBtn: null,
sizeBtn: null,
sizeDot: null,
colorsCol: null,
colorDots: [],
collapseArrowBtn: null,
lowerSection: null,
undoBtn: null,
redoBtn: null,
clearAllBtn: null,
settingsBtn: null,
collapseAllBtn: null,
powerBtn: null,
arrangeDoneBtn: null,
radialColorOrbs: [],
radialClearOrb: null,
radialItems: {},
toolbarItems: {},
};
function initUI() {
uiHost = document.createElement('inkflow-ui');
uiHost.id = 'inkflow-ui-host';
applyHostStyles(uiHost, {
display: 'block',
position: 'fixed',
top: '0',
left: '0',
right: '0',
bottom: '0',
width: '100%',
height: '100%',
overflow: 'visible',
'z-index': '2147483647',
'pointer-events': 'none',
visibility: 'visible',
opacity: '1',
isolation: 'isolate',
transform: 'translateZ(0)',
contain: 'layout style',
});
uiShadow = uiHost.attachShadow({ mode: 'open' });
const uiCss = `:host{all:initial !important;display:block !important;position:fixed !important;top:0 !important;left:0 !important;right:0 !important;bottom:0 !important;width:100% !important;height:100% !important;overflow:visible !important;visibility:visible !important;direction:ltr !important;opacity:1 !important;pointer-events:none !important;z-index:2147483647 !important;isolation:isolate !important;transform:translateZ(0) !important;contain:layout style !important}*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}.pill{position:absolute;pointer-events:auto;width:46px;padding:5px 4px 6px;border-radius:23px;background:rgba(22,22,27,var(--if-ui-alpha,0.92));border:1px solid rgba(255,255,255,0.13);box-shadow:0 8px 28px rgba(0,0,0,0.34),0 1px 4px rgba(0,0,0,0.22);display:flex;flex-direction:column;align-items:center;gap:3px;user-select:none;-webkit-user-select:none;touch-action:none;color:#E5E7EB;transition:opacity 0.16s ease}.pill.hidden{display:none !important}.pill.paused{opacity:0.72}.grip{width:34px;height:18px;display:flex;align-items:center;justify-content:center;color:rgba(255,255,255,0.42);cursor:grab;border-radius:10px;touch-action:none}.grip:active{cursor:grabbing;color:rgba(255,255,255,0.85)}.pill svg,.drag-ghost svg,.size-dot,.color-dot-fill{pointer-events:none}.pill [data-tool-id],.pill .btn,.pill .size-dot-wrap,.pill .color-dot{touch-action:none;-webkit-touch-callout:none}.btn{width:36px;height:36px;border:none;border-radius:50%;background:transparent;color:#D1D5DB;display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0;position:relative;transition:background 0.12s ease,color 0.12s ease,transform 0.1s ease}.btn:hover{background:rgba(255,255,255,0.10);color:#FFFFFF}.btn:active{transform:scale(0.93)}.btn.active{background:#2563EB;color:#FFFFFF;box-shadow:0 2px 8px rgba(37,99,235,0.45)}.btn.is-disabled{opacity:0.32}.btn.if-hidden{display:none !important}.btn.power-on{color:#34D399}.btn.power-off{color:#F87171;background:rgba(248,113,113,0.14)}.size-dot-wrap{width:36px;height:28px;border:none;border-radius:14px;background:transparent;display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0}.size-dot-wrap:hover{background:rgba(255,255,255,0.10)}.size-dot{border-radius:50%;background:#FFFFFF;border:1.5px solid rgba(255,255,255,0.45);transition:width 0.1s ease,height 0.1s ease}.colors-col{display:flex;flex-direction:column;align-items:center;gap:5px;padding:3px 0}.color-dot{width:22px;height:22px;border-radius:50%;border:2px solid rgba(255,255,255,0.25);padding:0;cursor:pointer;position:relative;overflow:hidden;background-image:linear-gradient(45deg,#555 25%,transparent 25%),linear-gradient(-45deg,#555 25%,transparent 25%),linear-gradient(45deg,transparent 75%,#555 75%),linear-gradient(-45deg,transparent 75%,#555 75%);background-size:8px 8px;background-position:0 0,0 4px,4px -4px,-4px 0;background-color:#2b2b30;transition:transform 0.12s ease,border-color 0.12s ease,box-shadow 0.12s ease}.color-dot-fill{position:absolute;inset:0;border-radius:50%}.color-dot.selected{transform:scale(1.12);border-color:#FFFFFF;box-shadow:0 0 0 2px #2563EB}.divider{width:26px;height:1px;background:rgba(255,255,255,0.15);margin:2px 0 1px}.collapse-arrow{width:34px;height:22px;border:none;border-radius:11px;background:transparent;color:rgba(255,255,255,0.62);display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0}.collapse-arrow:hover{background:rgba(255,255,255,0.10);color:#FFFFFF}.collapse-arrow svg{transition:transform 0.16s ease}.collapse-arrow.collapsed svg{transform:rotate(180deg)}.upper-section,.lower-section{display:flex;flex-direction:column;align-items:center;gap:3px;width:100%}.lower-section.collapsed{display:none !important}.pill.arrange-mode{border-color:rgba(59,130,246,0.78);box-shadow:0 0 0 2px rgba(59,130,246,0.28),0 8px 28px rgba(0,0,0,0.42)}.pill.arrange-mode [data-tool-id]{cursor:grab;border-radius:14px;outline:1px dashed rgba(147,197,253,0.36);outline-offset:-1px}.pill.is-dragging .upper-section,.pill.is-dragging .lower-section,.pill.arrange-mode .upper-section,.pill.arrange-mode .lower-section{min-height:28px}.pill.is-dragging .upper-section:empty,.pill.is-dragging .lower-section:empty,.pill.arrange-mode .upper-section:empty,.pill.arrange-mode .lower-section:empty{border:1.5px dashed rgba(147,197,253,0.45);border-radius:12px;width:34px}.drag-slot{opacity:0.20 !important;outline:1.5px dashed rgba(96,165,250,0.85) !important;outline-offset:-1px;border-radius:14px}.drag-ghost{position:absolute !important;top:0 !important;left:0 !important;margin:0 !important;pointer-events:none !important;z-index:20;border-radius:16px;background:rgba(30,41,59,0.95);box-shadow:0 10px 26px rgba(0,0,0,0.55),0 0 0 1.5px rgba(96,165,250,0.95);transform-origin:center center;will-change:transform}.btn.arrange-done{margin-top:2px;background:#10B981;color:#FFFFFF;box-shadow:0 2px 8px rgba(16,185,129,0.42)}.btn.arrange-done:hover{background:#059669;color:#FFFFFF}.edge-tab{position:absolute;pointer-events:auto;width:22px;height:54px;background:rgba(24,24,28,0.92);border:1px solid rgba(255,255,255,0.18);box-shadow:0 4px 16px rgba(0,0,0,0.32);color:#E5E7EB;opacity:var(--if-edge-opacity,0.85);display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0;touch-action:none;transition:opacity 0.16s ease,background 0.14s ease,border-color 0.14s ease,box-shadow 0.14s ease}.edge-tab:hover{opacity:1}.btn.clear-btn{color:#FCA5A5}.btn.clear-btn:hover{background:rgba(239,68,68,0.22);color:#FFFFFF}.edge-tab.right{right:0;border-right:none;border-radius:12px 0 0 12px}.edge-tab.left{left:0;border-left:none;border-radius:0 12px 12px 0}.edge-tab.left svg{transform:rotate(180deg)}.edge-tab.radial-active{opacity:1;border-color:rgba(96,165,250,0.72);background:rgba(30,41,59,0.94);color:#FFFFFF;box-shadow:0 0 0 2px rgba(59,130,246,0.30),0 6px 20px rgba(0,0,0,0.42)}.edge-tab.radial-pinned{opacity:1;border-color:rgba(59,130,246,0.95);background:rgba(37,99,235,0.92);color:#FFFFFF;box-shadow:0 0 0 2px rgba(147,197,253,0.35),0 6px 20px rgba(0,0,0,0.45)}.edge-tab.edge-dragging{transition:none !important;opacity:1 !important;border-color:rgba(96,165,250,0.90);background:rgba(30,41,59,0.96);color:#FFFFFF;box-shadow:0 8px 24px rgba(0,0,0,0.48),0 0 0 2px rgba(59,130,246,0.35)}.edge-tab.edge-detached{border-radius:11px !important;border:1px solid rgba(96,165,250,0.92) !important}.edge-tab.hidden{display:none !important}.edge-preview-strip{display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:8px;padding:5px 8px 5px 10px;border-radius:9px;border:1px solid rgba(255,255,255,0.10);background-image:linear-gradient(45deg,rgba(255,255,255,0.08) 25%,transparent 25%),linear-gradient(-45deg,rgba(255,255,255,0.08) 25%,transparent 25%),linear-gradient(45deg,transparent 75%,rgba(255,255,255,0.08) 75%),linear-gradient(-45deg,transparent 75%,rgba(255,255,255,0.08) 75%);background-size:10px 10px;background-position:0 0,0 5px,5px -5px,-5px 0;background-color:rgba(255,255,255,0.04)}.edge-preview-note{font-size:10.5px;color:#9CA3AF;line-height:1.25}.edge-preview-tab{width:22px;height:36px;flex-shrink:0;border-radius:10px 0 0 10px;border:1px solid rgba(255,255,255,0.22);border-right:none;background:rgba(24,24,28,0.92);color:#E5E7EB;display:flex;align-items:center;justify-content:center;opacity:var(--if-edge-opacity,0.85)}.edge-expand{position:absolute;pointer-events:auto;width:22px;height:28px;background:rgba(24,24,28,0.90);border:1px solid rgba(255,255,255,0.18);box-shadow:0 4px 14px rgba(0,0,0,0.34);color:#93C5FD;display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0;touch-action:none;z-index:16}.edge-expand.right{right:0;border-right:none;border-radius:9px 0 0 9px}.edge-expand.left{left:0;border-left:none;border-radius:0 9px 9px 0}.edge-expand.left svg{transform:rotate(180deg)}.edge-expand:hover{background:rgba(37,99,235,0.85);color:#FFFFFF}.edge-expand.hidden{display:none !important}.pen-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:6px;margin-bottom:10px}.pen-card{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4px;padding:7px 4px 6px;border-radius:10px;border:1px solid rgba(255,255,255,0.10);background:rgba(255,255,255,0.05);color:#D1D5DB;cursor:pointer;transition:background 0.12s ease,border-color 0.12s ease,color 0.12s ease,transform 0.1s ease}.pen-card:hover{background:rgba(255,255,255,0.12);color:#FFFFFF}.pen-card:active{transform:scale(0.95)}.pen-card.active{background:rgba(37,99,235,0.30);border-color:#3B82F6;color:#FFFFFF;box-shadow:0 0 0 1px rgba(59,130,246,0.45)}.pen-card-lbl{font-size:10px;font-weight:600;letter-spacing:0.01em;line-height:1.1}.pen-preview-box{width:100%;height:46px;border-radius:10px;background:rgba(255,255,255,0.94);border:1px solid rgba(255,255,255,0.16);margin-bottom:8px;overflow:hidden;position:relative}.pen-preview-box.dark-bg{background:rgba(17,17,22,0.96)}.pen-preview-canvas{width:100%;height:100%;display:block}.pen-desc{font-size:10.5px;color:#9CA3AF;margin-bottom:9px;line-height:1.3}.radial-menu{position:absolute;top:0;left:0;width:0;height:0;pointer-events:none;visibility:hidden;z-index:15}.radial-menu.open{visibility:visible}.radial-orb{position:absolute;top:-20px;left:-20px;width:40px;height:40px;border-radius:50%;border:1px solid rgba(255,255,255,0.18);background:rgba(26,26,32,var(--if-ui-alpha,0.92));box-shadow:0 6px 18px rgba(0,0,0,0.44),0 1px 4px rgba(0,0,0,0.28);color:#E5E7EB;display:flex;align-items:center;justify-content:center;padding:0;cursor:pointer;pointer-events:none;touch-action:none;opacity:0;transform:translate3d(0,0,0) scale(0.45);transition:transform 0.18s cubic-bezier(0.22,1.24,0.36,1),opacity 0.14s ease,border-color 0.12s ease,background 0.12s ease,box-shadow 0.12s ease}.radial-menu.open .radial-orb{pointer-events:auto;opacity:1;will-change:transform;transform:translate3d(var(--rx,0px),var(--ry,0px),0) scale(1)}.radial-menu.open .radial-orb:hover{background:rgba(39,44,58,0.98);border-color:rgba(255,255,255,0.36);transform:translate3d(var(--rx,0px),var(--ry,0px),0) scale(1.10)}.radial-menu.open .radial-orb:active{transform:translate3d(var(--rx,0px),var(--ry,0px),0) scale(0.94)}.radial-orb.is-disabled{opacity:0.38 !important}.radial-orb.clear-orb{color:#FCA5A5;border-color:rgba(239,68,68,0.38)}.radial-menu.open .radial-orb.clear-orb:hover{background:rgba(220,38,38,0.82);border-color:rgba(252,165,165,0.85);color:#FFFFFF}.radial-swatch{width:24px;height:24px;border-radius:50%;border:2px solid rgba(255,255,255,0.32);position:relative;overflow:hidden;pointer-events:none;background-image:linear-gradient(45deg,#555 25%,transparent 25%),linear-gradient(-45deg,#555 25%,transparent 25%),linear-gradient(45deg,transparent 75%,#555 75%),linear-gradient(-45deg,transparent 75%,#555 75%);background-size:8px 8px;background-position:0 0,0 4px,4px -4px,-4px 0;background-color:#2b2b30}.radial-swatch-fill{position:absolute;inset:0;border-radius:50%}.radial-orb.selected{border-color:#FFFFFF;box-shadow:0 0 0 2.5px #2563EB,0 6px 20px rgba(0,0,0,0.48)}.radial-orb.selected .radial-swatch{border-color:#FFFFFF}.radial-orb svg{pointer-events:none}.radial-orb{-webkit-touch-callout:none;user-select:none;-webkit-user-select:none}.radial-menu.is-arranging .radial-orb{transition:transform 0.16s cubic-bezier(0.2,0.9,0.3,1),opacity 0.12s ease;transition-delay:0ms !important}.radial-menu.open .radial-orb.radial-dragging{transition:none !important;z-index:30;cursor:grabbing;border-color:#FFFFFF;box-shadow:0 0 0 2.5px #3B82F6,0 12px 28px rgba(0,0,0,0.62)}.popover{position:absolute;pointer-events:auto;width:248px;max-height:calc(100% - 24px);overflow-y:auto;border-radius:16px;background:rgba(22,22,27,0.97);border:1px solid rgba(255,255,255,0.14);box-shadow:0 14px 40px rgba(0,0,0,0.45);padding:12px;color:#F3F4F6;font-size:12.5px;user-select:none;-webkit-user-select:none;touch-action:pan-y}.popover.hidden{display:none !important}.pop-title{font-size:12px;font-weight:600;color:#9CA3AF;letter-spacing:0.03em;text-transform:uppercase;margin-bottom:10px}.seg{display:flex;background:rgba(255,255,255,0.08);border-radius:10px;padding:3px;gap:3px;margin-bottom:11px}.seg button{flex:1;border:none;background:transparent;color:#D1D5DB;font-size:12px;font-weight:500;padding:6px 8px;border-radius:7px;cursor:pointer}.seg button.active{background:#2563EB;color:#FFFFFF}.field{margin-bottom:11px}.field:last-child{margin-bottom:0}.field-head{display:flex;justify-content:space-between;align-items:center;margin-bottom:5px;font-size:12px;color:#E5E7EB}.field-val{color:#93C5FD;font-variant-numeric:tabular-nums;font-weight:600}.presets{display:flex;gap:6px;margin-bottom:8px}.preset-btn{flex:1;height:28px;border:1px solid rgba(255,255,255,0.14);border-radius:8px;background:rgba(255,255,255,0.05);color:#E5E7EB;display:flex;align-items:center;justify-content:center;cursor:pointer;font-size:11px}.preset-btn.active{border-color:#3B82F6;background:rgba(37,99,235,0.25);color:#FFFFFF}input[type="range"].if-range{width:100%;height:22px;margin:0;accent-color:#3B82F6;cursor:pointer;touch-action:none}.toggle-row{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:6px 0}.toggle-label{font-size:12.5px;color:#E5E7EB}.toggle-sub{font-size:10.5px;color:#9CA3AF;margin-top:1px}.switch{position:relative;width:38px;height:22px;flex-shrink:0;border:none;border-radius:11px;background:rgba(255,255,255,0.18);cursor:pointer;padding:0;transition:background 0.14s ease}.switch.on{background:#2563EB}.switch::after{content:"";position:absolute;top:3px;left:3px;width:16px;height:16px;border-radius:50%;background:#FFFFFF;transition:transform 0.14s ease}.switch.on::after{transform:translateX(16px)}.danger-btn{width:100%;margin-top:8px;padding:8px 10px;border:1px solid rgba(239,68,68,0.45);border-radius:9px;background:rgba(239,68,68,0.14);color:#FCA5A5;font-size:12px;font-weight:600;cursor:pointer}.danger-btn:hover{background:rgba(239,68,68,0.25);color:#FFFFFF}.action-row{display:flex;gap:6px;margin-top:8px}.secondary-btn{flex:1;padding:8px 8px;border:1px solid rgba(255,255,255,0.16);border-radius:9px;background:rgba(255,255,255,0.08);color:#E5E7EB;font-size:11.5px;font-weight:600;cursor:pointer}.secondary-btn:hover{background:rgba(255,255,255,0.16);color:#FFFFFF}.secondary-btn.accent{border-color:rgba(59,130,246,0.55);background:rgba(37,99,235,0.22);color:#BFDBFE}.secondary-btn.accent:hover{background:rgba(37,99,235,0.35);color:#FFFFFF}.adv-toggle{width:100%;margin-top:9px;padding:7px 10px;border:1px solid rgba(255,255,255,0.12);border-radius:9px;background:rgba(255,255,255,0.05);color:#93C5FD;font-size:11.5px;font-weight:600;display:flex;align-items:center;justify-content:space-between;cursor:pointer}.adv-toggle:hover{background:rgba(255,255,255,0.10);color:#FFFFFF}.adv-body{margin-top:8px;padding-top:8px;border-top:1px solid rgba(255,255,255,0.10)}.adv-body.hidden{display:none !important}.pop-section-sep{margin:10px 0 8px;border-top:1px solid rgba(255,255,255,0.12);padding-top:8px}.primary-btn{width:100%;margin-bottom:10px;padding:8px 10px;border:none;border-radius:9px;background:#2563EB;color:#FFFFFF;font-size:12px;font-weight:600;cursor:pointer}.primary-btn:hover{background:#1D4ED8}.ms-input-row{display:flex;align-items:center;justify-content:space-between;gap:8px;margin-top:6px}.ms-input-wrap{display:flex;align-items:center;gap:5px}.ms-input{width:84px;height:28px;padding:0 7px;border:1px solid rgba(255,255,255,0.18);border-radius:7px;background:rgba(0,0,0,0.35);color:#FFFFFF;font-size:12px;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;text-align:right;user-select:text;-webkit-user-select:text;outline:none}.ms-input:focus{border-color:#3B82F6}.ms-unit{font-size:11.5px;color:#9CA3AF}.swatch-grid{display:grid;grid-template-columns:repeat(6,1fr);gap:7px;margin-bottom:10px}.swatch{width:100%;aspect-ratio:1;border-radius:8px;border:2px solid rgba(255,255,255,0.15);cursor:pointer;padding:0}.swatch.active{border-color:#FFFFFF;box-shadow:0 0 0 2px #3B82F6}.sv-box{position:relative;width:100%;height:136px;border-radius:10px;margin-bottom:11px;cursor:crosshair;touch-action:none;overflow:hidden;border:1px solid rgba(255,255,255,0.15)}.sv-white{position:absolute;inset:0;background:linear-gradient(to right,#FFFFFF,rgba(255,255,255,0))}.sv-black{position:absolute;inset:0;background:linear-gradient(to top,#000000,rgba(0,0,0,0))}.sv-handle{position:absolute;width:16px;height:16px;border-radius:50%;border:2.5px solid #FFFFFF;box-shadow:0 0 0 1.5px rgba(0,0,0,0.55),0 2px 5px rgba(0,0,0,0.45);transform:translate(-50%,-50%);pointer-events:none}.track-wrap{position:relative;width:100%;height:16px;border-radius:8px;margin-bottom:11px;cursor:pointer;touch-action:none;border:1px solid rgba(255,255,255,0.16)}.hue-track{background:linear-gradient(to right,#FF0000 0%,#FFFF00 17%,#00FF00 33%,#00FFFF 50%,#0000FF 67%,#FF00FF 83%,#FF0000 100%)}.alpha-track{background-image:linear-gradient(45deg,#555 25%,transparent 25%),linear-gradient(-45deg,#555 25%,transparent 25%),linear-gradient(45deg,transparent 75%,#555 75%),linear-gradient(-45deg,transparent 75%,#555 75%);background-size:10px 10px;background-position:0 0,0 5px,5px -5px,-5px 0;background-color:#2b2b30;overflow:hidden}.alpha-grad{position:absolute;inset:0;border-radius:7px;pointer-events:none}.track-thumb{position:absolute;top:50%;width:18px;height:18px;border-radius:50%;border:2.5px solid #FFFFFF;box-shadow:0 1px 5px rgba(0,0,0,0.55);transform:translate(-50%,-50%);pointer-events:none}.color-bottom-row{display:flex;align-items:center;gap:7px;margin-top:4px}.preview-box{width:30px;height:30px;border-radius:8px;flex-shrink:0;border:1px solid rgba(255,255,255,0.25);position:relative;overflow:hidden;background-image:linear-gradient(45deg,#555 25%,transparent 25%),linear-gradient(-45deg,#555 25%,transparent 25%),linear-gradient(45deg,transparent 75%,#555 75%),linear-gradient(-45deg,transparent 75%,#555 75%);background-size:8px 8px;background-position:0 0,0 4px,4px -4px,-4px 0;background-color:#2b2b30}.preview-fill{position:absolute;inset:0}.fmt-btn{height:30px;padding:0 8px;border:1px solid rgba(255,255,255,0.16);border-radius:8px;background:rgba(255,255,255,0.08);color:#E5E7EB;font-size:11px;font-weight:600;cursor:pointer;flex-shrink:0}.code-input{flex:1;min-width:0;height:30px;padding:0 8px;border:1px solid rgba(255,255,255,0.18);border-radius:8px;background:rgba(0,0,0,0.35);color:#FFFFFF;font-size:11.5px;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;user-select:text;-webkit-user-select:text;outline:none}.code-input:focus{border-color:#3B82F6}.ui-vp{position:fixed;top:0;left:0;transform-origin:0 0;pointer-events:none;overflow:visible}.pill.horizontal{flex-direction:row;width:auto;height:46px;padding:4px 6px 4px 5px;max-width:calc(100% - 12px)}.pill.horizontal .grip{width:18px;height:34px}.pill.horizontal .grip svg{transform:rotate(90deg)}.pill.horizontal .upper-section,.pill.horizontal .lower-section{flex-direction:row;width:auto;height:100%}.pill.horizontal .colors-col{flex-direction:row;padding:0 3px}.pill.horizontal .divider{width:1px;height:26px;margin:0 1px 0 2px}.pill.horizontal .collapse-arrow{width:22px;height:34px}.pill.horizontal .collapse-arrow svg{transform:rotate(-90deg)}.pill.horizontal .collapse-arrow.collapsed svg{transform:rotate(90deg)}.pill.horizontal .size-dot-wrap{width:28px;height:36px}.pill.horizontal .btn.arrange-done{margin-top:0;margin-left:2px}.pill.horizontal.is-dragging .upper-section,.pill.horizontal.is-dragging .lower-section,.pill.horizontal.arrange-mode .upper-section,.pill.horizontal.arrange-mode .lower-section{min-height:0;min-width:28px}.pill.horizontal.is-dragging .upper-section:empty,.pill.horizontal.is-dragging .lower-section:empty,.pill.horizontal.arrange-mode .upper-section:empty,.pill.horizontal.arrange-mode .lower-section:empty{width:28px;height:34px}.edge-tab.top{width:54px;height:22px;border-top:none;border-radius:0 0 12px 12px}.edge-tab.top svg{transform:rotate(-90deg)}.edge-tab.bottom{width:54px;height:22px;border-bottom:none;border-radius:12px 12px 0 0}.edge-tab.bottom svg{transform:rotate(90deg)}.edge-tab.float{width:36px;height:36px;border-radius:50%;border:1px solid rgba(255,255,255,0.22)}.edge-tab.float svg{transform:none}.edge-expand.top{width:28px;height:22px;border-top:none;border-radius:0 0 9px 9px}.edge-expand.top svg{transform:rotate(-90deg)}.edge-expand.bottom{width:28px;height:22px;border-bottom:none;border-radius:9px 9px 0 0}.edge-expand.bottom svg{transform:rotate(90deg)}.edge-expand.float{width:30px;height:30px;border-radius:50%;border:1px solid rgba(255,255,255,0.22)}`;
applyShadowStyles(uiShadow, uiCss);
pillEl = document.createElement('div');
pillEl.className = 'pill';
const gripEl = document.createElement('div');
gripEl.className = 'grip';
gripEl.title = 'Drag toolbar';
gripEl.appendChild(createSvgIcon(ICONS.grip));
setupDragGrip(gripEl);
pillEl.appendChild(gripEl);
const upperSection = document.createElement('div');
upperSection.className = 'upper-section';
uiRefs.upperSection = upperSection;
const penBtn = makeIconBtn('Pen (hold to drag)', ICONS[prefs.penStyle] || ICONS.fountain, () => {
if (prefs.activeTool === 'pen') {
togglePopover('pen');
} else {
selectTool('pen');
closePopover();
}
});
uiRefs.penBtn = penBtn;
const hlBtn = makeIconBtn('Highlighter (hold to drag)', ICONS.highlighter, () => {
if (prefs.activeTool === 'highlighter') {
togglePopover('highlighter');
} else {
selectTool('highlighter');
closePopover();
}
});
uiRefs.hlBtn = hlBtn;
const eraserBtn = makeIconBtn('Eraser (hold to drag)', ICONS.eraser, () => {
if (prefs.activeTool === 'eraser') {
togglePopover('eraser');
} else {
selectTool('eraser');
closePopover();
}
});
uiRefs.eraserBtn = eraserBtn;
const sizeBtn = document.createElement('button');
sizeBtn.type = 'button';
sizeBtn.className = 'size-dot-wrap';
sizeBtn.title = 'Thickness (hold to drag)';
const sizeDot = document.createElement('span');
sizeDot.className = 'size-dot';
sizeBtn.appendChild(sizeDot);
sizeBtn.addEventListener('click', () => {
const target = prefs.activeTool === 'eraser' ? 'eraser' : prefs.activeTool === 'highlighter' ? 'highlighter' : 'pen';
togglePopover(target);
});
uiRefs.sizeBtn = sizeBtn;
uiRefs.sizeDot = sizeDot;
const colorsCol = document.createElement('div');
colorsCol.className = 'colors-col';
for (let i = 0; i < COLOR_SLOT_COUNT; i++) {
const dot = document.createElement('button');
dot.type = 'button';
dot.className = 'color-dot';
dot.title = `Color ${i + 1} (hold to drag group)`;
const fill = document.createElement('span');
fill.className = 'color-dot-fill';
dot.appendChild(fill);
dot.addEventListener('click', () => onQuickColorTap(i));
uiRefs.colorDots.push({ btn: dot, fill });
colorsCol.appendChild(dot);
}
uiRefs.colorsCol = colorsCol;
const divEl = document.createElement('div');
divEl.className = 'divider';
uiRefs.dividerEl = divEl;
const collapseArrowBtn = document.createElement('button');
collapseArrowBtn.type = 'button';
collapseArrowBtn.className = 'collapse-arrow';
collapseArrowBtn.title = 'Collapse/Expand lower tools';
collapseArrowBtn.appendChild(createSvgIcon(ICONS.chevronUp));
collapseArrowBtn.addEventListener('click', () => {
if (arrangeMode) {
setArrangeMode(false);
return;
}
prefs.lowerCollapsed = !prefs.lowerCollapsed;
updateCollapseStates();
savePrefs();
if (activePopover) positionPopover();
});
uiRefs.collapseArrowBtn = collapseArrowBtn;
const lowerSection = document.createElement('div');
lowerSection.className = 'lower-section';
const undoBtn = makeIconBtn('Undo (Ctrl+Z)', ICONS.undo, doUndo);
const redoBtn = makeIconBtn('Redo (Ctrl+Y)', ICONS.redo, doRedo);
const clearAllBtn = makeIconBtn('Clear all ink on page', ICONS.clearAll, clearAllStrokes);
clearAllBtn.classList.add('clear-btn');
const settingsBtn = makeIconBtn('Settings', ICONS.settings, () => togglePopover('settings'));
const collapseAllBtn = makeIconBtn('Auto-Collapse timer (double-tap to collapse)', ICONS.collapseAll, () => {
if (activePopover === 'collapse') {
collapseAllNow();
} else {
togglePopover('collapse');
}
});
const powerBtn = makeIconBtn('Pause/Resume (Alt+S)', ICONS.power, togglePower);
uiRefs.lowerSection = lowerSection;
uiRefs.undoBtn = undoBtn;
uiRefs.redoBtn = redoBtn;
uiRefs.clearAllBtn = clearAllBtn;
uiRefs.settingsBtn = settingsBtn;
uiRefs.collapseAllBtn = collapseAllBtn;
uiRefs.powerBtn = powerBtn;
uiRefs.toolbarItems = {
pen: penBtn,
highlighter: hlBtn,
eraser: eraserBtn,
size: sizeBtn,
colors: colorsCol,
undo: undoBtn,
redo: redoBtn,
clearAll: clearAllBtn,
settings: settingsBtn,
collapseAll: collapseAllBtn,
power: powerBtn,
};
for (const [id, el] of Object.entries(uiRefs.toolbarItems)) {
el.dataset.toolId = id;
}
const arrangeDoneBtn = makeIconBtn('Done arranging', ICONS.check, () => setArrangeMode(false));
arrangeDoneBtn.classList.add('arrange-done', 'if-hidden');
uiRefs.arrangeDoneBtn = arrangeDoneBtn;
pillEl.appendChild(upperSection);
pillEl.appendChild(divEl);
pillEl.appendChild(collapseArrowBtn);
pillEl.appendChild(lowerSection);
pillEl.appendChild(arrangeDoneBtn);
applyToolbarOrder();
setupToolbarIconDragging();
edgeTabEl = document.createElement('button');
edgeTabEl.type = 'button';
edgeTabEl.className = 'edge-tab';
edgeTabEl.title = 'Drag anywhere on screen • Finger tap: pin quick menu (hold: expand) • Stylus hover: peek (tap: expand)';
edgeTabEl.appendChild(createSvgIcon(ICONS.expandTab));
edgeTabEl.addEventListener('contextmenu', (e) => {
e.preventDefault();
e.stopPropagation();
});
let edgePress = null;
const cancelEdgeHold = () => {
if (edgePress && edgePress.holdTimer) {
clearTimeout(edgePress.holdTimer);
edgePress.holdTimer = null;
}
};
edgeTabEl.addEventListener('pointerdown', (e) => {
if (e.pointerType === 'mouse' && e.button !== 0) return;
e.preventDefault();
e.stopPropagation();
cancelEdgeHold();
const p = clientToUi(e.clientX, e.clientY);
const r = rectToUi(edgeTabEl.getBoundingClientRect());
edgePress = {
pointerId: e.pointerId,
pointerType: e.pointerType,
startX: p.x,
startY: p.y,
baseLeft: r.left,
baseTop: r.top,
w: r.width || 36,
h: r.height || 36,
curX: r.left,
curY: r.top,
mode: 'pending',
holdTimer: null,
};
try {
if (edgeTabEl.setPointerCapture) edgeTabEl.setPointerCapture(e.pointerId);
} catch (_) {}
if (e.pointerType === 'touch') {
edgePress.holdTimer = setTimeout(() => {
if (!edgePress || edgePress.mode !== 'pending') return;
edgePress.holdTimer = null;
edgePress.mode = 'expanded';
triggerHaptic(14);
expandToolbarFromEdgeTab();
}, Math.max(300, (prefs.dragHoldMs || 280) + 140));
}
});
edgeTabEl.addEventListener('pointermove', (e) => {
if (edgePress && e.pointerId === edgePress.pointerId) {
if (edgePress.mode === 'expanded') return;
e.preventDefault();
e.stopPropagation();
const p = clientToUi(e.clientX, e.clientY);
const dx = p.x - edgePress.startX;
const dy = p.y - edgePress.startY;
if (edgePress.mode === 'pending') {
if (Math.hypot(dx, dy) < 8) return;
cancelEdgeHold();
if (activePopover) closePopover();
if (radialOpen) closeRadialMenu();
edgePress.mode = 'drag';
edgeTabEl.classList.add('edge-dragging', 'edge-detached');
edgeTabEl.style.left = `${Math.round(edgePress.baseLeft)}px`;
edgeTabEl.style.top = `${Math.round(edgePress.baseTop)}px`;
edgeTabEl.style.right = 'auto';
edgeTabEl.style.bottom = 'auto';
edgeTabEl.style.willChange = 'transform';
}
const nx = clamp(edgePress.baseLeft + dx, 0, Math.max(0, uiVw - edgePress.w));
const ny = clamp(edgePress.baseTop + dy, 0, Math.max(0, uiVh - edgePress.h));
edgePress.curX = nx;
edgePress.curY = ny;
edgeTabEl.style.transform = `translate3d(${Math.round(nx - edgePress.baseLeft)}px,${Math.round(ny - edgePress.baseTop)}px,0)`;
return;
}
if ((e.pointerType === 'pen' || e.pointerType === 'mouse') && prefs.allCollapsed) {
if (!radialOpen) openRadialMenu(false);
else keepRadialAliveOnHover();
}
});
const onEdgePointerEnd = (e) => {
if (!edgePress || e.pointerId !== edgePress.pointerId) return;
const press = edgePress;
cancelEdgeHold();
edgePress = null;
edgeTabEl.classList.remove('edge-dragging', 'edge-detached');
edgeTabEl.style.transform = '';
edgeTabEl.style.willChange = '';
try {
if (
edgeTabEl.releasePointerCapture &&
(!edgeTabEl.hasPointerCapture || edgeTabEl.hasPointerCapture(press.pointerId))
) {
edgeTabEl.releasePointerCapture(press.pointerId);
}
} catch (_) {}
if (press.mode === 'expanded') return;
e.preventDefault();
e.stopPropagation();
if (press.mode === 'drag') {
if (e.type !== 'pointercancel') {
const maxX = Math.max(1, uiVw - press.w);
const maxY = Math.max(1, uiVh - press.h);
const snapX = press.curX <= 14 ? 0 : press.curX >= maxX - 14 ? maxX : press.curX;
const snapY = press.curY <= 14 ? 0 : press.curY >= maxY - 14 ? maxY : press.curY;
prefs.toolbarXRatio = clamp(snapX / maxX, 0, 1);
prefs.toolbarYRatio = clamp(snapY / maxY, 0, 1);
savePrefs();
}
updateCollapseStates();
if (radialOpen) positionRadialMenu(true);
return;
}
if (e.type === 'pointercancel') return;
if (press.pointerType === 'touch') {
if (radialOpen && radialPinnedByTouch) {
closeRadialMenu();
} else {
openRadialMenu(true);
}
} else {
expandToolbarFromEdgeTab();
}
};
edgeTabEl.addEventListener('pointerup', onEdgePointerEnd);
edgeTabEl.addEventListener('pointercancel', onEdgePointerEnd);
edgeTabEl.addEventListener('click', (e) => {
e.preventDefault();
e.stopPropagation();
});
edgeTabEl.addEventListener('pointerenter', (e) => {
if ((e.pointerType === 'pen' || e.pointerType === 'mouse') && prefs.allCollapsed) {
if (!radialOpen) openRadialMenu(false);
else keepRadialAliveOnHover();
}
});
edgeTabEl.addEventListener('pointerleave', (e) => {
if ((e.pointerType === 'pen' || e.pointerType === 'mouse') && !radialPinnedByTouch) {
scheduleRadialClose();
}
});
edgeExpandEl = document.createElement('button');
edgeExpandEl.type = 'button';
edgeExpandEl.className = 'edge-expand hidden';
edgeExpandEl.title = 'Expand full InkFlow toolbar';
edgeExpandEl.appendChild(createSvgIcon(ICONS.expandTab));
edgeExpandEl.addEventListener('click', (e) => {
e.preventDefault();
e.stopPropagation();
expandToolbarFromEdgeTab();
});
radialMenuEl = document.createElement('div');
radialMenuEl.className = 'radial-menu';
uiRefs.radialColorOrbs = [];
uiRefs.radialItems = {};
const makeRadialOrb = (id, title, onClick) => {
const orb = document.createElement('button');
orb.type = 'button';
orb.className = 'radial-orb';
orb.dataset.radialId = id;
orb.title = title;
orb.addEventListener('pointerenter', keepRadialAliveOnHover);
orb.addEventListener('pointermove', keepRadialAliveOnHover);
orb.addEventListener('pointerleave', () => {
if (!isDraggingRadialOrb) scheduleRadialClose();
});
orb.addEventListener('click', (e) => {
e.preventDefault();
e.stopPropagation();
if (performance.now() < suppressRadialClickUntil) return;
onClick();
});
uiRefs.radialItems[id] = orb;
radialMenuEl.appendChild(orb);
return orb;
};
for (let i = 0; i < COLOR_SLOT_COUNT; i++) {
const id = `color${i}`;
const orb = makeRadialOrb(id, `Color ${i + 1} (tap selected to edit • hold to drag)`, () => {
const wasOnEraser = prefs.activeTool === 'eraser';
if (wasOnEraser) {
selectTool(prefs.lastWritingTool || 'pen');
}
const pal = getActivePalette();
const alreadySelected = !wasOnEraser && prefs[pal.indexKey] === i;
if (alreadySelected) {
togglePopover('color');
cancelRadialCloseTimer();
} else {
prefs[pal.indexKey] = i;
updateQuickColorDots();
updateSizeIndicator();
savePrefs();
if (activePopover === 'color') {
renderPopoverContent('color');
cancelRadialCloseTimer();
} else {
keepRadialAliveOnHover();
}
}
});
const swatch = document.createElement('span');
swatch.className = 'radial-swatch';
const fill = document.createElement('span');
fill.className = 'radial-swatch-fill';
swatch.appendChild(fill);
orb.appendChild(swatch);
uiRefs.radialColorOrbs.push({ orb, fill });
}
const radialClearOrb = makeRadialOrb('clearAll', 'Clear all writings on page (hold to drag)', () => {
clearAllStrokes();
if (activePopover === 'color') closePopover();
if (!radialPinnedByTouch) scheduleRadialClose(160);
});
radialClearOrb.classList.add('clear-orb');
radialClearOrb.appendChild(createSvgIcon(ICONS.clearAll));
uiRefs.radialClearOrb = radialClearOrb;
setupRadialOrbDragging();
popoverEl = document.createElement('div');
popoverEl.className = 'popover hidden';
uiViewportEl = document.createElement('div');
uiViewportEl.id = 'ui-viewport';
uiViewportEl.className = 'ui-vp';
uiViewportEl.appendChild(pillEl);
uiViewportEl.appendChild(radialMenuEl);
uiViewportEl.appendChild(edgeTabEl);
uiViewportEl.appendChild(edgeExpandEl);
uiViewportEl.appendChild(popoverEl);
uiShadow.appendChild(uiViewportEl);
getOverlayMountRoot().appendChild(uiHost);
const onToolbarActivity = () => {
resetAutoCollapseTimer();
};
pillEl.addEventListener('pointerdown', onToolbarActivity, { capture: true, passive: true });
pillEl.addEventListener('click', onToolbarActivity, { capture: true, passive: true });
applyVisualPrefs();
syncUiViewport(true);
updateToolButtonStates(prefs.activeTool);
updateQuickColorDots();
updateSizeIndicator();
updateHistoryButtons();
updateCollapseStates();
updatePowerButtonState();
resetAutoCollapseTimer();
}
function makeIconBtn(title, svg, onClick) {
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'btn';
btn.title = title;
btn.appendChild(createSvgIcon(svg));
btn.addEventListener('click', onClick);
return btn;
}
function selectTool(tool) {
prefs.activeTool = tool;
if (tool === 'pen' || tool === 'highlighter') {
prefs.lastWritingTool = tool;
}
if (tool !== 'eraser') {
hideEraserRing();
}
updateToolButtonStates(tool);
updateQuickColorDots();
updateSizeIndicator();
savePrefs();
}
function onQuickColorTap(idx) {
if (prefs.activeTool === 'eraser') {
selectTool(prefs.lastWritingTool || 'pen');
}
const pal = getActivePalette();
if (prefs[pal.indexKey] === idx) {
togglePopover('color');
} else {
prefs[pal.indexKey] = idx;
updateQuickColorDots();
updateSizeIndicator();
savePrefs();
if (activePopover === 'color') {
renderPopoverContent('color');
}
}
}
function applyVisualPrefs() {
if (pageHost) {
const hlOp = clamp((prefs.highlighterOpacity ?? 36) / 100, 0.1, 0.85);
pageHost.style.setProperty('--if-hl-opacity', hlOp.toFixed(3));
}
if (uiHost) {
const uiAlpha = clamp((prefs.toolbarOpacity ?? 90) / 100, 0.4, 1.0);
uiHost.style.setProperty('--if-ui-alpha', uiAlpha.toFixed(2));
const edgeOpacity = clamp(1 - (prefs.edgeTabTransparency ?? 15) / 100, 0, 1);
uiHost.style.setProperty('--if-edge-opacity', edgeOpacity.toFixed(2));
}
}
function updateToolButtonStates(visualTool) {
if (!uiRefs.penBtn) return;
const t = visualTool || prefs.activeTool;
uiRefs.penBtn.classList.toggle('active', t === 'pen');
uiRefs.hlBtn.classList.toggle('active', t === 'highlighter');
uiRefs.eraserBtn.classList.toggle('active', t === 'eraser');
const iconKey = ICONS[prefs.penStyle] ? prefs.penStyle : 'fountain';
if (currentPenBtnIcon !== iconKey) {
currentPenBtnIcon = iconKey;
uiRefs.penBtn.replaceChildren(createSvgIcon(ICONS[iconKey]));
}
}
function updateQuickColorDots() {
const pal = getActivePalette();
const activeIdx = prefs[pal.indexKey];
for (let i = 0; i < COLOR_SLOT_COUNT; i++) {
const slot = pal.list[i];
const cssColor = rgbaCss(slot.hex, slot.alpha);
const ref = uiRefs.colorDots[i];
if (ref) {
ref.fill.style.backgroundColor = cssColor;
ref.btn.classList.toggle('selected', i === activeIdx);
}
const rRef = uiRefs.radialColorOrbs[i];
if (rRef) {
rRef.fill.style.backgroundColor = cssColor;
rRef.orb.classList.toggle('selected', i === activeIdx && prefs.activeTool !== 'eraser');
}
}
}
function updateSizeIndicator() {
if (!uiRefs.sizeDot) return;
let rawSize = prefs.penSize;
let maxRef = 20;
let color = getActiveColorSlot('pen').hex;
if (prefs.activeTool === 'highlighter') {
rawSize = prefs.highlighterSize;
maxRef = 64;
color = getActiveColorSlot('highlighter').hex;
} else if (prefs.activeTool === 'eraser') {
rawSize = prefs.eraserSize;
maxRef = 80;
color = '#D1D5DB';
}
const px = clamp(Math.round(5 + (rawSize / maxRef) * 14), 5, 19);
uiRefs.sizeDot.style.width = `${px}px`;
uiRefs.sizeDot.style.height = `${px}px`;
uiRefs.sizeDot.style.backgroundColor = color;
}
function applyToolbarOrder() {
if (!uiRefs.upperSection || !uiRefs.lowerSection) return;
for (let i = 0; i < prefs.upperOrder.length; i++) {
const el = uiRefs.toolbarItems[prefs.upperOrder[i]];
if (el) uiRefs.upperSection.appendChild(el);
}
for (let i = 0; i < prefs.lowerOrder.length; i++) {
const el = uiRefs.toolbarItems[prefs.lowerOrder[i]];
if (el) uiRefs.lowerSection.appendChild(el);
}
applyDockPosition();
}
function syncOrderFromDOM() {
if (!uiRefs.upperSection || !uiRefs.lowerSection) return;
const up = [];
const lo = [];
for (let i = 0; i < uiRefs.upperSection.children.length; i++) {
const id = uiRefs.upperSection.children[i].dataset.toolId;
if (id) up.push(id);
}
for (let i = 0; i < uiRefs.lowerSection.children.length; i++) {
const id = uiRefs.lowerSection.children[i].dataset.toolId;
if (id) lo.push(id);
}
prefs.upperOrder = up;
prefs.lowerOrder = lo;
savePrefs();
}
function resetToolbarOrder() {
prefs.upperOrder = DEFAULT_UPPER_ORDER.slice();
prefs.lowerOrder = DEFAULT_LOWER_ORDER.slice();
prefs.radialOrder = DEFAULT_RADIAL_ORDER.slice();
applyToolbarOrder();
if (radialOpen) positionRadialMenu();
savePrefs();
}
function shouldRunAutoCollapse() {
return (
!!prefs.autoCollapseEnabled &&
!prefs.allCollapsed &&
!activePopover &&
!arrangeMode &&
!isDraggingIcon &&
!isDraggingPill
);
}
function cancelAutoCollapseTimer() {
if (autoCollapseTimer) {
clearTimeout(autoCollapseTimer);
autoCollapseTimer = null;
}
}
function resetAutoCollapseTimer() {
cancelAutoCollapseTimer();
if (!shouldRunAutoCollapse()) return;
const delay = clampInt(prefs.autoCollapseMs, 250, 60000);
autoCollapseTimer = setTimeout(() => {
autoCollapseTimer = null;
if (!shouldRunAutoCollapse()) return;
collapseAllNow();
}, delay);
}
function collapseAllNow() {
cancelAutoCollapseTimer();
prefs.allCollapsed = true;
closePopover();
setArrangeMode(false);
updateCollapseStates();
savePrefs();
}
function setArrangeMode(active) {
const next = !!active;
if (arrangeMode === next) return;
arrangeMode = next;
if (arrangeMode) {
cancelAutoCollapseTimer();
closePopover();
if (prefs.allCollapsed) {
prefs.allCollapsed = false;
}
}
if (pillEl) pillEl.classList.toggle('arrange-mode', arrangeMode);
if (uiRefs.arrangeDoneBtn) uiRefs.arrangeDoneBtn.classList.toggle('if-hidden', !arrangeMode);
updateHistoryButtons();
updateCollapseStates();
if (!arrangeMode) {
resetAutoCollapseTimer();
}
}
function cancelRadialCloseTimer() {
if (radialCloseTimer) {
clearTimeout(radialCloseTimer);
radialCloseTimer = null;
}
}
function scheduleRadialClose(delayMs) {
cancelRadialCloseTimer();
if (!radialOpen || radialPinnedByTouch || isDraggingRadialOrb || activePopover === 'color') return;
const fallbackMs = clampInt(prefs.radialHoverHideMs, 150, 2500);
radialCloseTimer = setTimeout(() => {
radialCloseTimer = null;
if (!radialPinnedByTouch && !isDraggingRadialOrb && activePopover !== 'color') {
closeRadialMenu();
}
}, typeof delayMs === 'number' ? delayMs : fallbackMs);
}
function keepRadialAliveOnHover() {
if (!radialOpen || radialPinnedByTouch || isDraggingRadialOrb || activePopover === 'color') {
cancelRadialCloseTimer();
return;
}
const hoverGrace = Math.max(550, clampInt(prefs.radialHoverHideMs, 150, 2500) + 280);
scheduleRadialClose(hoverGrace);
}
function clientToUi(clientX, clientY) {
return {
x: (clientX - uiVvLeft) * uiVvScale,
y: (clientY - uiVvTop) * uiVvScale,
};
}
function rectToUi(rect) {
return {
left: (rect.left - uiVvLeft) * uiVvScale,
top: (rect.top - uiVvTop) * uiVvScale,
right: (rect.right - uiVvLeft) * uiVvScale,
bottom: (rect.bottom - uiVvTop) * uiVvScale,
width: rect.width * uiVvScale,
height: rect.height * uiVvScale,
};
}
function syncUiViewport(force) {
if (!uiViewportEl) return;
const vv = window.visualViewport;
const scale = vv && typeof vv.scale === 'number' && vv.scale > 0.1 ? vv.scale : 1;
const left = vv ? vv.offsetLeft : 0;
const top = vv ? vv.offsetTop : 0;
const vvW = vv && vv.width > 50 ? vv.width : (window.innerWidth || 800);
const vvH = vv && vv.height > 50 ? vv.height : (window.innerHeight || 600);
const nextW = Math.max(240, Math.round(vvW * scale));
const nextH = Math.max(240, Math.round(vvH * scale));
const sizeChanged = force || Math.abs(nextW - uiVw) >= 1 || Math.abs(nextH - uiVh) >= 1;
const posChanged = force || Math.abs(left - uiVvLeft) >= 0.25 || Math.abs(top - uiVvTop) >= 0.25 || Math.abs(scale - uiVvScale) >= 0.002;
uiVvLeft = left;
uiVvTop = top;
uiVvScale = scale;
uiVw = nextW;
uiVh = nextH;
if (sizeChanged) {
uiViewportEl.style.width = `${uiVw}px`;
uiViewportEl.style.height = `${uiVh}px`;
}
if (posChanged) {
if (Math.abs(scale - 1) < 0.002 && Math.abs(left) < 0.5 && Math.abs(top) < 0.5) {
uiViewportEl.style.transform = '';
} else {
const inv = 1 / scale;
uiViewportEl.style.transform = `translate3d(${left.toFixed(2)}px,${top.toFixed(2)}px,0) scale(${inv.toFixed(5)})`;
}
}
if (sizeChanged) {
clampToolbarPosition();
if (radialOpen) positionRadialMenu(true);
}
}
function getCollapsedAnchor() {
const rx = clamp(prefs.toolbarXRatio, 0, 1);
const ry = clamp(prefs.toolbarYRatio, 0, 1);
const approxX = rx * Math.max(1, uiVw - 36);
const approxY = ry * Math.max(1, uiVh - 36);
if (approxX <= 14) return 'left';
if (approxX >= uiVw - 50) return 'right';
if (approxY <= 14) return 'top';
if (approxY >= uiVh - 50) return 'bottom';
return 'float';
}
function isPointInRadialZone(clientX, clientY) {
if (!radialOpen) return false;
const p = clientToUi(clientX, clientY);
const dist = Math.hypot(p.x - radialCenterX, p.y - radialCenterY);
const radius = clampInt(prefs.radialRadiusPx, 64, 120);
return dist <= radius + 54;
}
function positionRadialMenu(instant, overrideCenterY) {
if (!radialMenuEl || !edgeTabEl) return;
const radius = clampInt(prefs.radialRadiusPx, 64, 120);
const anchor = getCollapsedAnchor();
const rect = rectToUi(edgeTabEl.getBoundingClientRect());
let rawCx = rect.width > 0 ? rect.left + rect.width * 0.5 : prefs.toolbarXRatio * uiVw;
let rawCy = typeof overrideCenterY === 'number' ? overrideCenterY : (rect.height > 0 ? rect.top + rect.height * 0.5 : prefs.toolbarYRatio * uiVh);
let cx, cy, startDeg, endDeg, fullCircle = false;
if (anchor === 'right') {
cx = uiVw - 11;
cy = clamp(rawCy, radius + 28, Math.max(radius + 28, uiVh - radius - 28));
startDeg = -106; endDeg = -254;
} else if (anchor === 'left') {
cx = 11;
cy = clamp(rawCy, radius + 28, Math.max(radius + 28, uiVh - radius - 28));
startDeg = -74; endDeg = 74;
} else if (anchor === 'top') {
cx = clamp(rawCx, radius + 28, Math.max(radius + 28, uiVw - radius - 28));
cy = 11;
startDeg = 16; endDeg = 164;
} else if (anchor === 'bottom') {
cx = clamp(rawCx, radius + 28, Math.max(radius + 28, uiVw - radius - 28));
cy = uiVh - 11;
startDeg = -16; endDeg = -164;
} else {
cx = clamp(rawCx, radius + 26, Math.max(radius + 26, uiVw - radius - 26));
cy = clamp(rawCy, radius + 26, Math.max(radius + 26, uiVh - radius - 26));
fullCircle = true;
}
radialCenterX = cx;
radialCenterY = cy;
radialMenuEl.style.transform = `translate3d(${Math.round(cx)}px, ${Math.round(cy)}px, 0)`;
const order = prefs.radialOrder;
const count = order.length;
radialSlotCoords = new Array(count);
for (let i = 0; i < count; i++) {
const deg = fullCircle ? (-90 + (360 * i) / count) : (startDeg + (endDeg - startDeg) * (count > 1 ? i / (count - 1) : 0.5));
const rad = (deg * Math.PI) / 180;
const rx = Math.round(Math.cos(rad) * radius);
const ry = Math.round(Math.sin(rad) * radius);
radialSlotCoords[i] = { x: cx + rx, y: cy + ry, rx, ry };
const id = order[i];
const orb = uiRefs.radialItems[id];
if (!orb) continue;
if (isDraggingRadialOrb && id === draggingRadialId) continue;
orb.style.setProperty('--rx', `${rx}px`);
orb.style.setProperty('--ry', `${ry}px`);
orb.style.transitionDelay = instant || isDraggingRadialOrb ? '0ms' : `${i * 16}ms`;
}
}
function setupRadialOrbDragging() {
let drag = null;
radialMenuEl.addEventListener('contextmenu', (e) => {
e.preventDefault();
e.stopPropagation();
});
function moveDraggedOrb(clientX, clientY) {
if (!drag || !drag.active) return;
const p = clientToUi(clientX, clientY);
const rx = Math.round(p.x - radialCenterX);
const ry = Math.round(p.y - radialCenterY);
drag.el.style.transform = `translate3d(${rx}px, ${ry}px, 0) scale(1.18)`;
let bestIdx = prefs.radialOrder.indexOf(drag.id);
let bestDistSq = Infinity;
for (let i = 0; i < radialSlotCoords.length; i++) {
const s = radialSlotCoords[i];
const dx = p.x - s.x;
const dy = p.y - s.y;
const dSq = dx * dx + dy * dy;
if (dSq < bestDistSq) {
bestDistSq = dSq;
bestIdx = i;
}
}
const curIdx = prefs.radialOrder.indexOf(drag.id);
if (bestIdx >= 0 && curIdx >= 0 && bestIdx !== curIdx) {
prefs.radialOrder.splice(curIdx, 1);
prefs.radialOrder.splice(bestIdx, 0, drag.id);
positionRadialMenu(true);
}
}
function beginRadialDrag() {
if (!drag || drag.active) return;
if (drag.timer) {
clearTimeout(drag.timer);
drag.timer = null;
}
drag.active = true;
isDraggingRadialOrb = true;
draggingRadialId = drag.id;
cancelRadialCloseTimer();
if (activePopover === 'color') closePopover();
triggerHaptic(14);
radialMenuEl.classList.add('is-arranging');
drag.el.classList.add('radial-dragging');
try {
if (radialMenuEl.setPointerCapture) radialMenuEl.setPointerCapture(drag.pointerId);
} catch (_) {}
moveDraggedOrb(drag.lastX, drag.lastY);
}
function endRadialDrag(commit) {
if (!drag) return;
if (drag.timer) {
clearTimeout(drag.timer);
drag.timer = null;
}
const wasActive = drag.active;
const pid = drag.pointerId;
const el = drag.el;
drag = null;
if (wasActive) {
isDraggingRadialOrb = false;
draggingRadialId = null;
suppressRadialClickUntil = performance.now() + 360;
el.classList.remove('radial-dragging');
el.style.transform = '';
radialMenuEl.classList.remove('is-arranging');
try {
if (
radialMenuEl.releasePointerCapture &&
(!radialMenuEl.hasPointerCapture || radialMenuEl.hasPointerCapture(pid))
) {
radialMenuEl.releasePointerCapture(pid);
}
} catch (_) {}
positionRadialMenu(true);
if (commit) savePrefs();
}
}
radialMenuEl.addEventListener('pointerdown', (e) => {
if (e.pointerType === 'mouse' && e.button !== 0) return;
const orbEl = e.target && typeof e.target.closest === 'function' ? e.target.closest('[data-radial-id]') : null;
if (!orbEl) return;
if (drag) endRadialDrag(false);
cancelRadialCloseTimer();
drag = {
id: orbEl.dataset.radialId,
el: orbEl,
pointerId: e.pointerId,
startX: e.clientX,
startY: e.clientY,
lastX: e.clientX,
lastY: e.clientY,
active: false,
timer: setTimeout(beginRadialDrag, clampInt(prefs.dragHoldMs, 150, 700)),
};
}, true);
window.addEventListener('pointermove', (e) => {
if (!drag || e.pointerId !== drag.pointerId) return;
drag.lastX = e.clientX;
drag.lastY = e.clientY;
if (!drag.active) {
const dist = Math.hypot(e.clientX - drag.startX, e.clientY - drag.startY);
if (dist > 8) {
endRadialDrag(false);
}
return;
}
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
moveDraggedOrb(e.clientX, e.clientY);
}, { capture: true, passive: false });
const onRadialDragFinish = (e) => {
if (!drag || e.pointerId !== drag.pointerId) return;
if (drag.active) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
endRadialDrag(true);
};
window.addEventListener('pointerup', onRadialDragFinish, { capture: true, passive: false });
window.addEventListener('pointercancel', onRadialDragFinish, { capture: true, passive: false });
radialMenuEl.addEventListener('lostpointercapture', (e) => {
if (e.target !== radialMenuEl) return;
if (drag && drag.active && e.pointerId === drag.pointerId) {
endRadialDrag(true);
}
});
}
function applyAnchorClasses(el, anchor) {
el.classList.toggle('left', anchor === 'left');
el.classList.toggle('right', anchor === 'right');
el.classList.toggle('top', anchor === 'top');
el.classList.toggle('bottom', anchor === 'bottom');
el.classList.toggle('float', anchor === 'float');
}
function updateEdgeTabVisual() {
if (!edgeTabEl) return;
const anchor = getCollapsedAnchor();
const pinned = radialOpen && radialPinnedByTouch;
applyAnchorClasses(edgeTabEl, anchor);
edgeTabEl.classList.toggle('radial-active', radialOpen && !radialPinnedByTouch);
edgeTabEl.classList.toggle('radial-pinned', pinned);
const nextIcon = pinned ? 'closeX' : 'expandTab';
if (currentEdgeTabIcon !== nextIcon) {
currentEdgeTabIcon = nextIcon;
edgeTabEl.replaceChildren(createSvgIcon(ICONS[nextIcon]));
}
if (edgeExpandEl) {
const showExpand = !!prefs.allCollapsed && radialOpen && radialPinnedByTouch;
edgeExpandEl.classList.toggle('hidden', !showExpand);
applyAnchorClasses(edgeExpandEl, anchor);
}
}
function expandToolbarFromEdgeTab() {
closePopover();
closeRadialMenu();
prefs.allCollapsed = false;
updateCollapseStates();
savePrefs();
resetAutoCollapseTimer();
}
function openRadialMenu(pinByTouch) {
if (!prefs.allCollapsed || !radialMenuEl || !edgeTabEl) return;
cancelRadialCloseTimer();
if (pinByTouch === true) {
radialPinnedByTouch = true;
}
updateQuickColorDots();
updateHistoryButtons();
positionRadialMenu(false);
if (!radialOpen) {
radialOpen = true;
radialMenuEl.classList.add('open');
}
updateEdgeTabVisual();
if (!radialPinnedByTouch) {
keepRadialAliveOnHover();
}
}
function closeRadialMenu() {
cancelRadialCloseTimer();
const wasOpen = radialOpen || radialPinnedByTouch;
radialOpen = false;
radialPinnedByTouch = false;
if (!wasOpen) return;
if (radialMenuEl) radialMenuEl.classList.remove('open');
if (prefs.allCollapsed && activePopover === 'color') {
closePopover();
}
updateEdgeTabVisual();
}
function updateHistoryButtons() {
if (!uiRefs.undoBtn || !uiRefs.redoBtn) return;
const undoEmpty = undoStack.length === 0;
const redoEmpty = redoStack.length === 0;
const pageEmpty = strokes.length === 0 && !isCanvasExpanded();
uiRefs.undoBtn.classList.toggle('is-disabled', undoEmpty);
uiRefs.undoBtn.setAttribute('aria-disabled', String(undoEmpty));
uiRefs.redoBtn.classList.toggle('is-disabled', redoEmpty);
uiRefs.redoBtn.setAttribute('aria-disabled', String(redoEmpty));
uiRefs.redoBtn.classList.toggle('if-hidden', redoEmpty && !arrangeMode);
if (uiRefs.clearAllBtn) {
uiRefs.clearAllBtn.classList.toggle('is-disabled', pageEmpty);
uiRefs.clearAllBtn.setAttribute('aria-disabled', String(pageEmpty));
}
if (uiRefs.radialClearOrb) {
uiRefs.radialClearOrb.classList.toggle('is-disabled', pageEmpty);
}
}
function updateCollapseStates() {
if (!pillEl || !edgeTabEl) return;
const forceShowLower = arrangeMode || isDraggingIcon;
const horiz = prefs.toolbarOrientation === 'horizontal';
pillEl.classList.toggle('horizontal', horiz);
uiRefs.lowerSection.classList.toggle('collapsed', !!prefs.lowerCollapsed && !forceShowLower);
uiRefs.collapseArrowBtn.classList.toggle('collapsed', !!prefs.lowerCollapsed && !forceShowLower);
pillEl.classList.toggle('hidden', !!prefs.allCollapsed);
edgeTabEl.classList.toggle('hidden', !prefs.allCollapsed);
if (prefs.allCollapsed) {
cancelAutoCollapseTimer();
updateEdgeTabVisual();
} else {
closeRadialMenu();
}
applyDockPosition();
}
function updatePowerButtonState() {
if (!uiRefs.powerBtn || !pillEl) return;
uiRefs.powerBtn.classList.toggle('power-on', prefs.enabled);
uiRefs.powerBtn.classList.toggle('power-off', !prefs.enabled);
pillEl.classList.toggle('paused', !prefs.enabled);
}
function applyDockPosition() {
if (!pillEl || !edgeTabEl) return;
const horiz = prefs.toolbarOrientation === 'horizontal';
const pillW = pillEl.offsetWidth || (horiz ? 360 : 46);
const pillH = pillEl.offsetHeight || (horiz ? 46 : 360);
const pad = 6;
const maxPillX = Math.max(pad, uiVw - pillW - pad);
const maxPillY = Math.max(pad, uiVh - pillH - pad);
const pillLeft = clamp(Math.round(pad + prefs.toolbarXRatio * Math.max(0, maxPillX - pad)), pad, maxPillX);
const pillTop = clamp(Math.round(pad + prefs.toolbarYRatio * Math.max(0, maxPillY - pad)), pad, maxPillY);
pillEl.style.left = `${pillLeft}px`;
pillEl.style.top = `${pillTop}px`;
pillEl.style.right = 'auto';
pillEl.style.bottom = 'auto';
const anchor = getCollapsedAnchor();
applyAnchorClasses(edgeTabEl, anchor);
const tabW = anchor === 'top' || anchor === 'bottom' ? 54 : anchor === 'float' ? 36 : 22;
const tabH = anchor === 'top' || anchor === 'bottom' ? 22 : anchor === 'float' ? 36 : 54;
let tabLeft, tabTop;
if (anchor === 'left') {
tabLeft = 0;
tabTop = clamp(Math.round(prefs.toolbarYRatio * Math.max(0, uiVh - tabH)), 8, Math.max(8, uiVh - tabH - 8));
} else if (anchor === 'right') {
tabLeft = Math.max(0, uiVw - tabW);
tabTop = clamp(Math.round(prefs.toolbarYRatio * Math.max(0, uiVh - tabH)), 8, Math.max(8, uiVh - tabH - 8));
} else if (anchor === 'top') {
tabLeft = clamp(Math.round(prefs.toolbarXRatio * Math.max(0, uiVw - tabW)), 8, Math.max(8, uiVw - tabW - 8));
tabTop = 0;
} else if (anchor === 'bottom') {
tabLeft = clamp(Math.round(prefs.toolbarXRatio * Math.max(0, uiVw - tabW)), 8, Math.max(8, uiVw - tabW - 8));
tabTop = Math.max(0, uiVh - tabH);
} else {
tabLeft = clamp(Math.round(prefs.toolbarXRatio * Math.max(0, uiVw - tabW)), 8, Math.max(8, uiVw - tabW - 8));
tabTop = clamp(Math.round(prefs.toolbarYRatio * Math.max(0, uiVh - tabH)), 8, Math.max(8, uiVh - tabH - 8));
}
edgeTabEl.style.left = `${tabLeft}px`;
edgeTabEl.style.top = `${tabTop}px`;
edgeTabEl.style.right = 'auto';
edgeTabEl.style.bottom = 'auto';
if (edgeExpandEl) {
applyAnchorClasses(edgeExpandEl, anchor);
let exLeft = tabLeft, exTop = tabTop;
if (anchor === 'left' || anchor === 'right') {
exTop = tabTop + tabH + 6 <= uiVh - 34 ? tabTop + tabH + 6 : Math.max(6, tabTop - 34);
} else if (anchor === 'top' || anchor === 'bottom') {
exLeft = tabLeft + tabW + 6 <= uiVw - 34 ? tabLeft + tabW + 6 : Math.max(6, tabLeft - 34);
} else {
exLeft = tabLeft + 3;
exTop = tabTop + tabH + 6 <= uiVh - 36 ? tabTop + tabH + 6 : Math.max(6, tabTop - 36);
}
edgeExpandEl.style.left = `${clamp(exLeft, 0, Math.max(0, uiVw - 30))}px`;
edgeExpandEl.style.top = `${clamp(exTop, 0, Math.max(0, uiVh - 30))}px`;
edgeExpandEl.style.right = 'auto';
edgeExpandEl.style.bottom = 'auto';
}
}
function clampToolbarPosition() {
applyDockPosition();
if (activePopover) positionPopover();
}
function setupDragGrip(gripEl) {
let dragging = false;
let dragPointerId = null;
let baseLeft = 0, baseTop = 0, offsetX = 0, offsetY = 0, curDx = 0, curDy = 0, dragW = 46, dragH = 320;
gripEl.addEventListener('pointerdown', (e) => {
e.preventDefault();
e.stopPropagation();
closePopover();
cancelAutoCollapseTimer();
dragging = true;
isDraggingPill = true;
dragPointerId = e.pointerId;
const p = clientToUi(e.clientX, e.clientY);
const rect = rectToUi(pillEl.getBoundingClientRect());
dragW = rect.width || (prefs.toolbarOrientation === 'horizontal' ? 320 : 46);
dragH = rect.height || (prefs.toolbarOrientation === 'horizontal' ? 46 : 320);
baseLeft = rect.left;
baseTop = rect.top;
offsetX = p.x - baseLeft;
offsetY = p.y - baseTop;
curDx = 0;
curDy = 0;
pillEl.style.left = `${Math.round(baseLeft)}px`;
pillEl.style.right = 'auto';
pillEl.style.top = `${Math.round(baseTop)}px`;
pillEl.style.willChange = 'transform';
try { gripEl.setPointerCapture(e.pointerId); } catch (_) {}
});
gripEl.addEventListener('pointermove', (e) => {
if (!dragging || e.pointerId !== dragPointerId) return;
e.preventDefault();
const p = clientToUi(e.clientX, e.clientY);
curDx = clamp(p.x - offsetX, 6, Math.max(6, uiVw - dragW - 6)) - baseLeft;
curDy = clamp(p.y - offsetY, 6, Math.max(6, uiVh - dragH - 6)) - baseTop;
pillEl.style.transform = `translate3d(${Math.round(curDx)}px,${Math.round(curDy)}px,0)`;
});
const finishDrag = (e) => {
if (!dragging || e.pointerId !== dragPointerId) return;
dragging = false;
isDraggingPill = false;
dragPointerId = null;
pillEl.style.transform = '';
pillEl.style.willChange = '';
const pad = 6;
const maxX = Math.max(1, uiVw - dragW - pad * 2);
const maxY = Math.max(1, uiVh - dragH - pad * 2);
const finalLeft = clamp(baseLeft + curDx, pad, uiVw - dragW - pad);
const finalTop = clamp(baseTop + curDy, pad, uiVh - dragH - pad);
const snapX = finalLeft <= pad + 10 ? 0 : finalLeft >= uiVw - dragW - pad - 10 ? maxX : finalLeft - pad;
const snapY = finalTop <= pad + 10 ? 0 : finalTop >= uiVh - dragH - pad - 10 ? maxY : finalTop - pad;
prefs.toolbarXRatio = clamp(snapX / maxX, 0, 1);
prefs.toolbarYRatio = clamp(snapY / maxY, 0, 1);
updateCollapseStates();
savePrefs();
resetAutoCollapseTimer();
};
gripEl.addEventListener('pointerup', finishDrag);
gripEl.addEventListener('pointercancel', finishDrag);
}
function setupToolbarIconDragging() {
let drag = null;
pillEl.addEventListener('contextmenu', (e) => {
e.preventDefault();
e.stopPropagation();
});
pillEl.addEventListener('click', (e) => {
const itemEl = e.target && typeof e.target.closest === 'function' ? e.target.closest('[data-tool-id]') : null;
if (!itemEl) return;
if (arrangeMode || performance.now() < suppressToolbarClickUntil) {
e.preventDefault();
e.stopPropagation();
}
}, true);
function positionGhost(clientX, clientY) {
if (!drag || !drag.ghost) return;
const p = clientToUi(clientX, clientY);
if (drag.horiz) {
const deltaY = clamp(p.y - drag.startUiY, -14, 14);
const gx = clamp(p.x - drag.offsetX, 4, Math.max(4, uiVw - drag.itemW - 4));
const gy = drag.baseTop + deltaY;
drag.ghost.style.transform = `translate3d(${gx}px, ${gy}px, 0) scale(1.12)`;
} else {
const deltaX = clamp(p.x - drag.startUiX, -14, 14);
const gx = drag.baseLeft + deltaX;
const gy = clamp(p.y - drag.offsetY, 4, Math.max(4, uiVh - drag.itemH - 4));
drag.ghost.style.transform = `translate3d(${gx}px, ${gy}px, 0) scale(1.12)`;
}
}
function updateDropSlot(clientX, clientY) {
if (!drag || !drag.active) return;
const divRect = uiRefs.dividerEl.getBoundingClientRect();
const arrowRect = uiRefs.collapseArrowBtn.getBoundingClientRect();
const targetContainer = drag.horiz
? (clientX < (divRect.left + arrowRect.right) * 0.5 ? uiRefs.upperSection : uiRefs.lowerSection)
: (clientY < (divRect.top + arrowRect.bottom) * 0.5 ? uiRefs.upperSection : uiRefs.lowerSection);
let beforeNode = null;
const children = targetContainer.children;
for (let i = 0; i < children.length; i++) {
const child = children[i];
if (child === drag.el) continue;
if (child.classList.contains('if-hidden')) continue;
const r = child.getBoundingClientRect();
if (drag.horiz) {
if (r.width < 1) continue;
if (clientX < r.left + r.width * 0.5) { beforeNode = child; break; }
} else {
if (r.height < 1) continue;
if (clientY < r.top + r.height * 0.5) { beforeNode = child; break; }
}
}
if (drag.el.parentNode !== targetContainer || drag.el.nextSibling !== beforeNode) {
if (beforeNode) targetContainer.insertBefore(drag.el, beforeNode);
else targetContainer.appendChild(drag.el);
}
}
function beginIconDrag() {
if (!drag || drag.active) return;
if (drag.timer) {
clearTimeout(drag.timer);
drag.timer = null;
}
drag.active = true;
drag.horiz = prefs.toolbarOrientation === 'horizontal';
isDraggingIcon = true;
cancelAutoCollapseTimer();
closePopover();
triggerHaptic(14);
pillEl.classList.add('is-dragging');
updateCollapseStates();
const pillRect = rectToUi(pillEl.getBoundingClientRect());
const rect = rectToUi(drag.el.getBoundingClientRect());
const p = clientToUi(drag.lastX, drag.lastY);
drag.startUiX = p.x;
drag.startUiY = p.y;
drag.itemW = rect.width || 36;
drag.itemH = rect.height || 36;
drag.baseLeft = pillRect.left + (pillRect.width - drag.itemW) * 0.5;
drag.baseTop = pillRect.top + (pillRect.height - drag.itemH) * 0.5;
drag.offsetX = clamp(p.x - rect.left, 6, Math.max(6, drag.itemW - 6));
drag.offsetY = clamp(p.y - rect.top, 6, Math.max(6, drag.itemH - 6));
const ghost = drag.el.cloneNode(true);
ghost.removeAttribute('data-tool-id');
ghost.classList.add('drag-ghost');
ghost.style.width = `${drag.itemW}px`;
ghost.style.height = `${drag.itemH}px`;
drag.ghost = ghost;
(uiViewportEl || uiShadow).appendChild(ghost);
drag.el.classList.add('drag-slot');
try {
if (pillEl.setPointerCapture) pillEl.setPointerCapture(drag.pointerId);
} catch (_) {}
positionGhost(drag.lastX, drag.lastY);
updateDropSlot(drag.lastX, drag.lastY);
}
function endIconDrag(commit) {
if (!drag) return;
if (drag.timer) {
clearTimeout(drag.timer);
drag.timer = null;
}
const wasActive = drag.active;
const pid = drag.pointerId;
const el = drag.el;
const ghost = drag.ghost;
drag = null;
if (wasActive) {
if (ghost && ghost.parentNode) ghost.parentNode.removeChild(ghost);
el.classList.remove('drag-slot');
pillEl.classList.remove('is-dragging');
isDraggingIcon = false;
suppressToolbarClickUntil = performance.now() + 360;
try {
if (pillEl.releasePointerCapture && (!pillEl.hasPointerCapture || pillEl.hasPointerCapture(pid))) {
pillEl.releasePointerCapture(pid);
}
} catch (_) {}
if (commit) {
syncOrderFromDOM();
}
updateCollapseStates();
resetAutoCollapseTimer();
}
}
pillEl.addEventListener('pointerdown', (e) => {
if (e.pointerType === 'mouse' && e.button !== 0) return;
const itemEl = e.target && typeof e.target.closest === 'function' ? e.target.closest('[data-tool-id]') : null;
if (!itemEl) return;
if (drag) endIconDrag(false);
drag = {
id: itemEl.dataset.toolId,
el: itemEl,
pointerId: e.pointerId,
startX: e.clientX,
startY: e.clientY,
lastX: e.clientX,
lastY: e.clientY,
startUiX: 0,
startUiY: 0,
itemW: 36,
itemH: 36,
baseLeft: 0,
baseTop: 0,
offsetX: 18,
offsetY: 18,
horiz: false,
active: false,
ghost: null,
timer: null,
};
if (arrangeMode) {
if (e.cancelable) e.preventDefault();
e.stopPropagation();
beginIconDrag();
} else {
drag.timer = setTimeout(beginIconDrag, clampInt(prefs.dragHoldMs, 150, 700));
}
}, true);
window.addEventListener('pointermove', (e) => {
if (!drag || e.pointerId !== drag.pointerId) return;
drag.lastX = e.clientX;
drag.lastY = e.clientY;
if (!drag.active) {
const dist = Math.hypot(e.clientX - drag.startX, e.clientY - drag.startY);
if (dist > 8) {
endIconDrag(false);
}
return;
}
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
positionGhost(e.clientX, e.clientY);
updateDropSlot(e.clientX, e.clientY);
}, { capture: true, passive: false });
const onDragFinish = (e) => {
if (!drag || e.pointerId !== drag.pointerId) return;
if (drag.active) {
if (e.cancelable) e.preventDefault();
e.stopImmediatePropagation();
e.stopPropagation();
}
endIconDrag(true);
};
window.addEventListener('pointerup', onDragFinish, { capture: true, passive: false });
window.addEventListener('pointercancel', onDragFinish, { capture: true, passive: false });
pillEl.addEventListener('lostpointercapture', (e) => {
if (e.target !== pillEl) return;
if (drag && drag.active && e.pointerId === drag.pointerId) {
endIconDrag(true);
}
});
}
function togglePopover(kind) {
if (activePopover === kind) {
closePopover();
return;
}
cancelAutoCollapseTimer();
activePopover = kind;
if (uiRefs.collapseAllBtn) {
uiRefs.collapseAllBtn.classList.toggle('active', kind === 'collapse');
}
renderPopoverContent(kind);
popoverEl.classList.remove('hidden');
positionPopover();
}
function closePopover() {
const wasOpen = activePopover !== null;
activePopover = null;
if (uiRefs.collapseAllBtn) {
uiRefs.collapseAllBtn.classList.remove('active');
}
if (popoverEl) {
popoverEl.classList.add('hidden');
}
if (wasOpen) {
resetAutoCollapseTimer();
}
}
function positionPopover() {
if (!popoverEl || !pillEl || popoverEl.classList.contains('hidden')) return;
const popW = popoverEl.offsetWidth || 248;
const popH = popoverEl.offsetHeight || 260;
const vw = uiVw;
const vh = uiVh;
let left;
let top;
if (prefs.allCollapsed && edgeTabEl) {
const tabRect = rectToUi(edgeTabEl.getBoundingClientRect());
const cx = radialOpen ? radialCenterX : (tabRect.width > 0 ? tabRect.left + tabRect.width * 0.5 : prefs.toolbarXRatio * vw);
const cy = radialOpen ? radialCenterY : (tabRect.height > 0 ? tabRect.top + tabRect.height * 0.5 : prefs.toolbarYRatio * vh);
const gap = radialOpen ? clampInt(prefs.radialRadiusPx, 64, 120) + 32 : 26;
if (cx > vw * 0.5) {
left = cx - gap - popW;
} else {
left = cx + gap;
}
top = cy - popH * 0.5;
} else {
const pillRect = rectToUi(pillEl.getBoundingClientRect());
if (prefs.toolbarOrientation === 'horizontal') {
left = pillRect.left + (pillRect.width - popW) * 0.5;
const spaceBelow = vh - pillRect.bottom - 10;
const spaceAbove = pillRect.top - 10;
top = (spaceBelow >= popH || spaceBelow >= spaceAbove) ? (pillRect.bottom + 10) : (pillRect.top - popH - 10);
} else {
const spaceLeft = pillRect.left - 10;
const spaceRight = vw - pillRect.right - 10;
left = (spaceLeft >= popW || spaceLeft >= spaceRight) ? (pillRect.left - popW - 10) : (pillRect.right + 10);
top = pillRect.top;
}
}
left = clamp(left, 8, Math.max(8, vw - popW - 8));
top = clamp(top, 8, Math.max(8, vh - popH - 8));
popoverEl.style.left = `${Math.round(left)}px`;
popoverEl.style.top = `${Math.round(top)}px`;
}
function renderPopoverContent(kind) {
popoverEl.replaceChildren();
if (kind === 'pen') buildPenPopover(popoverEl);
else if (kind === 'highlighter') buildHighlighterPopover(popoverEl);
else if (kind === 'eraser') buildEraserPopover(popoverEl);
else if (kind === 'color') buildColorPopover(popoverEl);
else if (kind === 'settings') buildSettingsPopover(popoverEl);
else if (kind === 'collapse') buildCollapsePopover(popoverEl);
requestAnimationFrame(positionPopover);
}
function makeToggleRow(label, sub, isOn, onChange) {
const row = document.createElement('div');
row.className = 'toggle-row';
const text = document.createElement('div');
const lbl = document.createElement('div');
lbl.className = 'toggle-label';
lbl.textContent = label;
text.appendChild(lbl);
if (sub) {
const s = document.createElement('div');
s.className = 'toggle-sub';
s.textContent = sub;
text.appendChild(s);
}
const sw = document.createElement('button');
sw.type = 'button';
sw.className = 'switch' + (isOn ? ' on' : '');
sw.addEventListener('click', () => {
const next = !sw.classList.contains('on');
sw.classList.toggle('on', next);
onChange(next);
});
row.appendChild(text);
row.appendChild(sw);
return row;
}
function makeSliderField(label, value, min, max, step, unit, onInput) {
const field = document.createElement('div');
field.className = 'field';
const head = document.createElement('div');
head.className = 'field-head';
const lbl = document.createElement('span');
lbl.textContent = label;
const valEl = document.createElement('span');
valEl.className = 'field-val';
const formatVal = (v) => (Number.isInteger(step) ? `${Math.round(v)}${unit}` : `${Number(v).toFixed(1)}${unit}`);
valEl.textContent = formatVal(value);
head.appendChild(lbl);
head.appendChild(valEl);
const range = document.createElement('input');
range.type = 'range';
range.className = 'if-range';
range.min = String(min);
range.max = String(max);
range.step = String(step);
range.value = String(value);
range.addEventListener('input', () => {
const num = parseFloat(range.value);
valEl.textContent = formatVal(num);
onInput(num);
});
field.appendChild(head);
field.appendChild(range);
return { field, range, valEl, formatVal };
}
function buildPenPopover(root) {
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = 'Pens';
root.appendChild(title);
const grid = document.createElement('div');
grid.className = 'pen-grid';
const penCards = [];
const previewWrap = document.createElement('div');
previewWrap.className = 'pen-preview-box';
const previewCanvas = document.createElement('canvas');
previewCanvas.className = 'pen-preview-canvas';
previewWrap.appendChild(previewCanvas);
const descEl = document.createElement('div');
descEl.className = 'pen-desc';
function renderPenPreview() {
const slot = getActiveColorSlot('pen');
const { r, g, b } = hexToRgb(slot.hex);
const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
previewWrap.classList.toggle('dark-bg', lum > 0.72);
const cssW = 224;
const cssH = 46;
const dpr = Math.min(window.devicePixelRatio || 1, 2);
if (previewCanvas.width !== Math.round(cssW * dpr) || previewCanvas.height !== Math.round(cssH * dpr)) {
previewCanvas.width = Math.round(cssW * dpr);
previewCanvas.height = Math.round(cssH * dpr);
}
const ctx = previewCanvas.getContext('2d');
ctx.save();
ctx.setTransform(1, 0, 0, 1, 0, 0);
ctx.clearRect(0, 0, previewCanvas.width, previewCanvas.height);
ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
const style = prefs.penStyle;
const meta = {
tool: 'pen',
style,
size: prefs.penSize,
color: slot.hex,
opacity: clamp(slot.alpha, 0, 1),
nibAngle: style === 'calligraphy' ? (prefs.calligraphyAngle * Math.PI) / 180 : undefined,
grain: style === 'pencil' ? prefs.pencilGrain : undefined,
pts: [],
};
const steps = 48;
let distAcc = 0;
let prevX = 16;
let prevY = 25;
for (let i = 0; i <= steps; i++) {
const t = i / steps;
const x = 16 + t * (cssW - 32);
const y = 24 + Math.sin(t * Math.PI * 2.15) * 11.5;
const dx = i === 0 ? 1 : x - prevX;
const dy = i === 0 ? 0 : y - prevY;
const d = i === 0 ? 0 : Math.hypot(dx, dy);
distAcc += d;
const rawP = 0.04 + Math.sin(t * Math.PI) * 0.52;
const normP = normalizeRawPressure(rawP);
const simTilt = style === 'pencil' && prefs.pencilTiltShading && t > 0.55 ? (t - 0.55) * 95 : 0;
const rad = computeStrokeRadius(meta, normP, 0.35, dx, dy, simTilt, 0, distAcc);
meta.pts.push({ x, y, r: Math.min(rad, 11.5) });
prevX = x;
prevY = y;
}
applyExitTaper(meta);
renderFullStroke(ctx, meta, 0, 0);
ctx.restore();
}
const penExtrasWrap = document.createElement('div');
const pressureSectionWrap = document.createElement('div');
function rebuildPenStyleControls() {
const def = PEN_STYLE_DEFS.find((p) => p.id === prefs.penStyle) || PEN_STYLE_DEFS[0];
descEl.textContent = def.desc;
penCards.forEach(({ btn, id }) => btn.classList.toggle('active', id === prefs.penStyle));
penExtrasWrap.replaceChildren();
if (prefs.penStyle === 'calligraphy') {
const anglePresets = [-45, -35, 0, 35];
const aRow = document.createElement('div');
aRow.className = 'presets';
const aBtns = [];
const syncAngleHighlight = () => {
aBtns.forEach(({ btn, val }) => btn.classList.toggle('active', prefs.calligraphyAngle === val));
};
const aSlider = makeSliderField('Nib Angle', prefs.calligraphyAngle, -75, 75, 1, '°', (v) => {
prefs.calligraphyAngle = Math.round(v);
syncAngleHighlight();
renderPenPreview();
savePrefs();
});
anglePresets.forEach((val) => {
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'preset-btn';
btn.textContent = `${val}°`;
btn.addEventListener('click', () => {
prefs.calligraphyAngle = val;
aSlider.range.value = String(val);
aSlider.valEl.textContent = `${val}°`;
syncAngleHighlight();
renderPenPreview();
savePrefs();
});
aBtns.push({ btn, val });
aRow.appendChild(btn);
});
syncAngleHighlight();
penExtrasWrap.appendChild(aSlider.field);
penExtrasWrap.appendChild(aRow);
} else if (prefs.penStyle === 'pencil') {
penExtrasWrap.appendChild(
makeToggleRow('Tilt Shading', 'Tilted S Pen widens into soft shading edge', prefs.pencilTiltShading, (v) => {
prefs.pencilTiltShading = v;
renderPenPreview();
savePrefs();
})
);
const grainSlider = makeSliderField('Graphite Grain', prefs.pencilGrain, 20, 100, 5, '%', (v) => {
prefs.pencilGrain = Math.round(v);
renderPenPreview();
savePrefs();
});
penExtrasWrap.appendChild(grainSlider.field);
}
pressureSectionWrap.style.display = prefs.penStyle === 'monoline' ? 'none' : '';
renderPenPreview();
requestAnimationFrame(positionPopover);
}
PEN_STYLE_DEFS.forEach((def) => {
const card = document.createElement('button');
card.type = 'button';
card.className = 'pen-card' + (prefs.penStyle === def.id ? ' active' : '');
card.title = def.desc;
card.appendChild(createSvgIcon(ICONS[def.id] || ICONS.fountain));
const lbl = document.createElement('span');
lbl.className = 'pen-card-lbl';
lbl.textContent = def.label;
card.appendChild(lbl);
card.addEventListener('click', () => {
prefs.penStyle = def.id;
updateToolButtonStates(prefs.activeTool);
rebuildPenStyleControls();
savePrefs();
});
penCards.push({ btn: card, id: def.id });
grid.appendChild(card);
});
root.appendChild(grid);
root.appendChild(previewWrap);
root.appendChild(descEl);
const sizeSlider = makeSliderField('Thickness', prefs.penSize, 0.6, 20.0, 0.2, ' px', (v) => {
prefs.penSize = v;
updatePresetHighlight();
updateSizeIndicator();
renderPenPreview();
savePrefs();
});
const presets = [1.8, 3.2, 5.2, 8.0];
const presetRow = document.createElement('div');
presetRow.className = 'presets';
const presetBtns = [];
const updatePresetHighlight = () => {
presetBtns.forEach(({ btn, val }) => {
btn.classList.toggle('active', Math.abs(prefs.penSize - val) < 0.25);
});
};
presets.forEach((val) => {
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'preset-btn';
const dot = document.createElement('span');
const d = Math.round(3 + val * 1.1);
dot.style.width = `${d}px`; dot.style.height = `${d}px`; dot.style.borderRadius = '50%'; dot.style.background = '#F3F4F6'; dot.style.display = 'block';
btn.appendChild(dot);
btn.addEventListener('click', () => {
prefs.penSize = val;
sizeSlider.range.value = String(val);
sizeSlider.valEl.textContent = sizeSlider.formatVal(val);
updatePresetHighlight();
updateSizeIndicator();
renderPenPreview();
savePrefs();
});
presetBtns.push({ btn, val });
presetRow.appendChild(btn);
});
updatePresetHighlight();
root.appendChild(presetRow);
root.appendChild(sizeSlider.field);
root.appendChild(penExtrasWrap);
pressureSectionWrap.appendChild(
makeToggleRow('Pressure Sensitivity', null, prefs.pressureEnabled, (v) => {
prefs.pressureEnabled = v;
renderPenPreview();
savePrefs();
})
);
const maxPSlider = makeSliderField('Max Pressure Size', prefs.maxPressureSize, 3.0, 32.0, 0.5, ' px', (v) => {
prefs.maxPressureSize = v;
renderPenPreview();
savePrefs();
});
pressureSectionWrap.appendChild(maxPSlider.field);
const pSlider = makeSliderField('Pressure Response', prefs.pressureSensitivity, 0, 100, 5, '%', (v) => {
prefs.pressureSensitivity = v;
renderPenPreview();
savePrefs();
});
pressureSectionWrap.appendChild(pSlider.field);
const gSlider = makeSliderField('Size Growth', prefs.pressureGrowth, 0, 100, 5, '%', (v) => {
prefs.pressureGrowth = v;
renderPenPreview();
savePrefs();
});
pressureSectionWrap.appendChild(gSlider.field);
root.appendChild(pressureSectionWrap);
const sSlider = makeSliderField('Smoothing', prefs.smoothing, 0, 50, 1, '%', (v) => {
prefs.smoothing = v;
savePrefs();
});
root.appendChild(sSlider.field);
root.appendChild(
makeToggleRow('Zoom-Adaptive Size', 'Keep pen & highlighter size consistent when zoomed in/out', prefs.zoomAdaptiveSize, (v) => {
prefs.zoomAdaptiveSize = v;
savePrefs();
})
);
rebuildPenStyleControls();
}
function buildHighlighterPopover(root) {
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = 'Highlighter';
root.appendChild(title);
const sizeSlider = makeSliderField('Width', prefs.highlighterSize, 8, 64, 1, ' px', (v) => {
prefs.highlighterSize = v;
updatePresetHighlight();
updateSizeIndicator();
savePrefs();
});
const presets = [14, 22, 32, 48];
const presetRow = document.createElement('div');
presetRow.className = 'presets';
const presetBtns = [];
const updatePresetHighlight = () => {
presetBtns.forEach(({ btn, val }) => {
btn.classList.toggle('active', Math.abs(prefs.highlighterSize - val) <= 1);
});
};
presets.forEach((val) => {
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'preset-btn';
btn.textContent = `${val}`;
btn.addEventListener('click', () => {
prefs.highlighterSize = val;
sizeSlider.range.value = String(val);
sizeSlider.valEl.textContent = sizeSlider.formatVal(val);
updatePresetHighlight();
updateSizeIndicator();
savePrefs();
});
presetBtns.push({ btn, val });
presetRow.appendChild(btn);
});
updatePresetHighlight();
root.appendChild(presetRow);
root.appendChild(sizeSlider.field);
const opSlider = makeSliderField('Layer Opacity', prefs.highlighterOpacity, 10, 85, 1, '%', (v) => {
prefs.highlighterOpacity = Math.round(v);
applyVisualPrefs();
savePrefs();
});
root.appendChild(opSlider.field);
}
function buildEraserPopover(root) {
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = 'Eraser';
root.appendChild(title);
const seg = document.createElement('div');
seg.className = 'seg';
const stBtn = document.createElement('button');
stBtn.type = 'button';
stBtn.textContent = 'Stroke';
stBtn.className = prefs.eraserMode === 'stroke' ? 'active' : '';
const paBtn = document.createElement('button');
paBtn.type = 'button';
paBtn.textContent = 'Partial';
paBtn.className = prefs.eraserMode === 'partial' ? 'active' : '';
stBtn.addEventListener('click', () => {
prefs.eraserMode = 'stroke';
stBtn.classList.add('active');
paBtn.classList.remove('active');
savePrefs();
});
paBtn.addEventListener('click', () => {
prefs.eraserMode = 'partial';
paBtn.classList.add('active');
stBtn.classList.remove('active');
savePrefs();
});
seg.appendChild(stBtn);
seg.appendChild(paBtn);
root.appendChild(seg);
const eSlider = makeSliderField('Eraser Size', prefs.eraserSize, 6, 80, 1, ' px', (v) => {
prefs.eraserSize = v;
updateSizeIndicator();
if (eraserRingVisible) {
updateEraserRing(eraserRingClientX, eraserRingClientY);
}
savePrefs();
});
root.appendChild(eSlider.field);
const hSlider = makeSliderField('Hold-to-Erase Delay', prefs.holdToEraseMs, 250, 1500, 50, ' ms', (v) => {
prefs.holdToEraseMs = v;
savePrefs();
});
root.appendChild(hSlider.field);
const tSlider = makeSliderField('Hold Stability Radius', prefs.holdTremorPx, 3.0, 20.0, 0.5, ' px', (v) => {
prefs.holdTremorPx = v;
savePrefs();
});
root.appendChild(tSlider.field);
const scribSep = document.createElement('div');
scribSep.className = 'pop-section-sep';
scribSep.appendChild(
makeToggleRow('Scribble-to-Erase', 'Scratch back-and-forth over ink to erase', prefs.scribbleToEraseEnabled, (v) => {
prefs.scribbleToEraseEnabled = v;
scribSensWrap.style.display = v ? '' : 'none';
savePrefs();
requestAnimationFrame(positionPopover);
})
);
const scribSensWrap = document.createElement('div');
scribSensWrap.style.marginTop = '6px';
scribSensWrap.style.display = prefs.scribbleToEraseEnabled ? '' : 'none';
const scribModeHead = document.createElement('div');
scribModeHead.className = 'field-head';
const scribModeLbl = document.createElement('span');
scribModeLbl.textContent = 'Scribble Erase Mode';
scribModeHead.appendChild(scribModeLbl);
scribSensWrap.appendChild(scribModeHead);
const scribModeSeg = document.createElement('div');
scribModeSeg.className = 'seg';
scribModeSeg.style.marginBottom = '8px';
const smStBtn = document.createElement('button');
smStBtn.type = 'button';
smStBtn.textContent = 'Stroke';
smStBtn.className = prefs.scribbleEraseMode !== 'partial' ? 'active' : '';
const smPaBtn = document.createElement('button');
smPaBtn.type = 'button';
smPaBtn.textContent = 'Partial';
smPaBtn.className = prefs.scribbleEraseMode === 'partial' ? 'active' : '';
smStBtn.addEventListener('click', () => {
prefs.scribbleEraseMode = 'stroke';
smStBtn.classList.add('active');
smPaBtn.classList.remove('active');
savePrefs();
});
smPaBtn.addEventListener('click', () => {
prefs.scribbleEraseMode = 'partial';
smPaBtn.classList.add('active');
smStBtn.classList.remove('active');
savePrefs();
});
scribModeSeg.appendChild(smStBtn);
scribModeSeg.appendChild(smPaBtn);
scribSensWrap.appendChild(scribModeSeg);
const scribHead = document.createElement('div');
scribHead.className = 'field-head';
const scribLbl = document.createElement('span');
scribLbl.textContent = 'Scribble Sensitivity';
scribHead.appendChild(scribLbl);
scribSensWrap.appendChild(scribHead);
const scribSeg = document.createElement('div');
scribSeg.className = 'seg';
scribSeg.style.marginBottom = '4px';
const scribOpts = [
{ v: 2, label: 'Quick' },
{ v: 3, label: 'Balanced' },
{ v: 4, label: 'Strict' },
];
const scribBtns = [];
scribOpts.forEach((opt) => {
const b = document.createElement('button');
b.type = 'button';
b.textContent = opt.label;
b.className = prefs.scribbleMinReversals === opt.v ? 'active' : '';
b.addEventListener('click', () => {
prefs.scribbleMinReversals = opt.v;
scribBtns.forEach(({ btn, v }) => btn.classList.toggle('active', prefs.scribbleMinReversals === v));
savePrefs();
});
scribBtns.push({ btn: b, v: opt.v });
scribSeg.appendChild(b);
});
scribSensWrap.appendChild(scribSeg);
scribSep.appendChild(scribSensWrap);
root.appendChild(scribSep);
const clearBtn = document.createElement('button');
clearBtn.type = 'button';
clearBtn.className = 'danger-btn';
clearBtn.textContent = 'Clear All on Page';
clearBtn.addEventListener('click', () => {
clearAllStrokes();
closePopover();
});
root.appendChild(clearBtn);
}
function buildCollapsePopover(root) {
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = 'Auto-Collapse';
root.appendChild(title);
const collapseNowBtn = document.createElement('button');
collapseNowBtn.type = 'button';
collapseNowBtn.className = 'primary-btn';
collapseNowBtn.textContent = 'Collapse Toolbar Now';
collapseNowBtn.addEventListener('click', collapseAllNow);
root.appendChild(collapseNowBtn);
root.appendChild(
makeToggleRow(
'Auto-Collapse When Unused',
'Collapses entire bar to edge tab after idle delay',
prefs.autoCollapseEnabled,
(v) => {
prefs.autoCollapseEnabled = v;
savePrefs();
}
)
);
const presets = [1000, 3000, 5000, 10000];
const presetRow = document.createElement('div');
presetRow.className = 'presets';
presetRow.style.marginTop = '8px';
const presetBtns = [];
const updatePresetHighlight = () => {
presetBtns.forEach(({ btn, val }) => {
btn.classList.toggle('active', prefs.autoCollapseMs === val);
});
};
const sliderMax = 30000;
const msSlider = makeSliderField(
'Idle Delay',
clamp(prefs.autoCollapseMs, 500, sliderMax),
500,
sliderMax,
250,
' ms',
(v) => {
prefs.autoCollapseMs = Math.round(v);
msInput.value = String(prefs.autoCollapseMs);
updatePresetHighlight();
savePrefs();
}
);
msSlider.valEl.textContent = `${prefs.autoCollapseMs} ms`;
presets.forEach((val) => {
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'preset-btn';
btn.textContent = `${val}`;
btn.addEventListener('click', () => {
prefs.autoCollapseMs = val;
msSlider.range.value = String(clamp(val, 500, sliderMax));
msSlider.valEl.textContent = `${val} ms`;
msInput.value = String(val);
updatePresetHighlight();
savePrefs();
});
presetBtns.push({ btn, val });
presetRow.appendChild(btn);
});
const msRow = document.createElement('div');
msRow.className = 'ms-input-row';
const msLbl = document.createElement('span');
msLbl.textContent = 'Exact Time';
const msWrap = document.createElement('div');
msWrap.className = 'ms-input-wrap';
const msInput = document.createElement('input');
msInput.type = 'number';
msInput.className = 'ms-input';
msInput.min = '250';
msInput.max = '60000';
msInput.step = '50';
msInput.value = String(prefs.autoCollapseMs);
const msUnit = document.createElement('span');
msUnit.className = 'ms-unit';
msUnit.textContent = 'ms';
msInput.addEventListener('input', () => {
const parsed = parseInt(msInput.value, 10);
if (!Number.isFinite(parsed) || parsed < 250) return;
const clamped = clampInt(parsed, 250, 60000);
prefs.autoCollapseMs = clamped;
msSlider.range.value = String(clamp(clamped, 500, sliderMax));
msSlider.valEl.textContent = `${clamped} ms`;
updatePresetHighlight();
savePrefs();
});
msInput.addEventListener('blur', () => {
const parsed = parseInt(msInput.value, 10);
const clamped = clampInt(Number.isFinite(parsed) ? parsed : prefs.autoCollapseMs, 250, 60000);
prefs.autoCollapseMs = clamped;
msInput.value = String(clamped);
msSlider.range.value = String(clamp(clamped, 500, sliderMax));
msSlider.valEl.textContent = `${clamped} ms`;
updatePresetHighlight();
savePrefs();
});
msWrap.appendChild(msInput);
msWrap.appendChild(msUnit);
msRow.appendChild(msLbl);
msRow.appendChild(msWrap);
updatePresetHighlight();
root.appendChild(presetRow);
root.appendChild(msSlider.field);
root.appendChild(msRow);
const radSep = document.createElement('div');
radSep.className = 'pop-section-sep';
const radTitle = document.createElement('div');
radTitle.className = 'pop-title';
radTitle.style.marginBottom = '8px';
radTitle.textContent = 'Collapsed Arrow & Popup';
radSep.appendChild(radTitle);
const edgeTransSlider = makeSliderField('Arrow Transparency', prefs.edgeTabTransparency, 0, 100, 5, '%', (v) => {
prefs.edgeTabTransparency = Math.round(v);
applyVisualPrefs();
savePrefs();
});
radSep.appendChild(edgeTransSlider.field);
const previewStrip = document.createElement('div');
previewStrip.className = 'edge-preview-strip';
const previewNote = document.createElement('span');
previewNote.className = 'edge-preview-note';
previewNote.textContent = 'Idle look (brightens on hover/tap)';
const previewTab = document.createElement('span');
previewTab.className = 'edge-preview-tab';
previewTab.appendChild(createSvgIcon(ICONS.expandTab));
previewStrip.appendChild(previewNote);
previewStrip.appendChild(previewTab);
radSep.appendChild(previewStrip);
const hoverHideSlider = makeSliderField('Hover Hide Delay', prefs.radialHoverHideMs, 150, 2500, 50, ' ms', (v) => {
prefs.radialHoverHideMs = Math.round(v);
savePrefs();
});
radSep.appendChild(hoverHideSlider.field);
const radRadiusSlider = makeSliderField('Popup Arc Radius', prefs.radialRadiusPx, 64, 120, 2, ' px', (v) => {
prefs.radialRadiusPx = Math.round(v);
if (radialOpen) positionRadialMenu(true);
savePrefs();
});
radSep.appendChild(radRadiusSlider.field);
root.appendChild(radSep);
}
function resetAllSettingsToDefaults() {
const keepEnabled = prefs.enabled;
const copy = Object.assign({}, DEFAULT_PREFS);
copy.enabled = keepEnabled;
copy.penColors = DEFAULT_PREFS.penColors.map((c) => Object.assign({}, c));
copy.highlighterColors = DEFAULT_PREFS.highlighterColors.map((c) => Object.assign({}, c));
copy.upperOrder = DEFAULT_UPPER_ORDER.slice();
copy.lowerOrder = DEFAULT_LOWER_ORDER.slice();
copy.radialOrder = DEFAULT_RADIAL_ORDER.slice();
Object.assign(prefs, copy);
trimHistoryStacks();
applyVisualPrefs();
applyToolbarOrder();
applyRenderDprChange();
updateToolButtonStates(prefs.activeTool);
updateQuickColorDots();
updateSizeIndicator();
updateCollapseStates();
updatePowerButtonState();
savePrefs();
if (activePopover === 'settings') renderPopoverContent('settings');
}
let settingsAdvancedOpen = false;
function buildSettingsPopover(root) {
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = 'Settings';
root.appendChild(title);
const oriHead = document.createElement('div');
oriHead.className = 'field-head';
const oriLbl = document.createElement('span');
oriLbl.textContent = 'Toolbar Orientation';
oriHead.appendChild(oriLbl);
root.appendChild(oriHead);
const oriSeg = document.createElement('div');
oriSeg.className = 'seg';
const vOriBtn = document.createElement('button');
vOriBtn.type = 'button';
vOriBtn.textContent = 'Vertical';
vOriBtn.className = prefs.toolbarOrientation !== 'horizontal' ? 'active' : '';
const hOriBtn = document.createElement('button');
hOriBtn.type = 'button';
hOriBtn.textContent = 'Horizontal';
hOriBtn.className = prefs.toolbarOrientation === 'horizontal' ? 'active' : '';
const setOrientation = (mode) => {
prefs.toolbarOrientation = mode;
vOriBtn.classList.toggle('active', mode !== 'horizontal');
hOriBtn.classList.toggle('active', mode === 'horizontal');
updateCollapseStates();
if (activePopover) requestAnimationFrame(positionPopover);
savePrefs();
};
vOriBtn.addEventListener('click', () => setOrientation('vertical'));
hOriBtn.addEventListener('click', () => setOrientation('horizontal'));
oriSeg.appendChild(vOriBtn);
oriSeg.appendChild(hOriBtn);
root.appendChild(oriSeg);
root.appendChild(
makeToggleRow('Stylus-Only Mode', 'Off allows mouse testing; touch never draws', prefs.stylusOnly, (v) => {
prefs.stylusOnly = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('Pressure Sensitivity', 'Dynamic ink width from S Pen force', prefs.pressureEnabled, (v) => {
prefs.pressureEnabled = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('Auto-Save Per Page', 'Persist ink for this URL', prefs.autoSave, (v) => {
prefs.autoSave = v;
savePrefs();
if (v && strokes.length > 0) scheduleAutoSave();
})
);
root.appendChild(
makeToggleRow('Hold-to-Erase', 'Silent long-press auto-returns on lift', prefs.holdToEraseEnabled, (v) => {
prefs.holdToEraseEnabled = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('Scribble-to-Erase', 'Scratch rapidly over ink to erase', prefs.scribbleToEraseEnabled, (v) => {
prefs.scribbleToEraseEnabled = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('3-Finger Infinite Canvas', '3 fingers move ink any direction • 1 finger scrolls page', prefs.threeFingerCanvasScroll, (v) => {
prefs.threeFingerCanvasScroll = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('Pinch-to-Zoom (2 Fingers)', 'Zooms page + ink if allowed, or ink canvas only', prefs.twoFingerZoom, (v) => {
prefs.twoFingerZoom = v;
savePrefs();
})
);
root.appendChild(
makeToggleRow('Haptic Feedback', 'Subtle vibration on erase & icon lift', prefs.hapticsEnabled, (v) => {
prefs.hapticsEnabled = v;
savePrefs();
})
);
const arrangeRow = document.createElement('div');
arrangeRow.className = 'action-row';
const arrangeBtn = document.createElement('button');
arrangeBtn.type = 'button';
arrangeBtn.className = 'secondary-btn accent';
arrangeBtn.textContent = arrangeMode ? 'Done Arranging' : 'Arrange Icons';
arrangeBtn.addEventListener('click', () => {
setArrangeMode(!arrangeMode);
});
const resetBtn = document.createElement('button');
resetBtn.type = 'button';
resetBtn.className = 'secondary-btn';
resetBtn.textContent = 'Reset Order';
resetBtn.addEventListener('click', () => {
resetToolbarOrder();
});
arrangeRow.appendChild(arrangeBtn);
arrangeRow.appendChild(resetBtn);
root.appendChild(arrangeRow);
const advBtn = document.createElement('button');
advBtn.type = 'button';
advBtn.className = 'adv-toggle';
const advLbl = document.createElement('span');
advLbl.textContent = 'Advanced & Performance';
const advArrow = document.createElement('span');
advArrow.textContent = settingsAdvancedOpen ? '▾' : '▸';
advBtn.appendChild(advLbl);
advBtn.appendChild(advArrow);
const advBody = document.createElement('div');
advBody.className = 'adv-body' + (settingsAdvancedOpen ? '' : ' hidden');
advBtn.addEventListener('click', () => {
settingsAdvancedOpen = !settingsAdvancedOpen;
advBody.classList.toggle('hidden', !settingsAdvancedOpen);
advArrow.textContent = settingsAdvancedOpen ? '▾' : '▸';
requestAnimationFrame(positionPopover);
});
advBody.appendChild(
makeToggleRow('Stylus Tip Prediction', 'Shaves ~10ms latency on fast S Pen strokes', prefs.stylusPrediction, (v) => {
prefs.stylusPrediction = v;
savePrefs();
})
);
const dprHead = document.createElement('div');
dprHead.className = 'field-head';
const dprLbl = document.createElement('span');
dprLbl.textContent = 'Render Quality (DPR)';
const dprVal = document.createElement('span');
dprVal.className = 'field-val';
dprVal.textContent = `${prefs.maxDpr.toFixed(1)}x`;
dprHead.appendChild(dprLbl);
dprHead.appendChild(dprVal);
advBody.appendChild(dprHead);
const dprSeg = document.createElement('div');
dprSeg.className = 'seg';
const dprOptions = [
{ v: 1.0, label: '1.0x Fast' },
{ v: 1.5, label: '1.5x Bal' },
{ v: 2.0, label: '2.0x Crisp' },
];
const dprBtns = [];
dprOptions.forEach((opt) => {
const b = document.createElement('button');
b.type = 'button';
b.textContent = opt.label;
b.className = Math.abs(prefs.maxDpr - opt.v) < 0.05 ? 'active' : '';
b.addEventListener('click', () => {
prefs.maxDpr = opt.v;
dprVal.textContent = `${opt.v.toFixed(1)}x`;
dprBtns.forEach(({ btn, v }) => btn.classList.toggle('active', Math.abs(prefs.maxDpr - v) < 0.05));
applyRenderDprChange();
savePrefs();
});
dprBtns.push({ btn: b, v: opt.v });
dprSeg.appendChild(b);
});
advBody.appendChild(dprSeg);
const opBarSlider = makeSliderField('Toolbar Opacity', prefs.toolbarOpacity, 40, 100, 5, '%', (v) => {
prefs.toolbarOpacity = Math.round(v);
applyVisualPrefs();
savePrefs();
});
advBody.appendChild(opBarSlider.field);
const pFloorSlider = makeSliderField('Light-Touch Floor', prefs.pressureFloor, 0, 25, 1, '%', (v) => {
prefs.pressureFloor = Math.round(v);
savePrefs();
});
advBody.appendChild(pFloorSlider.field);
const dragHoldSlider = makeSliderField('Drag-Hold Delay', prefs.dragHoldMs, 150, 700, 25, ' ms', (v) => {
prefs.dragHoldMs = Math.round(v);
savePrefs();
});
advBody.appendChild(dragHoldSlider.field);
const ringHideSlider = makeSliderField('Eraser Ring Hide', prefs.hoverRingHideMs, 60, 500, 20, ' ms', (v) => {
prefs.hoverRingHideMs = Math.round(v);
savePrefs();
});
advBody.appendChild(ringHideSlider.field);
const histSlider = makeSliderField('Undo History Limit', prefs.maxHistory, 15, 150, 5, '', (v) => {
prefs.maxHistory = Math.round(v);
trimHistoryStacks();
updateHistoryButtons();
savePrefs();
});
advBody.appendChild(histSlider.field);
const canvasSpeedSlider = makeSliderField('3-Finger Scroll Speed', prefs.canvasScrollSpeed, 50, 200, 10, '%', (v) => {
prefs.canvasScrollSpeed = Math.round(v);
savePrefs();
});
advBody.appendChild(canvasSpeedSlider.field);
const saveDelaySlider = makeSliderField('Auto-Save Delay', prefs.autoSaveDebounceMs, 300, 5000, 100, ' ms', (v) => {
prefs.autoSaveDebounceMs = Math.round(v);
savePrefs();
});
advBody.appendChild(saveDelaySlider.field);
const resetPrefsBtn = document.createElement('button');
resetPrefsBtn.type = 'button';
resetPrefsBtn.className = 'secondary-btn';
resetPrefsBtn.style.width = '100%';
resetPrefsBtn.style.marginTop = '4px';
resetPrefsBtn.textContent = 'Reset All Settings to Defaults';
resetPrefsBtn.addEventListener('click', resetAllSettingsToDefaults);
advBody.appendChild(resetPrefsBtn);
root.appendChild(advBtn);
root.appendChild(advBody);
const clearBtn = document.createElement('button');
clearBtn.type = 'button';
clearBtn.className = 'danger-btn';
clearBtn.textContent = 'Clear All on Page';
clearBtn.addEventListener('click', () => {
clearAllStrokes();
closePopover();
});
root.appendChild(clearBtn);
}
function buildColorPopover(root) {
const pal = getActivePalette();
const slotIdx = prefs[pal.indexKey];
const slot = pal.list[slotIdx];
const initRgb = hexToRgb(slot.hex);
const hsv = rgbToHsv(initRgb.r, initRgb.g, initRgb.b);
let curH = hsv.h;
let curS = hsv.s;
let curV = hsv.v;
let curA = clamp(slot.alpha, 0, 1);
const title = document.createElement('div');
title.className = 'pop-title';
title.textContent = `${pal.tool === 'highlighter' ? 'Highlighter' : 'Pen'} Color ${slotIdx + 1}`;
root.appendChild(title);
const seg = document.createElement('div');
seg.className = 'seg';
const gridTabBtn = document.createElement('button');
gridTabBtn.type = 'button';
gridTabBtn.textContent = 'Grid';
gridTabBtn.className = prefs.colorTab === 'grid' ? 'active' : '';
const slidersTabBtn = document.createElement('button');
slidersTabBtn.type = 'button';
slidersTabBtn.textContent = 'Sliders';
slidersTabBtn.className = prefs.colorTab === 'sliders' ? 'active' : '';
seg.appendChild(gridTabBtn);
seg.appendChild(slidersTabBtn);
root.appendChild(seg);
const bodyWrap = document.createElement('div');
root.appendChild(bodyWrap);
const bottomRow = document.createElement('div');
bottomRow.className = 'color-bottom-row';
const previewBox = document.createElement('div');
previewBox.className = 'preview-box';
const previewFill = document.createElement('div');
previewFill.className = 'preview-fill';
previewBox.appendChild(previewFill);
const fmtBtn = document.createElement('button');
fmtBtn.type = 'button';
fmtBtn.className = 'fmt-btn';
fmtBtn.textContent = prefs.colorFormat === 'rgb' ? 'RGB' : 'HEX';
const codeInput = document.createElement('input');
codeInput.type = 'text';
codeInput.className = 'code-input';
codeInput.spellcheck = false;
codeInput.autocomplete = 'off';
bottomRow.appendChild(previewBox);
bottomRow.appendChild(fmtBtn);
bottomRow.appendChild(codeInput);
let svBox = null, svHandle = null;
let hueTrack = null, hueThumb = null;
let alphaTrack = null, alphaGrad = null, alphaThumb = null, alphaValLabel = null;
let swatchBtns = [];
function formatCodeValue(hex) {
if (prefs.colorFormat === 'rgb') {
const { r, g, b } = hexToRgb(hex);
return `${r}, ${g}, ${b}`;
}
return hex.toUpperCase();
}
function syncAllColorControls(skipInputWrite) {
const { r, g, b } = hsvToRgb(curH, curS, curV);
const hex = rgbToHex(r, g, b);
slot.hex = hex;
slot.alpha = curA;
updateQuickColorDots();
updateSizeIndicator();
savePrefs();
previewFill.style.backgroundColor = rgbaCss(hex, curA);
if (!skipInputWrite) {
codeInput.value = formatCodeValue(hex);
}
if (svBox && svHandle) {
const pure = hsvToRgb(curH, 1, 1);
svBox.style.backgroundColor = rgbToHex(pure.r, pure.g, pure.b);
svHandle.style.left = `${(curS * 100).toFixed(2)}%`;
svHandle.style.top = `${((1 - curV) * 100).toFixed(2)}%`;
svHandle.style.backgroundColor = hex;
}
if (hueThumb) {
const pure = hsvToRgb(curH, 1, 1);
hueThumb.style.left = `${((curH / 360) * 100).toFixed(2)}%`;
hueThumb.style.backgroundColor = rgbToHex(pure.r, pure.g, pure.b);
}
if (alphaThumb && alphaGrad) {
alphaGrad.style.background = `linear-gradient(to right, rgba(${r},${g},${b},0), rgba(${r},${g},${b},1))`;
alphaThumb.style.left = `${(curA * 100).toFixed(2)}%`;
alphaThumb.style.backgroundColor = rgbaCss(hex, curA);
if (alphaValLabel) alphaValLabel.textContent = `${Math.round(curA * 100)}%`;
}
if (swatchBtns.length > 0) {
for (let i = 0; i < swatchBtns.length; i++) {
swatchBtns[i].btn.classList.toggle('active', swatchBtns[i].hex === hex);
}
}
}
function bindDragTrack(el, onPos) {
let activeId = null;
const update = (e) => {
const rect = el.getBoundingClientRect();
if (rect.width < 1 || rect.height < 1) return;
const rx = clamp((e.clientX - rect.left) / rect.width, 0, 1);
const ry = clamp((e.clientY - rect.top) / rect.height, 0, 1);
onPos(rx, ry);
};
el.addEventListener('pointerdown', (e) => {
e.preventDefault();
e.stopPropagation();
activeId = e.pointerId;
try { el.setPointerCapture(e.pointerId); } catch (_) {}
update(e);
});
el.addEventListener('pointermove', (e) => {
if (activeId === null || e.pointerId !== activeId) return;
e.preventDefault();
update(e);
});
const end = (e) => {
if (e.pointerId === activeId) activeId = null;
};
el.addEventListener('pointerup', end);
el.addEventListener('pointercancel', end);
}
function renderOpacityControl(parent) {
const head = document.createElement('div');
head.className = 'field-head';
const lbl = document.createElement('span');
lbl.textContent = 'Opacity';
alphaValLabel = document.createElement('span');
alphaValLabel.className = 'field-val';
head.appendChild(lbl);
head.appendChild(alphaValLabel);
parent.appendChild(head);
alphaTrack = document.createElement('div');
alphaTrack.className = 'track-wrap alpha-track';
alphaGrad = document.createElement('div');
alphaGrad.className = 'alpha-grad';
alphaThumb = document.createElement('div');
alphaThumb.className = 'track-thumb';
alphaTrack.appendChild(alphaGrad);
alphaTrack.appendChild(alphaThumb);
bindDragTrack(alphaTrack, (rx) => {
curA = Math.round(rx * 100) / 100;
syncAllColorControls(false);
});
parent.appendChild(alphaTrack);
}
function renderTabBody() {
bodyWrap.replaceChildren();
svBox = svHandle = hueTrack = hueThumb = alphaTrack = alphaGrad = alphaThumb = alphaValLabel = null;
swatchBtns = [];
if (prefs.colorTab === 'grid') {
const grid = document.createElement('div');
grid.className = 'swatch-grid';
for (let i = 0; i < GRID_SWATCHES.length; i++) {
const hex = GRID_SWATCHES[i];
const btn = document.createElement('button');
btn.type = 'button';
btn.className = 'swatch';
btn.style.backgroundColor = hex;
btn.title = hex;
btn.addEventListener('click', () => {
const rgb = hexToRgb(hex);
const nextHsv = rgbToHsv(rgb.r, rgb.g, rgb.b);
curH = nextHsv.h;
curS = nextHsv.s;
curV = nextHsv.v;
syncAllColorControls(false);
});
swatchBtns.push({ btn, hex });
grid.appendChild(btn);
}
bodyWrap.appendChild(grid);
renderOpacityControl(bodyWrap);
} else {
const hueHead = document.createElement('div');
hueHead.className = 'field-head';
const hueLbl = document.createElement('span'); hueLbl.textContent = 'Hue'; hueHead.appendChild(hueLbl);
bodyWrap.appendChild(hueHead);
hueTrack = document.createElement('div');
hueTrack.className = 'track-wrap hue-track';
hueThumb = document.createElement('div');
hueThumb.className = 'track-thumb';
hueTrack.appendChild(hueThumb);
bindDragTrack(hueTrack, (rx) => {
curH = rx * 359.99;
syncAllColorControls(false);
});
bodyWrap.appendChild(hueTrack);
svBox = document.createElement('div');
svBox.className = 'sv-box';
const svWhite = document.createElement('div');
svWhite.className = 'sv-white';
const svBlack = document.createElement('div');
svBlack.className = 'sv-black';
svHandle = document.createElement('div');
svHandle.className = 'sv-handle';
svBox.appendChild(svWhite);
svBox.appendChild(svBlack);
svBox.appendChild(svHandle);
bindDragTrack(svBox, (rx, ry) => {
curS = rx;
curV = 1 - ry;
syncAllColorControls(false);
});
bodyWrap.appendChild(svBox);
renderOpacityControl(bodyWrap);
}
bodyWrap.appendChild(bottomRow);
syncAllColorControls(false);
requestAnimationFrame(positionPopover);
}
gridTabBtn.addEventListener('click', () => {
prefs.colorTab = 'grid';
gridTabBtn.classList.add('active');
slidersTabBtn.classList.remove('active');
savePrefs();
renderTabBody();
});
slidersTabBtn.addEventListener('click', () => {
prefs.colorTab = 'sliders';
slidersTabBtn.classList.add('active');
gridTabBtn.classList.remove('active');
savePrefs();
renderTabBody();
});
fmtBtn.addEventListener('click', () => {
prefs.colorFormat = prefs.colorFormat === 'hex' ? 'rgb' : 'hex';
fmtBtn.textContent = prefs.colorFormat === 'rgb' ? 'RGB' : 'HEX';
savePrefs();
codeInput.value = formatCodeValue(slot.hex);
});
codeInput.addEventListener('input', () => {
const parsed = parseColorCode(codeInput.value);
if (!parsed) return;
const rgb = hexToRgb(parsed.hex);
const nextHsv = rgbToHsv(rgb.r, rgb.g, rgb.b);
curH = nextHsv.h;
curS = nextHsv.s;
curV = nextHsv.v;
if (parsed.alpha !== null) curA = parsed.alpha;
syncAllColorControls(true);
});
codeInput.addEventListener('blur', () => {
codeInput.value = formatCodeValue(slot.hex);
});
renderTabBody();
}
function registerMenuCommands() {
if (typeof GM_registerMenuCommand !== 'function') return;
try {
GM_registerMenuCommand('InkFlow: Toggle Power (Alt+S)', togglePower);
GM_registerMenuCommand('InkFlow: Expand/Collapse Toolbar', () => {
prefs.allCollapsed = !prefs.allCollapsed;
closePopover();
updateCollapseStates();
savePrefs();
if (!prefs.allCollapsed) resetAutoCollapseTimer();
});
GM_registerMenuCommand('InkFlow: Toggle Vertical/Horizontal Toolbar', () => { prefs.toolbarOrientation = prefs.toolbarOrientation === 'horizontal' ? 'vertical' : 'horizontal'; updateCollapseStates(); if (activePopover) positionPopover(); savePrefs(); });
GM_registerMenuCommand('InkFlow: Arrange Toolbar Icons', () => setArrangeMode(!arrangeMode));
GM_registerMenuCommand('InkFlow: Return Canvas to Original Screen', resetCanvasScrollSmooth);
GM_registerMenuCommand('InkFlow: Reset Toolbar Order', resetToolbarOrder);
GM_registerMenuCommand('InkFlow: Clear All Ink on Page', clearAllStrokes);
} catch (_) {}
}
function bootstrap() {
refreshViewportCache();
resetCanvasExtentToViewport();
initPageHost();
initLiveHost();
initUI();
detectScrollContainer(null);
attachInputListeners();
loadPageStrokes();
setupNavigationSync();
registerMenuCommands();
}
if (document.documentElement) {
bootstrap();
} else {
window.addEventListener('DOMContentLoaded', bootstrap, { once: true });
}
})();
