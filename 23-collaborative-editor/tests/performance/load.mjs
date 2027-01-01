// Many sheets, several pens on each, half of them on each server. Every pen types like a person: words, a correction now and then.
//   node tests/performance/load.mjs [--docs 40] [--pens 5] [--keys 5] [--seconds 60] [--processes 3]
// Measured: from the key press until the server has stored it (receipt), and until another pen on the other server shows it (delivery).
// At the end every pen must have the same text as the database. Every pen keeps a whole copy of its sheet, as a browser does; that is work for the
// load generator, so the pens are spread over several processes, and the processor time of the busiest one is printed.
import { fork } from 'node:child_process';
import { ONE, TWO, newSheet, pen, signIn, sleep, textOf, until } from '../e2e/lib.mjs';

const arg = (name, value) => { const i = process.argv.indexOf('--' + name); return i < 0 ? value : +process.argv[i + 1]; };
const docs = arg('docs', 40), pensEach = arg('pens', 5), keys = arg('keys', 5), seconds = arg('seconds', 60), processes = arg('processes', 3), warmUp = 10;

if (process.send) await work(); else await lead();
process.exit(0);

async function lead() {
  const token = await signIn('Load');
  const sheets = await Promise.all(Array.from({ length: docs }, (_, i) => newSheet(token, 'Load ' + i, 'Once upon a time. ')));
  // A sheet with few pens stays in one process; the pens of a crowded sheet are split.
  const shares = Array.from({ length: processes }, () => []);
  sheets.forEach((sheet, i) => {
    if (pensEach <= 10) shares[i % processes].push({ sheet, pens: pensEach });
    else shares.forEach((s, k) => s.push({ sheet, pens: Math.floor((pensEach + k) / processes) }));
  });
  const workers = shares.filter(s => s.length).map(() => fork(new URL(import.meta.url), process.argv.slice(2)));
  const all = what => Promise.all(workers.map(w => new Promise((resolve, reject) => {
    const hear = m => { if (m.what === what) { w.off('message', hear); resolve(m); } };
    w.on('message', hear);
    w.once('exit', code => code && reject(new Error('a worker ended with ' + code)));
  })));
  const tell = m => workers.forEach(w => w.send(m));
  const ready = all('ready');
  workers.forEach((w, i) => w.send({ what: 'start', token, work: shares[i] }));
  await ready;
  console.log(`${docs} sheets, ${docs * pensEach} pens, ${docs * pensEach * keys} key presses a second; ${warmUp} s to warm up, ${seconds} s measured`);
  tell({ what: 'type' });
  await sleep(warmUp * 1000);
  tell({ what: 'measure' });
  await sleep(seconds * 1000);
  const results = all('result');
  tell({ what: 'stop' });
  const r = await results, sum = f => r.reduce((n, x) => n + f(x), 0);
  console.log(`${(sum(x => x.typed) / seconds).toFixed(0)} key presses a second in ${(sum(x => x.sent) / seconds).toFixed(0)} updates a second, each told to ${pensEach} pens`);
  line('key press to receipt', r.flatMap(x => x.receipts));
  line('key press to another server', r.flatMap(x => x.deliveries));
  console.log(`the load generator itself: longest pause ${Math.max(...r.map(x => x.lag)).toFixed(0)} ms, busiest process ${Math.max(...r.map(x => x.cpu)).toFixed(0)} % of one core`);
  console.log(`all ${docs * pensEach} pens and the database have the same ${docs} texts`);
}

function line(name, list) {
  list.sort((x, y) => x - y);
  const q = f => (list[Math.min(list.length - 1, Math.floor(f * list.length))] ?? NaN).toFixed(1).padStart(8);
  console.log(`${name.padEnd(28)} n=${String(list.length).padStart(7)}  p50 ${q(0.5)}  p95 ${q(0.95)}  p99 ${q(0.99)}  max ${q(1)} ms`);
}

async function work() {
  const told = new Map();
  const order = what => new Promise(resolve => told.set(what, resolve));
  process.on('message', m => told.get(m.what)?.(m));
  const start = order('start'), type = order('type'), measure = order('measure'), stop = order('stop');
  const { token, work: share } = await start;
  const receipts = [], deliveries = [], groups = [];
  let measuring = false, running = true, typed = 0, sent = 0;
  for (const { sheet, pens: count } of share) {
    const born = new Map(), pens = [];          // site → key presses that are not seen everywhere yet
    for (let i = 0; i < count; i++) {
      const p = await pen(token, sheet, i % 2 ? [TWO, ONE] : [ONE, TWO]);
      const receive = p.editor.receive.bind(p.editor), take = p.editor.take.bind(p.editor);
      born.set(p.editor.site, { observer: i % 2 ? 0 : 1, presses: [] });        // a pen on the other server watches for these
      p.editor.take = () => { const u = take(); if (u && measuring) sent++; return u; };
      p.editor.receive = item => {
        const site = born.get(item.site);
        if (site) {
          const last = item.ops?.at(-1), next = item.next ?? last[1] + (last[0] === 2 ? 1 : last[4].length), now = performance.now();
          const own = item.site === p.editor.site;
          if (own || i === site.observer) {
            for (const t of site.presses) {
              if (t.counter >= next) break;
              if (own && !t.stored) { t.stored = true; if (t.measured) receipts.push(now - t.at); }
              if (!own && !t.seen) { t.seen = true; if (t.measured) deliveries.push(now - t.at); }
            }
            while (site.presses.length && site.presses[0].stored && (site.presses[0].seen || count === 1)) site.presses.shift();
          }
        }
        return receive(item);
      };
      p.at = Math.floor(Math.random() * 18);
      p.press = () => {
        const n = p.editor.doc.length;
        p.at = Math.random() < 0.02 ? Math.floor(Math.random() * (n + 1)) : Math.min(p.at, n);
        born.get(p.editor.site).presses.push({ counter: p.editor.next(p.editor.site), at: performance.now(), measured: measuring });
        if (measuring) typed++;
        if (p.at > 0 && Math.random() < 0.12) p.erase(--p.at, 1); else p.type(p.at++, 'etaoin shrdlu'[Math.floor(Math.random() * 13)]);
      };
      pens.push(p);
    }
    groups.push({ sheet, pens });
  }
  const all = groups.flatMap(g => g.pens);
  process.send({ what: 'ready' });
  await type;
  const loops = all.map(async p => { await sleep(Math.random() * 1000); while (running) { p.press(); await sleep((0.5 + Math.random()) * 1000 / keys); } });
  await measure;
  measuring = true;
  const from = performance.now(), cpu = process.cpuUsage();
  let lag = 0, last = from;
  const timer = setInterval(() => { const n = performance.now(); lag = Math.max(lag, n - last - 20); last = n; }, 20);
  await stop;
  measuring = running = false;
  clearInterval(timer);
  const took = performance.now() - from, used = process.cpuUsage(cpu);
  await Promise.all(loops);
  await until('everything is stored', () => all.every(p => p.editor.waiting === 0), 60);
  await sleep(1000);                            // the pens of the other processes have stored everything as well
  for (const { sheet, pens } of groups) {
    await until(`the pens of ${sheet} have the text of the database`, async () => { const text = await textOf(token, sheet); return pens.every(p => p.text === text); }, 60);
  }
  await new Promise(done => process.send({ what: 'result', typed, sent, receipts, deliveries, lag, cpu: (used.user + used.system) / 10 / took }, done));
}
