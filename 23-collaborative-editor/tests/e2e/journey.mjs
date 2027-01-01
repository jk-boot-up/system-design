// The story of the system, told and checked on the running compose stack. ./run.sh demo tells it; tests/e2e/smoke.sh only wants to know that it is true.
import assert from 'node:assert/strict';
import { ONE, TWO, compose, http, newSheet, pen, share, signIn, sleep, textOf, until } from './lib.mjs';

const aloud = process.argv.includes('--aloud');
const title = t => console.log(`\n\u001b[1m${t}\u001b[0m`);
const tell = t => console.log('  ' + t);
const pause = () => (aloud ? sleep(700) : undefined);
const show = (who, p) => tell(`${who.padEnd(12)}│ ${JSON.stringify(p.text)}`);
const same = async (...pens) => {
  await until('everybody has everything', () => pens.every(p => p.editor.waiting === 0 && p.connection.seq === pens[0].connection.seq && p.text === pens[0].text));
};

const ada = await signIn('Ada'), ben = await signIn('Ben');

title('Two pens, one sheet, two servers');
const sheet = await newSheet(ada, 'Shopping', 'Buy: ');
await share(ada, sheet, 'Ben', 'editor');
const a = await pen(ada, sheet, [ONE, TWO]), b = await pen(ben, sheet, [TWO, ONE]);
tell('Ada is connected to server one, Ben to server two. Both type at the end at the same time.');
a.type(5, 'milk '); b.type(5, 'eggs ');
await same(a, b); show('Ada', a); show('Ben', b);
assert.equal(a.text, 'Buy: milk eggs ');
tell('Neither server asked the other for permission. The words stand one after the other because each letter hangs on the letter before it.');
await pause();

title('The train goes into a tunnel');
a.close();
tell('Ada has no connection and goes on typing. Ben deletes "milk ", which Ada is just adding to.');
a.type(9, ' (2 bottles)'); b.erase(5, 5);
await until('Ben is stored', () => b.editor.waiting === 0);
show('Ada, offline', a); show('Ben', b);
assert.equal(a.editor.waiting, 12);
a.connection.open();
await same(a, b); show('both', a);
assert.equal(a.text, 'Buy:  (2 bottles)eggs ');
tell('Nothing is lost and nobody was asked to choose. The machine merged the letters; whether the sentence still makes sense, people must see.');
await pause();

title('Undo takes back your own work only');
b.type(b.text.length, 'rice');
await same(a, b);
a.undo();
await same(a, b); show('both', a);
assert.equal(a.text, 'Buy: eggs rice');
await pause();

title('A lost receipt');
const before = (await http('GET', `/api/v1/documents/${sheet}`, { token: ada })).json().seq;
const forged = { type: 'update', site: a.editor.site, ops: [[1, 0, 1, 4, 'milk ']] };
a.connection.say(forged); a.connection.say(forged);
await sleep(500);
const now = (await http('GET', `/api/v1/documents/${sheet}`, { token: ada })).json().seq;
tell(`Ada's first words are sent twice more. The log stood at ${before} and stands at ${now}: the server knows every letter by its counter.`);
assert.equal(now, before);
await pause();

title('A pen that is not yours');
const refused = [];
const eve = await pen(await signIn('Eve'), sheet, [ONE], (kind, detail) => { if (kind === 'state' && detail) refused.push(detail); });
assert.equal(eve.connection.state, 'refused');
tell(`Eve knows the address of the sheet and hears: ${refused[0]}.`);
await pause();

title('The message bus stops');
compose('stop', '-t', '1', 'redis');
try {
  const t = Date.now();
  a.type(a.text.length, ', tea');
  await same(a, b);
  tell(`Redis is down. Ada's words reach Ben on the other server after ${Date.now() - t} ms, because every server looks at the database every two seconds.`);
} finally { compose('start', 'redis'); }
await until('the bus is back', async () => {
  const t = Date.now(), n = a.text.length;
  a.type(n, '.');
  await same(a, b);
  const fast = Date.now() - t < 250;
  a.erase(n, 1);
  await same(a, b);
  return fast;
}, 60);
tell('Redis is back and the short way works again.');
await pause();

title('A server stops in the middle of a sentence');
const c = await pen(ada, sheet, [TWO, ONE]);
const killing = new Promise((resolve, reject) => { try { setTimeout(() => { try { compose('kill', 'editor-2'); resolve(); } catch (e) { reject(e); } }, 60); } catch (e) { reject(e); } });
const words = ', coffee, sugar and a newspaper';
for (const letter of words) { b.type(b.text.length, letter); await sleep(8); }
await killing;
await same(a, b, c);
show('Ben', b);
assert.ok(b.text.endsWith(words));
tell(`Server two was killed without a goodbye. Ben is on ${b.connection.servers[b.connection.server % 2]} now, and every letter is there once.`);
compose('start', 'editor-2');
await pause();

title('Under the paper');
const s = (await http('GET', `/api/v1/documents/${sheet}/statistics`, { token: ada })).json();
tell(`${s.characters} letters to read, ${s.tombstones} deleted ones that keep their place, in ${s.blocks} runs from ${s.sites} sites; ${s.seq} updates; ${s.snapshotBytes} bytes as a snapshot.`);
assert.equal(await textOf(ada, sheet), a.text);
[a, b, c].forEach(p => p.close());
await until('server two is back', async () => (await fetch(TWO + '/actuator/health/readiness').catch(() => ({}))).ok, 120);
assert.equal(await textOf(ada, sheet, TWO), await textOf(ada, sheet, ONE));
console.log('\nBoth servers and all pens agree.');
process.exit(0);
