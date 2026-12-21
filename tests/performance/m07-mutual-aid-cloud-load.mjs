#!/usr/bin/env node
// M07 week-5 low-load baseline against the shared cloud HTTPS entry.
// Requires Node 20+ and environment variables only (never put tokens/passwords in the repo):
//   M07_BASE_URL=https://iz6zu9k0toofjez.tail68f89b.ts.net
//   M07_TOKEN=<synthetic author JWT>
//   M07_AUTHOR_ID=<synthetic author id>
//   M07_RUN_TAG=<runId tag>
//   M07_MODE=read|write
//   M07_APPOINTMENT_ID=<open HELP_WANTED appointment id>   (write mode)
// Optional: M07_LEVELS=10,25,50  M07_WARMUP_SECONDS=30  M07_SAMPLE_SECONDS=60
//           M07_RESOLVE_IP=<reachable Funnel IP>  M07_OUT_DIR=...
import fs from 'node:fs';
import https from 'node:https';
import path from 'node:path';
import { performance } from 'node:perf_hooks';

const env = process.env;
const base = (env.M07_BASE_URL || 'https://iz6zu9k0toofjez.tail68f89b.ts.net').replace(/\/$/, '');
const apiBase = new URL(base + '/api/v1/');
const token = env.M07_TOKEN;
const authorId = env.M07_AUTHOR_ID;
const runTag = env.M07_RUN_TAG;
const mode = (env.M07_MODE || 'read').toLowerCase();
const appointmentId = env.M07_APPOINTMENT_ID;
const resolveIp = env.M07_RESOLVE_IP || '';
const levels = (env.M07_LEVELS || (mode === 'write' ? '5,10,20' : '10,25,50')).split(',').map(Number).filter((n) => n > 0);
const warmupSeconds = Number(env.M07_WARMUP_SECONDS || 30);
const sampleSeconds = Number(env.M07_SAMPLE_SECONDS || 60);
const timeoutMs = Number(env.M07_TIMEOUT_MS || 15000);
const maxSockets = Number(env.M07_MAX_SOCKETS || 200);
const outDir = path.resolve(env.M07_OUT_DIR || 'tests/evidence/M07/week5-mutual-aid');
const slaMs = Number(env.M07_P95_SLA_MS || (mode === 'write' ? 2000 : 1000));
if (mode !== 'read' && mode !== 'write') throw new Error('M07_MODE must be read or write');
if (!token || !authorId || !runTag) throw new Error('M07_TOKEN, M07_AUTHOR_ID and M07_RUN_TAG are required');
if (mode === 'write' && !appointmentId) throw new Error('M07_APPOINTMENT_ID is required for write mode');
fs.mkdirSync(outDir, { recursive: true });

const agent = new https.Agent({ keepAlive: true, maxSockets, maxFreeSockets: maxSockets, keepAliveMsecs: 1000 });
const lookup = resolveIp ? (hostname, options, callback) => {
  if (options && options.all) callback(null, [{ address: resolveIp, family: 4 }]);
  else callback(null, resolveIp, 4);
} : undefined;

function request(method, relativePath, { body, headers = {}, timeout = timeoutMs } = {}) {
  const rel = relativePath.startsWith('/') ? relativePath.slice(1) : relativePath;
  const url = new URL(rel, apiBase);
  const data = body === undefined ? null : Buffer.from(JSON.stringify(body), 'utf8');
  const h = { Host: apiBase.host, ...headers };
  if (data) { h['Content-Type'] = 'application/json'; h['Content-Length'] = data.length; }
  const options = { hostname: apiBase.hostname, port: apiBase.port || 443, path: url.pathname + url.search, method, headers: h, agent };
  if (lookup) options.lookup = lookup;
  return new Promise((resolve, reject) => {
    const req = https.request(options, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        let json = null;
        try { json = text ? JSON.parse(text) : null; } catch { /* keep text */ }
        resolve({ status: res.statusCode, headers: res.headers, text, json });
      });
    });
    req.on('error', reject);
    req.setTimeout(timeout, () => req.destroy(new Error('timeout')));
    if (data) req.write(data);
    req.end();
  });
}

