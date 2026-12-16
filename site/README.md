# The website

The TwerkOS website, served by GitHub Pages at [twerk.dev](https://twerk.dev/): a landing page (`index.body.html`), every
`docs/*.md`, and the pages in `pages/` (comparisons and the WorkOS pricing calculator), rendered in the same style by
`build.mjs` (with [marked](https://marked.js.org)).
Links between docs are kept; links to other files of the repository point at GitHub.
`.github/workflows/pages.yml` builds and publishes it on every push to `main` that changes `site/`
or `docs/`.

```
cd site
npm install
npm run serve        # builds site/dist and serves it on http://localhost:8099
```

| File | What |
|---|---|
| `layout.html` | The page frame: header, footer, metadata |
| `index.body.html` | The landing page |
| `build.mjs` | The build; the docs sidebar's groups are `GROUPS`, the pages' order is `PAGE_ORDER`, llms.txt's summary is `LLMS_SUMMARY` |
| `pages/` | Pages outside the docs, each built to `dist/<name>.html`: `workos-alternative`, `twerkos-vs-workos`, `keycloak-vs-workos` (Markdown) and `workos-pricing` (HTML, the calculator) |
| `assets/pricing.js` | The calculator: WorkOS's list prices (with the date they were checked) and the math, then the page code |
| `assets/style.css`, `assets/site.js` | Styles (light and dark), and the clips' player: the clip nearest the middle of the screen plays once scrolling settles, the others pause, rewind and dim; with reduced motion, posters with controls |
| `assets/clips/` | The landing page's clips, cut by `clips.sh` from the narrated videos (`tools/media/README.md`) |
| `assets/og.png` | The social preview: the landing page's first screen at 1200×630 |

A new page in `docs/` is built automatically; add it to `GROUPS` to place it in the sidebar.

A page in `pages/` is a `.md` or `.html` file that starts with front matter:

```
---
title: The <title>, also used by llms.txt
description: The meta description, also used by llms.txt
link: Short text for links to it (optional)
---
```

A `.md` body is rendered like the docs; it links to a doc as `docs/<name>.md` and to another page as `<name>.md`.
An `.html` body is used as it is. Each page gets the "Compare" links to the others; the footer's links are in
`layout.html`. When WorkOS changes its prices, update `WORKOS` in `assets/pricing.js`, the prices described in
`pages/workos-pricing.html` and the date on both.

Every page gets a canonical link built from `SITE_URL`. The build also writes `sitemap.xml` and `robots.txt`, and
[`llms.txt`](https://llmstxt.org) and `llms-full.txt` from the docs and pages (with each doc and Markdown page copied as
`.md` next to its HTML page).

The domain is set in the repository's Settings → Pages (custom domain `twerk.dev`, HTTPS enforced)
and verified on the owner's account. Its DNS has GitHub Pages' A and AAAA records on `twerk.dev`, a
`www` CNAME to `xgp.github.io`, and the verification TXT record. `SITE_URL` in `build.mjs` must
match the domain: the social preview image's address is built from it.
