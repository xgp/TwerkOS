// The WorkOS pricing calculator (site/pages/workos-pricing.html). The math is in plain functions at the
// top, so it can be checked in Node without a browser:
//   node -e "const vm=require('vm');const c=vm.runInNewContext(require('fs').readFileSync('assets/pricing.js','utf8')+';({workosCost,selfHostCost})');console.log(c.workosCost({mau:2500000,sso:20}))"

/** WorkOS's public list prices, from https://workos.com/pricing, checked 16 December 2026. USD per month. */
const WORKOS = {
  // AuthKit (User Management): "First 1M MAUs: Free", "Each additional 1M MAUs: $2,500/mo"
  mau: { free: 1000000, block: 1000000, price: 2500 },
  // SSO and Directory Sync, per connection, the same tiers. Graduated: connections 1 to 15 at $125, 16 to 30
  // at $100, and so on (WorkOS's own worked example: 25 SSO connections cost $2,875 a month).
  // Above 100 connections the price is "Custom".
  tiers: [[15, 125], [30, 100], [50, 80], [100, 65]],
  customDomain: 99, // "Custom domain: $99/mo"
  logStream: 125, // Audit Logs: "Log streaming (per SIEM connection): $125/mo"
  retention: 99, // Audit Logs: "Event retention (per 1M events): $99/mo"
  radar: { free: 1000, block: 50000, price: 100 }, // "First 1,000 checks: Free", "Per 50K additional checks: $100/mo"
  support: { standard: 0, scale: 1000, enterprise: null }, // Standard free, Scale $1,000/mo, Enterprise custom
};

const count = (v) => Math.max(0, Math.floor(Number(v) || 0));
const amount = (v) => Math.max(0, Number(v) || 0);
const blocks = (used, free, size) => Math.ceil(Math.max(0, used - free) / size);

/** Monthly cost of n SSO or Directory Sync connections, graduated, and how many are over the published tiers. */
function connections(n) {
  n = count(n);
  let monthly = 0, from = 0;
  for (const [upTo, price] of WORKOS.tiers) {
    monthly += Math.max(0, Math.min(n, upTo) - from) * price;
    from = upTo;
  }
  return { monthly, custom: Math.max(0, n - from) };
}

/** WorkOS's list price for the inputs, line by line. `covered`: whether TwerkOS provides that part. */
function workosCost(input) {
  const sso = connections(input.sso);
  const dsync = connections(input.dsync);
  const support = input.support in WORKOS.support ? WORKOS.support[input.support] : 0; // null: custom
  const lines = [
    { label: 'AuthKit, monthly active users', covered: true, monthly: blocks(count(input.mau), WORKOS.mau.free, WORKOS.mau.block) * WORKOS.mau.price },
    { label: 'Single Sign-On connections', covered: true, monthly: sso.monthly },
    { label: 'Custom domain', covered: true, monthly: input.customDomain ? WORKOS.customDomain : 0 },
    { label: 'Directory Sync connections', covered: false, monthly: dsync.monthly },
    { label: 'Audit Logs, log streams', covered: false, monthly: count(input.logStreams) * WORKOS.logStream },
    { label: 'Audit Logs, event retention', covered: false, monthly: Math.ceil(amount(input.auditMillions)) * WORKOS.retention },
    { label: 'Radar checks', covered: false, monthly: blocks(count(input.radarChecks), WORKOS.radar.free, WORKOS.radar.block) * WORKOS.radar.price },
    { label: 'Support plan', covered: false, monthly: support ?? 0 },
  ].map((l) => ({ ...l, yearly: l.monthly * 12 }));
  const sum = (ls) => ls.reduce((t, l) => t + l.yearly, 0);
  return {
    lines,
    coveredYearly: sum(lines.filter((l) => l.covered)),
    otherYearly: sum(lines.filter((l) => !l.covered)),
    yearly: sum(lines),
    customSso: sso.custom,
    customDsync: dsync.custom,
    customSupport: support === null,
  };
}

/** The reader's own estimate of self-hosting TwerkOS, per year. Every input is an assumption. */
function selfHostCost(input) {
  const monthly = count(input.nodes) * amount(input.nodeCost) + amount(input.dbCost) + amount(input.lbCost) + amount(input.otherCost)
    + amount(input.hours) * amount(input.rate);
  return { monthly, yearly: monthly * 12, rounded: Math.round(monthly * 12 / 100) * 100 };
}

// ------------------------------------------------------------------ the page
if (typeof document !== 'undefined') (() => {
  const form = document.getElementById('calc');
  if (!form) return;
  const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: 0 });
  const $ = (id) => document.getElementById(id);
  const value = (id) => { const el = $(id); return el.type === 'checkbox' ? el.checked : el.value; };
  const row = (label, text, cls = '') => `<tr class="${cls}"><td>${label}</td><td>${text}</td></tr>`;

  function render() {
    const w = workosCost({
      mau: value('mau'), sso: value('sso'), dsync: value('dsync'), customDomain: value('customDomain'),
      logStreams: value('logStreams'), auditMillions: value('auditMillions'), radarChecks: value('radarChecks'), support: value('support'),
    });
    const atLeast = w.customSso || w.customDsync || w.customSupport ? 'at least ' : '';
    $('workos-lines').innerHTML = w.lines.map((l) => row(l.label, usd.format(l.yearly))).join('')
      + row('Parts TwerkOS covers', usd.format(w.coveredYearly), 'sub')
      + row('Parts TwerkOS does not cover', usd.format(w.otherYearly), 'sub')
      + row('WorkOS, per year', atLeast + usd.format(w.yearly), 'total');
    const flags = [];
    if (w.customSso || w.customDsync) flags.push('Above 100 connections WorkOS prices are custom. The total counts the first 100 only.');
    if (w.customSupport) flags.push('The Enterprise support plan is priced by WorkOS on request, so it is not in the total.');
    if (w.otherYearly > 0 || w.customSupport) flags.push('TwerkOS does not provide Directory Sync, Audit Logs or Radar, and has no support plan. If you need them, keep them on WorkOS or use another tool, and add that cost to the self-hosting side.');
    $('workos-flag').textContent = flags.join(' ');

    const s = selfHostCost({
      nodes: value('nodes'), nodeCost: value('nodeCost'), dbCost: value('dbCost'), lbCost: value('lbCost'),
      otherCost: value('otherCost'), hours: value('hours'), rate: value('rate'),
    });
    $('self-lines').innerHTML = row('Per month, from your inputs', usd.format(s.monthly))
      + row('Self-hosting, per year', 'about ' + usd.format(s.rounded), 'total');
    $('compare').textContent = `WorkOS for the parts TwerkOS covers: ${w.customSso ? 'at least ' : ''}${usd.format(w.coveredYearly)} a year. Self-hosting TwerkOS on your assumptions: about ${usd.format(s.rounded)} a year.`;
  }
  form.addEventListener('input', render);
  form.addEventListener('submit', (e) => e.preventDefault());
  render();
})();