const enc = encodeURIComponent;
const readEndpoints = [];
let readBaseline = null;
if (mode === 'read') {
  readEndpoints.push({
    name: 'square', path: 'posts?sort=LATEST&page=1&pageSize=10',
    validate: (r) => r.status === 200 && r.json?.code === 'OK' && Array.isArray(r.json.data?.items)
      && r.json.data.items.length > 0 && r.json.data.page === 1 && r.json.data.pageSize === 10,
  });
  readEndpoints.push({
    name: 'author', path: `users/${authorId}/posts?page=1&pageSize=10`,
    validate: (r) => r.status === 200 && r.json?.code === 'OK' && r.json.data?.page === 1
      && r.json.data?.pageSize === 10 && r.json.data?.total === readBaseline.authorTotal
      && r.json.data?.items?.length === Math.min(10, readBaseline.authorTotal),
  });
  readEndpoints.push({
    name: 'statusFilter', path: `posts?tag=${enc(runTag)}&kind=HELP&status=${enc('未解决')}&page=1&pageSize=10`,
    validate: (r) => r.status === 200 && r.json?.code === 'OK' && r.json.data?.page === 1
      && r.json.data?.pageSize === 10 && r.json.data?.total === readBaseline.statusTotal
      && r.json.data?.items?.length === Math.min(10, readBaseline.statusTotal)
      && r.json.data.items.every((x) => x.kind === 'HELP' && x.statusText === '未解决'),
  });
  const author = await request('GET', `users/${authorId}/posts?page=1&pageSize=10`);
  const status = await request('GET', `posts?tag=${enc(runTag)}&kind=HELP&status=${enc('未解决')}&page=1&pageSize=10`);
  readBaseline = { authorTotal: author.json?.data?.total, statusTotal: status.json?.data?.total };
  if (!Number.isFinite(readBaseline.authorTotal) || !Number.isFinite(readBaseline.statusTotal)) {
    throw new Error(`baseline failed: author=${author.status}/${author.text?.slice(0, 100)} status=${status.status}/${status.text?.slice(0, 100)}`);
  }
  if (author.json.data.total < 1 || status.json.data.total < 1) throw new Error('baseline contains no expected run data');
}

// Write mode uses an idempotent author status write (OPEN -> OPEN) on a runId appointment.
let writeBaseline = null;
if (mode === 'write') {
  const before = await request('GET', `appointments/${appointmentId}`);
  if (before.status !== 200 || before.json?.data?.businessStatus !== 'OPEN') {
    throw new Error(`write baseline appointment is not OPEN: ${before.status}/${before.text?.slice(0, 200)}`);
  }
  writeBaseline = { appointmentId: Number(appointmentId), statusText: before.json.data.statusText, businessStatus: before.json.data.businessStatus };
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
function percentile(values, p) {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil(p * sorted.length) - 1));
  return Number(sorted[idx].toFixed(2));
}
function summarize(rows) {
  const total = rows.length;
  const success = rows.filter((r) => r.success).length;
  const errors = rows.filter((r) => !r.success).length;
  const http4xx = rows.filter((r) => r.status >= 400 && r.status < 500).length;
  const http5xx = rows.filter((r) => r.status >= 500).length;
  const transport = rows.filter((r) => r.status === 0).length;
  const timeouts = rows.filter((r) => r.status === 0 && /timeout/i.test(r.error || '')).length;
  const validation = rows.filter((r) => r.status > 0 && r.error && r.error.startsWith('validation')).length;
  const successLatencies = rows.filter((r) => r.success).map((r) => r.latencyMs);
  const completedLatencies = rows.filter((r) => r.status > 0).map((r) => r.latencyMs);
  return {
    total, success, errors, errorRate: total ? Number((errors / total).toFixed(5)) : null,
    http4xx, http5xx, transport, timeouts, validation,
    successRate: total ? Number((success / total).toFixed(5)) : null,
    p50Ms: percentile(successLatencies, 0.50), p95Ms: percentile(successLatencies, 0.95), p99Ms: percentile(successLatencies, 0.99),
    completedP95Ms: percentile(completedLatencies, 0.95),
    peakInFlight: Math.max(0, ...rows.map((r) => r.inFlight ?? 0)),
  };
}

const allRows = [];
const levelReports = [];
let stopReason = null;
const startedAt = new Date().toISOString();

