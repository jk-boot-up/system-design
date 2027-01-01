/*
 * The document in the browser: the same algorithm as SequenceDoc.java, and recorded sessions prove that both read the same text.
 * Every character has a name (site, counter). Names form a tree; reading a node means its left children, itself, its right children.
 * Runs that were typed together are one block. The blocks stand in a plain array: a few thousand of them are scanned faster than a tree is built.
 *
 * Operations are arrays, exactly as they travel:
 *   insert [0 left | 1 right, counter, parent site, parent counter, text]     delete [2, counter, site, start, length, …]
 */
const LEFT = 0, RIGHT = 1, DELETE = 2;

export const span = op => (op[0] === DELETE ? 1 : op[4].length);
export const nextOf = ops => { const last = ops[ops.length - 1]; return last[1] + span(last); };

const byName = (a, b) => a.site - b.site || a.start - b.start;

export class TextDoc {
  constructor() {
    this.root = { site: 0, start: 0, length: 1, parentSite: -1, parentCounter: -1, side: RIGHT, text: null, left: [], right: [] };
    this.blocks = [this.root];
    this.bySite = new Map([[0, [this.root]]]);
    this.length = 0;
    this.tombstones = 0;
  }

  static fromBlocks(list) {
    const doc = new TextDoc();
    const added = list.map(([side, site, start, parentSite, parentCounter, content]) => {
      const text = typeof content === 'string' ? content : null;
      const b = { site, start, length: text === null ? content : text.length, parentSite, parentCounter, side, text, left: [], right: [] };
      doc.blocks.push(b);
      if (text === null) doc.tombstones += b.length; else doc.length += b.length;
      if (!doc.bySite.has(site)) doc.bySite.set(site, []);
      doc.bySite.get(site).push(b);
      return b;
    });
    for (const run of doc.bySite.values()) run.sort(byName);
    for (const b of added) addChild(doc.blockOf(b.parentSite, b.parentCounter), b);
    return doc;
  }

  text() {
    let s = '';
    for (const b of this.blocks) if (b.text !== null) s += b.text;
    return s;
  }

