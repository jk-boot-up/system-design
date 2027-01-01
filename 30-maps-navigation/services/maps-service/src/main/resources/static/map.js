// The drawing: a canvas that shows vector tiles, traffic and whatever lies on top. Positions are "world" units: the whole earth is 0 to 1.
import { readTile } from './mvt.js';

export const worldX = lon => (lon + 180) / 360;
export const worldY = lat => { const s = Math.sin(lat * Math.PI / 180); return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI); };
const lonOf = x => x * 360 - 180, latOf = y => Math.atan(Math.sinh(Math.PI * (1 - 2 * y))) * 180 / Math.PI;

const LAND = '#e8ede3', WATER = '#9fc6cc', PARK = '#c8dab4', EXTENT = 4096;
// casing, fill, and width in pixels at zoom 10, 13 and 16, by class: motorway, arterial, collector, local
const ROADS = [['#a34a35', '#ef8f6f', [2.2, 5, 15]], ['#b79a4e', '#fbe08e', [0.8, 3.4, 12]], ['#a9b3a4', '#ffffff', [0, 1.8, 10]], ['#c3cbbd', '#fbfcf8', [0, 1, 7]]];
const LEVELS = ['#2f9e63', '#e0a021', '#dc5a24', '#8e1030'];

export class CityMap {
  constructor(canvas, info) {
    this.canvas = canvas; this.info = info; this.g = canvas.getContext('2d');
    this.tiles = new Map(); this.trafficTiles = new Map(); this.trafficOn = true; this.weights = 0; this.overlay = () => {}; this.pins = () => {}; this.onClick = () => {};
    this.home();
    new ResizeObserver(() => this.resize()).observe(canvas);
    this.listen();
  }

  // ---------- where we look ----------
  resize() { const d = devicePixelRatio || 1; this.w = this.canvas.clientWidth; this.h = this.canvas.clientHeight; this.canvas.width = this.w * d; this.canvas.height = this.h * d; this.draw(); }
  home() { const [a, b, c, d] = this.info.bounds; this.w = this.canvas.clientWidth; this.h = this.canvas.clientHeight; this.fit([[a, b], [c, d]]); }
  scale() { return 256 * 2 ** this.z; }
  leftInset() { return this.w > 640 ? 360 : 0; }
  bottomInset() { return this.w > 640 ? 0 : this.h * 0.48; }
  fit(points) {
    let x0 = 1, x1 = 0, y0 = 1, y1 = 0;
    for (const [lat, lon] of points) { const x = worldX(lon), y = worldY(lat); x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
    const w = this.w - this.leftInset() - 80, h = this.h - this.bottomInset() - 90;
    this.z = this.limit(Math.log2(Math.min(w / Math.max(x1 - x0, 1e-9), h / Math.max(y1 - y0, 1e-9)) / 256));
    this.x = (x0 + x1) / 2 - this.leftInset() / 2 / this.scale(); this.y = (y0 + y1) / 2 + this.bottomInset() / 2 / this.scale();
    this.draw();
  }
  limit(z) { return Math.max(this.info.minZoom, Math.min(this.info.maxZoom + 1.5, z)); }
  toScreen(lat, lon) { const s = this.scale(); return [(worldX(lon) - this.x) * s + this.w / 2, (worldY(lat) - this.y) * s + this.h / 2]; }
  toPlace(px, py) { const s = this.scale(); return [latOf((py - this.h / 2) / s + this.y), lonOf((px - this.w / 2) / s + this.x)]; }
  zoomAt(px, py, by) {
    const s = this.scale(), wx = (px - this.w / 2) / s + this.x, wy = (py - this.h / 2) / s + this.y;
    this.z = this.limit(this.z + by);
    this.x = wx - (px - this.w / 2) / this.scale(); this.y = wy - (py - this.h / 2) / this.scale();
    this.draw();
  }

  listen() {
    const c = this.canvas, down = new Map();
    let moved = 0, spread = 0;
    c.addEventListener('pointerdown', e => { c.setPointerCapture(e.pointerId); down.set(e.pointerId, [e.clientX, e.clientY]); if (down.size === 1) moved = 0; spread = 0; });
    c.addEventListener('pointermove', e => {
      const p = down.get(e.pointerId);
      if (!p) return;
      const dx = e.clientX - p[0], dy = e.clientY - p[1];
      down.set(e.pointerId, [e.clientX, e.clientY]);
      moved += Math.abs(dx) + Math.abs(dy);
      this.x -= dx / this.scale() / down.size; this.y -= dy / this.scale() / down.size;
      if (down.size === 2) {
        const [a, b] = [...down.values()], d = Math.hypot(a[0] - b[0], a[1] - b[1]);
        if (spread) this.zoomAt((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, Math.log2(d / spread));
        spread = d;
      }
      this.draw();
    });
    const up = e => { const was = down.delete(e.pointerId); if (was && e.type === 'pointerup' && down.size === 0 && moved < 6) this.onClick(...this.toPlace(e.offsetX, e.offsetY)); };
    c.addEventListener('pointerup', up);
    c.addEventListener('pointercancel', up);
    c.addEventListener('wheel', e => { e.preventDefault(); this.zoomAt(e.offsetX, e.offsetY, -e.deltaY / (e.ctrlKey ? 60 : 300)); }, { passive: false });
    c.addEventListener('keydown', e => {
      const step = 80 / this.scale(), k = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] }[e.key];
      if (k) { this.x += k[0]; this.y += k[1]; this.draw(); e.preventDefault(); }
      if (e.key === '+' || e.key === '=') this.zoomAt(this.w / 2, this.h / 2, 0.5);
      if (e.key === '-') this.zoomAt(this.w / 2, this.h / 2, -0.5);
    });
  }

