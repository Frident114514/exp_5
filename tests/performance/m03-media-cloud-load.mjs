/**
 * M03 云端媒体/模型链路负载与取证脚本（Node >= 20，零第三方依赖）。
 *
 * 用法（在仓库根目录执行）：
 *   M03_TOKEN=<合成账号 accessToken> \
 *   M03_IMAGE_ID=<已发布图片 mediaId> M03_VIDEO_ID=<已发布视频 mediaId> \
 *   M03_SCENARIO=read-mixed M03_VU=10 M03_WARMUP_SEC=30 M03_DURATION_SEC=60 \
 *   node tests/performance/m03-media-cloud-load.mjs
 *
 * 场景：read-mixed（媒体读混合）、upload-small（小图上传）、suggestion（AI 建议，串行最多 10 次）。
 * 输出：逐请求 CSV + 汇总 JSON，写入 M03_OUT 指定目录。
 * 安全：不写令牌、密码、提示词、完整 data URL；上传产生的 mediaId 单列清单供 runId 清理。
 */
import fs from 'node:fs';
import dns from 'node:dns';
import path from 'node:path';
import os from 'node:os';
import { performance } from 'node:perf_hooks';

// 负载机 IPv6 出口到 Funnel 会 10s 建连超时；固定 IPv4 优先，避免把本机网络问题记成服务端故障。
dns.setDefaultResultOrder('ipv4first');

const BASE = process.env.M03_BASE || 'https://iz6zu9k0toofjez.tail68f89b.ts.net';
// Funnel 多 IPv4 出口中个别出口 TLS 握手超时；可用 M03_RESOLVE_IP 固定到实测可用出口。
const RESOLVE_IP = process.env.M03_RESOLVE_IP || '';
if (RESOLVE_IP) {
  const host = new URL(BASE).hostname;
  const origLookup = dns.lookup;
  dns.lookup = function (hostname, options, callback) {
    if (hostname === host) {
      const cb = typeof options === 'function' ? options : callback;
      if (options && typeof options === 'object' && options.all) return cb(null, [{ address: RESOLVE_IP, family: 4 }]);
      return cb(null, RESOLVE_IP, 4);
    }
    return origLookup.apply(dns, arguments);
  };
}
const RUN_ID = process.env.M03_RUN_ID || 'm03c1222';
const SCENARIO = process.env.M03_SCENARIO || 'read-mixed';
const VU = Math.max(1, Number(process.env.M03_VU || 10));
const WARMUP_SEC = Math.max(0, Number(process.env.M03_WARMUP_SEC ?? 30));
const DURATION_SEC = Math.max(1, Number(process.env.M03_DURATION_SEC ?? 60));
const TIMEOUT_MS = Math.max(1000, Number(process.env.M03_TIMEOUT_MS || 30000));
const MAX_REQUESTS = Number(process.env.M03_MAX_REQUESTS || 0) || Infinity;
const OUT = process.env.M03_OUT || path.join('tests', 'evidence', 'M03', 'week5-real');
const TOKENS = (process.env.M03_TOKEN || '').split(',').map(s => s.trim()).filter(Boolean);
const IMAGE_ID = Number(process.env.M03_IMAGE_ID || 0);
const VIDEO_ID = Number(process.env.M03_VIDEO_ID || 0);
const SMALL_IMAGE = process.env.M03_SMALL_IMAGE || '';
const ADMIN_TOKEN = process.env.M03_ADMIN_TOKEN || '';
const SUGGESTION_LIMIT = Math.min(10, Math.max(1, Number(process.env.M03_SUGGESTION_LIMIT || 10)));
const SLA_P95_MS = Number(process.env.M03_SLA_P95_MS || 1000);

fs.mkdirSync(OUT, { recursive: true });
const tag = process.env.M03_TAG || `${SCENARIO}-vu${VU}`;
const csvPath = path.join(OUT, `load-${tag}-requests.csv`);
const jsonPath = path.join(OUT, `load-${tag}-results.json`);
const cleanPath = path.join(OUT, `load-${tag}-cleanup.json`);
const CSV_HEADER = 'runId,scenario,vu,phase,caseId,method,endpoint,status,classification,durationMs,bytes,note\n';
fs.writeFileSync(csvPath, CSV_HEADER, 'utf8');

let seq = 0;
let inFlight = 0;
let peakInFlight = 0;
const rows = [];
const cleanupIds = [];
let stopReason = null;
let firstBreachAt = null;
let breachWindows = 0;
let lastWindowAt = performance.now();
let windowErrors = 0;
let windowTotal = 0;
let windowDurations = [];

