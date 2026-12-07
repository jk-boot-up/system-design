#!/usr/bin/env node
// Renders every Markdown file of this system to an HTML file next to it (Node version of md2html.py; no Python packages needed).
//  * Diagram <picture> elements become images that follow the page theme (light or dark SVG).
//  * Links to .md files are rewritten to .html.
//  * Each page has the light / medium / dark theme switch used across the project.
// Usage: node md2html.mjs [path ...]   (default: the whole system folder)
import { readFileSync, writeFileSync, readdirSync, statSync, existsSync } from 'node:fs';
import { dirname, join, resolve, relative, basename, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const here = dirname(fileURLToPath(import.meta.url));
const require = createRequire(process.env.MD_NODE_MODULES_FROM || join(here, 'diagrams', 'package.json'));
const MarkdownIt = require('markdown-it');
const ROOT = resolve(process.env.SYSTEM_ROOT || join(here, '..'));
const SKIP = new Set(['.git', '.gradle', 'build', 'node_modules', '.venv', 'venv', '__pycache__', 'vendor', 'bin']);
const TEMPLATE = readFileSync(join(here, 'md2html_template.html'), 'utf8');
const SYSTEM = (readFileSync(join(ROOT, 'README.md'), 'utf8').match(/^#\s+(.+)$/m) || [, basename(ROOT)])[1].trim();

const md = new MarkdownIt({ html: true, linkify: false });
const esc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const slug = t => t.toLowerCase().replace(/<[^>]+>/g, '').replace(/[^\w\s-]/g, '').trim().replace(/[\s]+/g, '-');

// heading ids and permalinks (depth 2-3), as the Python toc extension did
md.core.ruler.push('heading_ids', state => {
  const used = new Map();
  const toks = state.tokens;
  for (let i = 0; i < toks.length; i++) {
    const t = toks[i];
    if (t.type !== 'heading_open') continue;
    const text = toks[i + 1].content;
    let id = slug(text) || 'section';
    const n = used.get(id) || 0; used.set(id, n + 1);
    if (n) id += '_' + n;
    t.attrSet('id', id);
    if (t.tag === 'h2' || t.tag === 'h3') {
      const link = new state.Token('html_inline', '', 0);
      link.content = ` <a class="headerlink" href="#${id}" title="Permanent link">#</a>`;
      toks[i + 1].children.push(link);
    }
  }
});

const PICTURE = /<picture>\s*<source media="\(prefers-color-scheme: dark\)" srcset="([^"]+)">\s*<img alt="([^"]*)" src="([^"]+)">\s*<\/picture>/gs;
const themed = body => body.replace(PICTURE, (_, dark, alt, light) =>
  `<figure class="diagram"><img alt="${alt}" src="${light}" data-light="${light}" data-dark="${dark}" loading="lazy"></figure>`);

function render(path) {
  const text = readFileSync(path, 'utf8');
  let body = themed(md.render(text));
  body = body.replace(/href="(?!https?:\/\/|mailto:)([^"#]*?)\.md(#[^"]*)?"/g, (_, p, h) => `href="${p}.html${h || ''}"`);
  body = body.replace(/href="(?!https?:\/\/|mailto:|#)([^"]+\/)"/g, (m, p) => {
    const t = resolve(dirname(path), p);
    return existsSync(t) && statSync(t).isDirectory() && existsSync(join(t, 'README.md')) ? `href="${p.replace(/\/$/, '')}/README.html"` : m;
  });
  const title = (text.match(/^#\s+(.+)$/m) || [, basename(path, '.md')])[1].trim();
  const depth = relative(ROOT, path).split(sep).length - 1;
  const home = '../'.repeat(depth) + 'README.html';
  writeFileSync(path.replace(/\.md$/, '.html'), TEMPLATE
    .replace('__TITLE__', () => esc(title)).replace('__SYSTEM__', () => esc(SYSTEM)).replace('__HOME__', () => home)
    .replace('__SOURCE__', () => basename(path)).replace('__BODY__', () => body));
}

function* walk(p) {
  if (statSync(p).isFile()) { if (p.endsWith('.md')) yield p; return; }
  for (const e of readdirSync(p, { withFileTypes: true })) {
    if (e.isDirectory() && !SKIP.has(e.name)) yield* walk(join(p, e.name));
    else if (e.isFile() && e.name.endsWith('.md')) yield join(p, e.name);
  }
}
const targets = process.argv.slice(2).map(a => resolve(a));
const files = [...new Set((targets.length ? targets : [ROOT]).flatMap(t => [...walk(t)]))].sort();
files.forEach(render);
console.log(`rendered ${files.length} markdown files to html`);
