// Builds evidence/RESULTS.md from the JUnit files written by `bin/poc test` (per SDK set), `bin/poc python`, `bin/poc ruby` and `bin/poc emulator`.
import { readFileSync, readdirSync, existsSync, writeFileSync } from 'node:fs';
const base = new URL('./evidence/', import.meta.url);
const un = (s) => s.replace(/&apos;/g, "'").replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&#10;/g, ' ').replace(/&amp;/g, '&');
function cases(target) {
  const dir = new URL(`${target}/`, base);
  if (!existsSync(dir)) return [];
  const out = [];
  for (const f of readdirSync(dir).filter((x) => x.endsWith('.junit.xml')).sort()) {
    const xml = readFileSync(new URL(f, dir), 'utf8');
    for (const m of xml.matchAll(/<testcase ([^>]*?)(\/>|>([\s\S]*?)<\/testcase>)/g)) {
      const name = (m[1].match(/name="([^"]*)"/) ?? [])[1] ?? '';
      const body = m[3] ?? '';
      const status = /<skipped/.test(body) ? 'skipped' : /<failure|<error/.test(body) ? 'FAILED' : 'passed';
      const reason = (body.match(/<skipped[^>]*message="([^"]*)"/) ?? body.match(/<(?:failure|error)[^>]*message="([^"]*)"/) ?? [])[1] ?? '';
      out.push({ suite: f.replace('.junit.xml', ''), name: un(name), status, reason: un(reason).slice(0, 160) });
    }
  }
  return out;
}
const sets = [['twerkos', 'Regression pins: @workos-inc/node 12.3.0, authkit-nextjs 4.6.3'], ['twerkos-latest', 'Latest: @workos-inc/node 12.4.0, authkit-nextjs 4.6.3']];
const runs = Object.fromEntries(sets.map(([t]) => [t, cases(t)]));
const em = cases('emulator'), py = cases('python');
const rb = [['latest', 'workos 11.1.0'], ['v5', 'workos 5.26.0']].map(([s, label]) => [label, cases('ruby').filter((c) => c.suite === `ruby-sdk-${s}`)]);
const emBy = new Map(em.map((c) => [`${c.suite}\n${c.name}`, c]));
const emSuites = new Set(em.map((c) => c.suite));
const count = (l, s) => l.filter((c) => c.status === s).length;
const cell = (x) => (x ? `${x.status}${x.reason ? `: ${x.reason}` : ''}`.replace(/\|/g, '\\|') : 'not run');
let md = `# Acceptance results\n\nGenerated ${new Date().toISOString()} by \`conformance/report.mjs\` from the JUnit output of the last run of each set.\n\n| Run | Passed | Failed | Skipped |\n|---|---|---|---|\n`;
for (const [t, label] of sets) md += `| ${label} (\`evidence/${t}/\`) | ${count(runs[t], 'passed')} | ${count(runs[t], 'FAILED')} | ${count(runs[t], 'skipped')} |\n`;
md += `| Python: workos 10.9.0 (\`evidence/python/\`) | ${count(py, 'passed')} | ${count(py, 'FAILED')} | ${count(py, 'skipped')} |\n`;
for (const [label, l] of rb) md += `| Ruby: ${label} (\`evidence/ruby/\`) | ${count(l, 'passed')} | ${count(l, 'FAILED')} | ${count(l, 'skipped')} |\n`;
md += `\nSkipped checks are the Okta and Entra sign-ins that need the owner at the browser (\`OWNER_SIGNIN=1\`); their recorded runs are in \`evidence/twerkos/providers/\`. The Ruby suite's skipped check is IdP-initiated SAML, which TwerkOS does not support yet.\n`;
const names = (s) => [...new Set(sets.flatMap(([t]) => runs[t].filter((c) => c.suite === s).map((c) => c.name)))];
for (const suite of [...new Set(sets.flatMap(([t]) => runs[t].map((c) => c.suite)))]) {
  const withEm = emSuites.has(suite);
  md += `\n## ${suite}\n\n| Check | Pins (12.3.0) | Latest (12.4.0) |${withEm ? ' WorkOS emulator 0.20.0 |' : ''}\n|---|---|---|${withEm ? '---|' : ''}\n`;
  for (const n of names(suite)) {
    const row = sets.map(([t]) => cell(runs[t].find((c) => c.suite === suite && c.name === n)));
    md += `| ${n.replace(/\|/g, '\\|')} | ${row.join(' | ')} |${withEm ? ` ${cell(emBy.get(`${suite}\n${n}`))} |` : ''}\n`;
  }
}
if (py.length) { md += `\n## python (workos 10.9.0)\n\n| Check | Result |\n|---|---|\n`; for (const c of py) md += `| ${c.name} | ${cell(c)} |\n`; }
for (const [label, l] of rb) if (l.length) { md += `\n## ruby (${label})\n\n| Check | Result |\n|---|---|\n`; for (const c of l) md += `| ${c.name.replace(/\|/g, '\\|')} | ${cell(c)} |\n`; }
writeFileSync(new URL('RESULTS.md', base), md);
console.log(md.split('\n').slice(4, 10).join('\n'));