const percentile = (arr, p) => {
  if (!arr.length) return 0;
  const s = [...arr].sort((a, b) => a - b);
  return s[Math.min(s.length - 1, Math.ceil(p / 100 * s.length) - 1)];
};

function record(r) {
  rows.push(r);
  const note = String(r.note || '').replace(/[,\r\n]/g, ' ').slice(0, 160);
  const cell = v => { const s = String(v ?? ''); return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };
  fs.appendFileSync(csvPath, [RUN_ID, SCENARIO, r.vu, r.phase, r.caseId, r.method, r.endpoint,
    r.status, r.classification, Math.round(r.durationMs), r.bytes, note].map(cell).join(',') + '\n', 'utf8');
  if (r.phase !== 'sample') return;
  windowTotal++;
  windowDurations.push(r.durationMs);
  if (['SERVER_ERROR', 'TIMEOUT', 'NETWORK_ERROR', 'CONTENT_ERROR'].includes(r.classification)) windowErrors++;
  const now = performance.now();
  if (now - lastWindowAt >= 5000) {
    const errRate = windowTotal ? windowErrors / windowTotal : 0;
    const p95 = percentile(windowDurations, 95);
    const breach = (errRate > 0.01 || p95 > SLA_P95_MS) ? 'error-or-latency' : null;
    breachWindows = breach ? breachWindows + 1 : 0;
    if (breach && !firstBreachAt) {
      firstBreachAt = new Date().toISOString();
      stopReason = `观测窗口触发共同规则停止条件：错误率=${(errRate * 100).toFixed(2)}% P95=${Math.round(p95)}ms SLA=${SLA_P95_MS}ms`;
    }
    // 两个连续观测窗口（约 10 秒）持续超标即记录停止升档，不丢弃本轮结果。
    if (breachWindows >= 2 && !stopReason?.includes('[confirmed]')) {
      stopReason += ' [confirmed] 当前档结果保留，不再升档';
    }
    lastWindowAt = now;
    windowErrors = 0; windowTotal = 0; windowDurations = [];
  }
}

function classify(status, err, contentOk, expectedReject) {
  if (err) return (err.name === 'TimeoutError' || /timeout|aborted/i.test(err.message || ''))
    ? 'TIMEOUT' : 'NETWORK_ERROR';
  if (expectedReject && status >= 400 && status < 500) return 'EXPECTED_REJECT';
  if (status >= 500) return 'SERVER_ERROR';
  if (status >= 400) return 'CONTENT_ERROR';
  if (!contentOk) return 'CONTENT_ERROR';
  return 'SUCCESS';
}