  // ---------- tiles ----------
  tile(store, key, url) {
    let t = store.get(key);
    if (t) { store.delete(key); store.set(key, t); return t; }          // used: move to the young end
    t = { layers: null };
    store.set(key, t);
    if (store.size > 220) store.delete(store.keys().next().value);
    fetch(url).then(r => r.status === 200 ? r.arrayBuffer() : null).then(b => { t.layers = b ? readTile(b) : {}; this.draw(); }).catch(() => store.delete(key));
    return t;
  }

  // The nearest coarser tile that is already here, so zooming shows something blurred instead of nothing.
  ready(z, x, y) {
    for (let up = 0; z - up >= this.info.minZoom; up++) {
      const t = this.tiles.get(`${z - up}/${x >> up}/${y >> up}`);
      if (t && t.layers) return { layers: t.layers, up };
    }
    return null;
  }

  newWeights(n) { if (n !== this.weights) { this.weights = n; this.oldTraffic = this.trafficTiles; this.trafficTiles = new Map(); this.draw(); } }

  draw() { if (!this.waiting) { this.waiting = true; requestAnimationFrame(() => { this.waiting = false; this.paint(); }); } }

  paint() {
    const g = this.g, d = devicePixelRatio || 1, z = Math.max(this.info.minZoom, Math.min(this.info.maxZoom, Math.round(this.z))), n = 2 ** z, size = this.scale() / n;
    g.setTransform(d, 0, 0, d, 0, 0);
    g.fillStyle = LAND;
    g.fillRect(0, 0, this.w, this.h);
    const left = this.x * n - this.w / 2 / size, top = this.y * n - this.h / 2 / size, visible = [];
    for (let x = Math.floor(left); x <= left + this.w / size; x++) for (let y = Math.floor(top); y <= top + this.h / size; y++) {
      this.tile(this.tiles, `${z}/${x}/${y}`, `tiles/${this.info.edition}/${z}/${x}/${y}.mvt`);
      visible.push({ x, y, px: (x - left) * size, py: (y - top) * size, found: this.ready(z, x, y) });
    }
    const each = (layer, f) => { for (const v of visible) if (v.found?.layers[layer]) this.inside(v, size, v.found.up, () => f(v.found.layers[layer], v.found.up)); };
    each('areas', (l, up) => { for (const a of l) { g.fillStyle = a.kind === 'park' ? PARK : WATER; this.trace(a.parts, up, true); g.fill(); } });
    const width = c => { const [a, b, e] = ROADS[c][2]; return this.z < 13 ? a + (b - a) * (this.z - 10) / 3 : b + (e - b) * (this.z - 13) / 3; };
    // All casings first, then all fills, over all tiles: otherwise the edge of one road cuts through the next.
    for (const casing of [true, false]) for (let c = 3; c >= 0; c--) {
      const w = width(c);
      if (w <= 0.2) continue;
      each('roads', (l, up) => {
        g.beginPath();
        for (const r of l) if (r.class === c) this.trace(r.parts, up, false, true);
        g.lineCap = casing ? 'butt' : 'round'; g.lineJoin = 'round';
        g.strokeStyle = ROADS[c][casing ? 0 : 1];
        g.lineWidth = (casing ? w + (this.z > 12 ? 1.6 : 0.8) : w) * EXTENT / size * 2 ** -up;
        g.stroke();
      });
    }
    if (this.trafficOn && this.weights) this.paintTraffic(visible, z, size, width);
    this.overlay(this);
    this.paintLabels(visible, size);
    this.pins(this);
    this.canvas.dataset.painted = String(visible.filter(v => v.found && !v.found.up).length);
  }

