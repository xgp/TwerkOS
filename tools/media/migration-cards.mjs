// Full-screen cards for the migration video (record-migration.mjs). Elements with data-at="n" appear
// when the scene's sentence n starts; the bottom 140px stay clear for the caption.
import { doc } from './cards.mjs';

const EXTRA = `<style>
  [data-at] { opacity:0; transform:translateY(8px); transition:all .45s } [data-at].on { opacity:1; transform:none }
  .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:22px } .grid4 { display:grid; grid-template-columns:repeat(2,1fr); gap:18px }
  .tile { background:var(--panel); border:1px solid var(--line); border-radius:14px; padding:18px 22px; font-size:20px }
  .tile b { display:block; font-size:22px; margin-bottom:6px } .tile .who { color:var(--accent); font-weight:700; font-size:15px; text-transform:uppercase; letter-spacing:.06em; margin-bottom:4px }
  .tile ul { margin:6px 0 0; padding-left:20px; color:var(--text) } .tile li { margin:3px 0 }
  .ok { color:var(--ok) } .no { color:#fca5a5 }
  .pipe { display:grid; grid-template-columns:1fr 220px 1fr; align-items:center; gap:0 }
  .arrow { text-align:center; color:var(--ok); font:600 18px ui-monospace,Menlo,monospace } .arrow div { font-size:40px; line-height:1 }
  .note { font-size:17px; color:var(--muted) }
</style>`;
const card = (body) => doc(EXTRA + body);

export const title = () => card(`
<div class="wrap" style="align-items:flex-start">
  <div class="sub" style="font-size:24px">TwerkOS</div>
  <h1>Migrating from WorkOS</h1>
  <div class="sub">One environment, every ID kept, nothing written to WorkOS</div>
  <div class="note" style="margin-top:26px">In this demo, WorkOS's own emulator (@workos/emulate) stands in for a WorkOS environment.</div>
</div>`);

export const trial = () => card(`
<div class="wrap">
  <h2>Try it with an API key</h2>
  <div class="pipe" data-at="1">
    <div class="tile"><b>Your WorkOS environment</b>Organizations, users, roles, connections, webhooks</div>
    <div class="arrow"><div>→</div>read only</div>
    <div class="tile"><b>A TwerkOS environment</b>A copy that follows the Events API</div>
  </div>
  <div class="grid2">
    <div class="tile" data-at="2"><b>Nothing written to WorkOS</b><ul><li>Lists, objects and the Events API</li><li>No client ID: no password check either</li></ul></div>
    <div class="tile" data-at="3"><b>Nothing sent to your customers</b><ul><li>No emails or invitations</li><li>Webhooks disabled until cutover</li></ul></div>
  </div>
  <div class="sub" style="font-size:24px" data-at="4">Not convinced? Delete the environment. WorkOS is unchanged.</div>
</div>`);

export const carried = () => card(`
<div class="wrap">
  <div class="grid2">
    <div class="tile"><b class="ok">Comes across, IDs kept</b><ul>
      <li>Organizations, domains, metadata</li><li>Users and memberships</li><li>Roles and permissions</li>
      <li>Pending invitations</li><li>SSO connections</li><li>Webhook endpoints and secrets</li></ul></div>
    <div class="tile" data-at="1"><b class="no">Starts fresh</b><ul>
      <li>Sessions: users sign in again</li><li>MFA factors: users enrol again</li><li>SSO client secrets, SCIM tokens</li>
      <li>Audit Logs, event history</li></ul></div>
  </div>
  <div class="tile" data-at="2"><b>Passwords</b>Exported hashes (bcrypt, argon2id, PBKDF2) work as they are. Without one, the first sign-in checks the password with WorkOS once, then keeps it.</div>
</div>`);

export const people = () => card(`
<div class="wrap" style="gap:20px">
  <h2>Who does what</h2>
  <div class="grid4">
    <div class="tile" data-at="1"><div class="who">You, the admin</div>A key, two uploads, a cutover date</div>
    <div class="tile" data-at="2"><div class="who">Your developers</div>The API hostname, or nothing if your custom domain moves. Reset Events API cursors</div>
    <div class="tile" data-at="3"><div class="who">Your customer organizations</div>Most: nothing. On WorkOS-hosted SSO URLs: add one URL</div>
    <div class="tile" data-at="4"><div class="who">Your end users</div>Sign in once more. Set up MFA again if they used it</div>
  </div>
</div>`);

export const end = () => card(`
<div class="wrap" style="align-items:flex-start">
  <h1 style="font-size:60px">Try it with a key</h1>
  <div class="sub" style="font-size:26px">Read only. Nothing changes on WorkOS.</div>
  <div class="url">docs/migrating-from-workos.md</div>
  <div class="url" style="font-size:22px;color:var(--muted)">github.com/xgp/TwerkOS</div>
</div>`);
