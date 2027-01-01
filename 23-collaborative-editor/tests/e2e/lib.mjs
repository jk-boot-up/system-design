// What the journey, the load test and the browser test share: signing in, sheets, and pens made of the same code that runs in the page.
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const pages = new URL('../../services/editor-service/src/main/resources/static/', import.meta.url);
const { Editor } = await import(new URL('fugue.js', pages));
const { Connection } = await import(new URL('connection.js', pages));

export const ONE = process.env.EDITOR1 || 'http://localhost:21310';
export const TWO = process.env.EDITOR2 || 'http://localhost:21311';
export const sleep = ms => new Promise(r => setTimeout(r, ms));

export function compose(...args) {
  const file = fileURLToPath(new URL('../../deploy/compose/compose.yaml', import.meta.url));
  return execFileSync('docker', ['compose', '-f', file, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
}

export async function http(method, path, { token, body, headers = {}, server = ONE } = {}) {
  const r = await fetch(server + path, { method, headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers }, body: body && JSON.stringify(body) });
  const text = await r.text();
  return { status: r.status, text, json: () => JSON.parse(text) };
}
export const signIn = async user => (await http('POST', '/api/v1/dev/token', { body: { user } })).json().token;
export async function newSheet(token, title, text = '') {
  const r = await http('POST', '/api/v1/documents', { token, body: { title, text }, headers: { 'Idempotency-Key': randomUUID() } });
  if (r.status !== 201) throw new Error(`no sheet: ${r.status} ${r.text}`);
  return r.json().id;
}
export const share = (token, sheet, user, role) => http('PUT', `/api/v1/documents/${sheet}/members/${encodeURIComponent(user)}`, { token, body: { role } });
export const textOf = async (token, sheet, server) => (await http('GET', `/api/v1/documents/${sheet}/text`, { token, server })).text;

export async function until(what, condition, seconds = 30) {
  const end = Date.now() + seconds * 1000;
  while (!(await condition())) {
    if (Date.now() > end) throw new Error('waited in vain until ' + what);
    await sleep(20);
  }
}

/** An editor without a screen. */
export async function pen(token, sheet, servers, onChange = () => {}) {
  const editor = new Editor();
  const connection = new Connection({ servers, document: sheet, token, editor, onChange });
  connection.open();
  await until('the sheet is open', () => connection.state === 'online' || connection.state === 'refused');
  return {
    editor, connection,
    get text() { return editor.doc.text(); },
    type(index, text) { editor.insert(index, text); connection.flush(); },
    erase(index, count) { editor.erase(index, count); connection.flush(); },
    undo() { editor.undo(); connection.flush(); },
    point(index) { const at = editor.doc.nameBefore(index); connection.say({ type: 'presence', anchor: at, head: at }); },
    close() { connection.close(); },
  };
}