  // Runs f with coordinates of the tile (0 to 4096); a coarser tile is enlarged and moved so that our part of it fills the square.
  inside(v, size, up, f) {
    const g = this.g, k = size / EXTENT * 2 ** up, part = 2 ** up;
    g.save();
    g.beginPath(); g.rect(v.px - 0.5, v.py - 0.5, size + 1, size + 1); g.clip();
    g.translate(v.px - (v.x % part) * size, v.py - (v.y % part) * size);
    g.scale(k, k);
    f();
    g.restore();
  }

  trace(parts, up, close, keep) {
    const g = this.g;
    if (!keep) g.beginPath();
    for (const p of parts) { g.moveTo(p[0], p[1]); for (let i = 2; i < p.length; i += 2) g.lineTo(p[i], p[i + 1]); if (close) g.closePath(); }
  }

  paintTraffic(visible, z, size, width) {
    const g = this.g;
    for (const v of visible) {
      const key = `${z}/${v.x}/${v.y}`, fresh = this.tile(this.trafficTiles, key, `traffic/${key}.mvt?w=${this.weights}`), t = fresh.layers ? fresh : this.oldTraffic?.get(key);
      if (!t?.layers?.traffic) continue;
      this.inside(v, size, 0, () => {
        for (let level = 0; level < 4; level++) for (let c = 0; c < 4; c++) {
          const w = Math.max(1.6, width(c) * 0.32) * EXTENT / size, off = this.z > 12.5 ? Math.max(1.2, width(c) * 0.24) * EXTENT / size : 0;
          g.beginPath();
          for (const r of t.layers.traffic) if (r.level === level && r.class === c) for (const p of r.parts) {
            // Each direction is drawn on its own side: to the right of the way it is driven.
            const dx = p[2] - p[0], dy = p[3] - p[1], len = Math.hypot(dx, dy) || 1, ox = -dy / len * off, oy = dx / len * off;
            g.moveTo(p[0] + ox, p[1] + oy); g.lineTo(p[2] + ox, p[3] + oy);
          }
          g.strokeStyle = LEVELS[level]; g.lineWidth = w; g.lineCap = 'butt'; g.stroke();
        }
      });
    }
  }

