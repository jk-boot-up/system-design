'use strict';
const $ = s => document.querySelector(s), api = '/api/v1';
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text !== undefined) e.textContent = text; return e; };
let source, seq = 0;

async function call(method, path, body, who, operator = false) {
  const headers = { 'Content-Type': 'application/json' };
  if (who) {
    const t = await (await fetch(api + '/dev/token', { method: 'POST', headers, body: JSON.stringify({ account: who, operator }) })).json();
    headers.Authorization = 'Bearer ' + t.token;
  }
  const r = await fetch(api + path, { method, headers, body: body && JSON.stringify(body) });
  const d = await r.json();
  if (d.eventSeq) seq = Math.max(seq, d.eventSeq);
  return d;
}

function book(b) {
  $('#last').textContent = b.lastPrice;
  $('#halt').hidden = !b.halted;
  const most = Math.max(1, ...b.bids.concat(b.asks).map(l => l.quantity));
  const row = (l, side) => {
    const r = el('div', 'row ' + side), bar = el('i');
    bar.style.width = 100 * l.quantity / most + '%';
    r.append(bar, el('span', '', l.price), el('span', '', l.quantity), el('span', '', l.orders));
    r.onclick = () => { $('[name=price]').value = l.price; };
    return r;
  };
  $('#book').replaceChildren(...b.asks.slice().reverse().map(l => row(l, 'sell')), el('div', 'mid', b.lastPrice), ...b.bids.map(l => row(l, 'buy')));
}

function trades(list) {
  for (const t of list) $('#trades').prepend(el('li', t.takerSide.toLowerCase(), `${t.at.slice(11, 19)}   ${t.price}   ${t.quantity}`));
  while ($('#trades').children.length > 100) $('#trades').lastChild.remove();
}

async function chart() {
  const c = await call('GET', `/market/${$('#symbol').value}/candles?count=60`);
  const svg = $('#chart'), NS = 'http://www.w3.org/2000/svg';
  const make = (tag, a, text) => { const e = document.createElementNS(NS, tag); for (const k in a) e.setAttribute(k, a[k]); if (text) e.textContent = text; svg.append(e); };
  svg.replaceChildren();
  if (!c.length) return make('text', { x: 20, y: 40, fill: 'currentColor' }, 'No trades yet.');
  const hi = Math.max(...c.map(x => +x.high)), lo = Math.min(...c.map(x => +x.low)), pad = Math.max(.02, (hi - lo) * .08), most = Math.max(...c.map(x => x.volume));
  const y = p => 230 - 215 * (p - lo + pad) / (hi - lo + 2 * pad), w = 650 / 60;
  c.forEach((x, i) => {
    const color = +x.close >= +x.open ? 'var(--buy)' : 'var(--sell)', at = 6 + i * w, top = Math.min(y(+x.open), y(+x.close));
    make('line', { x1: at + w / 2 - 1, x2: at + w / 2 - 1, y1: y(+x.high), y2: y(+x.low), stroke: color });
    make('rect', { x: at, y: top, width: w - 3, height: Math.max(1.5, Math.abs(y(+x.open) - y(+x.close))), fill: color });
    make('rect', { x: at, y: 312 - 60 * x.volume / most, width: w - 3, height: 60 * x.volume / most, fill: color, opacity: .4 });
  });
  for (const p of [hi, (hi + lo) / 2, lo]) make('text', { x: 664, y: y(p) + 4, fill: 'currentColor', 'font-size': 12 }, p.toFixed(2));
}

async function mine() {
  const who = +$('[name=account]').value;
  const [orders, money] = await Promise.all([call('GET', `/orders?limit=12&minSeq=${seq}`, null, who), call('GET', `/account?minSeq=${seq}`, null, who)]);
  if (!Array.isArray(orders)) return;
  const head = el('tr');
  for (const h of ['Order', 'Instrument', 'Side', 'Price', 'Filled', 'Average', 'Status', '']) head.append(el('th', '', h));
  $('#mine').replaceChildren(head, ...orders.map(o => {
    const r = el('tr');
    for (const v of [o.orderId, o.symbol, o.side, o.price, `${o.filled} of ${o.quantity}`, o.averagePrice || '', o.status + (o.reason ? ' · ' + o.reason : '')]) r.append(el('td', '', v));
    const last = el('td');
    if (o.status === 'OPEN') { const b = el('button', '', 'Cancel'); b.onclick = async () => { await call('DELETE', '/orders/' + o.orderId, null, who); mine(); }; last.append(b); }
    r.append(last);
    return r;
  }));
  $('#money').textContent = `Cash ${money.cash}, of which reserved ${money.reserved}. Shares: ${Object.entries(money.shares).map(([s, n]) => s + ' ' + n).join(', ') || 'none'}.`;
}

function listen() {
  if (source) source.close();
  $('#trades').replaceChildren();
  source = new EventSource(`${api}/market/${$('#symbol').value}/stream`);
  source.addEventListener('book', e => book(JSON.parse(e.data)));
  source.addEventListener('trades', e => trades(JSON.parse(e.data)));
  source.onopen = () => { $('#live').textContent = 'live'; };
  source.onerror = () => { $('#live').textContent = 'reconnecting'; };
  chart();
}

$('#form').onsubmit = async e => {
  e.preventDefault();
  const f = new FormData(e.target), type = f.get('type');
  const o = { clientOrderId: 1 + Math.floor(Math.random() * 2e9), symbol: $('#symbol').value, side: f.get('side'), type, quantity: +f.get('quantity') };
  if (type !== 'MARKET') o.price = f.get('price');
  const a = await call('POST', '/orders', o, +f.get('account'));
  $('#answer').textContent = a.code ? `${a.code}: ${a.detail}` : `Order ${a.orderId}: ${a.status}, ${a.filled} filled${a.averagePrice ? ' at ' + a.averagePrice : ''}, ${a.open} open`;
  mine();
};
$('#fund').onclick = async () => {
  const who = +$('[name=account]').value, ref = 1 + Math.floor(Math.random() * 2e9);
  await call('POST', `/admin/accounts/${who}/deposits`, { reference: ref, amount: '100000.00' }, 1, true);
  await call('POST', `/admin/accounts/${who}/deposits`, { reference: ref + 1, symbol: $('#symbol').value, amount: '1000' }, 1, true);
  mine();
};
$('#symbol').onchange = listen;
call('GET', '/market').then(list => {
  for (const i of list) { const o = el('option', '', `${i.symbol} · ${i.name}`); o.value = i.symbol; $('#symbol').append(o); }
  listen();
  mine();
  setInterval(chart, 5000);
});
