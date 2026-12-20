// Cards for the use-case videos (record-ci.mjs, record-airgap.mjs), in the style of cards.mjs: a code
// card that shows a file and marks the lines each sentence is about, and a terminal that shows real
// commands as they run. The bottom 140px stay clear for the caption.
//   await card(code({ title: 'templates/ci.json', lines }))     then  await focus(page, 'tpl-env')
//   await card(terminal('demo/ci'))  then  await command(page, 'npm test')  and  await run(page, 'npm', ['test'], { cwd })
import { spawn } from 'node:child_process';
import { doc } from './cards.mjs';

const EXTRA = `<style>
  .wrap.tight { padding:40px 56px 150px; gap:16px; justify-content:flex-start }
  .file { display:flex; gap:22px; align-items:stretch; min-height:0 }
  .file > .panel { flex:1; min-width:0; padding:16px 0 }
  .file .name { font:600 16px ui-monospace,Menlo,monospace; color:var(--muted); padding:0 22px 10px; border-bottom:1px solid var(--line); margin-bottom:8px }
  .file pre { font:400 16px/1.55 ui-monospace,"SF Mono",Menlo,monospace; margin:0; white-space:pre }
  .file pre > span { display:block; padding:0 22px; transition:background .35s, opacity .35s }
  .file.focusing pre > span { opacity:.45 } .file.focusing pre > span.f { opacity:1; background:rgba(167,139,250,.16) }
  .str { color:#fcd34d } .key { color:var(--key) } .cm { color:var(--muted) }
  .tty { flex:1; min-height:0; display:flex; flex-direction:column }
  .tty .scroll { overflow:hidden; flex:1; display:flex; flex-direction:column; justify-content:flex-end }
  .tty .o { font:400 16px/1.55 ui-monospace,"SF Mono",Menlo,monospace; white-space:pre-wrap; word-break:break-all }
  .tty .o.cmd { color:var(--text); margin-top:10px } .tty .o.cmd:first-child { margin-top:0 } .tty .o.cmd b { color:var(--ok); font-weight:400 }
  .tty .o.ok { color:var(--ok) } .tty .o.bad { color:#f87171 } .tty .o.dim { color:var(--muted) } .tty .o.hl { color:var(--accent) }
  .cwd { font:600 16px ui-monospace,Menlo,monospace; color:var(--muted) }
</style>`;

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
/** A little colour for JSON and YAML: strings, keys and comments. */
const tint = (s) => esc(s)
  .replace(/(#.*)$/, '<span class="cm">$1</span>')
  .replace(/("[^"]*")(\s*:)/g, '<span class="key">$1</span>$2')
  .replace(/(:\s*|\[|,\s*)("[^"]*")/g, '$1<span class="str">$2</span>')
  .replace(/^(\s*-?\s*)([\w.-]+)(:)(?=\s|$)/, '$1<span class="key">$2</span>$3');

/**
 * One file, or two side by side: `files` is [{ name, lines }], each line a string or [tag, string];
 * focus(page, tag) marks the lines with that tag.
 */
export const code = ({ heading, files }) => doc(EXTRA + `
<div class="wrap tight">
  ${heading ? `<h2 style="font-size:32px">${heading}</h2>` : ''}
  <div class="file">${files.map((f) => `
    <div class="panel"><div class="name">${esc(f.name)}</div><pre>${f.lines.map((l) => {
      const [tag, text] = Array.isArray(l) ? l : ['', l];
      return `<span${tag ? ` data-tag="${tag.split(' ').join(' ')}" class="t-${tag.split(' ').join(' t-')}"` : ''}>${tint(text) || ' '}</span>`;
    }).join('')}</pre></div>`).join('')}
  </div>
</div>`);

/** Marks the lines tagged with any of `tags` (a string or a list); none: no line is marked. */
export const focus = (page, tags) => page.evaluate((tags) => {
  const file = document.querySelector('.file');
  file.classList.toggle('focusing', tags.length > 0);
  document.querySelectorAll(".file pre > span").forEach((s) => s.classList.toggle('f', tags.some((t) => s.classList.contains('t-' + t))));
}, [].concat(tags ?? []));

export const terminal = (cwd) => doc(EXTRA + `
<div class="wrap tight">
  <div class="panel term tty">
    <div class="bar"><i></i><i></i><i></i><span class="cwd" style="margin-left:10px">${esc(cwd)}</span></div>
    <div class="scroll"><div id="out"></div></div>
  </div>
</div>`);

/** Types a command at the prompt, as a person would (continuation lines with "\n"). */
export async function command(page, text, delay = 22) {
  await page.evaluate(() => {
    const d = document.createElement('div');
    d.className = 'o cmd'; d.innerHTML = '<b>$</b> <span></span>';
    document.getElementById('out').append(d);
  });
  for (let i = 1; i <= text.length; i++) {
    await page.evaluate((t) => { document.querySelector('#out .cmd:last-child span').textContent = t; }, text.slice(0, i));
    await page.waitForTimeout(text[i - 1] === '\n' ? delay * 6 : delay);
  }
  await page.waitForTimeout(250);
}

/** Adds lines of output; `cls` is ok, bad, dim or hl. */
export const print = (page, lines, cls = '') => page.evaluate(({ lines, cls }) => {
  const out = document.getElementById('out');
  for (const l of lines) {
    const d = document.createElement('div');
    d.className = 'o ' + cls; d.textContent = l;
    out.append(d);
  }
  while (out.children.length > 60) out.firstChild.remove();
}, { lines: [].concat(lines), cls });

const ANSI = /\x1b\[[0-9;?]*[A-Za-z]/g;
/**
 * Runs a real command and prints its output as it comes. `show(line)` returns the line to print,
 * a [line, cls] pair, or nothing to leave the line out. Resolves to the exit code.
 */
export function run(page, cmd, args, { cwd, env, show = (l) => l } = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(cmd, args, { cwd, env: { ...process.env, ...env } });
    let queue = Promise.resolve();
    const feed = (stream) => {
      let rest = '';
      stream.on('data', (b) => {
        const parts = (rest + b.toString()).split('\n');
        rest = parts.pop();
        for (const raw of parts) {
          const r = show(raw.replace(ANSI, '').replace(/\r/g, ''));
          if (r == null || r === false) continue;
          const [line, cls] = Array.isArray(r) ? r : [r, ''];
          queue = queue.then(() => print(page, line, cls)).then(() => page.waitForTimeout(60));
        }
      });
    };
    feed(child.stdout);
    feed(child.stderr);
    child.on('error', reject);
    child.on('close', (code) => queue.then(() => resolve(code)));
  });
}
