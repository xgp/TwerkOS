// Full-screen cards for the feature videos (record-sso.mjs and the others), in the style of the
// Directory Sync video's (dsync-cards.mjs). Elements with data-at="n" appear when the scene's
// sentence n starts; the bottom 140px stay clear for the caption.
import { doc } from './cards.mjs';

const EXTRA = `<style>
  [data-at] { opacity:0; transform:translateY(8px); transition:all .45s } [data-at].on { opacity:1; transform:none }
  .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:22px } .grid3 { display:grid; grid-template-columns:1fr 1fr 1fr; gap:18px }
  .tile { background:var(--panel); border:1px solid var(--line); border-radius:14px; padding:18px 22px; font-size:20px }
  .tile b { display:block; font-size:22px; margin-bottom:6px } .tile .who { color:var(--accent); font-weight:700; font-size:15px; text-transform:uppercase; letter-spacing:.06em; margin-bottom:4px }
  .tile ul { margin:6px 0 0; padding-left:20px; color:var(--text) } .tile li { margin:3px 0 }
  .pipe { display:grid; grid-template-columns:1fr 150px 1fr 150px 1fr; align-items:center }
  .arrow { text-align:center; color:var(--ok); font:600 16px ui-monospace,Menlo,monospace } .arrow div { font-size:40px; line-height:1 }
  .note { font-size:17px; color:var(--muted) } code { font:600 17px ui-monospace,Menlo,monospace; color:var(--ok) }
</style>`;
const card = (body) => doc(EXTRA + body);
const tile = ({ who, title, text, items, at }) =>
  `<div class="tile"${at != null ? ` data-at="${at}"` : ''}>${who ? `<div class="who">${who}</div>` : ''}<b>${title}</b>${text ?? ''}${items ? `<ul>${items.map((i) => `<li>${i}</li>`).join('')}</ul>` : ''}</div>`;

export const title = ({ name, sub, note }) => card(`
<div class="wrap" style="align-items:flex-start">
  <div class="sub" style="font-size:24px">TwerkOS</div>
  <h1>${name}</h1>
  <div class="sub">${sub}</div>
  ${note ? `<div class="note" style="margin-top:26px">${note}</div>` : ''}
</div>`);

/** Three tiles joined by two arrows: [a, b, c] tiles and [x, y] arrow labels; `foot` under them. */
export const pipe = ({ heading, tiles, arrows, foot, footAt }) => card(`
<div class="wrap">
  <h2>${heading}</h2>
  <div class="pipe">
    ${tile(tiles[0])}
    <div class="arrow"${tiles[1].at != null ? ` data-at="${tiles[1].at}"` : ''}><div>→</div>${arrows[0]}</div>
    ${tile(tiles[1])}
    <div class="arrow"${tiles[2].at != null ? ` data-at="${tiles[2].at}"` : ''}><div>→</div>${arrows[1]}</div>
    ${tile(tiles[2])}
  </div>
  ${foot ? `<div class="note"${footAt != null ? ` data-at="${footAt}"` : ''}>${foot}</div>` : ''}
</div>`);

/** A heading over two or three tiles. */
export const tiles = ({ heading, items }) => card(`
<div class="wrap">
  <h2>${heading}</h2>
  <div class="${items.length === 3 ? 'grid3' : 'grid2'}">${items.map(tile).join('')}</div>
</div>`);

export const end = ({ name, sub, doc: path }) => card(`
<div class="wrap" style="align-items:flex-start">
  <h1 style="font-size:60px">${name}</h1>
  <div class="sub" style="font-size:26px">${sub}</div>
  <div class="url">${path}</div>
  <div class="url" style="font-size:22px;color:var(--muted)">github.com/xgp/TwerkOS</div>
</div>`);
