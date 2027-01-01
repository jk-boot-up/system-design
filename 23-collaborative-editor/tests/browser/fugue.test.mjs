// The browser's half of the algorithm: node --test tests/browser/
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';

const service = new URL('../../services/editor-service/src/', import.meta.url);
const { TextDoc, Editor, difference, nextOf } = await import(new URL('main/resources/static/fugue.js', service));
const { Connection } = await import(new URL('main/resources/static/connection.js', service));
const traces = new URL('test/resources/traces/', service);

const random = seed => () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 2 ** 32; };
const blocksOf = doc => doc.blocks.slice(1).map(b => [b.side, b.site, b.start, b.parentSite, b.parentCounter, b.text ?? b.length]);
const editor = (site, now) => Object.assign(new Editor({ now }), { site });

for (const file of readdirSync(traces)) {
  test(`reads ${file} exactly as the server does`, () => {
    const { updates, texts } = JSON.parse(readFileSync(new URL(file, traces), 'utf8'));
    const doc = new TextDoc();
    const expected = new Map(texts.map(t => [t.after, t.text]));
    updates.forEach((u, i) => {
      for (const op of u.ops) doc.apply(u.site, op);
      if (expected.has(i + 1)) assert.equal(doc.text(), expected.get(i + 1));
    });
    assert.equal(TextDoc.fromBlocks(blocksOf(doc)).text(), doc.text());
    assert.equal(doc.text().length, doc.length);
  });
}

function randomEdit(e, r) {
  const n = e.doc.length, dice = r();
  if (!n || dice < 0.6) e.insert(Math.floor(r() * (n + 1)), ['a', 'be', 'sea ', '😀', '\n', 'q'][Math.floor(r() * 6)]);
  else if (dice < 0.85) { const at = Math.floor(r() * n); e.erase(at, 1 + Math.floor(r() * Math.min(6, n - at))); }
  else if (dice < 0.95) e.undo(); else e.redo();
}

for (const seed of [1, 2, 3, 4, 5, 6]) {
  test(`editors converge through a log, with lost receipts and new snapshots (seed ${seed})`, () => {
    const r = random(seed), log = [], server = new Map(), full = new TextDoc();
    const editors = [1, 2, 3].map(s => editor(s, () => 0)), read = [0, 0, 0];
    const store = u => {                                    // what the server does with an update: only the new part gets into the log
      const known = server.get(u.site) || 0;
      if (nextOf(u.ops) <= known) return;
      const e = new Editor(); e.versions.set(u.site, known);
      const ops = u.ops.filter(op => op[1] + (op[0] === 2 ? 1 : op[4].length) > known)
        .map(op => op[1] >= known ? op : [1, known, u.site, known - 1, op[4].slice(known - op[1])]);
      for (const op of ops) full.apply(u.site, op);
      server.set(u.site, nextOf(ops));
      log.push({ seq: log.length + 1, site: u.site, ops });
    };
    const step = (i, all) => {
      const e = editors[i];
      if (!all) for (let k = 0; k < 3; k++) randomEdit(e, r);
      const u = e.take();
      if (u) store(u);
      if (r() < 0.2) e.again();                             // the connection broke: the receipt is lost and the update is sent again
      if (r() < 0.1) { e.load({ blocks: blocksOf(full), versions: [...server].flat() }); read[i] = log.length; e.again(); }
      for (const to = all ? log.length : read[i] + Math.floor(r() * (log.length - read[i] + 1)); read[i] < to; read[i]++) e.receive(log[read[i]]);
    };
    for (let i = 0; i < 400; i++) step(Math.floor(r() * 3), false);
    for (let round = 0; round < 50; round++) for (const i of [0, 1, 2]) step(i, true);
    for (const e of editors) {
      assert.equal(e.waiting, 0);
      assert.equal(e.doc.text(), full.text());
    }
  });
}

test('typing while an update is on its way goes into one next update', () => {
  const e = editor(1, () => 0);
  e.insert(0, 'a');
  assert.deepEqual(e.take().ops, [[1, 0, 0, 0, 'a']]);
  e.insert(1, 'b'); e.insert(2, 'c'); e.insert(3, 'd');
  assert.equal(e.take(), null);
  e.confirmed(1, 1);
  assert.deepEqual(e.take().ops, [[1, 1, 1, 0, 'bcd']]);
});

test('a long paste is cut into pieces that the server accepts, never through a pair', () => {
  const e = editor(1, () => 0), text = 'x' + '😀'.repeat(30_000);
  e.insert(0, text);
  assert.equal(e.doc.text(), text);
  let sent = '';
  for (let u; (u = e.take()); e.confirmed(1, nextOf(u.ops))) {
    for (const op of u.ops) { assert.ok(op[4].isWellFormed()); sent += op[4]; }
    assert.ok(u.ops.reduce((n, op) => n + op[4].length, 0) <= 40_000);
  }
  assert.equal(sent, text);
});

test('undo takes back my words only, and finds text again that came back under a new name', () => {
  const e = editor(1, () => 0);
  e.insert(0, 'abc');
  e.receive({ seq: 1, site: 2, ops: [[1, 0, 1, 2, ' theirs']] });
  e.erase(1, 1);
  e.undo();
  assert.equal(e.doc.text(), 'abc theirs');
  e.undo();
  assert.equal(e.doc.text(), ' theirs');
  e.redo();
  assert.equal(e.doc.text(), 'abc theirs');
});

test('the cursor tells which of equal letters is new', () => {
  assert.deepEqual(difference('aaa', 'aaaa', 2), { index: 1, removed: 0, inserted: 'a' });
  assert.deepEqual(difference('hello', 'help', 4), { index: 3, removed: 2, inserted: 'p' });
  assert.deepEqual(difference('aaa', 'aa', 1), { index: 1, removed: 1, inserted: '' });
  assert.deepEqual(difference('same', 'same', 2).removed, 0);
});

test('a pair of halves is replaced as a whole', () => {
  assert.deepEqual(difference('x😀y', 'x😁y', 3), { index: 1, removed: 2, inserted: '😁' });
  assert.deepEqual(difference('\u{1F600}', '\u{1FA00}', 2), { index: 0, removed: 2, inserted: '\u{1FA00}' });      // the second halves are equal
});

test('a client goes to the next server when one is gone, and says how far it has read', async () => {
  const said = [];
  class FakeSocket {
    constructor(url) { this.url = url; FakeSocket.all.push(this); setTimeout(() => (url.includes('dead') ? this.onclose({ code: 1006 }) : this.onopen()), 1); }
    send(m) { said.push(JSON.parse(m)); if (said.at(-1).type === 'hello') this.onmessage({ data: JSON.stringify({ type: 'welcome', you: 'n-1', role: 'editor', site: 4, seq: 0, items: [], present: [] }) }); }
    close(code) { this.onclose({ code }); }
  }
  FakeSocket.all = [];
  const e = editor(4, () => 0);
  const c = new Connection({ servers: ['http://dead', 'http://alive'], document: 'd', token: 't', editor: e, WebSocketClass: FakeSocket, random: () => 0 });
  c.open();
  await new Promise(r => setTimeout(r, 250));
  c.close();
  e.insert(0, 'offline');
  assert.deepEqual(FakeSocket.all.map(s => s.url), ['ws://dead/ws', 'ws://alive/ws']);
  assert.equal(c.state, 'offline');
  c.open();
  await new Promise(r => setTimeout(r, 250));
  if (c.state !== 'online') await new Promise(r => setTimeout(r, 400));
  assert.deepEqual(said.at(-1), { type: 'update', site: 4, ops: [[1, 0, 0, 0, 'offline']] });
  c.close();
});