async function readStats() {
  if (!ADMIN_TOKEN) return null;
  try {
    const r = await fetch(`${BASE}/api/v1/admin/media/stats`, {
      headers: { Authorization: `Bearer ${ADMIN_TOKEN}` }, signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    return r.ok ? (await r.json()).data : null;
  } catch { return null; }
}

/** 构造一个用例：返回请求参数与内容校验器。 */
function readCase(i) {
  const img = IMAGE_ID, vid = VIDEO_ID;
  const cases = [
    { id: 'R01', method: 'GET', endpoint: `/api/v1/media/${img}/content`, expect: 200,
      check: (s, h, b) => s === 200 && /^image\//.test(h.get('content-type') || '') && b.length > 0 },
    { id: 'R02', method: 'GET', endpoint: `/api/v1/media/${img}/thumbnail`, expect: 200,
      check: (s, h, b) => s === 200 && /^image\//.test(h.get('content-type') || '') && b.length > 0 },
    { id: 'R03', method: 'GET', endpoint: `/api/v1/media/${img}/cover`, expect: 200,
      check: (s, h, b) => s === 200 && /^image\//.test(h.get('content-type') || '') && b.length > 0 },
    { id: 'R04', method: 'GET', endpoint: `/api/v1/media/${img}/meta`, expect: 200,
      check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return j.code === 'OK' && j.data?.id === img; } catch { return false; } } },
    { id: 'R05', method: 'GET', endpoint: `/api/v1/media/${vid}/content`, headers: { Range: 'bytes=0-1023' }, expect: 206,
      check: (s, h, b) => s === 206 && (h.get('content-range') || '').startsWith('bytes 0-1023/') && b.length === 1024 },
    { id: 'R06', method: 'GET', endpoint: `/api/v1/media/${vid}/content`, headers: { Range: 'bytes=1000-' }, expect: 206,
      check: (s, h, b) => s === 206 && /^bytes 1000-\d+\/\d+$/.test(h.get('content-range') || '') && b.length > 0 },
    { id: 'R07', method: 'HEAD', endpoint: `/api/v1/media/${vid}/content`, expect: 200,
      check: (s, h) => s === 200 && h.get('accept-ranges') === 'bytes' && Number(h.get('content-length')) > 0 },
    { id: 'R08', method: 'GET', endpoint: `/api/v1/media/${vid}/cover`, expect: 200,
      check: (s, h, b) => s === 200 && /^image\//.test(h.get('content-type') || '') && b.length > 0 },
    { id: 'R09', method: 'GET', endpoint: `/api/v1/media/${vid}/meta`, expect: 200,
      check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return j.code === 'OK' && j.data?.id === vid; } catch { return false; } } },
    { id: 'R10', method: 'GET', endpoint: `/api/v1/media/${vid}/hls/index.m3u8`, expect: 200,
      check: (s, h, b) => s === 200 && /mpegurl/i.test(h.get('content-type') || '') && b.toString('utf8').includes('#EXTM3U') },
    { id: 'R11', method: 'GET', endpoint: `/api/v1/media/summaries?ids=${img},${vid}`, expect: 200,
      check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return j.code === 'OK' && Array.isArray(j.data) && j.data.some(x => x.id === img) && j.data.some(x => x.id === vid); } catch { return false; } } },
    { id: 'R12', method: 'GET', endpoint: '/api/v1/search/natural?q=%E6%A0%A1%E5%9B%AD&mode=KEYWORD', expect: 200,
      check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return j.code === 'OK' && (j.data?.engineMode === 'KEYWORD' || Array.isArray(j.data?.results)); } catch { return false; } } },
    { id: 'R13', method: 'GET', endpoint: '/api/v1/search/hot', expect: 200,
      check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return j.code === 'OK'; } catch { return false; } } },
  ];
  return cases[i % cases.length];
}

async function doRequest(c, vu, phase, token) {
  const headers = { ...(c.headers || {}) };
  if (token) headers.Authorization = `Bearer ${token}`;
  const t0 = performance.now();
  let status = 0, err = null, buf = Buffer.alloc(0), respHeaders = null, contentOk = false;
  try {
    const r = await fetch(BASE + c.endpoint, {
      method: c.method, headers, signal: AbortSignal.timeout(TIMEOUT_MS), ...(c.body ? { body: c.body } : {})
    });
    status = r.status;
    respHeaders = r.headers;
    buf = Buffer.from(await r.arrayBuffer());
    contentOk = c.check(status, r.headers, buf);
  } catch (e) { err = e; }
  const durationMs = performance.now() - t0;
  const cl = classify(status, err, contentOk, !!c.expectedReject);
  let note = '';
  if (cl === 'TIMEOUT') note = 'request timeout';
  else if (cl === 'NETWORK_ERROR') note = ((err?.cause?.message || err?.message || 'network') + '').slice(0, 120);
  else if (cl === 'CONTENT_ERROR') note = `content-check-failed status=${status} len=${buf.length}`;
  else if (c.mediaIdSink && status >= 200 && status < 300) {
    try {
      const j = JSON.parse(buf.toString('utf8'));
      if (j.data?.mediaId) { cleanupIds.push(j.data.mediaId); note = `mediaId=${j.data.mediaId}`; }
    } catch { /* ignore */ }
  }
  return { vu, phase, caseId: c.id, method: c.method, endpoint: c.endpoint, status,
    classification: cl, durationMs, bytes: buf.length, note };
}

function uploadCase() {
  if (!SMALL_IMAGE || !fs.existsSync(SMALL_IMAGE)) {
    throw new Error('upload-small 需要 M03_SMALL_IMAGE 指向本地小图文件');
  }
  const raw = fs.readFileSync(SMALL_IMAGE);
  // JPEG EOI 之后追加少量随机字节，避免同 sha256 去重，同时保持可解码。
  const bytes = Buffer.concat([raw, Buffer.from(`\n${RUN_ID}-${Math.random().toString(36).slice(2)}`)]);
  const form = new FormData();
  const mime = process.env.M03_UPLOAD_MIME || 'image/jpeg';
  const name = process.env.M03_UPLOAD_NAME || 'm03-sample.jpg';
  form.set('file', new Blob([bytes], { type: mime }), name);
  return { id: 'U01', method: 'POST', endpoint: '/api/v1/media', body: form, mediaIdSink: true,
    check: (s, h, b) => { try { const j = JSON.parse(b.toString('utf8')); return s >= 200 && s < 300 && j.code === 'OK' && j.data?.mediaId > 0; } catch { return false; } } };
}

