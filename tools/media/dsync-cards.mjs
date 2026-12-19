// Full-screen cards for the Directory Sync video (record-dsync.mjs). Elements with data-at="n" appear
// when the scene's sentence n starts; the bottom 140px stay clear for the caption.
import { doc } from './cards.mjs';

const EXTRA = `<style>
  [data-at] { opacity:0; transform:translateY(8px); transition:all .45s } [data-at].on { opacity:1; transform:none }
  .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:22px }
  .tile { background:var(--panel); border:1px solid var(--line); border-radius:14px; padding:18px 22px; font-size:20px }
  .tile b { display:block; font-size:22px; margin-bottom:6px } .tile .who { color:var(--accent); font-weight:700; font-size:15px; text-transform:uppercase; letter-spacing:.06em; margin-bottom:4px }
  .tile ul { margin:6px 0 0; padding-left:20px; color:var(--text) } .tile li { margin:3px 0 }
  .pipe { display:grid; grid-template-columns:1fr 150px 1fr 150px 1fr; align-items:center }
  .arrow { text-align:center; color:var(--ok); font:600 16px ui-monospace,Menlo,monospace } .arrow div { font-size:40px; line-height:1 }
  .note { font-size:17px; color:var(--muted) } code { font:600 17px ui-monospace,Menlo,monospace; color:var(--ok) }
</style>`;
const card = (body) => doc(EXTRA + body);

export const title = () => card(`
<div class="wrap" style="align-items:flex-start">
  <div class="sub" style="font-size:24px">TwerkOS</div>
  <h1>Directory Sync</h1>
  <div class="sub">WorkOS's Directory Sync API, served from Keycloak</div>
  <div class="note" style="margin-top:26px">Okta · Entra ID · any SCIM 2.0 identity provider</div>
</div>`);

export const what = () => card(`
<div class="wrap">
  <h2>How it fits together</h2>
  <div class="pipe">
    <div class="tile"><div class="who">Customer's IdP</div><b>Okta, Entra ID, SCIM 2.0</b>Pushes users and groups</div>
    <div class="arrow"><div>→</div>SCIM</div>
    <div class="tile" data-at="1"><div class="who">TwerkOS</div><b>Directory</b>Directory users and groups, organization members, roles from groups</div>
    <div class="arrow" data-at="2"><div>→</div>API</div>
    <div class="tile" data-at="2"><div class="who">Your app</div><b>Unchanged</b>WorkOS SDKs, <code>dsync.*</code> events, webhooks</div>
  </div>
  <div class="note" data-at="2">Same routes, IDs and fields: <code>/directories</code>, <code>/directory_users</code>, <code>/directory_groups</code></div>
</div>`);

export const migrate = () => card(`
<div class="wrap">
  <h2>Moving a directory from WorkOS</h2>
  <div class="grid2">
    <div class="tile" data-at="1"><b>Imported with WorkOS's IDs</b><ul><li>The directory, its users and groups</li><li>Their organization memberships</li><li>Followed through the Events API until the switch</li></ul></div>
    <div class="tile" data-at="2"><b>Roles inferred from members</b><ul><li>WorkOS exports no group-to-role mapping</li><li>TwerkOS proposes one from the members' roles</li><li>You confirm it</li></ul></div>
  </div>
</div>`);

export const end = () => card(`
<div class="wrap" style="align-items:flex-start">
  <h1 style="font-size:60px">Directory Sync</h1>
  <div class="sub" style="font-size:26px">Set up in the admin UI or by your customer's IT admin. Migrated from WorkOS with its IDs.</div>
  <div class="url">docs/directory-sync.md</div>
  <div class="url" style="font-size:22px;color:var(--muted)">github.com/xgp/TwerkOS</div>
</div>`);
