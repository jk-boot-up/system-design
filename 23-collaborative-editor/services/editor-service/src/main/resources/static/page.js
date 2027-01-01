import { Editor, difference } from './fugue.js';
import { Connection } from './connection.js';

const $ = id => document.getElementById(id);
const query = new URLSearchParams(location.search), sheet = query.get('doc');
const PENS = ['#a8452f', '#2f6f8f', '#5d7a2e', '#7a4a8c', '#9a6a12', '#2f7f6c', '#a03d68', '#4a5aa0'];
const pen = n => PENS[Math.abs(n) % PENS.length];
const penOf = name => pen([...name].reduce((h, c) => (h * 31 + c.codePointAt(0)) | 0, 7));

async function call(method, path, body, headers = {}) {
  const token = sessionStorage.getItem('token');
  const r = await fetch('api/v1' + path, { method, headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers }, body: body && JSON.stringify(body) });
  const answer = r.status === 204 ? null : await r.json();
  if (!r.ok) throw Object.assign(new Error(answer.detail || 'The server did not answer.'), { status: r.status });
  return answer;
}
async function signIn(user) {
  const { token } = await call('POST', '/dev/token', { user });
  sessionStorage.setItem('token', token);
  sessionStorage.setItem('user', user);
}

// ---------- the desk: who are you, which sheet ----------

async function desk() {
  $('desk').hidden = false;
  const show = async () => {
    const user = sessionStorage.getItem('user');
    $('user').value = user || '';
    $('shelf').hidden = !user;
    if (!user) return;
    const sheets = await call('GET', '/documents');
    $('sheets').replaceChildren(...sheets.map(s => {
      const li = document.createElement('li'), a = document.createElement('a'), small = document.createElement('small');
      a.href = '?doc=' + s.id;
      a.textContent = s.title;
      small.textContent = s.owner === user ? `${s.seq} updates` : `from ${s.owner}`;
      a.append(small); li.append(a);
      return li;
    }));
  };
  const attempt = f => async e => { e?.preventDefault(); $('desk-note').textContent = ''; try { await f(); } catch (x) { $('desk-note').textContent = x.message; } };
  $('sign-in').onsubmit = attempt(async () => { await signIn($('user').value); if (sheet) location.reload(); else await show(); });
  $('new-sheet').onsubmit = attempt(async () => {
    const d = await call('POST', '/documents', { title: $('title').value }, { 'Idempotency-Key': crypto.randomUUID?.() || String(Math.random()) });
    location.search = '?doc=' + d.id;
  });
  await attempt(show)();
}

// ---------- the sheet ----------