  lookup(site, counter) {
    const run = this.bySite.get(site);
    if (!run) return null;
    let lo = 0, hi = run.length - 1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1, b = run[mid];
      if (counter < b.start) hi = mid - 1;
      else if (counter >= b.start + b.length) lo = mid + 1;
      else return b;
    }
    return null;
  }

  blockOf(site, counter) {
    const b = this.lookup(site, counter);
    if (!b) throw new Error(`character ${site}:${counter} is not known here`);
    return b;
  }

  isVisible(site, counter) {
    const b = this.lookup(site, counter);
    return b !== null && b.text !== null;
  }

  before(block) {
    let n = 0;
    for (const b of this.blocks) { if (b === block) return n; if (b.text !== null) n += b.length; }
    throw new Error('not a block of this document');
  }

  /** The block with the visible character at an index, and the place inside it. */
  find(index) {
    let rest = index;
    for (let i = 0; i < this.blocks.length; i++) {
      const b = this.blocks[i];
      if (b.text === null) continue;
      if (rest < b.length) return { i, b, offset: rest };
      rest -= b.length;
    }
    throw new RangeError(`index ${index} of ${this.length}`);
  }

  /** The name of the character to the left of an index: what a cursor holds on to. */
  nameBefore(index) {
    if (index <= 0) return [0, 0];
    const { b, offset } = this.find(index - 1);
    return [b.site, b.start + offset];
  }

  indexAfter([site, counter]) {
    const b = this.lookup(site, counter);
    if (!b) return 0;
    return this.before(b) + (b.text === null ? 0 : counter - b.start + 1);
  }

  // ---------- from positions to names ----------

  insertOp(counter, [site, at], text) {
    const b = this.blockOf(site, at);
    if (at < b.start + b.length - 1) return [LEFT, counter, site, at + 1, text];
    if (b.right.length === 0) return [RIGHT, counter, site, at, text];
    const next = this.blocks[this.blocks.indexOf(b) + 1];
    return [LEFT, counter, next.site, next.start, text];
  }

  rangesAt(index, count) {
    const ranges = [];
    let { i, offset } = this.find(index);
    for (let rest = count; rest > 0; i++) {
      const b = this.blocks[i];
      if (!b) throw new RangeError(`${count} characters at ${index} of ${this.length}`);
      if (b.text === null) continue;
      const n = Math.min(rest, b.length - offset);
      pushRange(ranges, b.site, b.start + offset, n);
      rest -= n;
      offset = 0;
    }
    return ranges;
  }

  visibleText([site, start, length]) {
    let s = '';
    for (let at = start; at < start + length;) {
      const b = this.blockOf(site, at), end = Math.min(start + length, b.start + b.length);
      if (b.text !== null) s += b.text.slice(at - b.start, end - b.start);
      at = end;
    }
    return s;
  }

  // ---------- applying ----------

  /** Returns what happened to the visible text: [{ index, removed, inserted }]. */
  apply(site, op) {
    return op[0] === DELETE ? this.erase(op) : [this.integrate(site, op)];
  }

  integrate(site, [side, counter, parentSite, parentCounter, text]) {
    let p = this.blockOf(parentSite, parentCounter);
    this.length += text.length;
    if (side === RIGHT && p.site === site && p.start + p.length === counter && parentCounter === counter - 1 && p.right.length === 0 && p.text !== null) {
      const index = this.before(p) + p.length;
      p.text += text;
      p.length += text.length;
      return { index, removed: 0, inserted: text };
    }
    if (side === RIGHT) this.split(p, parentCounter + 1);
    else p = this.split(p, parentCounter);
    const b = { site, start: counter, length: text.length, parentSite, parentCounter, side, text, left: [], right: [] };
    const place = addChild(p, b), siblings = side === LEFT ? p.left : p.right;
    let at;
    if (place + 1 < siblings.length) at = this.blocks.indexOf(first(siblings[place + 1]));
    else if (side === LEFT) at = this.blocks.indexOf(p);
    else at = this.blocks.indexOf(place === 0 ? p : last(siblings[place - 1])) + 1;
    this.blocks.splice(at, 0, b);
    this.index(b);
    return { index: this.before(b), removed: 0, inserted: text };
  }

  erase(op) {
    const changes = [];
    for (let k = 2; k < op.length; k += 3) {
      const site = op[k], end = op[k + 1] + op[k + 2];
      for (let at = op[k + 1]; at < end;) {
        let b = this.blockOf(site, at);
        const stop = Math.min(end, b.start + b.length);
        if (b.text !== null) {
          b = this.split(b, at);
          this.split(b, stop);
          changes.push({ index: this.before(b), removed: b.length, inserted: '' });
          b.text = null;
          this.length -= b.length;
          this.tombstones += b.length;
          if (b.right.length === 1) this.join(b, b.right[0]);
          if (b.side === RIGHT && b.parentSite === b.site && b.parentCounter === b.start - 1) this.join(this.lookup(b.site, b.start - 1), b);
        }
        at = stop;
      }
    }
    return changes;
  }

  split(b, counter) {
    if (counter <= b.start || counter >= b.start + b.length) return b;
    const head = counter - b.start;
    const tail = { site: b.site, start: counter, length: b.length - head, parentSite: b.site, parentCounter: counter - 1, side: RIGHT,
      text: b.text === null ? null : b.text.slice(head), left: [], right: b.right };
    b.right = [tail];
    b.length = head;
    if (b.text !== null) b.text = b.text.slice(0, head);
    this.blocks.splice(this.blocks.indexOf(b) + 1, 0, tail);
    this.index(tail);
    return tail;
  }

  join(a, b) {
    if (a.text !== null || b.text !== null || a === this.root || a.site !== b.site || a.start + a.length !== b.start
      || a.right.length !== 1 || a.right[0] !== b || b.left.length > 0) return;
    this.blocks.splice(this.blocks.indexOf(b), 1);
    const run = this.bySite.get(b.site);
    run.splice(run.indexOf(b), 1);
    a.length += b.length;
    a.right = b.right;
  }

  index(b) {
    let run = this.bySite.get(b.site);
    if (!run) this.bySite.set(b.site, run = []);
    let i = run.length;
    while (i > 0 && run[i - 1].start > b.start) i--;
    run.splice(i, 0, b);
  }
}

function addChild(p, b) {
  const siblings = b.side === LEFT ? p.left : p.right;
  let i = siblings.length;
  while (i > 0 && byName(siblings[i - 1], b) > 0) i--;
  siblings.splice(i, 0, b);
  return i;
}
const first = b => { while (b.left.length) b = b.left[0]; return b; };
const last = b => { while (b.right.length) b = b.right[b.right.length - 1]; return b; };

function pushRange(ranges, site, start, length) {
  const l = ranges[ranges.length - 1];
  if (l && l[0] === site && l[1] + l[2] === start) l[2] += length;
  else ranges.push([site, start, length]);
}

