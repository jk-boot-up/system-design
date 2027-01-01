// Title and snippet arrive as escaped HTML with <em> marks only; every other value is set as plain text.
const $ = id => document.getElementById(id);
const add = (parent, tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text !== undefined) e.textContent = text; parent.append(e); return e; };
async function search(q) {
  const r = await fetch('/v1/search?q=' + encodeURIComponent(q)), a = await r.json();
  $('out').replaceChildren();
  if (!r.ok) { $('info').textContent = a.detail; return; }
  $('info').textContent = [`${a.matchedExactly ? '' : 'at least '}${a.matched} pages in ${a.tookMs} ms${a.cached ? ', from the cache' : ''}`,
    a.searchedFor && `nothing for "${a.query}", showing "${a.searchedFor}"`, a.didYouMean && `did you mean "${a.didYouMean}"?`, a.relaxed && 'no page has all words; these have some of them',
    a.duplicatesHidden && `${a.duplicatesHidden} copies hidden`, a.partial && `only ${a.shardsAnswered} of ${a.shards} shards answered in time`].filter(Boolean).join(' · ');
  for (const h of a.results) {
    const box = add($('out'), 'article');
    add(box, 'h2').innerHTML = h.title;
    add(box, 'div', 'url', h.url);
    add(box, 'p').innerHTML = h.snippet;
    add(box, 'div', 'score', `score ${h.score.toFixed(2)} = words ${h.textScore.toFixed(2)} + links ${h.linkScore.toFixed(2)}`);
  }
}
$('f').onsubmit = e => { e.preventDefault(); const q = $('q').value.trim(); if (q) { history.replaceState(null, '', '?q=' + encodeURIComponent(q)); search(q); } };
const start = new URLSearchParams(location.search).get('q');
if (start) { $('q').value = start; search(start); }