async function press() {
  const info = await call('GET', '/documents/' + sheet);
  $('press').hidden = false;
  $('sheet-title').textContent = document.title = info.title;
  const area = $('text'), shelf = `galley:${sheet}:`;

  // What is not stored on a server yet is kept in the browser, one entry for each site, so that closing the page loses nothing. Two pages that both
  // send an entry do no harm: the server knows every operation by its counter.
  const keep = site => {
    const ops = editor.pending.filter(p => p.site === site).flatMap(p => p.ops);
    try { if (ops.length) localStorage.setItem(shelf + site, JSON.stringify(ops)); else localStorage.removeItem(shelf + site); } catch { $('note').textContent = 'This browser cannot keep unsent text.'; }
  };
  const editor = new Editor({ onPending: keep });
  const servers = await call('GET', '/servers');
  const here = location.origin;
  const connection = new Connection({ servers: servers.length ? [here, ...servers.filter(s => s !== here)] : [here], document: sheet, token: sessionStorage.getItem('token'), editor, onChange: changed });

  let shown = '', composing = false, late = [], firstLoad = true, drawing = false;

  function changed(kind, detail) {
    if (kind === 'loaded') {
      if (firstLoad) {
        firstLoad = false;
        const left = [];
        for (let i = 0; i < localStorage.length; i++) if (localStorage.key(i).startsWith(shelf)) left.push(localStorage.key(i));
        for (const k of left) { try { editor.adopt(+k.slice(shelf.length), JSON.parse(localStorage.getItem(k))); } catch (e) { console.warn('unsent text cannot be used', e); } }
      }
      late = null;                    // everything may be different
      repaint();
    } else if (kind === 'text') {
      if (late) late.push(...detail);
      repaint();
    } else if (kind === 'state' || kind === 'role') {
      const reading = connection.role === 'viewer';
      $('state').className = 'state ' + connection.state;
      $('state').textContent = connection.state === 'online' ? (reading ? 'reading' : 'connected') : connection.state === 'refused' ? 'closed: ' + detail : connection.state === 'connecting' ? 'connecting' : 'offline, still writing';
      area.readOnly = reading || connection.state === 'refused';
      if (editor.site || connection.role) area.disabled = false;
    } else if (kind === 'rejected') {
      $('note').textContent = `The server refused an edit (${detail.code}). Copy your text and load the page again.`;
    }
    draw();
  }

  /** Brings the text box up to date. While a letter is being composed (accents, Chinese, Japanese) the box is left alone. */
  function repaint() {
    if (composing) return;
    let start = area.selectionStart, end = area.selectionEnd;
    const now = editor.doc.text();
    if (now !== area.value) {
      const top = area.scrollTop;
      for (const c of late || []) { start = moved(start, c); end = moved(end, c); }
      area.value = now;
      area.setSelectionRange(Math.min(start, now.length), Math.min(end, now.length));
      area.scrollTop = top;
    }
    late = [];
    shown = now;
  }
  const moved = (at, c) => (c.index + c.removed <= at && c.index < at ? at - c.removed + c.inserted.length : c.index < at ? c.index : at);

  function typed() {
    if (composing) return;
    const d = difference(shown, area.value, area.selectionStart);
    if (!d.removed && !d.inserted) return;
    // Text from others that came during a composition is in the document but not in the box: shift by it.
    let { index } = d;
    for (const c of late || []) index = c.index <= index ? index - c.removed + c.inserted.length : index;
    editor.replace(Math.min(Math.max(0, index), editor.doc.length), Math.min(d.removed, editor.doc.length - index), d.inserted);
    shown = area.value;
    repaint();
    connection.flush();
    tellCursor();
    draw();
  }
  area.addEventListener('compositionstart', () => { composing = true; });
  area.addEventListener('compositionend', () => { composing = false; typed(); repaint(); draw(); });
  area.addEventListener('input', typed);
  const history = redo => {
    const before = editor.doc.text();
    if (!(redo ? editor.redo() : editor.undo())) return;
    const now = editor.doc.text(), d = difference(before, now, now.length);
    area.value = shown = now;
    area.setSelectionRange(d.index + d.inserted.length, d.index + d.inserted.length);
    connection.flush(); tellCursor(); draw();
  };
  area.addEventListener('beforeinput', e => { if (e.inputType.startsWith('history')) { e.preventDefault(); history(e.inputType === 'historyRedo'); } });
  area.addEventListener('keydown', e => {
    if (!(e.ctrlKey || e.metaKey) || e.altKey) return;
    const k = e.key.toLowerCase();
    if (k === 'z' || k === 'y') { e.preventDefault(); if (!area.readOnly) history(k === 'y' || e.shiftKey); }
  });
  $('undo').onclick = () => { history(false); area.focus(); };
  $('redo').onclick = () => { history(true); area.focus(); };
  $('cable').onclick = () => {
    const pull = connection.wanted;
    $('cable').setAttribute('aria-pressed', pull);
    $('cable').textContent = pull ? 'Plug it in' : 'Pull the cable';
    if (pull) connection.close(); else connection.open();
  };
  $('share').hidden = info.owner !== sessionStorage.getItem('user');
  $('share').onsubmit = async e => {
    e.preventDefault();
    try {
      await call('PUT', `/documents/${sheet}/members/${encodeURIComponent($('share-with').value)}`, { role: $('share-role').value });
      $('note').textContent = '';
      $('share-with').value = '';
    } catch (x) { $('note').textContent = x.message; }
  };

  // ---------- cursors ----------
  let cursorTimer = null, told = '';
  function tellCursor() {
    if (cursorTimer) return;
    cursorTimer = setTimeout(() => {
      cursorTimer = null;
      const m = { type: 'presence', anchor: editor.doc.nameBefore(area.selectionStart), head: editor.doc.nameBefore(area.selectionEnd) };
      const key = JSON.stringify(m);
      if (key !== told) { connection.say(m); told = connection.state === 'online' ? key : ''; }
    }, 100);
  }
  document.addEventListener('selectionchange', () => { if (document.activeElement === area && !composing) tellCursor(); });
  area.addEventListener('scroll', () => { $('marks').scrollTop = area.scrollTop; });

  // ---------- drawing ----------
  function draw() { if (!drawing) { drawing = true; requestAnimationFrame(() => { drawing = false; paint(); }); } }

  function paint() {
    const others = [...connection.present.values()].filter(p => p.id !== connection.you);
    const text = editor.doc.text(), marks = $('marks');
    const carets = others.filter(p => p.head).map(p => ({ p, at: editor.doc.indexAfter(p.head) })).sort((a, b) => a.at - b.at);
    const parts = [];
    let from = 0;
    for (const { p, at } of carets) {
      parts.push(text.slice(from, at));
      const c = document.createElement('span');
      c.className = 'caret' + (text.lastIndexOf('\n', at - 1) < 0 && at < 60 ? ' top' : '');
      c.dataset.name = p.user;
      c.style.setProperty('--pen', penOf(p.user));
      c.style.borderColor = penOf(p.user);
      parts.push(c);
      from = at;
    }
    marks.replaceChildren(...parts, text.slice(from) + '\n');
    marks.scrollTop = area.scrollTop;

    const names = [...new Set([...connection.present.values()].map(p => p.user))];
    $('writers').replaceChildren(...names.map(n => { const s = document.createElement('span'); s.className = 'writer'; s.textContent = n; s.style.background = penOf(n); return s; }));
    $('n-letters').textContent = editor.doc.length;
    $('n-deleted').textContent = editor.doc.tombstones;
    $('n-blocks').textContent = editor.doc.blocks.length - 1;
    $('n-seq').textContent = connection.seq;
    $('n-site').textContent = editor.site || '–';
    $('n-waiting').textContent = editor.waiting;
    $('undo').disabled = area.readOnly || !editor.undoStack.length;
    $('redo').disabled = area.readOnly || !editor.redoStack.length;
    $('strips').replaceChildren(...editor.doc.blocks.slice(1, 121).map(b => {
      const li = document.createElement('li'), name = document.createElement('b'), what = document.createElement('span');
      li.style.setProperty('--pen', pen(b.site));
      name.textContent = `${b.site}:${b.start}${b.length > 1 ? '–' + (b.start + b.length - 1) : ''}`;
      if (b.text === null) { li.className = 'gone'; what.textContent = `${b.length} deleted`; }
      else what.textContent = b.text.slice(0, 60).replaceAll('\n', '⏎');
      li.append(name, what);
      return li;
    }));
  }

  window.galley = { editor, connection };        // for the browser test, and for the curious
  connection.open();
  area.focus();
}

async function start() {
  if (query.get('user') && query.get('user') !== sessionStorage.getItem('user')) await signIn(query.get('user'));
  if (sheet && sessionStorage.getItem('token')) {
    try { return await press(); } catch (e) {
      if (e.status === 401) sessionStorage.clear();
      $('desk-note').textContent = e.message;
    }
  }
  return desk();
}
start().catch(e => { $('desk').hidden = false; $('desk-note').textContent = e.message; });