const MAX_TEXT = 10_000, MAX_UPDATE_TEXT = 40_000, MAX_UPDATE_OPS = 1_000, TYPING_PAUSE_MS = 800;
const isLow = code => code >= 0xDC00 && code <= 0xDFFF;

/**
 * One person's side: turns edits into operations, keeps them until the server has stored them, and undoes this person's edits only.
 * At most one update is on its way; what is typed meanwhile travels together in the next one. So a slow line means larger updates, not more of them.
 */
export class Editor {
  constructor({ now = () => Date.now(), onPending = () => {} } = {}) {
    this.now = now;
    this.onPending = onPending;
    this.doc = new TextDoc();
    this.versions = new Map();
    this.site = 0;
    this.pending = [];          // [{ site, ops }], oldest first
    this.inFlight = null;       // { site, next }
    this.undoStack = [];
    this.redoStack = [];
    this.replacedBy = new Map();
    this.typed = { at: -Infinity, end: -1 };
  }

  get waiting() { return this.pending.reduce((n, p) => n + p.ops.reduce((m, op) => m + span(op), 0), 0); }

  next(site) { return this.versions.get(site) || 0; }

  /** Takes the whole document from the server and puts back on top what the server does not have yet. */
  load(snapshot) {
    this.doc = TextDoc.fromBlocks(snapshot.blocks);
    this.versions = new Map();
    for (let i = 0; i < snapshot.versions.length; i += 2) this.versions.set(snapshot.versions[i], snapshot.versions[i + 1]);
    const mine = this.pending;
    this.pending = [];
    for (const p of mine) this.adopt(p.site, p.ops);
  }

  /** Operations of an earlier page, or of this one, that were not confirmed. What the document has already is left out. */
  adopt(site, ops) {
    const rest = after(site, ops, this.next(site));
    if (!rest.length) return this.onPending(site);
    for (const op of rest) this.doc.apply(site, op);
    this.versions.set(site, nextOf(rest));
    this.pending.push({ site, ops: rest });
    this.onPending(site);
  }

  // ---------- local edits ----------

  replace(index, removed, text) {
    if (removed > 0) this.erase(index, removed);
    if (text) this.insert(index, text);
  }

  insert(index, text) {
    let left = this.doc.nameBefore(index);
    for (let at = 0; at < text.length;) {
      let end = Math.min(text.length, at + MAX_TEXT);
      if (end < text.length && isLow(text.charCodeAt(end))) end--;
      const op = this.doc.insertOp(this.next(this.site), left, text.slice(at, end));
      this.remember(op);
      this.own([op]);
      left = [this.site, op[1] + span(op) - 1];
      at = end;
    }
    this.redoStack = [];
  }

  erase(index, count) {
    const ranges = this.doc.rangesAt(index, count);
    this.undoStack.push({ removed: ranges.map(r => ({ range: r, text: this.doc.visibleText(r) })) });
    this.redoStack = [];
    this.typed.end = -1;
    this.own([[DELETE, this.next(this.site), ...ranges.flat()]]);
  }

  remember(op) {
    const now = this.now(), top = this.undoStack[this.undoStack.length - 1];
    const goesOn = op[0] === RIGHT && op[2] === this.site && op[3] === this.typed.end && now - this.typed.at < TYPING_PAUSE_MS;
    if (goesOn && top && top.added) pushRange(top.added, this.site, op[1], op[4].length);
    else this.undoStack.push({ added: [[this.site, op[1], op[4].length]] });
    this.typed = { at: now, end: op[1] + op[4].length - 1 };
  }

  own(ops) {
    for (const op of ops) this.doc.apply(this.site, op);
    this.versions.set(this.site, nextOf(ops));
    this.enqueue(ops);
  }

  enqueue(ops) {
    let tail = this.pending[this.pending.length - 1];
    if (!tail || tail.site !== this.site) this.pending.push(tail = { site: this.site, ops: [] });
    for (const op of ops) {
      const l = tail.ops[tail.ops.length - 1];
      const unsent = l && !(this.inFlight && this.inFlight.site === this.site && l[1] < this.inFlight.next);
      if (unsent && op[0] === RIGHT && l[0] !== DELETE && op[2] === this.site && op[3] === op[1] - 1 && l[1] + l[4].length === op[1]
        && l[4].length + op[4].length <= MAX_TEXT) l[4] += op[4];
      else tail.ops.push(op.slice());
    }
    this.onPending(this.site);
  }

