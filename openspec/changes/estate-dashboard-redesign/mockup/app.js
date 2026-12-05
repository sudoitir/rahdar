
'use strict';
const P = new URLSearchParams(location.search);
const scheme = P.get('scheme') === 'light' ? 'light' : 'dark';
const estate = ['healthy', 'mixed', 'large'].includes(P.get('estate')) ? P.get('estate') : 'healthy';
const aboutOpen = P.get('about');
const view = P.get('view') === 'table' ? 'table' : 'cards';
document.documentElement.dataset.scheme = scheme;

const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const N = 60, GAP = [20, 21, 22, 23, 24], NOWMIN = 14 * 60 + 32;
const tl = (i) => { const m = NOWMIN - N + i; return String(Math.floor(m / 60)).padStart(2, '0') + ':' + String(m % 60).padStart(2, '0'); };
function rng(a) { return function () { a |= 0; a = (a + 1831565813) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; }
const sum = (a) => a.reduce((x, y) => x + y, 0);
const mean = (a) => { const v = a.filter((x) => x != null); return v.length ? sum(v) / v.length : null; };

/* ---------- formats (features/estate/figures.ts over kernel/metrics/axis.ts) ---------- */
const exact = (n) => Math.round(n).toLocaleString('en-US');
const trimZ = (s) => (s.includes('.') ? s.replace(/\.?0+$/, '') : s);
const compact = (n) => (n >= 1e6 ? trimZ((n / 1e6).toPrecision(3)) + ' M' : trimZ((n / 1e3).toPrecision(3)) + ' k');
const count = (n) => (n < 100000 ? exact(n) : compact(n));
const axisFmt = (n) => (n >= 1e6 ? +(n / 1e6).toFixed(2) + ' M' : n >= 1e3 ? +(n / 1e3).toFixed(2) + ' k' : String(n));
const pct = (r) => { const p = Math.abs(r) * 100; return p < 0.5 ? 'unchanged' : (r > 0 ? 'up ' : 'down ') + Math.round(p) + '%'; };
const ago = (s) => (s < 60 ? s + 's ago' : Math.round(s / 60) + ' min ago');

/* ---------- glyphs and status words (StatusBadge look-alike) ---------- */
const GL = {
  danger: '<svg viewBox="0 0 10 10" aria-hidden="true"><path d="M5 .5 9.5 5 5 9.5.5 5z" fill="currentColor"/></svg>',
  warning: '<svg viewBox="0 0 10 10" aria-hidden="true"><path d="M5 .75 9.5 9H.5z" fill="currentColor"/></svg>',
  ok: '<svg viewBox="0 0 10 10" aria-hidden="true"><circle cx="5" cy="5" r="3.5" fill="none" stroke="currentColor" stroke-width="1.5"/></svg>',
};
const badge = (tone, word, pill) => '<span class="badge ' + (tone === 'ok' ? 'ok' : 'tone-' + tone) + (pill ? ' pill' : '') + '">' + GL[tone] + esc(word) + '</span>';

/* ---------- data ---------- */
const SYS = ['Artemis', 'Kafka', 'RabbitMQ'];
const MARK = { Artemis: 'A', Kafka: 'K', RabbitMQ: 'R' };
const ENV = { production: 'production', staging: 'staging', dr: 'disaster recovery' };
function C(sys, name, env, nodes, backlog, inflight, consumers, dead, base) {
  return { sys, name, env, nodes, nodesUp: nodes, backlog: { v: backlog, est: sys === 'Kafka' }, inflight, consumers, dead, base: base || 0,
    health: 'OK', causes: [], since: null, fresh: { state: 'live' }, alerts: 0, unreachable: false };
}
let clusters = [
  C('Artemis', 'artemis-primary', 'production', 2, 1204, 86, 14, 0, 610),
  C('Artemis', 'artemis-secondary', 'production', 2, 38512, 214, 22, 12, 90),
  C('Artemis', 'artemis-tertiary', 'staging', 2, 220, 4, 6, 0, 30),
  C('Artemis', 'orders-eu', 'production', 2, 12840, 640, 31, 214, 1050),
  C('Artemis', 'orders-us', 'production', 2, 9310, 512, 29, 0, 400),
  C('Artemis', 'payments', 'production', 2, 640, 88, 18, 3, 820),
  C('Artemis', 'notifications', 'production', 2, 71300, 1210, 12, 1060, 260),
  C('Artemis', 'billing', 'production', 2, 2015, 41, 9, 0, 120),
  C('Artemis', 'audit-bus', 'dr', 2, 0, 0, 4, 0, 20),
  C('Kafka', 'events', 'production', 3, 1820000, null, 64, null),
  C('Kafka', 'events-dr', 'dr', 3, 412000, null, 38, null),
  C('Kafka', 'clickstream', 'production', 5, 1960000, null, 72, null),
  C('Kafka', 'ledger', 'production', 3, 8400, null, 21, null),
  C('Kafka', 'telemetry', 'production', 4, 310000, null, 44, null),
  C('Kafka', 'cdc', 'production', 3, 52000, null, 17, null),
  C('Kafka', 'search-index', 'production', 3, 190000, null, 12, null),
  C('Kafka', 'ml-features', 'staging', 3, 14000, null, 8, null),
  C('RabbitMQ', 'rabbit', 'production', 3, 18420, 920, 48, 40),
  C('RabbitMQ', 'rabbit-eu', 'production', 3, 6210, 310, 26, 0),
  C('RabbitMQ', 'rabbit-tasks', 'production', 3, 142880, 2210, 38, 520),
  C('RabbitMQ', 'rabbit-mail', 'production', 2, 310, 12, 6, 0),
  C('RabbitMQ', 'rabbit-edge', 'production', 3, 0, 0, 5, 0),
  C('RabbitMQ', 'rabbit-batch', 'production', 3, 88400, 640, 14, 12),
  C('RabbitMQ', 'rabbit-staging', 'staging', 1, 12, 0, 2, 0),
];
if (estate === 'large') {
  clusters = clusters.concat([
    C('Artemis', 'fulfilment', 'production', 2, 4100, 120, 11, 2, 180),
    C('Artemis', 'returns', 'production', 2, 380, 14, 5, 0, 60),
    C('Artemis', 'inventory', 'production', 2, 15600, 330, 17, 40, 240),
    C('Kafka', 'audit-stream', 'production', 3, 6800, null, 9, null),
    C('Kafka', 'iot-ingest', 'production', 6, 780000, null, 52, null),
    C('Kafka', 'recs', 'staging', 3, 2100, null, 6, null),
    C('RabbitMQ', 'rabbit-ops', 'production', 3, 940, 40, 10, 0),
    C('RabbitMQ', 'rabbit-reports', 'production', 3, 24100, 180, 8, 6),
  ]);
}
const by = (n) => clusters.find((c) => c.name === n);
const alertsOn = estate !== 'large';
if (estate !== 'healthy') {
  const u = by('orders-us'); Object.assign(u, { health: 'Unreachable', unreachable: true, nodesUp: 0, causes: ['No answer for 12 min'], since: '14:21', fresh: { state: 'unavailable', lastSeen: 12 } });
  const e = by('events'); Object.assign(e, { health: 'Degraded', causes: ['3 under-replicated partitions', 'Quorum is 2 of 3 voters'], since: '13:47', alerts: 2 });
  const t = by('rabbit-tasks'); Object.assign(t, { health: 'Degraded', causes: ['Memory alarm on node rabbit-tasks-2'], since: '14:05', alerts: 1, isNew: true });
  const g = by('rabbit-edge'); Object.assign(g, { fresh: { state: 'stale', age: 4 } });
  by('artemis-primary').alerts = 1;
}
const kafkaN = clusters.filter((c) => c.sys === 'Kafka').length;

/* attention findings, ranked: unreachable/critical, degraded, stale, alerts; then since descending */
const findings = [];
for (const c of clusters) {
  if (c.unreachable) findings.push({ r: 1, tone: 'danger', level: 'Unreachable', c, cause: c.causes[0] + ' (last answer 14:20)', since: 'Seen since ' + c.since });
  else if (c.health === 'Degraded') findings.push({ r: 2, tone: 'warning', level: 'Degraded', c, cause: c.causes[0] + (c.causes.length > 1 ? '  ·  ' + (c.causes.length - 1) + ' more cause' : ''), since: 'Seen since ' + c.since, isNew: c.isNew });
  if (c.fresh.state === 'stale') findings.push({ r: 3, tone: 'warning', level: 'Stale', c, cause: 'Last read ' + c.fresh.age + ' min ago, showing the earlier figures', since: 'Since unknown' });
}
if (estate !== 'healthy' && alertsOn) {
  findings.push({ r: 4, tone: 'warning', level: 'Alert firing', c: by('events'), cause: 'Consumer lag above threshold on 2 groups', since: 'Firing since 13:50' });
  findings.push({ r: 4, tone: 'warning', level: 'Alert firing', c: by('artemis-primary'), cause: 'orders.dlq holds more than 500 messages', since: 'Firing since 12:10' });
  findings.push({ r: 4, tone: 'warning', level: 'Alert firing', c: by('rabbit-tasks'), cause: 'Unacknowledged messages above threshold', since: 'Firing since 14:08' });
}
findings.sort((a, b) => a.r - b.r);
const needs = (c) => c.health !== 'OK' || c.fresh.state !== 'live' || c.alerts > 0;
const attnClusters = clusters.filter(needs);

/* ---------- series on one bucket grid ---------- */
const orderBuckets = (c) => Array.from({ length: N }, (_, i) => {
  if (GAP.includes(i)) return null;
  if (c.unreachable && i >= 48) return null;
  const r = rng(c.name.length * 131 + i * 7 + c.base)();
  return Math.max(0, c.base * (1 + 0.1 * Math.sin(i / 7 + c.base) + (r - 0.5) * 0.14));
});
const artemis = clusters.filter((c) => c.sys === 'Artemis');
artemis.forEach((c) => (c.rate = orderBuckets(c)));
const addTot = Array.from({ length: N }, (_, i) => { const v = artemis.map((c) => c.rate[i]).filter((x) => x != null); return v.length ? sum(v) : null; });
const ackTot = addTot.map((v, i) => (v == null ? null : v * (0.975 + 0.012 * Math.sin(i / 5)) ));
const prevAdd = Array.from({ length: N }, (_, i) => addTot[Math.min(N - 1, i)] != null || GAP.includes(i) ? (mean(addTot) * 0.85) * (1 + 0.08 * Math.sin(i / 9 + 1) + (rng(i + 5)() - 0.5) * 0.1) : null);
const totalBacklog = sum(clusters.filter((c) => !c.unreachable).map((c) => c.backlog.v));
const gaugeOf = (v, seed, drift) => Array.from({ length: N }, (_, i) => GAP.includes(i) ? null : v * (1 - drift + drift * (i / N) + (rng(seed + i)() - 0.5) * 0.012));
const backTot = gaugeOf(totalBacklog, 3, 0.05); backTot[N - 1] = totalBacklog;
const prevBack = Array.from({ length: N }, (_, i) => totalBacklog * 0.94 * (1 + (rng(i + 91)() - 0.5) * 0.012 + 0.012 * Math.sin(i / 11)));
const cur = mean(addTot), prv = mean(prevAdd), changeAdd = cur / prv - 1;
const changeBack = mean(backTot) / mean(prevBack) - 1;
const CROSS = 38;

/* ---------- panel chrome ---------- */
function panel(o) {
  const id = o.id;
  const about = '<span class="aw"><button class="about" aria-label="About ' + esc(o.title) + '" aria-describedby="d-' + id + '" aria-expanded="' + (aboutOpen === id) + '">?</button>' +
    '<span class="vh" id="d-' + id + '">' + esc(o.about) + '</span>' + (aboutOpen === id ? '<div class="pop" role="dialog">' + esc(o.about) + '</div>' : '') + '</span>';
  const meta = (o.bound ? '<span class="bound">' + o.bound + '</span>' : '') + (o.asOf ? '<span>' + o.asOf + '</span>' : '') + (o.link ? '<a href="#">' + esc(o.link) + '</a>' : '');
  return '<section class="panel" aria-labelledby="h-' + id + '"><div class="pn-h"><h2 id="h-' + id + '">' + esc(o.title) + '</h2>' + about + '<div class="pn-meta">' + meta + '</div></div><div class="pn-b' + (o.flush ? ' flush' : '') + '">' + o.body + '</div></section>';
}
const clName = (c) => '<span class="cl"><span class="mark" title="' + c.sys + '">' + MARK[c.sys] + '</span><a href="#">' + esc(c.name) + '</a></span>';

/* ---------- header and toolbar ---------- */
const current = clusters.filter((c) => c.fresh.state === 'live').length;
const staleN = clusters.filter((c) => c.fresh.state === 'stale').length, unavN = clusters.filter((c) => c.fresh.state === 'unavailable').length;
let freshText = 'Read 6s ago · ' + current + ' of ' + clusters.length + ' clusters current';
if (staleN || unavN) freshText += ', ' + [staleN && staleN + ' stale', unavN && unavN + ' unavailable'].filter(Boolean).join(', ');
const head =
  '<div class="pagehead"><h1>Dashboard</h1><p>' + clusters.length + ' clusters across Artemis, Kafka and RabbitMQ</p></div>' +
  '<div class="toolbar" role="toolbar" aria-label="Dashboard"><div class="seg" role="group" aria-label="Range">' +
  ['15m', '1h', '6h', '24h', '7d'].map((r) => '<button aria-pressed="' + (r === '1h') + '">' + r + '</button>').join('') + '</div>' +
  '<span class="summary">' + freshText + '</span><span class="sp"></span>' +
  '<button class="btn">Find across clusters <kbd>/</kbd></button></div>';

/* ---------- needs attention ---------- */
function attention() {
  let body;
  if (!findings.length) {
    body = '<div class="verdict"><strong>Nothing needs attention across ' + clusters.length + ' clusters</strong><span>Every cluster was read completely, 6s ago.</span></div>';
  } else {
    const k = new Set(findings.map((f) => f.c.name)).size;
    body = '<div class="verdict has"><strong>' + findings.length + ' findings on ' + k + ' of ' + clusters.length + ' clusters</strong><span>Worst first. Filters on this page do not narrow this list.</span></div>' +
      '<table class="tbl att"><thead><tr><th style="inline-size:7.75rem">Finding</th><th style="inline-size:11rem">Cluster</th><th>Cause</th><th style="inline-size:9.5rem">Since</th><th style="inline-size:3.5rem"><span class="vh">Open</span></th></tr></thead><tbody>' +
      findings.map((f) => '<tr><td>' + badge(f.tone, f.level, true) + '</td><td>' + clName(f.c) + '</td><td class="trunc" title="' + esc(f.cause) + '">' + esc(f.cause) + (f.isNew ? '<span class="newtag">New</span>' : '') + '</td><td class="dim">' + esc(f.since) + '</td><td><a href="#">Open</a></td></tr>').join('') + '</tbody></table>';
  }
  return panel({ id: 'attention', title: 'Needs attention', about: 'Findings across every cluster you may see, worst first, with when this server first saw each. It is never filtered.', bound: findings.length ? findings.length + ' of ' + findings.length : '', asOf: '6s ago', link: 'Open alerts', body, flush: findings.length > 0 });
}

/* ---------- KPI band ---------- */
function kpi() {
  const known = clusters.filter((c) => !c.unreachable);
  const h = { ok: 0, degraded: 0, unreachable: 0 };
  clusters.forEach((c) => (c.unreachable ? h.unreachable++ : c.health === 'Degraded' ? h.degraded++ : h.ok++));
  const totalNodes = sum(clusters.map((c) => c.nodes)), upNodes = sum(clusters.map((c) => c.nodesUp));
  const exclU = clusters.length - known.length;
  const inflight = sum(known.filter((c) => c.inflight != null).map((c) => c.inflight));
  const dead = sum(known.filter((c) => c.dead != null).map((c) => c.dead));
  const cons = sum(known.map((c) => c.consumers));
  const fa = sum(clusters.map((c) => c.alerts));
  const faN = clusters.filter((c) => c.alerts > 0).length;
  const word = (t, tone) => '<span class="tone-' + tone + '">' + t + '</span>';
  const clCap = h.degraded || h.unreachable ? h.ok + ' OK' + (h.degraded ? ' · ' + word(h.degraded + ' Degraded', 'warning') : '') + (h.unreachable ? ' · ' + word(h.unreachable + ' Unreachable', 'danger') : '') : 'All ' + clusters.length + ' OK';
  const stat = (l, v, cap, sp, tone) => '<div class="stat"><div class="l">' + l + '</div><div class="v' + (tone ? ' tone-' + tone : '') + '">' + v + '</div><div class="c">' + cap + '</div><div class="sp">' + (sp || '') + '</div></div>';
  const bsp = sparkSvg(backTot, 120, 24, 's1', [Math.min(...backTot.filter((x) => x != null)) * 0.998, Math.max(...backTot.filter((x) => x != null)) * 1.002], true, true);
  return '<section class="kpi" aria-label="Totals">' +
    stat('Clusters', clusters.length, clCap) +
    stat('Nodes reachable', upNodes + '<small>of ' + totalNodes + '</small>', upNodes < totalNodes ? word(totalNodes - upNodes + ' not reachable', 'danger') + ' (' + clusters.filter((c) => c.nodesUp < c.nodes).map((c) => c.name).join(', ') + ')' : 'Every node answered', '', '') +
    stat('Backlog', '≈ ' + compact(totalBacklog), pct(changeBack) + ' vs previous 1h<br>Estimate: Kafka lag' + (exclU ? '<br>Excludes ' + exclU + ' unreachable' : ''), bsp) +
    stat('In flight', exact(inflight), 'Excludes ' + kafkaN + ' Kafka: not reported' + (exclU ? '<br>Excludes ' + exclU + ' unreachable' : '')) +
    stat('Consumers', exact(cons), exclU ? 'Excludes ' + exclU + ' unreachable' : 'Across ' + clusters.length + ' clusters') +
    stat('Dead letters', exact(dead), 'Excludes ' + kafkaN + ' Kafka: not applicable' + (exclU ? '<br>Excludes ' + exclU + ' unreachable' : '')) +
    (alertsOn ? stat('Firing alerts', fa === 0 ? '0' : String(fa), fa === 0 ? 'Alerting is on, none firing' : 'in ' + faN + ' clusters', '', fa ? 'warning' : '')
      : stat('Firing alerts', '<span class="dim">Off</span>', 'Alerting is disabled in Settings')) +
    '</section>';
}

/* ---------- sparklines and charts ---------- */
function segments(data, x, y) {
  const segs = []; let cur = [];
  data.forEach((v, i) => { if (v == null) { if (cur.length) segs.push(cur); cur = []; } else cur.push([x(i), y(v)]); });
  if (cur.length) segs.push(cur);
  return segs;
}
const pathOf = (segs) => segs.map((s) => (s.length === 1 ? 'M' + s[0][0] + ' ' + s[0][1] + 'h0.01' : 'M' + s.map((p) => p[0].toFixed(1) + ' ' + p[1].toFixed(1)).join('L'))).join('');
function sparkSvg(data, w, h, cls, dom, cross, fluid) {
  const x = (i) => 1 + (i / (N - 1)) * (w - 2), y = (v) => h - 2 - ((v - dom[0]) / (dom[1] - dom[0] || 1)) * (h - 4);
  return '<svg width="' + (fluid ? '100%' : w) + '" height="' + h + '" viewBox="0 0 ' + w + ' ' + h + '"' + (fluid ? ' preserveAspectRatio="none"' : '') + ' aria-hidden="true"><path class="sline ' + cls + '" d="' + pathOf(segments(data, x, y)) + '"/>' + (cross ? '<line class="sx" x1="' + x(CROSS) + '" x2="' + x(CROSS) + '" y1="0" y2="' + h + '"/>' : '') + '</svg>';
}
function niceTicks(max) {
  const raw = max / 4, mag = Math.pow(10, Math.floor(Math.log10(raw))), f = raw / mag;
  const step = (f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10) * mag;
  const t = []; for (let v = 0; v <= max + 1e-9; v += step) t.push(v);
  if (t[t.length - 1] < max) t.push(t[t.length - 1] + step);
  return t;
}
function lineChart(w, h, o) {
  const m = { l: 46, r: 10, t: 8, b: 22 }, iw = w - m.l - m.r, ih = h - m.t - m.b;
  const all = o.series.flatMap((s) => s.data).filter((v) => v != null);
  const lo = o.floor ? Math.min(...all) : 0, hi = Math.max(...all);
  const lo2 = o.floor ? lo - (hi - lo) * 0.9 : 0;
  const ticks = o.floor ? (() => { const span = hi - lo2; const t = niceTicks(span * 1.08); const st = t[1]; const base = Math.floor(lo2 / st) * st; return t.map((v) => base + v); })() : niceTicks(hi * 1.05);
  const dmin = ticks[0], dmax = ticks[ticks.length - 1];
  const x = (i) => m.l + (i / (N - 1)) * iw, y = (v) => m.t + ih - ((v - dmin) / (dmax - dmin)) * ih;
  let s = '<svg width="' + w + '" height="' + h + '" viewBox="0 0 ' + w + ' ' + h + '" role="img" aria-label="' + esc(o.label) + '">';
  ticks.forEach((t) => { s += '<line class="g-grid" x1="' + m.l + '" x2="' + (w - m.r) + '" y1="' + y(t) + '" y2="' + y(t) + '"/><text class="g-ax" x="' + (m.l - 6) + '" y="' + (y(t) + 4) + '" text-anchor="end">' + axisFmt(t) + '</text>'; });
  for (let i = 0; i < N; i += 10) s += '<text class="g-ax" x="' + x(i) + '" y="' + (h - 6) + '" text-anchor="' + (i === 0 ? 'start' : 'middle') + '">' + tl(i) + '</text>';
  s += '<text class="g-ax" x="' + (w - m.r) + '" y="' + (h - 6) + '" text-anchor="end">' + tl(N - 1) + '</text>';
  const g0 = GAP[0] - 1, g1 = GAP[GAP.length - 1] + 1;
  s += '<rect class="g-gap" x="' + x(g0) + '" y="' + m.t + '" width="' + (x(g1) - x(g0)) + '" height="' + ih + '"><title>No samples ' + tl(GAP[0]) + ' to ' + tl(GAP[GAP.length - 1]) + '</title></rect>';
  o.series.slice().reverse().forEach((se) => { s += '<path class="ln ' + se.cls + '" d="' + pathOf(segments(se.data, x, y)) + '"/>'; });
  s += '<line class="g-cross" x1="' + x(CROSS) + '" x2="' + x(CROSS) + '" y1="' + m.t + '" y2="' + (m.t + ih) + '"/>';
  o.series.forEach((se) => { if (se.data[CROSS] != null) s += '<circle class="dt ' + se.cls + '" cx="' + x(CROSS) + '" cy="' + y(se.data[CROSS]) + '" r="3.5"/>'; });
  s += '</svg>';
  return { svg: s, cx: x(CROSS), base: dmin };
}
const tipHtml = (title, rows) => '<div class="t">' + title + '</div>' + rows.map((r) => '<div class="r"><i class="' + r[0] + '"></i><span>' + r[1] + '</span><b>' + r[2] + '</b></div>').join('');

function charts() {
  const left = clusters.filter((c) => c.sys !== 'Artemis').length;
  const noSamples = estate === 'healthy' ? 0 : 1;
  const incl = artemis.length;
  const leftNote = (left + noSamples) + ' clusters left out: ' + left + ' not reported by Kafka and RabbitMQ' + (noSamples ? ', ' + noSamples + ' with no samples in this window' : '');
  const leftList = clusters.filter((c) => c.sys !== 'Artemis').map((c) => '<li>' + esc(c.name) + ': not reported by ' + c.sys + '</li>').join('') + (noSamples ? '<li>orders-us: no samples in the last 12 minutes</li>' : '');
  const tbl = (cols, rowsHtml) => '<details><summary>Show this window as a table</summary><table class="tbl"><thead><tr>' + cols.map((c, i) => '<th class="' + (i ? 'num' : '') + '">' + c + '</th>').join('') + '</tr></thead><tbody>' + rowsHtml + '</tbody></table></details>';
  const trows = (fn) => [0, 1, 2].map(fn).join('');
  const thr = panel({ id: 'throughput', title: 'Throughput', about: 'Messages added and acknowledged per second across the clusters that report them, in one-minute buckets. A missing bucket is a gap, never zero.', bound: incl + ' of ' + clusters.length + ' clusters', asOf: '1 min buckets', link: 'Open cluster metrics',
    body: '<div class="sumline"><b>' + exact(addTot[N - 1]) + '<small> msg/s added now</small></b><small>' + pct(changeAdd) + ' vs previous 1h</small></div>' +
      '<div class="legend"><span><i class="k1"></i>Added/s</span><span><i class="k2"></i>Acked/s</span><span><i class="k3"></i>Added, previous 1h</span></div>' +
      '<div class="chart" id="c-thr"></div><ul class="notes"><li>Counts each message once for each subscription it reaches. A shaded stretch has no samples.</li><li>' + leftNote + '</li></ul>' +
      '<details><summary>Which clusters were left out</summary><ul>' + leftList + '</ul></details>' +
      tbl(['Time', 'Added/s', 'Acked/s'], trows((k) => '<tr><td>' + tl(N - 3 + k) + '</td><td class="num">' + exact(addTot[N - 3 + k] ?? 0) + '</td><td class="num">' + exact(ackTot[N - 3 + k] ?? 0) + '</td></tr>')) });
  const bl = panel({ id: 'backlog', title: 'Backlog', about: 'Messages waiting across all clusters, sampled once a minute. Kafka lag is an estimate, so the total is.', bound: clusters.length - (estate === 'healthy' ? 0 : 0) + ' of ' + clusters.length + ' clusters', asOf: '1 min buckets', link: 'Open cluster metrics',
    body: '<div class="sumline"><b>≈ ' + compact(backTot[N - 1]) + '<small> messages now</small></b><small>' + pct(changeBack) + ' vs previous 1h</small></div>' +
      '<div class="legend"><span><i class="k1"></i>Backlog</span><span><i class="k3"></i>Backlog, previous 1h</span></div>' +
      '<div class="chart" id="c-bl"></div><ul class="notes"><li>Estimate: includes Kafka lag.</li><li>Samples are one a minute; a shaded stretch has none.</li><li class="axisnote"></li></ul>' +
      tbl(['Time', 'Backlog'], trows((k) => '<tr><td>' + tl(N - 3 + k) + '</td><td class="num">≈ ' + exact(backTot[N - 3 + k] ?? 0) + '</td></tr>')) });
  return '<div class="pair">' + thr + bl + '</div>';
}

function contributors() {
  const rank = [...artemis].sort((a, b) => mean(b.rate) - mean(a.rate));
  const top = rank.slice(0, 5), rest = rank.slice(5);
  const othersRate = Array.from({ length: N }, (_, i) => { const v = rest.map((c) => c.rate[i]).filter((x) => x != null); return v.length ? sum(v) : null; });
  const rdom = [0, Math.max(...top.flatMap((c) => c.rate.filter((x) => x != null)))];
  const rrow = (name, data, cls, rowHtml, prev) => '<div class="crow"><span class="n">' + name + '</span>' + sparkSvg(data, 128, 24, cls, rdom, true, true) + '<span class="num">' + rowHtml + '</span><span class="d">' + prev + '</span></div>';
  const chg = (c) => pct(Math.sin(c.base) * 0.08 + 0.02);
  const rLeft = top.map((c) => rrow(clName(c), c.rate, 's1', exact(mean(c.rate)) + ' /s', chg(c))).join('') + rrow('<span class="dim">Others (' + rest.length + ')</span>', othersRate, 's3', exact(mean(othersRate)) + ' /s', 'unchanged');
  const bk = [...clusters].filter((c) => !c.unreachable).sort((a, b) => b.backlog.v - a.backlog.v);
  const btop = bk.slice(0, 5), brest = bk.slice(5);
  const bser = (v, seed) => gaugeOf(v, seed, 0.04);
  const bdom = [0, btop[0].backlog.v * 1.04];
  const orest = bser(sum(brest.map((c) => c.backlog.v)), 77);
  const brow = (name, data, cls, val, est, i) => { const v = data.filter((x) => x != null), d = [Math.min(...v) * 0.995, Math.max(...v) * 1.005]; return '<div class="crow"><span class="n">' + name + '</span>' + sparkSvg(data, 128, 24, cls, d, true, true) + '<span class="num">' + (est ? '≈ ' : '') + count(val) + '</span><span class="d">' + pct(mean(data.slice(30)) / mean(data.slice(0, 30)) - 1) + '</span></div>'; };
  const rRight = btop.map((c, i) => brow(clName(c), bser(c.backlog.v, 11 + i), 's1', c.backlog.v, c.backlog.est)).join('') + brow('<span class="dim">Others (' + brest.length + ')</span>', orest, 's3', sum(brest.map((c) => c.backlog.v)), true);
  return panel({ id: 'contrib', title: 'Largest contributors', about: 'The five busiest and the five largest clusters over the same window, plus every other cluster summed. Message rates share one scale; each backlog line has its own, so its shape is visible. The crosshair follows the charts above.', bound: 'Top 5 and others', asOf: 'Mean over 1h', link: 'Open cluster metrics',
    body: '<div class="contrib"><div><h3>Busiest by messages added</h3>' + rLeft + '</div><div><h3>Largest backlogs</h3>' + rRight + '</div></div>' });
}

/* ---------- clusters ---------- */
function freshWord(c) {
  if (c.fresh.state === 'live') return 'Live';
  if (c.fresh.state === 'stale') return '<span class="tone-warning">Stale · ' + c.fresh.age + ' min</span>';
  return '<span class="tone-danger">Unavailable · last seen ' + c.fresh.lastSeen + ' min ago</span>';
}
const nodesTxt = (c) => (c.unreachable ? 'Unavailable' : c.nodesUp + ' of ' + c.nodes);
function card(c) {
  const un = c.unreachable;
  const tone = un ? 'danger' : c.health === 'Degraded' ? 'warning' : c.fresh.state === 'stale' || c.alerts ? 'warning' : 'ok';
  const word = un ? 'Unreachable' : c.health === 'Degraded' ? 'Degraded' : 'OK';
  const wtone = un ? 'danger' : c.health === 'Degraded' ? 'warning' : 'ok';
  const cause = c.causes.length ? esc(c.causes[0]) : c.fresh.state === 'stale' ? 'Health read ' + c.fresh.age + ' min ago, not current' : c.alerts ? c.alerts + ' alert' + (c.alerts > 1 ? 's' : '') + ' firing' : 'No cause';
  const sub = c.causes.length ? 'Seen since ' + c.since + (c.causes.length > 1 ? ' · <button class="more" aria-expanded="false">' + (c.causes.length - 1) + ' more cause</button>' : '') : c.fresh.state === 'stale' ? 'Since unknown' : c.alerts ? 'Firing since ' + (c.name === 'events' ? '13:50' : c.name === 'rabbit-tasks' ? '14:08' : '12:10') : '';
  const w = (t) => '<dd class="w">' + t + '</dd>';
  const bk = un ? w('Unavailable') : '<dd>' + (c.backlog.est ? '≈ ' : '') + count(c.backlog.v) + '</dd>';
  const infl = un ? w('Unavailable') : c.inflight == null ? w('Not reported by Kafka') : '<dd>' + count(c.inflight) + '</dd>';
  const cons = un ? w('Unavailable') : '<dd>' + count(c.consumers) + '</dd>';
  const dead = un ? w('Unavailable') : c.dead == null ? w('Not applicable') : '<dd>' + count(c.dead) + '</dd>';
  const al = !alertsOn ? w('Off: alerting disabled') : un ? w('Unavailable') : c.alerts ? '<dd class="tone-warning">' + c.alerts + ' firing</dd>' : '<dd>0</dd>';
  const nd = un ? w('Unavailable') : '<dd>' + nodesTxt(c) + '</dd>';
  let spark;
  if (c.sys === 'Artemis' && c.rate && !un) spark = sparkSvg(c.rate, 120, 22, 's1', [0, Math.max(...c.rate.filter((x) => x != null)) * 1.1]) + '<span>msg/s added</span>';
  else if (un) spark = '<span>Rate unavailable</span>';
  else spark = '<span>Rate not reported by ' + c.sys + '</span>';
  return '<article class="card ' + (un ? 'crit' : tone === 'warning' ? 'warn' : '') + '" aria-label="' + esc(c.name + ', ' + word) + '"><div class="hd"><span class="mark" title="' + c.sys + '">' + MARK[c.sys] + '</span><a class="nm" href="#">' + esc(c.name) + '</a><span class="env">' + esc(c.env) + '</span>' + badge(wtone, word, true) + '</div>' +
    '<div class="cause" title="' + (c.causes.length ? esc(c.causes.join('; ')) : '') + '">' + cause + '</div><div class="sub">' + sub + '</div>' +
    (un ? '<p class="gone">Nodes, backlog, in flight, consumers, dead letters and alerts are unavailable until the cluster answers.</p>' : '<dl class="mx" style="margin:0"><div><dt>Nodes</dt>' + nd + '</div><div><dt>Backlog</dt>' + bk + '</div><div><dt>In flight</dt>' + infl + '</div><div><dt>Consumers</dt>' + cons + '</div><div><dt>Dead letters</dt>' + dead + '</div><div><dt>Alerts</dt>' + al + '</div></dl>') +
    '<div class="ft"><span style="display:inline-flex;align-items:center;gap:.5rem">' + spark + '</span><span class="fr">' + freshWord(c) + '</span></div></article>';
}
const tile = (c) => '<a class="tile" href="#" aria-label="' + esc(c.name + ', OK, ' + c.nodesUp + ' of ' + c.nodes + ' nodes, backlog ' + (c.backlog.est ? 'about ' : '') + exact(c.backlog.v) + ', live') + '"><span class="t1"><span class="mark" title="' + c.sys + '">' + MARK[c.sys] + '</span><span class="nm">' + esc(c.name) + '</span><span class="fr">Live</span></span><span class="t2"><span>' + esc(c.env) + '</span><span>' + c.nodesUp + ' of ' + c.nodes + ' nodes</span><span>' + (c.backlog.est ? '≈ ' : '') + count(c.backlog.v) + '</span></span></a>';

function clusterTable() {
  const rows = clusters.map((c) => {
    const un = c.unreachable, W = '<span class="dim">Unavailable</span>';
    return '<tr><td>' + clName(c) + '</td><td>' + c.sys + '</td><td class="dim">' + c.env + '</td><td>' + (un ? badge('danger', 'Unreachable') : c.health === 'Degraded' ? badge('warning', 'Degraded') : badge('ok', 'OK')) + '</td><td class="num">' + (un ? W : c.nodesUp + ' of ' + c.nodes) + '</td><td class="num">' + (un ? W : (c.backlog.est ? '≈ ' : '') + count(c.backlog.v)) + '</td><td class="num">' + (un ? W : c.inflight == null ? '<span class="dim">Not reported</span>' : count(c.inflight)) + '</td><td class="num">' + (un ? W : count(c.consumers)) + '</td><td class="num">' + (un ? W : c.dead == null ? '<span class="dim">Not applicable</span>' : count(c.dead)) + '</td><td class="num">' + (!alertsOn ? '<span class="dim">Off</span>' : un ? W : c.alerts ? '<span class="tone-warning">' + c.alerts + ' firing</span>' : '0') + '</td><td style="white-space:nowrap">' + freshWord(c) + '</td></tr>';
  }).join('');
  return '<table class="tbl"><thead><tr><th>Cluster</th><th>System</th><th>Environment</th><th>Health</th><th class="num">Nodes</th><th class="num">Backlog</th><th class="num">In flight</th><th class="num">Consumers</th><th class="num">Dead letters</th><th class="num">Alerts</th><th>Freshness</th></tr></thead><tbody>' + rows + '</tbody></table>';
}
function clustersPanel() {
  const tools = '<div class="ctools" role="toolbar" aria-label="Clusters"><span class="field">System <span class="sel">All</span></span><span class="field">Environment <span class="sel">All</span></span><div class="seg" role="group" aria-label="Health"><button aria-pressed="true">All</button><button aria-pressed="false">Needs attention</button><button aria-pressed="false">Healthy</button></div><span style="flex:1"></span><div class="seg" role="group" aria-label="View"><button aria-pressed="' + (view === 'cards') + '">Cards</button><button aria-pressed="' + (view === 'table') + '">Table</button></div></div>';
  let body;
  if (view === 'table') body = clusterTable();
  else body = SYS.map((s) => {
    const all = clusters.filter((c) => c.sys === s).sort((a, b) => a.name.localeCompare(b.name));
    const a = all.filter(needs), hlt = all.filter((c) => !needs(c));
    const sevOf = (c) => (c.unreachable ? 0 : c.health === 'Degraded' ? 1 : c.fresh.state === 'stale' ? 2 : 3);
    a.sort((x, y) => sevOf(x) - sevOf(y) || x.name.localeCompare(y.name));
    return '<div class="grp" role="group" aria-label="' + s + '"><h3>' + s + ' <span>· ' + all.length + ' clusters' + (a.length ? ' · ' + a.length + ' need' + (a.length === 1 ? 's' : '') + ' attention' : '') + '</span></h3>' +
      (a.length ? '<div class="cards">' + a.map(card).join('') + '</div>' : '') + '<div class="tiles">' + hlt.map(tile).join('') + '</div></div>';
  }).join('');
  return panel({ id: 'clusters', title: 'Clusters by system', about: 'Every cluster you may see, grouped by system, attention first. These filters narrow this panel only; attention, totals and charts cover the whole estate.', bound: clusters.length + ' of ' + clusters.length, asOf: '6s ago', link: 'Open clusters', body: tools + body });
}

/* ---------- lists ---------- */
const topB = [
  ['orders.v2 · group billing', 'clickstream', 'Kafka', 1210000, true], ['pageviews · group ranker', 'clickstream', 'Kafka', 640000, true], ['events.raw · group indexer', 'events', 'Kafka', 1090000, true],
  ['events.enriched · group warehouse', 'events', 'Kafka', 610000, true], ['telemetry.cpu · group alerts', 'telemetry', 'Kafka', 188000, true], ['ORDERS.DLQ', 'notifications', 'Artemis', 61200, false],
  ['tasks.render', 'rabbit-tasks', 'RabbitMQ', 88100, false], ['tasks.thumbnail', 'rabbit-tasks', 'RabbitMQ', 41200, false], ['batch.nightly', 'rabbit-batch', 'RabbitMQ', 70300, false], ['orders.in::billing', 'artemis-secondary', 'Artemis', 22400, false],
].sort((a, b) => b[3] - a[3]);
const stalled = [
  ['billing on orders.v2', 'clickstream', 'Kafka', 1210000, '42 min', true], ['tasks.render::workers', 'rabbit-tasks', 'RabbitMQ', 88100, '18 min', false],
  ['ORDERS.DLQ::replayer', 'notifications', 'Artemis', 61200, '2 h 10 min', false], ['indexer on events.raw', 'events', 'Kafka', 1090000, '9 min', true], ['batch.nightly::etl', 'rabbit-batch', 'RabbitMQ', 70300, '27 min', false], ['orders.in::billing', 'artemis-secondary', 'Artemis', 22400, '6 min', false],
];
const byName = (n) => by(n) || { name: n, sys: 'Kafka' };
function lists() {
  const b = panel({ id: 'top', title: 'Top backlogs', about: 'The ten subscriptions with the most waiting messages across the clusters you may see.', bound: '10 · 34 more', asOf: '6s ago', link: 'Open subscriptions', flush: true,
    body: '<table class="tbl"><thead><tr><th>Subscription</th><th style="inline-size:9.5rem">Cluster</th><th class="num" style="inline-size:6.25rem">Backlog</th></tr></thead><tbody>' + topB.map((r) => '<tr><td class="trunc" title="' + esc(r[0]) + '">' + esc(r[0]) + '</td><td>' + clName(byName(r[1])) + '</td><td class="num">' + (r[4] ? '≈ ' : '') + count(r[3]) + '</td></tr>').join('') + '</tbody></table>' });
  const s = panel({ id: 'stalled', title: 'Stalled subscriptions', about: 'Subscriptions with messages waiting and no consumer progress, longest first.', bound: '6 · 3 more', asOf: '6s ago', link: 'Open subscriptions', flush: true,
    body: '<table class="tbl"><thead><tr><th>Subscription</th><th style="inline-size:9.5rem">Cluster</th><th class="num" style="inline-size:6.25rem">Backlog</th><th class="num" style="inline-size:4.75rem">Stalled</th></tr></thead><tbody>' + stalled.map((r) => '<tr><td class="trunc" title="' + esc(r[0]) + '">' + esc(r[0]) + '</td><td>' + clName(byName(r[1])) + '</td><td class="num">' + (r[5] ? '≈ ' : '') + count(r[3]) + '</td><td class="num">' + r[4] + '</td></tr>').join('') + '</tbody></table>' });
  const ev = estate === 'healthy' ? [
    ['10:42', 'Subscription tasks.render on rabbit-tasks drained'], ['10:15', 'Cluster ml-features registered'], ['09:58', 'Plugin acme-notes updated'], ['09:31', 'Cluster events-dr read completely again'], ['08:47', 'Alert rule DLQ depth changed'], ['08:20', 'Cluster audit-bus registered']]
    : [['14:21', 'orders-us became unreachable'], ['14:08', 'Alert Unacknowledged messages fired on rabbit-tasks'], ['14:05', 'rabbit-tasks became degraded'], ['13:50', 'Alert Consumer lag fired on events'], ['13:47', 'events became degraded'], ['12:10', 'Alert DLQ depth fired on artemis-primary'], ['10:15', 'Cluster ml-features registered'], ['09:31', 'Cluster events-dr read completely again']];
  const r = panel({ id: 'recent', title: 'Recent changes', about: 'The latest changes to health and alerts across the estate, newest first.', bound: ev.length + ' · 7 more', asOf: '6s ago', link: 'Open audit', flush: true,
    body: '<ul class="recent" style="--rows:' + Math.ceil(ev.length / 2) + '">' + ev.map((e) => '<li><time>' + e[0] + '</time><span title="' + esc(e[1]) + '">' + esc(e[1]) + '</span></li>').join('') + '</ul>' });
  return '<div class="lists">' + b + s + r + '</div>';
}

/* ---------- shell ---------- */
const nav = ['Dashboard', 'Clusters', 'Alerts', 'Inbox', 'Approvals', 'Settings', 'Administration'];
document.getElementById('app').innerHTML =
  '<header class="top"><span class="brand">Rahdar</span><span class="crumb">Estate</span><div class="fresh"><span class="live"><span class="dot"></span>Live</span><button class="btn sm">Pause</button></div></header>' +
  '<div class="shell"><nav class="nav" aria-label="Estate"><h2>Estate</h2>' + nav.map((n, i) => '<a href="#"' + (i === 0 ? ' aria-current="page"' : '') + '>' + n + '</a>').join('') + '</nav>' +
  '<main>' + head + attention() + kpi() + '<h2 class="vh">Over time</h2>' + charts() + contributors() + clustersPanel() + lists() + '</main></div>';

function draw() {
  const mk = (id, opts, tip) => {
    const host = document.getElementById(id); const w = Math.floor(host.clientWidth);
    const { svg, cx, base } = lineChart(w, 200, opts);
    const an = host.parentElement.querySelector('.axisnote'); if (an) an.textContent = 'The vertical axis starts at ' + axisFmt(base) + ', not at zero.';
    host.innerHTML = svg + '<div class="tip" style="inset-block-end:34px;' + (cx > w * 0.6 ? 'inset-inline-end:' + (w - cx + 12) + 'px' : 'inset-inline-start:' + (cx + 12) + 'px') + '">' + tip + '</div>';
  };
  const t = tl(CROSS), tp = tl(CROSS - N + N - 0) ;
  mk('c-thr', { label: 'Messages added and acknowledged per second over the last hour', series: [{ cls: 's1', data: addTot }, { cls: 's2', data: ackTot }, { cls: 's3', data: prevAdd }] },
    tipHtml(t, [['k1', 'Added/s', exact(addTot[CROSS])], ['k2', 'Acked/s', exact(ackTot[CROSS])], ['k3', 'Added, previous 1h', exact(prevAdd[CROSS])]]));
  mk('c-bl', { floor: true, label: 'Backlog over the last hour', series: [{ cls: 's1', data: backTot }, { cls: 's3', data: prevBack }] },
    tipHtml(t, [['k1', 'Backlog', '≈ ' + exact(backTot[CROSS])], ['k3', 'Previous 1h', '≈ ' + exact(prevBack[CROSS])]]));
}
draw();
new ResizeObserver(draw).observe(document.querySelector('main'));
document.fonts.ready.then(() => { draw(); window.__ready = true; });
