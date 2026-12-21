// Builds the TwerkOS website into site/dist for GitHub Pages: the landing page (index.body.html),
// every docs/*.md rendered in the same style (links between docs kept, links to other files of the
// repository pointed at GitHub), the pages in site/pages/ (comparisons),
// and sitemap.xml, robots.txt, llms.txt and llms-full.txt.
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
const SITE_URL = process.env.SITE_URL ?? 'https://twerk.dev/';

/** The docs in the sidebar, by group. A docs/*.md not listed here is still built, under "More". */
const GROUPS = [
  ['Start', ['quickstart']],
  ['Migrate from WorkOS', ['migrating-from-workos', 'migration-connection-file']],
  ['Tutorials', ['tutorial-nextjs', 'tutorial-node', 'tutorial-python', 'tutorial-go']],
  ['Use cases', ['ci-testing', 'self-hosted-and-air-gapped']],
  ['Run it', ['deploy', 'production', 'docker', 'templates']],
  ['Features', ['sso', 'authentication', 'organizations', 'roles-and-permissions', 'directory-sync', 'events-and-webhooks', 'branding']],
  ['Reference', ['supported-operations', 'not-implemented', 'admin-ui-differences', 'data-model']],
];

/** A shorter sidebar label for docs whose title is long. */
const NAV_TITLE = {
  'tutorial-nextjs': 'AuthKit Next.js',
  'tutorial-node': 'Node.js (Express)',
  'tutorial-python': 'Python (Flask)',
  'tutorial-go': 'Go (net/http)',
};

/** The pages in site/pages/, in the order of the footer, the "Compare" links and llms.txt. A page not listed is still built, last. */
const PAGE_ORDER = ['workos-alternative', 'twerkos-vs-workos', 'keycloak-vs-workos', 'workos-in-ci', 'self-hosted-workos'];

/** llms.txt's one-line description of each doc. A doc not listed gets the first sentence of its first paragraph. */
const DOC_ABOUT = {
  'quickstart': 'Run TwerkOS on a laptop in about ten minutes: one docker run, the admin UI, a plain OpenID Connect app and WorkOS\'s AuthKit example on the unchanged SDK.',
  'migrating-from-workos': 'Move one WorkOS environment into TwerkOS with every ID kept: what moves and what does not, the steps, passwords, apps, SSO connections and cutover.',
  'migration-connection-file': 'The file that gives each imported SSO connection its IdP details, which the WorkOS API does not return, and its JSON Schema.',
  'tutorial-nextjs': 'Run WorkOS\'s AuthKit Next.js example against TwerkOS by changing its environment variables, in about ten minutes.',
  'tutorial-node': 'An Express app on @workos-inc/node against TwerkOS: AuthKit sign-in and lists of organizations and users, with the SDK\'s apiHostname option.',
  'tutorial-python': 'A Flask app on the workos Python SDK against TwerkOS, with WORKOS_BASE_URL as the only change.',
  'tutorial-go': 'A net/http app on workos-go v11 against TwerkOS, with workos.WithBaseURL; checked by hand, not certified.',
  'ci-testing': 'TwerkOS as a WorkOS stand-in in CI: a fresh container per run seeded from a template, GitHub Actions and GitLab CI, the SDK tests that need no browser, and AuthKit\'s hosted sign-in in Playwright.',
  'self-hosted-and-air-gapped': 'Running TwerkOS where a hosted service is not allowed: every outbound connection and how to turn it off, moving the image into a closed network, internal CAs, and a check with no route to the internet.',
  'deploy': 'Deploy TwerkOS to Render, Railway, Fly.io or Coolify with the platform\'s Postgres: the files, the costs, the hostname for each environment and the first sign-in.',
  'production': 'Host TwerkOS in production: stateless Keycloak nodes behind a load balancer, one Postgres database, health checks, upgrades and sizing.',
  'docker': 'The TwerkOS container image, its settings and the first start.',
  'templates': 'Environment templates: environments, users and team members from a JSON file.',
  'sso': 'Single Sign-On on TwerkOS: SAML and OIDC connections set up in the admin UI or by the customer\'s IT admin through the Admin Portal, sign-in by email domain, just-in-time provisioning, requiring SSO, events, and connections migrated from WorkOS.',
  'authentication': 'Sign-in methods on TwerkOS: AuthKit\'s hosted page with passwords and their policy, Magic Auth codes by email, passkeys, social providers, multi-factor authentication and sessions, chosen in the admin UI.',
  'organizations': 'Organizations on TwerkOS: creating them, members and their roles, invitations by email, choosing and switching organizations, verified domains, domain and organization policies, and their events.',
  'roles-and-permissions': 'Roles and permissions on TwerkOS: permissions, environment and organization roles, assigning them, priority and the access token\'s role, roles and permissions claims, and their events.',
  'events-and-webhooks': 'Events and webhooks on TwerkOS: WorkOS\'s events, the Events API from a cursor, webhook endpoints and their signatures checked with the SDK, deliveries, retries, test events, and migration.',
  branding: 'Branding on TwerkOS: the hosted sign-in pages and emails with your logo, colours, fonts and custom CSS, previewed in the admin UI, plus SMTP and the email switches.',
  'directory-sync': 'Directory Sync on TwerkOS: setting up a SCIM directory, its URLs and tokens, Okta and Entra ID, roles from groups, custom attributes, events, and what differs from WorkOS.',
  'supported-operations': 'The WorkOS API operations TwerkOS answers, the SDKs and versions it is tested with, and its stated limits.',
  'not-implemented': 'The WorkOS products, operations and dashboard features TwerkOS does not provide, and what a caller sees (501).',
  'admin-ui-differences': 'Where the admin UI behaves differently from WorkOS\'s dashboard, and why.',
  'data-model': 'What the extension stores, why each table exists, and what it reads from Keycloak and Phase Two instead.',
};