  undo() { return this.revert(this.undoStack, this.redoStack); }
  redo() { return this.revert(this.redoStack, this.undoStack); }

  revert(from, to) {
    this.typed.end = -1;
    while (from.length) {
      const entry = from.pop();
      if (entry.added ? this.removeAgain(entry.added, to) : this.typeAgain(entry.removed, to)) return true;
    }
    return false;
  }

  removeAgain(added, to) {
    const visible = [];
    for (const [site, start, length] of added) {
      for (let c = start; c < start + length; c++) {
        let name = site + ':' + c;
        while (this.replacedBy.has(name)) name = this.replacedBy.get(name);
        const [s, k] = name.split(':').map(Number);
        if (this.doc.isVisible(s, k)) pushRange(visible, s, k, 1);
      }
    }
    if (!visible.length) return false;
    to.push({ removed: visible.map(r => ({ range: r, text: this.doc.visibleText(r) })) });
    this.own([[DELETE, this.next(this.site), ...visible.flat()]]);
    return true;
  }

  typeAgain(removed, to) {
    const added = [];
    for (const { range: [site, start, length], text } of removed) {
      const op = this.doc.insertOp(this.next(this.site), [site, start + length - 1], text);
      for (let i = 0; i < length; i++) this.replacedBy.set(site + ':' + (start + i), this.site + ':' + (op[1] + i));
      this.own([op]);
      added.push([this.site, op[1], length]);
    }
    to.push({ added });
    return true;
  }

  // ---------- to and from the server ----------

  /** The next update to send, or null if one is on its way or nothing waits. */
  take() {
    if (this.inFlight || !this.pending.length) return null;
    const { site, ops } = this.pending[0];
    let n = 0, chars = 0;
    while (n < ops.length && n < MAX_UPDATE_OPS) {
      chars += ops[n][0] === DELETE ? 0 : ops[n][4].length;
      if (n > 0 && chars > MAX_UPDATE_TEXT) break;
      n++;
    }
    const part = ops.slice(0, n);
    this.inFlight = { site, next: nextOf(part) };
    return { type: 'update', site, ops: part.map(op => op.slice()) };
  }

  confirmed(site, next) {
    for (const p of this.pending) if (p.site === site) p.ops = after(site, p.ops, next);
    this.pending = this.pending.filter(p => p.ops.length);
    if (this.inFlight && this.inFlight.site === site && next >= this.inFlight.next) this.inFlight = null;
    this.onPending(site);
  }

  /** The connection broke or the server asked for it: whatever was on its way is sent again. */
  again() { this.inFlight = null; }

  /** One item of the server's log. Our own come back as a receipt, or in full after a new connection. */
  receive(item) {
    const changes = [];
    if (item.ops) {
      const rest = after(item.site, item.ops, this.next(item.site));
      for (const op of rest) changes.push(...this.doc.apply(item.site, op));
      if (rest.length) this.versions.set(item.site, nextOf(rest));
    }
    this.confirmed(item.site, item.next ?? nextOf(item.ops));
    return changes;
  }
}

/** The operations from a counter on; typed text may be cut in the middle. */
function after(site, ops, counter) {
  const rest = [];
  for (const op of ops) {
    if (op[1] + span(op) <= counter) continue;
    if (op[1] < counter) rest.push([RIGHT, counter, site, counter - 1, op[4].slice(counter - op[1])]);
    else rest.push(op);
  }
  return rest;
}

/**
 * What changed between two texts, given where the cursor is afterwards. The cursor decides which of three equal letters is the new one. The two halves
 * of a character pair are never separated: 😀 and 😁 begin with the same half.
 */
export function difference(before, now, caret) {
  const most = Math.min(before.length, now.length);
  let tail = 0;
  while (tail < Math.min(most, now.length - caret) && before[before.length - 1 - tail] === now[now.length - 1 - tail]) tail++;
  let head = 0;
  while (head < most - tail && before[head] === now[head]) head++;
  while (tail < most - head && before[before.length - 1 - tail] === now[now.length - 1 - tail]) tail++;
  if (tail > 0 && (isLow(now.charCodeAt(now.length - tail)) || isLow(before.charCodeAt(before.length - tail)))) tail--;
  if (head > 0 && (isLow(now.charCodeAt(head)) || isLow(before.charCodeAt(head)))) head--;
  return { index: head, removed: before.length - head - tail, inserted: now.slice(head, now.length - tail) };
}
