// Builds the TwerkOS website into site/dist for GitHub Pages: the landing page (index.body.html) and
// every docs/*.md rendered in the same style, with links between docs kept and links to other files
// of the repository pointed at GitHub.
//   cd site && npm install && npm run build      # npm run serve: http://localhost:8099
import { cpSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Marked } from 'marked';

const SITE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(SITE, '..');
const DOCS = join(ROOT, 'docs');
const OUT = join(SITE, 'dist');
const REPO = 'https://github.com/xgp/TwerkOS';
/** Where GitHub Pages serves the site (for absolute links such as the social preview image). */
const SITE_URL = process.env.SITE_URL ?? 'https://xgp.github.io/TwerkOS/';

/** The docs in the sidebar, by group. A docs/*.md not listed here is still built, under "More". */
const GROUPS = [
  ['Start', ['quickstart']],
  ['Migrate from WorkOS', ['migrating-from-workos', 'migration-connection-file']],
  ['Run it', ['production', 'docker', 'templates']],
  ['Reference', ['supported-operations', 'not-implemented', 'admin-ui-differences', 'data-model']],
];

const escape = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
/** GitHub's heading anchors: lower case, punctuation dropped, spaces as hyphens. */
const slug = (text) => text.toLowerCase().replace(/<[^>]+>/g, '').replace(/[^\p{L}\p{N}\s-]/gu, '').trim().replace(/\s/g, '-');

/** A link in docs/<name>.md, as the built page should have it. */
function href(link) {
  if (/^([a-z]+:|#)/i.test(link)) return link;
  const [path, hash = ''] = link.split('#');
  const anchor = hash ? '#' + hash : '';
  const target = resolve(DOCS, path);
  if (dirname(target) === DOCS && target.endsWith('.md')) return path.replace(/\.md$/, '.html') + anchor;
  if (target.startsWith(DOCS + '/')) return path + anchor; // images and other files are copied
  const rel = relative(ROOT, target);
  const kind = existsSync(target) && statSync(target).isDirectory() ? 'tree' : 'blob';
  return `${REPO}/${kind}/main/${rel}${anchor}`;
}

function markdown() {
  const m = new Marked({ gfm: true });
  m.use({
    renderer: {
      heading({ tokens, depth, text }) {
        const id = slug(text);
        const inner = this.parser.parseInline(tokens);
        return depth === 1 ? `<h1 id="${id}">${inner}</h1>\n` : `<h${depth} id="${id}"><a class="anchor" href="#${id}" aria-hidden="true">#</a>${inner}</h${depth}>\n`;
      },
      link({ href: h, title, tokens }) {
        const out = href(h);
        const ext = /^https?:/.test(out) ? ' rel="noopener"' : '';
        return `<a href="${escape(out)}"${title ? ` title="${escape(title)}"` : ''}${ext}>${this.parser.parseInline(tokens)}</a>`;
      },
    },
  });
  // tables scroll sideways on narrow screens
  return { parse: (src) => m.parse(src).replace(/<table>/g, '<div class="table"><table>').replace(/<\/table>/g, '</table></div>') };
}

const LAYOUT = readFileSync(join(SITE, 'layout.html'), 'utf8');
function page({ title, description, body, root, bodyClass = '' }) {
  return LAYOUT.replaceAll('{{title}}', escape(title))
    .replaceAll('{{description}}', escape(description))
    .replaceAll('{{root}}', root)
    .replaceAll('{{siteUrl}}', SITE_URL)
    .replaceAll('{{bodyClass}}', bodyClass)
    .replace('{{body}}', body);
}

function sidebar(docs, current) {
  const listed = new Set(GROUPS.flatMap(([, names]) => names));
  const groups = [...GROUPS, ['More', docs.map((d) => d.name).filter((n) => !listed.has(n))]].filter(([, n]) => n.length);
  return groups
    .map(([label, names]) => `<div class="group"><div class="group-label">${escape(label)}</div><ul>${names
      .map((n) => docs.find((d) => d.name === n))
      .filter(Boolean)
      .map((d) => `<li><a href="${d.name}.html"${d.name === current ? ' aria-current="page"' : ''}>${escape(d.title)}</a></li>`)
      .join('')}</ul></div>`)
    .join('');
}

// ------------------------------------------------------------------ build
rmSync(OUT, { recursive: true, force: true });
mkdirSync(join(OUT, 'docs'), { recursive: true });
cpSync(join(SITE, 'assets'), join(OUT, 'assets'), { recursive: true });
for (const f of readdirSync(DOCS)) if (!f.endsWith('.md')) cpSync(join(DOCS, f), join(OUT, 'docs', f), { recursive: true });
writeFileSync(join(OUT, '.nojekyll'), '');

const md = markdown();
const docs = readdirSync(DOCS)
  .filter((f) => f.endsWith('.md'))
  .map((f) => {
    const src = readFileSync(join(DOCS, f), 'utf8');
    const title = (src.match(/^# (.+)$/m)?.[1] ?? f).replace(/[`*]/g, '');
    const first = src.replace(/^# .+$/m, '').trim().split(/\n\s*\n/)[0].replace(/\s+/g, ' ').replace(/[`*[\]]|\(.*?\)/g, '');
    return { name: f.replace(/\.md$/, ''), title, description: first.slice(0, 200), src };
  });

for (const d of docs) {
  const body = `<div class="docs">
  <nav class="sidebar" aria-label="Documentation"><details open><summary>All docs</summary>${sidebar(docs, d.name)}</details></nav>
  <article class="prose">${md.parse(d.src)}
    <p class="edit"><a href="${REPO}/blob/main/docs/${d.name}.md" rel="noopener">Edit this page on GitHub</a></p>
  </article>
</div>`;
  writeFileSync(join(OUT, 'docs', `${d.name}.html`), page({ title: `${d.title} · TwerkOS`, description: d.description, body, root: '../', bodyClass: 'doc' }));
}

const landing = readFileSync(join(SITE, 'index.body.html'), 'utf8');
writeFileSync(join(OUT, 'index.html'), page({
  title: 'TwerkOS: the WorkOS API on Keycloak, open source',
  description: 'Move off WorkOS with a curated migration that keeps every ID. Your AuthKit and SDK apps run unchanged, on Keycloak, on your infrastructure.',
  body: landing,
  root: '',
  bodyClass: 'home',
}));
console.log(`site/dist: index.html and ${docs.length} docs`);
