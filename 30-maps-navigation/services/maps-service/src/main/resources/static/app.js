import { CityMap } from './map.js';

const $ = id => document.getElementById(id);
const NAMES = { dijkstra: 'Dijkstra', bidirectional: 'Dijkstra from both ends', astar: 'A* with straight-line estimate', cch: 'Customizable hierarchy', ch: 'Classic hierarchy' };
const state = { a: null, b: null, tab: 'route', plan: null, chosen: 0, comparison: null, method: 0, shown: 0, trace: null };
let map, asked = 0;

const api = async (path, options) => {
  const r = await fetch(path, options);
  if (r.ok) return r.json();
  const p = await r.json().catch(() => ({}));
  throw new Error(p.detail || `The server answered ${r.status}.`);
};
const minutes = s => s < 60 ? `${s} s` : s < 3600 ? `${Math.round(s / 60)} min` : `${Math.floor(s / 3600)} h ${Math.round(s % 3600 / 60)} min`;
const distance = m => m < 950 ? `${Math.round(m / 10) * 10} m` : `${(m / 1000).toFixed(1)} km`;
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text !== undefined) e.textContent = text; return e; };
const say = t => { $('message').textContent = t || ''; };
const pair = p => `${p[0].toFixed(6)},${p[1].toFixed(6)}`;

function overlay(m) {
  if (state.tab === 'route' && state.plan) {
    state.plan.routes.forEach((r, i) => { if (i !== state.chosen) m.line(r.line, '#a58fc9', 5, '#ffffff'); });
    m.line(state.plan.routes[state.chosen].line, '#5a2ca0', 6, '#ffffff');
  }
  if (state.tab === 'compare' && state.comparison) {
    const c = state.comparison.methods[state.method];
    m.dots(c.looked, '#b0243fb0', Math.max(2.5, (m.z - 9) * 1.1), Math.min(state.shown, c.looked.length));
    m.line(state.comparison.line, '#5a2ca0', 4, '#ffffff');
  }
  if (state.tab === 'trace' && state.trace) {
    if (state.trace.matched) m.line(state.trace.matched, '#5a2ca0', 5, '#ffffff');
    m.dots(state.trace.raw, '#c2371f', 5);
  }
}

function pins(m) {
  if (state.a) m.pin(state.a.at, 'A', '#0f7b62');
  if (state.b) m.pin(state.b.at, 'B', '#c2371f');
}

async function run(fit) {
  map.draw();
  if (!state.a || !state.b) return;
  say();
  const mine = ++asked, q = `from=${pair(state.a.at)}&to=${pair(state.b.at)}`;
  try {
    if (state.tab === 'compare') {
      const c = await api(`api/v1/routes/compare?${q}`);
      if (mine !== asked) return;
      state.comparison = c;
      showMethods();
      if (fit) map.fit(c.line);
      return;
    }
    const w = $('when').value;
    const p = await api(`api/v1/routes?${q}&alternatives=2${w === 'now' ? '' : `&departAt=${nextWeek(+w)}`}`);
    if (mine !== asked) return;                       // a newer question is under way
    state.plan = p; state.chosen = 0;
    showRoutes();
    if (fit) map.fit(p.routes.flatMap(r => r.line));
    map.draw();
  } catch (e) { if (mine === asked) { state.plan = state.comparison = null; $('routes').replaceChildren(); $('steps').replaceChildren(); $('methods').replaceChildren(); say(e.message); map.draw(); } }
}

// The next time this hour of the week comes, counted from Monday midnight UTC.
function nextWeek(slot) {
  const now = new Date(), t = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() - (now.getUTCDay() + 6) % 7, slot));
  if (t < now) t.setUTCDate(t.getUTCDate() + 7);
  return t.toISOString();
}

function showRoutes() {
  $('routes').replaceChildren(...state.plan.routes.map((r, i) => {
    const b = el('button', 'leg' + (i === state.chosen ? ' on' : ''));
    b.append(el('b', '', minutes(r.seconds)), ` · ${distance(r.metres)}`, el('span', '', `via ${r.via.join(' and ')}`), el('span', '', `between ${minutes(r.earliestSeconds)} and ${minutes(r.latestSeconds)} · ${{ live: 'live traffic', fading: 'traffic feed is late', usual: 'usual traffic' }[state.plan.traffic.state] || 'usual traffic for that hour'}`));
    b.onclick = () => { state.chosen = i; showRoutes(); map.draw(); };
    return b;
  }));
  $('steps').replaceChildren(...state.plan.routes[state.chosen].steps.map(s => { const li = el('li', '', s.text); if (s.metres) li.append(el('span', '', distance(s.metres))); return li; }));
}

function showMethods() {
  const most = Math.max(...state.comparison.methods.map(m => m.junctionsLookedAt));
  $('methods').replaceChildren(...state.comparison.methods.map((m, i) => {
    const b = el('button', 'method' + (i === state.method ? ' on' : '')), title = el('b', '', NAMES[m.name]), bar = el('div', 'bar');
    title.append(el('span', '', m.micros < 1000 ? `${Math.round(m.micros)} µs` : `${(m.micros / 1000).toFixed(1)} ms`));
    bar.style.width = `${100 * m.junctionsLookedAt / most}%`;
    b.append(title, bar, el('span', '', `${m.junctionsLookedAt.toLocaleString('en')} junctions looked at · ${minutes(m.seconds)}`));
    b.onclick = () => { state.method = i; showMethods(); };
    return b;
  }));
  grow();
}