async function worker(vu, deadline, warmupDeadline) {
  const token = TOKENS.length ? TOKENS[vu % TOKENS.length] : '';
  let i = vu;
  while (performance.now() < deadline && seq < MAX_REQUESTS) {
    const phase = performance.now() < warmupDeadline ? 'warmup' : 'sample';
    const c = SCENARIO.startsWith('upload-') ? uploadCase() : readCase(i++);
    seq++;
    inFlight++;
    peakInFlight = Math.max(peakInFlight, inFlight);
    try {
      const r = await doRequest(c, vu, phase, token);
      record(r);
    } finally { inFlight--; }
  }
}

async function suggestionSeries() {
  // AI 真实调用不进大流量循环；串行最多 10 次，按文字/图片/视频关键帧分类。
  const basePlan = [
    ...Array.from({ length: 3 }, () => ({ kind: '文字', payload: { text: `${RUN_ID} 今天在图书馆看到晚霞`, maxTags: 3 } })),
    ...Array.from({ length: 2 }, () => ({ kind: '想法+图片', payload: { text: `${RUN_ID} 分享一张校园照片`, mediaIds: [IMAGE_ID], maxTags: 3 } })),
    { kind: '只有媒体没有正文', payload: { mediaIds: [IMAGE_ID], maxTags: 3 } },
    ...Array.from({ length: 2 }, () => ({ kind: '想法+视频关键帧', payload: { text: `${RUN_ID} 记录一段校园视频`, mediaIds: [VIDEO_ID], maxTags: 3 } })),
  ];
  const KIND_FILTER = (process.env.M03_SUGGESTION_KINDS || '').split(',').map(s => s.trim()).filter(Boolean);
  const plan = (KIND_FILTER.length
    ? KIND_FILTER.map(k => basePlan.find(p => p.kind === k)).filter(Boolean)
    : basePlan).slice(0, SUGGESTION_LIMIT);
  const samples = [];
  for (let k = 0; k < plan.length; k++) {
    const p = plan[k];
    const t0 = performance.now();
    let status = 0, body = '', err = null;
    try {
      const r = await fetch(`${BASE}/api/v1/search/post-suggestions`, {
        method: 'POST', headers: { 'Content-Type': 'application/json', ...(TOKENS[0] ? { Authorization: `Bearer ${TOKENS[0]}` } : {}) },
        body: JSON.stringify(p.payload), signal: AbortSignal.timeout(TIMEOUT_MS)
      });
      status = r.status; body = await r.text();
    } catch (e) { err = e; }
    const durationMs = Math.round(performance.now() - t0);
    let outcome = '其他失败', engineMode = null, hasText = false, tagCount = 0, message = '';
    try {
      const j = JSON.parse(body);
      message = j.message || '';
      const d = j.data || {};
      engineMode = d.engineMode || null;
      hasText = typeof d.suggestedText === 'string' && d.suggestedText.trim().length > 0;
      tagCount = Array.isArray(d.suggestedTags) ? d.suggestedTags.length : 0;
      if (status >= 400) outcome = '明确失败';
      else if (engineMode === 'LLM' && (hasText || tagCount > 0)) outcome = '模型成功';
      else if (engineMode === 'FALLBACK_KEYWORD' || String(d.fallbackReason || '').includes('超时')) outcome = '规则回退';
      else if (String(d.fallbackReason || '').includes('图像')) outcome = '不支持图像回退';
      else if (!hasText && tagCount === 0) outcome = '输出不合规';
    } catch { outcome = err ? '超时或网络失败' : '输出不合规'; }
    const userFacing = `${message} ${String(((() => { try { return JSON.parse(body).data?.reason || ''; } catch { return ''; } })()))}`;
    const leak = /提示词|模型|网关|超时|fallback|engineMode|https?:\/\/|内部异常|API|LLM/.test(userFacing);
    samples.push({ caseId: `S${String(k + 1).padStart(2, '0')}`, kind: p.kind, status,
      outcome, engineMode, hasSuggestedText: hasText, suggestedTagCount: tagCount,
      durationMs, message: message.slice(0, 120), userFacingLeak: leak,
      error: err ? (err.name || 'network') : null });
    record({ vu: 1, phase: 'sample', caseId: `S${String(k + 1).padStart(2, '0')}`, method: 'POST',
      endpoint: '/api/v1/search/post-suggestions', status,
      classification: outcome === '模型成功' ? 'SUCCESS' : (outcome === '明确失败' ? 'EXPECTED_REJECT' : 'CONTENT_ERROR'),
      durationMs, bytes: body.length, note: `${p.kind}/${outcome}`.replace(/[,\r\n]/g, ' ') });
  }
  fs.writeFileSync(path.join(OUT, 'model-samples.json'), JSON.stringify({
    runId: RUN_ID, base: BASE, model: 'glm-5.3-flash（服务端固定配置，客户端未指定）',
    limit: SUGGESTION_LIMIT, kindFilter: KIND_FILTER, serial: true, noHiddenRetry: true, samples,
    summary: samples.reduce((a, s) => { a[s.outcome] = (a[s.outcome] || 0) + 1; return a; }, {}),
    p50Ms: Math.round(percentile(samples.map(s => s.durationMs), 50)),
    p95Ms: Math.round(percentile(samples.map(s => s.durationMs), 95))
  }, null, 2), 'utf8');
}