  paintLabels(visible, size) {
    const g = this.g, taken = [], names = new Set();
    const free = (x, y, w, h) => { const b = [x - w / 2 - 4, y - h / 2 - 3, x + w / 2 + 4, y + h / 2 + 3]; if (taken.some(t => b[0] < t[2] && b[2] > t[0] && b[1] < t[3] && b[3] > t[1])) return false; taken.push(b); return true; };
    const text = (s, x, y, colour) => { g.lineWidth = 3.5; g.strokeStyle = '#f6f8f3e6'; g.lineJoin = 'round'; g.strokeText(s, x, y); g.fillStyle = colour; g.fillText(s, x, y); };
    g.textAlign = 'center'; g.textBaseline = 'middle';
    for (const v of visible) if (v.found && !v.found.up) for (const p of v.found.layers.places || []) {
      const x = v.px + p.parts[0][0] * size / EXTENT, y = v.py + p.parts[0][1] * size / EXTENT, district = p.kind === 'district';
      g.font = district ? '600 13px "Avenir Next", "Segoe UI", sans-serif' : '500 12px "Avenir Next", "Segoe UI", sans-serif';
      if (!free(x, y + (district ? 0 : 13), g.measureText(p.name).width, 16)) continue;
      if (!district) { g.fillStyle = '#5a2ca0'; g.fillRect(x - 3.5, y - 3.5, 7, 7); }
      text(p.name, x, y + (district ? 0 : 14), district ? '#58717a' : '#16323a');
    }
    if (this.z < 13.2) return;
    g.font = '11.5px "Avenir Next", "Segoe UI", sans-serif';
    for (let c = 0; c < (this.z > 15.2 ? 4 : this.z > 14.2 ? 3 : 2); c++) for (const v of visible) if (v.found && !v.found.up) for (const r of v.found.layers.roads || []) {
      if (r.class !== c || names.has(r.name)) continue;
      for (const p of r.parts) {
        const m = Math.max(0, (p.length >> 2) - 1) * 2, k = size / EXTENT, w = g.measureText(r.name).width;
        const x = v.px + (p[m] + p[m + 2]) / 2 * k, y = v.py + (p[m + 1] + p[m + 3]) / 2 * k;
        if (Math.hypot(p[0] - p[p.length - 2], p[1] - p[p.length - 1]) * k < w + 10 || x < 0 || y < 0 || x > this.w || y > this.h) continue;
        let a = Math.atan2(p[m + 3] - p[m + 1], p[m + 2] - p[m]);
        if (Math.abs(a) > Math.PI / 2) a += Math.PI;
        if (!free(x, y, Math.abs(Math.cos(a)) * w + 10, Math.abs(Math.sin(a)) * w + 12)) continue;
        names.add(r.name);
        g.save(); g.translate(x, y); g.rotate(a); text(r.name, 0, 0, '#3f5860'); g.restore();
        break;
      }
    }
  }

  // ---------- for the overlay ----------
  line(points, colour, width, casing) {
    const g = this.g;
    g.beginPath();
    points.forEach(([lat, lon], i) => { const [x, y] = this.toScreen(lat, lon); i ? g.lineTo(x, y) : g.moveTo(x, y); });
    g.lineCap = g.lineJoin = 'round';
    if (casing) { g.strokeStyle = casing; g.lineWidth = width + 4; g.stroke(); }
    g.strokeStyle = colour; g.lineWidth = width; g.stroke();
  }
  dots(points, colour, size, count = points.length) {
    this.g.fillStyle = colour;
    for (let i = 0; i < count; i++) { const [x, y] = this.toScreen(points[i][0], points[i][1]); this.g.fillRect(x - size / 2, y - size / 2, size, size); }
  }
  pin([lat, lon], letter, colour) {
    const g = this.g, [x, y] = this.toScreen(lat, lon);
    g.beginPath(); g.moveTo(x, y); g.lineTo(x - 9, y - 14); g.arc(x, y - 20, 11, Math.PI * 0.8, Math.PI * 0.2); g.closePath();
    g.fillStyle = colour; g.strokeStyle = '#fff'; g.lineWidth = 2; g.fill(); g.stroke();
    g.fillStyle = '#fff'; g.font = '700 12px sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(letter, x, y - 20);
  }
}