// The dots appear in the order in which the search reached them.
function grow() {
  const all = state.comparison.methods[state.method].looked.length, began = performance.now(), mine = state.growing = {};
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) { state.shown = all; map.draw(); return; }
  const frame = now => { if (mine !== state.growing) return; const t = Math.min(1, (now - began) / 1400); state.shown = Math.ceil(all * t); map.draw(); if (t < 1) requestAnimationFrame(frame); };
  requestAnimationFrame(frame);
}

async function driveAndMatch() {
  if (!state.a || !state.b) return say('Choose a start and a destination first.');
  say();
  try {
    if (!state.plan) await run(false);
    if (!state.plan) return;
    const line = state.plan.routes[0].line, raw = [], gauss = () => Math.sqrt(-2 * Math.log(1 - Math.random())) * Math.cos(2 * Math.PI * Math.random());
    let left = 0;
    for (let i = 0; i + 1 < line.length && raw.length < 400; i++) {
      const [a, b] = [line[i], line[i + 1]], metres = Math.hypot(b[0] - a[0], b[1] - a[1]) * 111320;
      for (; left < metres && raw.length < 400; left += 25) raw.push([a[0] + (b[0] - a[0]) * left / metres + gauss() * 12 / 111320, a[1] + (b[1] - a[1]) * left / metres + gauss() * 12 / 111320]);
      left -= metres;
    }
    state.trace = { raw };
    map.draw();
    const r = await api('api/v1/match', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ points: raw.map((p, i) => ({ lat: p[0], lon: p[1], atMillis: i * 2000 })) }) });
    const m = r.filter(Boolean), streets = new Set(state.plan.routes[0].steps.map(s => s.road)), right = m.filter(p => streets.has(p.road)).length;
    state.trace.matched = m.map(p => [p.lat, p.lon]);
    $('trace-result').textContent = `${raw.length} positions; ${Math.round(100 * right / raw.length)} % were put on a street of the route.`;
    map.fit(raw);
  } catch (e) { say(e.message); }
}

function tab(name) {
  state.tab = name;
  for (const t of ['route', 'compare', 'trace']) { $(`tab-${t}`).setAttribute('aria-selected', t === name); $(`view-${t}`).hidden = t !== name; }
  run(true);
}

function setEnd(which, place, fit) { state[which] = place; state.trace = null; $(which === 'a' ? 'from' : 'to').value = place ? place.name : ''; run(fit); }

function nameField(id, which) {
  const input = $(id), list = $(`${id}-list`);
  let found = [], on = 0, timer;
  const close = () => { list.hidden = true; found = []; };
  const pick = i => { const p = found[i]; close(); if (p) setEnd(which, { name: p.name, at: [p.lat, p.lon] }, true); };
  const show = () => { list.hidden = !found.length; list.replaceChildren(...found.map((p, i) => { const li = el('li', i === on ? 'on' : '', p.name); li.append(el('small', '', p.kind)); li.onpointerdown = e => { e.preventDefault(); pick(i); }; return li; })); };
  input.oninput = () => { clearTimeout(timer); timer = setTimeout(async () => { const q = input.value.trim(); found = q ? await api(`api/v1/places?q=${encodeURIComponent(q)}`).catch(() => []) : []; on = 0; show(); }, 120); };
  input.onkeydown = e => {
    if (e.key === 'ArrowDown') on = Math.min(found.length - 1, on + 1); else if (e.key === 'ArrowUp') on = Math.max(0, on - 1);
    else if (e.key === 'Enter') return pick(on); else if (e.key === 'Escape') return close(); else return;
    e.preventDefault(); show();
  };
  input.onblur = close;
}

async function watchTraffic() {
  try {
    const t = await api('api/v1/traffic');
    $('traffic-state').textContent = t.ageSeconds < 0 ? 'no reports yet' : `${t.roadsMeasured.toLocaleString('en')} roads measured, ${Math.round(t.ageSeconds)} s ago`;
    map.newWeights(t.weights);
  } catch { $('traffic-state').textContent = 'not reachable'; }
  setTimeout(watchTraffic, 5000);
}

const info = await api('api/v1/map');
document.title = `${info.name}: maps and directions`;
$('city').textContent = info.name;
$('sub').textContent = `${info.junctions.toLocaleString('en')} junctions, ${info.roads.toLocaleString('en')} road directions, ${info.bridges.length} bridges`;
map = new CityMap($('map'), info);
map.overlay = overlay;
map.pins = pins;
map.onClick = (lat, lon) => setEnd(!state.a || state.b ? (state.b = null, state.plan = state.comparison = null, 'a') : 'b', { name: 'Point on the map', at: [lat, lon] }, false);
nameField('from', 'a');
nameField('to', 'b');
for (const t of ['route', 'compare', 'trace']) $(`tab-${t}`).onclick = () => tab(t);
$('swap').onclick = () => { [state.a, state.b] = [state.b, state.a]; $('from').value = state.a?.name || ''; $('to').value = state.b?.name || ''; state.trace = null; run(false); };
$('when').onchange = () => run(false);
$('drive').onclick = driveAndMatch;
$('show-traffic').onchange = e => { map.trafficOn = e.target.checked; map.draw(); };
$('in').onclick = () => map.zoomAt(map.w / 2, map.h / 2, 0.8);
$('out').onclick = () => map.zoomAt(map.w / 2, map.h / 2, -0.8);
$('home').onclick = () => map.home();
watchTraffic();
const place = kind => { const p = info.landmarks.find(l => l.kind === kind); return { name: p.name, at: [p.lat, p.lon] }; };
state.a = place('harbour');
$('from').value = state.a.name;
setEnd('b', place('airport'), true);
window.wayfinder = { map, state };                    // for the browser test
