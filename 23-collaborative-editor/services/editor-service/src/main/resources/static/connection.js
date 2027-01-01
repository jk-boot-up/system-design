/*
 * Keeps an Editor in step with the servers over a WebSocket. Any server will do: the client says how far it has read, and gets the rest.
 * Used by the page, and by the load test in Node.js.
 */
const PING_MS = 15_000, STAY_AWAY = new Set([4400, 4401, 4403, 4404]);

export class Connection {
  /**
   * servers: ['http://…', …]; events: onChange(kind, detail) with kind state | text | loaded | presence | role | rejected
   */
  constructor({ servers, document, token, editor, onChange = () => {}, WebSocketClass = globalThis.WebSocket, random = Math.random }) {
    Object.assign(this, { servers, document, token, editor, onChange, WebSocketClass, random });
    this.seq = 0;
    this.server = 0;
    this.failures = 0;
    this.state = 'offline';
    this.present = new Map();
    this.wanted = false;
  }

  open() { this.wanted = true; this.connect(); }

  /** On purpose, as when the lid of a laptop closes. Typing goes on. */
  close() {
    this.wanted = false;
    clearTimeout(this.timer);
    if (this.socket) this.socket.close(1000);
    this.lost();
  }

  connect() {
    clearTimeout(this.timer);
    this.set('connecting');
    const url = this.servers[this.server % this.servers.length].replace(/^http/, 'ws') + '/ws';
    const socket = this.socket = new this.WebSocketClass(url);
    socket.onopen = () => socket.send(JSON.stringify({ type: 'hello', token: this.token, doc: this.document, seq: this.seq, site: this.editor.site }));
    socket.onmessage = e => { if (socket === this.socket) this.hear(JSON.parse(e.data)); };
    socket.onclose = e => {
      if (socket !== this.socket) return;
      this.lost();
      if (STAY_AWAY.has(e.code)) { this.wanted = false; this.set('refused', e.reason); return; }
      if (!this.wanted) return;
      this.server++;                                    // perhaps this server is the problem
      // everybody whose server died comes back at once; a random wait spreads them
      const wait = Math.min(10_000, 200 * 2 ** this.failures++) * (0.5 + this.random());
      this.timer = setTimeout(() => this.connect(), wait);
    };
    socket.onerror = () => {};
  }

  lost() {
    this.socket = null;
    clearInterval(this.pinger);
    this.editor.again();
    this.present.clear();
    this.onChange('presence');
    this.set('offline');
  }

  set(state, detail) {
    this.state = state;
    this.onChange('state', detail);
  }

  say(message) { if (this.state === 'online') this.socket.send(JSON.stringify(message)); }

  hear(m) {
    switch (m.type) {
      case 'welcome':
        this.you = m.you;
        this.role = m.role;
        if (m.site) this.editor.site = m.site;
        if (m.snapshot) { this.editor.load(m.snapshot); this.seq = m.seq; this.onChange('loaded'); }
        else this.items(m.items);
        this.present = new Map(m.present.map(p => [p.id, p]));
        this.failures = 0;
        this.onChange('presence');
        this.set('online');
        this.pinger = setInterval(() => this.say({ type: 'ping' }), PING_MS);
        this.flush();
        break;
      case 'updates': this.items(m.items); this.flush(); break;
      case 'stored': this.editor.confirmed(m.site, m.next); this.onChange('text', []); this.flush(); break;
      case 'retry': setTimeout(() => { this.editor.again(); this.flush(); }, m.afterMs * (0.5 + this.random())); break;
      case 'presence':
        for (const p of m.changed) this.present.set(p.id, p);
        for (const id of m.gone) this.present.delete(id);
        this.onChange('presence');
        break;
      case 'role': this.role = m.role; this.onChange('role'); break;
      case 'error': this.onChange('rejected', m); break;
    }
  }

  items(items) {
    const changes = [];
    for (const item of items) {
      if (item.seq <= this.seq) continue;
      if (item.seq !== this.seq + 1) { this.socket.close(4000, 'a gap in the log'); return; }      // must not happen; a new connection repairs it
      changes.push(...this.editor.receive(item));
      this.seq = item.seq;
    }
    this.onChange('text', changes);
  }

  /** Call after every edit. */
  flush() {
    if (this.state !== 'online') return;
    const update = this.editor.take();
    if (update) this.say(update);
  }
}