/** 媒体处理并发上限（Semaphore，默认 2）与 429 有界拒绝；放行请求会真实调用模型，计入 10 次配额。 */
async function suggestionConcurrency() {
  const N = Math.max(2, Number(process.env.M03_CONCURRENT_REQUESTS || 6));
  const body = JSON.stringify({ text: `${RUN_ID} 并发上限检查`, mediaIds: [IMAGE_ID], maxTags: 3 });
  const one = async i => {
    const t0 = performance.now();
    let status = 0, code = '', text = '', err = null;
    try {
      const r = await fetch(`${BASE}/api/v1/search/post-suggestions`, {
        method: 'POST', headers: { 'Content-Type': 'application/json', ...(TOKENS[0] ? { Authorization: `Bearer ${TOKENS[0]}` } : {}) },
        body, signal: AbortSignal.timeout(TIMEOUT_MS)
      });
      status = r.status; text = await r.text();
      try { code = JSON.parse(text).code || ''; } catch { /* ignore */ }
    } catch (e) { err = e; }
    return { caseId: `C${String(i + 1).padStart(2, '0')}`, status, code,
      durationMs: Math.round(performance.now() - t0),
      engineMode: (() => { try { return JSON.parse(text).data?.engineMode || null; } catch { return null; } })(),
      error: err ? (err.name || 'network') : null };
  };
  const results = await Promise.all(Array.from({ length: N }, (_, i) => one(i)));
  for (const r of results) record({ vu: 1, phase: 'sample', caseId: r.caseId, method: 'POST',
    endpoint: '/api/v1/search/post-suggestions', status: r.status,
    classification: r.code === 'RATE_LIMITED' ? 'EXPECTED_REJECT' : (r.status >= 500 ? 'SERVER_ERROR' : 'SUCCESS'),
    durationMs: r.durationMs, bytes: 0, note: `并发上限/${r.code || r.status}`.replace(/[,\r\n]/g, ' ') });
  const rejected = results.filter(r => r.code === 'RATE_LIMITED').length;
  const passed = results.filter(r => r.status < 400 && r.code !== 'RATE_LIMITED').length;
  fs.writeFileSync(path.join(OUT, 'concurrency-results.json'), JSON.stringify({
    runId: RUN_ID, base: BASE, concurrentRequests: N,
    expectedBound: 'max-concurrent-media-processing=2（服务端默认）',
    rateLimited429: rejected, admitted: passed, other: results.length - rejected - passed,
    maxRejectLatencyMs: Math.max(0, ...results.filter(r => r.code === 'RATE_LIMITED').map(r => r.durationMs)),
    note: '429 为有界拒绝；放行的请求会真实调用模型，计入本轮 AI 调用总配额', results
  }, null, 2), 'utf8');
}

