// Reads Mapbox vector tiles: the counterpart of Mvt.java. A tile is a list of layers; a layer has features, and tables of keys and values they share.
export function readTile(buffer) {
  const layers = {};
  const top = new Reader(new Uint8Array(buffer));
  top.each(() => { const l = layer(top.sub()); layers[l.name] = l.features; });
  return layers;
}

class Reader {
  constructor(bytes, at = 0, end = bytes.length) { this.b = bytes; this.at = at; this.end = end; }
  varint() { let v = 0, m = 1, x; do { x = this.b[this.at++]; v += (x & 127) * m; m *= 128; } while (x > 127); return v; }
  sub() { const n = this.varint(); this.at += n; return new Reader(this.b, this.at - n, this.at); }
  text() { return new TextDecoder().decode(this.b.subarray(this.at, this.end)); }
  each(f) { while (this.at < this.end) f(this.varint() >> 3); }
}

function layer(r) {
  const keys = [], values = [], raw = [];
  let name = '';
  r.each(field => {
    if (field === 1) name = r.sub().text();
    else if (field === 2) raw.push(r.sub());
    else if (field === 3) keys.push(r.sub().text());
    else if (field === 4) { const v = r.sub(); v.each(f => values.push(f === 1 ? v.sub().text() : v.varint())); }
    else r.varint();
  });
  return { name, features: raw.map(f => feature(f, keys, values)) };
}

function feature(r, keys, values) {
  const out = { type: 0, parts: [] };
  r.each(field => {
    if (field === 2) { const t = r.sub(); while (t.at < t.end) { const k = keys[t.varint()]; out[k === 'type' ? 'kind' : k] = values[t.varint()]; } }
    else if (field === 3) out.type = r.varint();
    else if (field === 4) {
      const g = r.sub();
      let x = 0, y = 0;
      while (g.at < g.end) {
        const c = g.varint(), op = c & 7;
        if (op === 7) continue;
        for (let n = c >> 3; n > 0; n--) {
          const dx = g.varint(), dy = g.varint();
          x += (dx >> 1) ^ -(dx & 1);
          y += (dy >> 1) ^ -(dy & 1);
          if (op === 1) out.parts.push([]);
          out.parts[out.parts.length - 1].push(x, y);
        }
      }
    } else r.varint();
  });
  return out;
}