async function runLevel(targetRps) {
  const endpoints = mode === 'read' ? readEndpoints : [{
    name: 'statusWrite', path: `appointments/${appointmentId}/status`, method: 'PATCH', body: { status: 'OPEN' },
    validate: (r) => r.status === 200 && r.json?.code === 'OK' && r.json?.data?.businessStatus === 'OPEN'
      && r.json?.data?.statusText === '招募中',
  }];
  const warmupEnd = performance.now() + warmupSeconds * 1000;
  const sampleEnd = warmupEnd + sampleSeconds * 1000;
  const levelStart = performance.now();
  const interval = 1000 / targetRps;
  const tasks = [];
  let seq = 0;
  let inFlight = 0;
  const peak = { warmup: 0, sample: 0 };
  const rows = [];

  while (true) {
    const due = levelStart + seq * interval;
    if (due >= sampleEnd) break;
    const wait = due - performance.now();
    if (wait > 1) await sleep(wait);
    const started = performance.now();
    if (started >= sampleEnd) break;
    const phase = started < warmupEnd ? 'warmup' : 'sample';
    const endpoint = endpoints[seq % endpoints.length];
    seq += 1;
    inFlight += 1;
    peak[phase] = Math.max(peak[phase], inFlight);
    const method = endpoint.method || 'GET';
    const options = endpoint.body === undefined ? {} : { body: endpoint.body };
    if (mode === 'write') options.headers = { Authorization: `Bearer ${token}` };
    const p = request(method, endpoint.path, options).then((r) => {
      const latencyMs = Number((performance.now() - started).toFixed(2));
      let validationError = null;
      try { if (!endpoint.validate(r)) validationError = 'validation failed'; } catch (e) { validationError = 'validation error: ' + e.message; }
      const success = r.status === 200 && !validationError;
      const row = {
        timestamp: new Date().toISOString(), mode, targetRps, phase, endpoint: endpoint.name,
        status: r.status, latencyMs, inFlight: inFlight, success,
        error: validationError ?? null,
      };
      rows.push(row);
      allRows.push(row);
      if (validationError) row.error = validationError;
      else if (!success && r.status === 200) row.error = 'validation failed';
    }).catch((e) => {
      const latencyMs = Number((performance.now() - started).toFixed(2));
      const error = e?.message || String(e);
      const row = {
        timestamp: new Date().toISOString(), mode, targetRps, phase, endpoint: endpoint.name,
        status: 0, latencyMs, inFlight: inFlight, success: false, error,
      };
      rows.push(row);
      allRows.push(row);
    }).finally(() => { inFlight -= 1; });
    tasks.push(p);
  }
  await Promise.allSettled(tasks);

  const warmup = summarize(rows.filter((r) => r.phase === 'warmup'));
  const sample = summarize(rows.filter((r) => r.phase === 'sample'));
  const byEndpoint = {};
  for (const ep of endpoints) byEndpoint[ep.name] = summarize(rows.filter((r) => r.phase === 'sample' && r.endpoint === ep.name));
  const report = {
    targetRps,
    actualRps: Number((rows.filter((r) => r.phase === 'sample').length / sampleSeconds).toFixed(3)),
    actualSuccessRps: Number((sample.success / sampleSeconds).toFixed(3)),
    peakInFlight: peak,
    warmup, sample, byEndpoint,
    stopCheck: { slaMs, errorRateLimit: 0.01, passed: sample.errorRate <= 0.01 && (sample.p95Ms === null || sample.p95Ms <= slaMs) },
  };
  levelReports.push(report);
  return report;
}

for (const level of levels) {
  if (stopReason) break;
  console.log(`run ${mode} level ${level} RPS, warmup ${warmupSeconds}s, sample ${sampleSeconds}s`);
  const report = await runLevel(level);
  console.log(JSON.stringify({ targetRps: level, actualRps: report.actualRps, sample: report.sample, peakInFlight: report.peakInFlight }));
  if (!report.stopCheck.passed) {
    stopReason = `level ${level} RPS failed stop check: errorRate=${report.sample.errorRate}, p95=${report.sample.p95Ms}ms, sla=${slaMs}ms`;
    break;
  }
}

const finishedAt = new Date().toISOString();
const result = {
  mode, generatedAt: finishedAt, startedAt, baseUrl: base, apiBaseUrl: apiBase.toString(), resolveIp: resolveIp || null,
  runTag, authorId: Number(authorId), appointmentId: appointmentId ? Number(appointmentId) : null,
  config: { levels, warmupSeconds, sampleSeconds, timeoutMs, maxSockets, slaMs, method: mode === 'read' ? 'mixed read (square/author/statusFilter)' : 'PATCH appointment status OPEN (idempotent author write)' },
  baseline: readBaseline ?? writeBaseline,
  levels: levelReports,
  stopReason,
  notes: [
    'Client-side latency only; cloud host CPU/memory/DB connection waits were not available to this script.',
    'Reads are mixed round-robin across square, public author page and run-tag status filter; each level reports per-endpoint breakdown.',
    'Write level uses PATCH /appointments/{id}/status with OPEN on an already-OPEN runId appointment; it measures the status write path and does not create new state transitions.',
    'No retries are performed; transport errors/timeouts are recorded as failures.',
    'Cloud Funnel IP selection: M07_RESOLVE_IP was used to pin a reachable address when the hostname returned multiple Funnel IPs.',
  ],
  cleanup: 'See tests/evidence/M07/week5-mutual-aid/README.md for runId cleanup; this script does not delete data.',
};
const resultFile = path.join(outDir, `load-${mode}-results.json`);
const csvFile = path.join(outDir, `load-${mode}-requests.csv`);
fs.writeFileSync(resultFile, JSON.stringify(result, null, 2) + '\n');
const header = ['timestamp', 'mode', 'targetRps', 'phase', 'endpoint', 'status', 'latencyMs', 'inFlight', 'success', 'error'];
const esc = (v) => { const s = v === null || v === undefined ? '' : String(v); return /[",\n]/.test(s) ? `"${s.replaceAll('"', '""')}"` : s; };
fs.writeFileSync(csvFile, [header.join(','), ...allRows.map((r) => header.map((h) => esc(r[h])).join(','))].join('\n') + '\n');
console.log(JSON.stringify({ resultFile, csvFile, stopReason, levels: result.levels.map((l) => ({ rps: l.targetRps, actual: l.actualRps, sample: l.sample, peak: l.peakInFlight, byEndpoint: Object.fromEntries(Object.entries(l.byEndpoint).map(([k, v]) => [k, { total: v.total, p95Ms: v.p95Ms, success: v.success, errors: v.errors }])) })) }, null, 2));