async function main() {
  const statsBefore = await readStats();
  const t0 = performance.now();
  const warmupDeadline = t0 + WARMUP_SEC * 1000;
  const deadline = warmupDeadline + DURATION_SEC * 1000;
  if (SCENARIO === 'suggestion') await suggestionSeries();
  else if (SCENARIO === 'suggestion-concurrency') await suggestionConcurrency();
  else await Promise.all(Array.from({ length: VU }, (_, i) => worker(i + 1, deadline, warmupDeadline)));
  const elapsedMs = performance.now() - t0;
  const statsAfter = await readStats();
  const sample = rows.filter(r => r.phase === 'sample');
  const counts = sample.reduce((a, r) => { a[r.classification] = (a[r.classification] || 0) + 1; return a; }, {});
  const durations = sample.map(r => r.durationMs);
  const successDurations = sample.filter(r => r.classification === 'SUCCESS').map(r => r.durationMs);
  const byCase = {};
  for (const r of sample) {
    const k = r.caseId;
    byCase[k] ||= { requests: 0, success: 0, serverError: 0, timeout: 0, contentError: 0, p50Ms: 0, p95Ms: 0, durations: [] };
    byCase[k].requests++;
    if (r.classification === 'SUCCESS') byCase[k].success++;
    if (r.classification === 'SERVER_ERROR') byCase[k].serverError++;
    if (r.classification === 'TIMEOUT') byCase[k].timeout++;
    if (r.classification === 'CONTENT_ERROR') byCase[k].contentError++;
    byCase[k].durations.push(r.durationMs);
  }
  for (const v of Object.values(byCase)) {
    v.p50Ms = Math.round(percentile(v.durations, 50));
    v.p95Ms = Math.round(percentile(v.durations, 95));
    delete v.durations;
  }
  const failures = (counts.SERVER_ERROR || 0) + (counts.TIMEOUT || 0) + (counts.NETWORK_ERROR || 0) + (counts.CONTENT_ERROR || 0);
  const samplingMs = (SCENARIO === 'suggestion' || SCENARIO === 'suggestion-concurrency')
    ? elapsedMs : DURATION_SEC * 1000;
  const result = {
    runId: RUN_ID, scenario: SCENARIO, vu: VU, warmupSec: WARMUP_SEC, durationSec: DURATION_SEC,
    elapsedMs: Math.round(elapsedMs), base: BASE,
    environment: { loadHost: os.hostname(), platform: os.platform(), node: process.version,
      entry: '公网 Tailscale Funnel HTTPS 入口；Node fetch 直连，不经本机 HTTP_PROXY',
      serviceVersion: '云端运行版本需主机维护者提供（未从外部接口读取）',
      cpuMemoryDbWait: '未采集：负载机在成员电脑，无云服务器权限，需主机维护者提供' },
    configuredVu: VU, measuredPeakInFlight: peakInFlight,
    rps: +(sample.length / (Math.max(1, samplingMs / 1000))).toFixed(2),
    requests: { total: rows.length, sample: sample.length, warmup: rows.length - sample.length },
    counts, failureRate: sample.length ? +(failures / sample.length).toFixed(4) : 0,
    latencyMs: { p50: Math.round(percentile(durations, 50)), p95: Math.round(percentile(durations, 95)),
      p99: Math.round(percentile(durations, 99)), successP95: Math.round(percentile(successDurations, 95)) },
    slaP95Ms: SLA_P95_MS, stopReason, firstBreachAt, byCase,
    disk: { before: statsBefore, after: statsAfter,
      usableDiskDeltaBytes: statsBefore && statsAfter ? statsAfter.usableDiskBytes - statsBefore.usableDiskBytes : null,
      imageBytesDelta: statsBefore && statsAfter ? statsAfter.imageBytes - statsBefore.imageBytes : null,
      videoBytesDelta: statsBefore && statsAfter ? statsAfter.videoBytes - statsBefore.videoBytes : null },
    csv: path.basename(csvPath), note: 'HTTP 200 不等于成功；响应体字段/长度/头部已逐请求校验，失败按类型单列。'
  };
  fs.writeFileSync(jsonPath, JSON.stringify(result, null, 2), 'utf8');
  if (cleanupIds.length) {
    let existing = [];
    try { existing = JSON.parse(fs.readFileSync(cleanPath, 'utf8')).mediaIds || []; } catch { /* 首次写入 */ }
    const merged = [...new Set([...existing, ...cleanupIds])];
    fs.writeFileSync(cleanPath, JSON.stringify({ runId: RUN_ID, scenario: SCENARIO, mediaIds: merged }, null, 2), 'utf8');
  }
  console.log(JSON.stringify({ scenario: SCENARIO, vu: VU, sample: sample.length, counts,
    rps: result.rps, peakInFlight, latencyMs: result.latencyMs, stopReason,
    diskDelta: result.disk.imageBytesDelta, uploads: cleanupIds.length }, null, 2));
}

main().catch(e => { console.error('LOAD_FAILED', e); process.exitCode = 1; });