/** llms.txt's summary (https://llmstxt.org). The links under it are built from the docs and pages. */
const LLMS_SUMMARY = `TwerkOS is an open source (Apache 2.0) server that answers the WorkOS API on Keycloak. Apps written for AuthKit and the WorkOS SDKs (certified: @workos-inc/node 12.4.0, @workos-inc/authkit-nextjs 4.6.3, workos for Python 10.9.0, workos for Ruby 11.1.0) run against it by changing configuration. Directory Sync takes SCIM from Okta, Entra ID and other SCIM clients on WorkOS's SCIM URLs. A migration imports one WorkOS environment (organizations, users, memberships, roles, domains, invitations, SSO connections, SCIM directories, webhook endpoints) keeping every WorkOS ID and password hash, then follows the WorkOS Events API until DNS moves. Google Workspace and HRIS directories, Audit Logs, Fine-Grained Authorization, Vault, Radar and some other WorkOS products are not implemented and answer 501.`;

const escape = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
/** GitHub's heading anchors: lower case, punctuation dropped, spaces as hyphens. */
const slug = (text) => text.toLowerCase().replace(/<[^>]+>/g, '').replace(/[^\p{L}\p{N}\s-]/gu, '').trim().replace(/\s/g, '-');

/** A link in docs/<name>.md (or, with `fromPage`, in site/pages/<name>.md), as the built page should have it. */
function href(link, fromPage) {
  if (/^([a-z]+:|#)/i.test(link)) return link;
  if (fromPage) {
    // site/pages/ links: docs/<name>.md and <page>.md become their built pages
    const [path, hash = ''] = link.split('#');
    return path.replace(/\.md$/, '.html') + (hash ? '#' + hash : '');
  }
  const [path, hash = ''] = link.split('#');
  const anchor = hash ? '#' + hash : '';
  const target = resolve(DOCS, path);
  if (dirname(target) === DOCS && target.endsWith('.md')) return path.replace(/\.md$/, '.html') + anchor;
  if (target.startsWith(DOCS + '/')) return path + anchor; // images and other files are copied
  const rel = relative(ROOT, target);
  const kind = existsSync(target) && statSync(target).isDirectory() ? 'tree' : 'blob';
  return `${REPO}/${kind}/main/${rel}${anchor}`;
}

function markdown(fromPage = false) {
  const m = new Marked({ gfm: true });
  m.use({
    renderer: {
      heading({ tokens, depth, text }) {
        const id = slug(text);
        const inner = this.parser.parseInline(tokens);
        return depth === 1 ? `<h1 id="${id}">${inner}</h1>\n` : `<h${depth} id="${id}"><a class="anchor" href="#${id}" aria-hidden="true">#</a>${inner}</h${depth}>\n`;
      },
      link({ href: h, title, tokens }) {
        const out = href(h, fromPage);
        const ext = /^https?:/.test(out) ? ' rel="noopener"' : '';
        return `<a href="${escape(out)}"${title ? ` title="${escape(title)}"` : ''}${ext}>${this.parser.parseInline(tokens)}</a>`;
      },
    },
  });
  // tables scroll sideways on narrow screens
  return { parse: (src) => m.parse(src).replace(/<table>/g, '<div class="table"><table>').replace(/<\/table>/g, '</table></div>') };
}

const LAYOUT = readFileSync(join(SITE, 'layout.html'), 'utf8');
function page({ title, description, body, root, path, bodyClass = '' }) {
  return LAYOUT.replaceAll('{{title}}', escape(title))
    .replaceAll('{{canonical}}', SITE_URL + path)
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
      .map((d) => `<li><a href="${d.name}.html"${d.name === current ? ' aria-current="page"' : ''}>${escape(NAV_TITLE[d.name] ?? d.title)}</a></li>`)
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
  writeFileSync(join(OUT, 'docs', `${d.name}.html`), page({ title: `${d.title} · TwerkOS`, description: d.description, body, root: '../', path: `docs/${d.name}.html`, bodyClass: 'doc' }));
  writeFileSync(join(OUT, 'docs', `${d.name}.md`), d.src); // for llms.txt readers
}

// site/pages/<slug>.md or .html: a front matter block (title, description, optional link: the text of links to it), then the body.
// Built to dist/<slug>.html; a .md body is rendered like the docs, an .html body is used as it is.
const pageMd = markdown(true);
const pages = readdirSync(join(SITE, 'pages'))
  .filter((f) => /\.(md|html)$/.test(f))
  .map((f) => {
    const raw = readFileSync(join(SITE, 'pages', f), 'utf8');
    const fm = raw.match(/^---\n([\s\S]*?)\n---\n/);
    if (!fm) throw new Error(`site/pages/${f}: no front matter`);
    const meta = Object.fromEntries(fm[1].split('\n').map((l) => l.match(/^(\w+):\s*(.*)$/)).filter(Boolean).map((m) => [m[1], m[2]]));
    if (!meta.title || !meta.description) throw new Error(`site/pages/${f}: title and description are required`);
    return { name: f.replace(/\.(md|html)$/, ''), markdown: f.endsWith('.md'), src: raw.slice(fm[0].length), ...meta };
  })
  .sort((a, b) => (PAGE_ORDER.indexOf(a.name) + 1 || 99) - (PAGE_ORDER.indexOf(b.name) + 1 || 99));

// A page's `group` (default Compare) gathers it with others in the "related" links under each page.
const pageGroups = [...new Set(pages.map((p) => p.group ?? 'Compare'))];
for (const p of pages) {
  const related = pageGroups.map((g) => {
    const items = pages.filter((o) => o !== p && (o.group ?? 'Compare') === g)
      .map((o) => `<li><a href="${o.name}.html">${escape(o.link ?? o.title)}</a></li>`).join('');
    return items && `<div class="group-label">${escape(g)}</div><ul>${items}</ul>`;
  }).join('');
  const content = p.markdown ? `<article class="prose">${pageMd.parse(p.src)}</article>` : p.src;
  const body = `<div class="page wrap">
${content}
  <nav class="related" aria-label="Related pages">${related}</nav>
</div>`;
  writeFileSync(join(OUT, `${p.name}.html`), page({ title: p.title, description: p.description, body, root: '', path: `${p.name}.html`, bodyClass: 'page-' + p.name }));
  if (p.markdown) writeFileSync(join(OUT, `${p.name}.md`), p.src); // for llms.txt readers
}

const landing = readFileSync(join(SITE, 'index.body.html'), 'utf8');
writeFileSync(join(OUT, 'index.html'), page({
  title: 'TwerkOS: the WorkOS API on Keycloak, open source',
  description: 'Move off WorkOS with a curated migration that keeps every ID. Your AuthKit and SDK apps run unchanged, on Keycloak, on your infrastructure.',
  body: landing,
  root: '',
  path: '',
  bodyClass: 'home',
}));

// ------------------------------------------------------------------ for search engines and LLMs
const docsInOrder = [...GROUPS.flatMap(([, names]) => names), ...docs.map((d) => d.name)]
  .filter((n, i, all) => all.indexOf(n) === i)
  .map((n) => docs.find((d) => d.name === n))
  .filter(Boolean);
const urls = ['', ...pages.map((p) => `${p.name}.html`), ...docsInOrder.map((d) => `docs/${d.name}.html`)];
writeFileSync(join(OUT, 'sitemap.xml'), `<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
${urls.map((u) => `  <url><loc>${escape(SITE_URL + u)}</loc></url>`).join('\n')}
</urlset>
`);
writeFileSync(join(OUT, 'robots.txt'), `User-agent: *\nAllow: /\n\nSitemap: ${SITE_URL}sitemap.xml\n`);

/** A doc's one-line description for llms.txt: the first sentence of its first paragraph. */
const firstSentence = (text) => (text.match(/^.*?[.:](\s|$)/)?.[0] ?? text).trim().replace(/:$/, '.');
const llmsLinks = (label, items) => `## ${label}\n\n${items.map(([title, url, about]) => `- [${title}](${url}): ${about}`).join('\n')}\n`;
const groupOf = (n) => GROUPS.find(([, names]) => names.includes(n))?.[0] ?? 'More';
writeFileSync(join(OUT, 'llms.txt'), [
  `# TwerkOS\n\n> ${LLMS_SUMMARY}\n`,
  `The docs below are Markdown, the same files as the HTML pages at ${SITE_URL}docs/. The source is at ${REPO}. llms-full.txt has every doc in one file.\n`,
  ...[...new Set(docsInOrder.map((d) => groupOf(d.name)))].map((g) => llmsLinks(`Docs: ${g}`,
    docsInOrder.filter((d) => groupOf(d.name) === g).map((d) => [d.title, `${SITE_URL}docs/${d.name}.md`, DOC_ABOUT[d.name] ?? firstSentence(d.description)]))),
  llmsLinks('Comparisons, use cases and tools', pages.map((p) => [p.title.replace(/ · TwerkOS$/, ''), `${SITE_URL}${p.name}.${p.markdown ? 'md' : 'html'}`, p.description])),
  llmsLinks('Optional', [
    ['Source code', REPO, 'The extension, the admin UI, the acceptance suites and these docs, under the Apache License 2.0.'],
    ['Migration video', 'https://youtu.be/PWrVoE1HgZk', 'The Migration section run against WorkOS\'s emulator, narrated, four and a half minutes.'],
    ['Walkthrough video', 'https://youtu.be/geaFM2q8nUs', 'A three-minute narrated tour of TwerkOS.'],
  ]),
].join('\n'));
writeFileSync(join(OUT, 'llms-full.txt'), [`# TwerkOS\n\n> ${LLMS_SUMMARY}\n`,
  ...docsInOrder.map((d) => `\n---\n\nSource: ${SITE_URL}docs/${d.name}.html\n\n${d.src.trim()}\n`),
  ...pages.filter((p) => p.markdown).map((p) => `\n---\n\nSource: ${SITE_URL}${p.name}.html\n\n${p.src.trim()}\n`),
].join(''));

console.log(`site/dist: index.html, ${pages.length} pages, ${docs.length} docs, sitemap.xml, robots.txt, llms.txt, llms-full.txt`);
