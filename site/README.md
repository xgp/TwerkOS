# The website

The TwerkOS website, served by GitHub Pages at [twerk.dev](https://twerk.dev/): a landing page (`index.body.html`) and every
`docs/*.md`, rendered in the same style by `build.mjs` (with [marked](https://marked.js.org)).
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
| `build.mjs` | The build; the docs sidebar's groups are `GROUPS` |
| `assets/style.css`, `assets/site.js` | Styles (light and dark), and the clips' player: the clip nearest the middle of the screen plays once scrolling settles, the others pause, rewind and dim; with reduced motion, posters with controls |
| `assets/clips/` | The landing page's clips, cut by `clips.sh` from the narrated videos (`tools/media/README.md`) |
| `assets/og.png` | The social preview: the landing page's first screen at 1200×630 |

A new page in `docs/` is built automatically; add it to `GROUPS` to place it in the sidebar.

The domain is set in the repository's Settings → Pages (custom domain `twerk.dev`, HTTPS enforced)
and verified on the owner's account. Its DNS has GitHub Pages' A and AAAA records on `twerk.dev`, a
`www` CNAME to `xgp.github.io`, and the verification TXT record. `SITE_URL` in `build.mjs` must
match the domain: the social preview image's address is built from it.
