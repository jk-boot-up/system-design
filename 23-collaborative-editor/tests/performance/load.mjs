// Many sheets, several pens on each, half of them on each server. Every pen types like a person: words, a correction now and then.
//   node tests/performance/load.mjs [--docs 40] [--pens 5] [--keys 5] [--seconds 60]
// Measured: from the key press until the server has stored it (receipt), and until another pen on the other server shows it (delivery).
// At the end every pen must have the same text as the database.
import { ONE, TWO, newSheet, pen, signIn, sleep, textOf, until } from '../e2e/lib.mjs';

const arg = (name, value) => { const i = process.argv.indexOf('--' + name); return i < 0 ? value : +process.argv[i + 1]; };
const docs = arg('docs', 40), pensEach = arg('pens', 5), keys = arg('keys', 5), seconds = arg('seconds', 60), warmUp = 10;
const token = await signIn('Load');
const receipts = [], deliveries = [];
let measuring = false, typed = 0, sent = 0;

const sheets = await Promise.all(Array.from({ length: docs }, (_, i) => newSheet(token, 'Load ' + i, 'Once upon a time. ')));
const all = [];
for (const sheet of sheets) {
  const born = new Map();                       // site → [[last counter, time of the key press]…]
  const pens = [];
  for (let i = 0; i < pensEach; i++) {
    const p = await pen(token, sheet, i % 2 ? [TWO, ONE] : [ONE, TWO]);
    const receive = p.editor.receive.bind(p.editor), take = p.editor.take.bind(p.editor);
    p.editor.take = () => { const u = take(); if (u && measuring) sent++; return u; };
    p.editor.receive = item => {
      const next = item.next ?? item.ops.at(-1)[1] + (item.ops.at(-1)[0] === 2 ? 1 : item.ops.at(-1)[4].length);
      const now = performance.now(), presses = born.get(item.site) || [];
      if (item.site === p.editor.site) { for (const t of presses) if (!t.stored && t.counter < next) { t.stored = true; if (t.measured) receipts.push(now - t.at); } }
      else if (i === (item.site % 2 ? 0 : 1)) for (const t of presses) if (!t.seen && t.counter < next) { t.seen = true; if (t.measured) deliveries.push(now - t.at); }
      while (presses.length && presses[0].stored && (presses[0].seen || pensEach === 1)) presses.shift();
      return receive(item);
    };
    p.at = Math.floor(Math.random() * 18);
    p.press = () => {
      const n = p.editor.doc.length, counter = p.editor.next(p.editor.site);
      p.at = Math.random() < 0.02 ? Math.floor(Math.random() * (n + 1)) : Math.min(p.at, n);
      if (!born.has(p.editor.site)) born.set(p.editor.site, []);
      born.get(p.editor.site).push({ counter, at: performance.now(), measured: measuring });
      if (measuring) typed++;
      if (p.at > 0 && Math.random() < 0.12) p.erase(--p.at, 1); else p.type(p.at++, 'etaoin shrdlu'[Math.floor(Math.random() * 13)]);
    };
    pens.push(p); all.push(p);
  }
}
console.log(`${docs} sheets, ${all.length} pens, ${keys} keys a second each: ${all.length * keys} edits a second; ${warmUp} s to warm up, ${seconds} s measured`);
let running = true;
const loops = all.map(async p => { await sleep(Math.random() * 1000); while (running) { p.press(); await sleep((0.5 + Math.random()) * 1000 / keys); } });
let lag = 0, last = performance.now();
const lagTimer = setInterval(() => { const n = performance.now(); if (measuring) lag = Math.max(lag, n - last - 20); last = n; }, 20);
await sleep(warmUp * 1000);
measuring = true;
const from = performance.now(), cpu = process.cpuUsage();
await sleep(seconds * 1000);
measuring = false;
const took = (performance.now() - from) / 1000, used = process.cpuUsage(cpu);
running = false;
clearInterval(lagTimer);
await Promise.all(loops);
await until('everything is stored and told', () => all.every(p => p.editor.waiting === 0), 60);
for (let i = 0; i < sheets.length; i++) {
  const pens = all.slice(i * pensEach, (i + 1) * pensEach);
  await until('the pens of a sheet are level', () => pens.every(p => p.connection.seq === pens[0].connection.seq), 60);
  const text = await textOf(token, sheets[i]);
  if (pens.some(p => p.text !== text)) throw new Error('sheet ' + sheets[i] + ' is not the same everywhere');
}
const line = (name, list) => {
  list.sort((x, y) => x - y);
  const q = f => (list[Math.min(list.length - 1, Math.floor(f * list.length))] ?? NaN).toFixed(1).padStart(8);
  console.log(`${name.padEnd(28)} n=${String(list.length).padStart(7)}  p50 ${q(0.5)}  p95 ${q(0.95)}  p99 ${q(0.99)}  max ${q(1)} ms`);
};
console.log(`${(typed / took).toFixed(0)} key presses a second in ${(sent / took).toFixed(0)} updates a second, each told to ${pensEach} pens`);
line('key press to receipt', receipts);
line('key press to another server', deliveries);
console.log(`the load generator itself: longest pause ${lag.toFixed(0)} ms, ${((used.user + used.system) / 1e4 / took).toFixed(0)} % of one core`);
console.log(`all ${all.length} pens and the database have the same ${docs} texts`);
process.exit(0);
