// The stack's Mailpit, for the feature videos: the newest email to an address, and that email shown
// in a panel over the page.
const MAILPIT = 'http://127.0.0.1:18025';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** The newest email to an address (Mailpit's message, with Subject, From, Text and HTML). */
export async function mail(to) {
  for (let i = 0; i < 40; i++) {
    const list = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:${to}`)}&limit=1`)).json();
    if (list.messages?.length) return (await fetch(`${MAILPIT}/api/v1/message/${list.messages[0].ID}`)).json();
    await sleep(250);
  }
  throw new Error(`no email to ${to}`);
}

/** Shows the newest email to an address in a panel over the page; returns its six-digit code, if any. */
export async function inbox(page, to) {
  const m = await mail(to);
  // inline images (cid:) become data URLs: the panel has no mail client to resolve them
  let html = m.HTML || `<pre>${m.Text}</pre>`;
  for (const part of m.Inline ?? []) {
    const bytes = Buffer.from(await (await fetch(`${MAILPIT}/api/v1/message/${m.ID}/part/${part.PartID}`)).arrayBuffer());
    html = html.replaceAll(`cid:${part.ContentID}`, `data:${part.ContentType};base64,${bytes.toString('base64')}`);
  }
  await page.evaluate(({ subject, from, html }) => {
    const host = document.createElement('div');
    host.id = '__media_inbox';
    host.style.cssText = 'position:fixed;top:24px;right:24px;width:520px;max-height:620px;overflow:hidden;z-index:2147483646;background:#fff;border-radius:14px;box-shadow:0 18px 50px rgba(0,0,0,.28);border:1px solid #e5e7eb;font:14px system-ui,sans-serif';
    host.innerHTML = `<div style="background:#1f2937;color:#fff;padding:10px 16px;font-weight:600">Mailpit · the development stack's mail catcher</div><div style="padding:10px 16px;border-bottom:1px solid #e5e7eb;color:#374151"><b>${subject}</b><br><span style="color:#6b7280">From ${from}</span></div><div id="__media_inbox_body"></div>`;
    document.documentElement.appendChild(host);
    host.querySelector('#__media_inbox_body').attachShadow({ mode: 'open' }).innerHTML = `<div style="transform:scale(.82);transform-origin:top left;width:122%">${html}</div>`;
  }, { subject: m.Subject, from: m.From.Address, html });
  return (m.Text.match(/\b\d{6}\b/) || [])[0];
}

/** Removes the panel. */
export const closeInbox = (page) => page.evaluate(() => document.getElementById('__media_inbox')?.remove());
