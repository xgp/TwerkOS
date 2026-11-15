// Builds evidence/RESULTS.md from the JUnit files written by `bin/poc test` and `bin/poc emulator`.
import { readFileSync, readdirSync, existsSync, writeFileSync } from 'node:fs';
const base = new URL('./evidence/', import.meta.url);
function cases(target) {
  const dir = new URL(`${target}/`, base);
  if (!existsSync(dir)) return [];
  const out = [];
  for (const f of readdirSync(dir).filter((x) => x.endsWith('.junit.xml')).sort()) {
    const xml = readFileSync(new URL(f, dir), 'utf8');
    for (const m of xml.matchAll(/<testcase name="([^"]*)"[^>]*?time="([^"]*)"[^>]*?(\/>|>([\s\S]*?)<\/testcase>)/g)) {
      const body = m[4] ?? '';
      const status = /<skipped/.test(body) ? 'skipped' : /<failure/.test(body) ? 'FAILED' : 'passed';
      const reason = (body.match(/<skipped[^>]*message="([^"]*)"/) ?? body.match(/<failure[^>]*message="([^"]*)"/) ?? [])[1] ?? '';
      out.push({ suite: f.replace('.junit.xml', ''), name: m[1].replace(/&apos;/g, "'").replace(/&quot;/g, '"').replace(/&amp;/g, '&'), status, reason: reason.replace(/&apos;/g, "'").replace(/&quot;/g, '"').replace(/&amp;/g, '&').slice(0, 160) });
    }
  }
  return out;
}
const tw = cases('twerkos'), em = cases('emulator');
const emBy = new Map(em.map((c) => [c.name, c]));
let md = `# Acceptance results\n\nGenerated ${new Date().toISOString()} by \`conformance/report.mjs\` from the JUnit output of the last run.\n`;
md += `\nThis stack: ${tw.filter((c) => c.status === 'passed').length} passed, ${tw.filter((c) => c.status === 'FAILED').length} failed, ${tw.filter((c) => c.status === 'skipped').length} skipped.\n`;
for (const suite of [...new Set(tw.map((c) => c.suite))]) {
  md += `\n## ${suite}\n\n| Check | This stack | WorkOS emulator 0.20.0 |\n|---|---|---|\n`;
  for (const c of tw.filter((x) => x.suite === suite)) {
    const e = emBy.get(c.name);
    const cell = (x) => (x ? `${x.status}${x.reason ? `: ${x.reason}` : ''}` : 'not run');
    md += `| ${c.name.replace(/\|/g, '\\|')} | ${cell(c).replace(/\|/g, '\\|')} | ${cell(e).replace(/\|/g, '\\|')} |\n`;
  }
}
writeFileSync(new URL('RESULTS.md', base), md);
console.log(md.split('\n').slice(0, 4).join('\n'));
