/**
 * M03 云端媒体/明信片边界用例与 FFmpeg 部署检查（Node >= 20，零第三方依赖）。
 *
 * 用法：
 *   M03_TOKEN=<合成账号A> M03_OTHER_TOKEN=<合成账号B> M03_ADMIN_TOKEN=<管理员> \
 *   M03_IMAGE_ID=<已发布图片> M03_VIDEO_ID=<已发布视频> \
 *   node tests/performance/m03-media-cloud-cases.mjs
 *
 * 输出：media-real-results.json（逐用例判定）、ffmpeg-check.txt（FFmpeg/降级检查）、
 *       boundary-pending-media.json（本轮新建的 PENDING 媒体，供清理）。
 * 安全：不写令牌、密码、提示词、完整 data URL 或完整图片内容。
 */
import fs from 'node:fs';
import dns from 'node:dns';
import path from 'node:path';
import os from 'node:os';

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
const TOKEN = process.env.M03_TOKEN || '';
const OTHER = process.env.M03_OTHER_TOKEN || '';
const ADMIN = process.env.M03_ADMIN_TOKEN || '';
const IMAGE_ID = Number(process.env.M03_IMAGE_ID || 0);
const VIDEO_ID = Number(process.env.M03_VIDEO_ID || 0);
const OUT = process.env.M03_OUT || path.join('tests', 'evidence', 'M03', 'week5-real');
const TIMEOUT_MS = Number(process.env.M03_TIMEOUT_MS || 30000);
fs.mkdirSync(OUT, { recursive: true });

let pendingMediaId = 0;
const createdPending = [];
const cases = [];

async function request({ method = 'GET', endpoint, token, headers = {}, body, range }) {
  const h = { ...headers };
  if (token) h.Authorization = `Bearer ${token}`;
  if (range) h.Range = range;
  if (body && !(body instanceof FormData) && typeof body === 'object' && !Buffer.isBuffer(body)) {
    h['Content-Type'] = 'application/json'; body = JSON.stringify(body);
  }
  const t0 = Date.now();
  let status = 0, text = '', buf = Buffer.alloc(0), respHeaders = null, err = null, attempts = 0;
  // 仅重试客户端连接层失败（status=0，Funnel TLS 握手超时），不重试已收到的业务响应。
  const maxAttempts = Math.max(1, Number(process.env.M03_CONNECT_RETRIES || 2) + 1);
  for (let a = 0; a < maxAttempts; a++) {
    attempts = a + 1;
    try {
      const r = await fetch(BASE + endpoint, { method, headers: h,
        ...(body !== undefined ? { body } : {}), signal: AbortSignal.timeout(TIMEOUT_MS) });
      status = r.status; respHeaders = r.headers;
      buf = Buffer.from(await r.arrayBuffer()); text = buf.toString('utf8');
      err = null;
      break;
    } catch (e) { err = e; status = 0; }
  }
  let json = null;
  try { json = JSON.parse(text); } catch { /* 二进制内容 */ }
  return { status, text, buf, json, headers: respHeaders, durationMs: Date.now() - t0, attempts,
    error: err ? (err.cause?.message || err.name || 'network') : null };
}

function add(caseId, name, expect, res, ok, detail = '') {
  cases.push({ caseId, name, method: res.method || 'GET', endpoint: res.endpoint,
    expect, status: res.status, durationMs: res.durationMs, ok,
    detail: String(detail).slice(0, 220), error: res.error, attempts: res.attempts || 1 });
}

async function run(caseId, name, expect, cfg, verdict) {
  const res = await request(cfg);
  res.method = cfg.method || 'GET'; res.endpoint = cfg.endpoint;
  let ok = false, detail = '';
  try {
    const v = verdict(res);
    ok = !!v.ok; detail = v.detail || '';
  } catch (e) { detail = 'verdict-error ' + e.message; }
  add(caseId, name, expect, res, ok, detail);
  return res;
}

const auth = t => ({ token: t });

async function main() {
  const img = IMAGE_ID, vid = VIDEO_ID;
  const expectStatus = (n, ct) => r => ({ ok: r.status === n && (!ct || (r.headers?.get('content-type') || '').includes(ct)),
    detail: `status=${r.status} ct=${r.headers?.get('content-type')} bytes=${r.buf.length}` });

  await run('B01', '图片原图读取', '200 + image/*', { ...auth(TOKEN), endpoint: `/api/v1/media/${img}/content` },
    r => ({ ok: r.status === 200 && /^image\//.test(r.headers?.get('content-type') || '') && r.buf.length > 0 && !!r.headers?.get('etag'),
      detail: `bytes=${r.buf.length} etag=${r.headers?.get('etag') ? 'present' : 'missing'}` }));
  await run('B02', '图片缩略图', '200 + image/*', { ...auth(TOKEN), endpoint: `/api/v1/media/${img}/thumbnail` }, expectStatus(200, 'image/'));
  await run('B03', '图片封面', '200 + image/*', { ...auth(TOKEN), endpoint: `/api/v1/media/${img}/cover` }, expectStatus(200, 'image/'));
  await run('B04', '图片 meta 字段', '200 + id/thumbnailUrl', { ...auth(TOKEN), endpoint: `/api/v1/media/${img}/meta` },
    r => ({ ok: r.json?.code === 'OK' && r.json.data?.id === img && !!r.json.data?.thumbnailUrl,
      detail: `sha256=${(r.json?.data?.sha256 || '').slice(0, 8)}… hlsUrl=${r.json?.data?.hlsUrl}` }));

  await run('B05', '视频 Range 闭区间', '206 + Content-Range', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/content`, range: 'bytes=0-1023' },
    r => ({ ok: r.status === 206 && (r.headers?.get('content-range') || '').startsWith('bytes 0-1023/') && r.buf.length === 1024,
      detail: `content-range=${r.headers?.get('content-range')} bytes=${r.buf.length}` }));
  await run('B06', '视频 Range 后缀', '206', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/content`, range: 'bytes=-100' },
    r => ({ ok: r.status === 206 && r.buf.length === 100, detail: `bytes=${r.buf.length} range=${r.headers?.get('content-range')}` }));
  await run('B07', '非法 Range 越界', '416 + Content-Range */', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/content`, range: 'bytes=99999999-' },
    r => ({ ok: r.status === 416 && (r.headers?.get('content-range') || '').startsWith('bytes */') && r.json?.code === 'RANGE_NOT_SATISFIABLE',
      detail: `code=${r.json?.code} range=${r.headers?.get('content-range')}` }));
  await run('B08', '多区间 Range', '416', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/content`, range: 'bytes=0-1,3-4' },
    r => ({ ok: r.status === 416, detail: `code=${r.json?.code}` }));
  await run('B09', 'HEAD 视频探测', '200 + Accept-Ranges', { method: 'HEAD', ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/content` },
    r => ({ ok: r.status === 200 && r.headers?.get('accept-ranges') === 'bytes' && Number(r.headers?.get('content-length')) > 0,
      detail: `content-length=${r.headers?.get('content-length')}` }));
  await run('B10', '视频封面', '200 image/*', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/cover` },
    r => ({ ok: r.status === 200 && /^image\//.test(r.headers?.get('content-type') || ''),
      detail: `bytes=${r.buf.length} ct=${r.headers?.get('content-type')}（bytes 用于判断真实抽帧/标准卡片）` }));
  const hls = await run('B11', '视频 HLS 播放列表', '200 m3u8', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/hls/index.m3u8` },
    r => ({ ok: r.status === 200 && /mpegurl/i.test(r.headers?.get('content-type') || '') && r.text.includes('#EXTM3U'),
      detail: `bytes=${r.buf.length} byterange=${r.text.includes('#EXT-X-BYTERANGE')}` }));
  await run('B12', '视频 meta 探测信息', '200 + durationSeconds', { ...auth(TOKEN), endpoint: `/api/v1/media/${vid}/meta` },
    r => ({ ok: r.status === 200 && r.json?.code === 'OK' && (r.json?.data?.videoInfo?.durationSeconds ?? null) !== null,
      detail: `duration=${r.json?.data?.videoInfo?.durationSeconds} width=${r.json?.data?.videoInfo?.width} fastStart=${r.json?.data?.videoInfo?.fastStart}` }));
  await run('B13', '批量轻量摘要过滤无效 ID', '200 仅有效项', { ...auth(TOKEN), endpoint: `/api/v1/media/summaries?ids=${img},${vid},999999` },
    r => ({ ok: r.json?.code === 'OK' && Array.isArray(r.json.data) && !r.json.data.some(x => x.id === 999999),
      detail: `count=${r.json?.data?.length}` }));
  await run('B14', '不存在媒体', '404', { ...auth(TOKEN), endpoint: '/api/v1/media/999999/content' }, expectStatus(404));
  await run('B15', '关键词模式搜索（零模型调用）', '200 engineMode=KEYWORD', { ...auth(TOKEN), endpoint: '/api/v1/search/natural?q=%E6%A0%A1%E5%9B%AD&mode=KEYWORD' },
    r => ({ ok: r.json?.data?.engineMode === 'KEYWORD' && !!r.json?.data?.displayText,
      detail: `status=${r.json?.data?.status} displayText=${(r.json?.data?.displayText || '').slice(0, 30)}` }));
  await run('B16', '热搜', '200', { ...auth(TOKEN), endpoint: '/api/v1/search/hot' },
    r => ({ ok: r.json?.code === 'OK' && Array.isArray(r.json?.data?.items), detail: `items=${r.json?.data?.items?.length}` }));

  // 新建一枚 PENDING 媒体，用于越权与"上传未完成"用例。
  const smallJpeg = Buffer.from(
    '/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0a'
    + 'HBwcJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPDs0NDT/wAALCAABAAEBAREA/8QAFAABAQAAAAAA'
    + 'AAAAAAAAAAAAAAn/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAw'
    + 'DAQACEQMRAD8AmAA//9k=', 'base64');
  const form = new FormData();
  form.set('file', new Blob([Buffer.concat([smallJpeg, Buffer.from(`\n${RUN_ID}-pending`)])], { type: 'image/jpeg' }), 'm03-pending.jpg');
  const up = await run('B17', '新建 PENDING 媒体', '200 + mediaId', { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/media', body: form },
    r => { pendingMediaId = r.json?.data?.mediaId || 0; if (pendingMediaId) createdPending.push(pendingMediaId);
      return { ok: pendingMediaId > 0 && r.json?.data?.status === 'PENDING', detail: `mediaId=${pendingMediaId}` }; });
  if (pendingMediaId) {
    await run('B18', 'PENDING 越权（他人）', '404', { ...auth(OTHER), endpoint: `/api/v1/media/${pendingMediaId}/content` }, expectStatus(404));
    await run('B19', 'PENDING 越权（匿名）', '404', { endpoint: `/api/v1/media/${pendingMediaId}/content` }, expectStatus(404));
    await run('B20', 'PENDING 本人预览', '200', { ...auth(TOKEN), endpoint: `/api/v1/media/${pendingMediaId}/content` }, expectStatus(200));
    await run('B21', '上传未完成素材 + 无正文建议', '400 固定文案，不调用模型',
      { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/search/post-suggestions', body: { mediaIds: [pendingMediaId], maxTags: 3 } },
      r => ({ ok: r.status === 400 && /请重新选择素材或填写想法|请补充文字想法|请先填写/.test(r.json?.message || ''),
        detail: `code=${r.json?.code} message=${r.json?.message}` }));
  }

  const badType = new FormData();
  badType.set('file', new Blob([Buffer.from(`${RUN_ID} not an image`)], { type: 'text/plain' }), 'm03-invalid.txt');
  await run('B22', '非允许类型上传', '4xx 预期业务拒绝', { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/media', body: badType },
    r => ({ ok: (r.status === 400 || r.status === 415) && !!r.json?.code,
      detail: `code=${r.json?.code} message=${r.json?.message}` }));

  const broken = new FormData();
  broken.set('file', new Blob([Buffer.from(`${RUN_ID}-broken-mp4-` + 'x'.repeat(100))], { type: 'video/mp4' }), 'm03-broken.mp4');
  const brokenUp = await run('B23', '损坏视频上传', '400 或安全降级，不得 5xx',
    { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/media', body: broken },
    r => { if (r.json?.data?.mediaId) createdPending.push(r.json.data.mediaId);
      return { ok: r.status < 500, detail: `status=${r.status} code=${r.json?.code} mediaId=${r.json?.data?.mediaId || 0}` }; });
  const brokenId = brokenUp.json?.data?.mediaId || 0;
  if (brokenId) {
    await run('B24', '损坏视频封面不 5xx', '非 5xx', { ...auth(TOKEN), endpoint: `/api/v1/media/${brokenId}/cover` },
      r => ({ ok: r.status < 500, detail: `status=${r.status} bytes=${r.buf.length}` }));
    await run('B25', '损坏视频 HLS 不 5xx', '非 5xx', { ...auth(TOKEN), endpoint: `/api/v1/media/${brokenId}/hls/index.m3u8` },
      r => ({ ok: r.status < 500, detail: `status=${r.status} bytes=${r.buf.length}` }));
  }

  await run('B26', '空输入发布建议', '400 固定文案，不调用模型',
    { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/search/post-suggestions', body: { maxTags: 3 } },
    r => ({ ok: r.status === 400 && /请先填写想法|请补充文字想法|填写想法或选择素材/.test(r.json?.message || ''),
      detail: `code=${r.json?.code} message=${r.json?.message}` }));
  await run('B27', '无效写作风格', '400', { method: 'POST', ...auth(TOKEN), endpoint: '/api/v1/search/post-suggestions',
    body: { text: `${RUN_ID} 风格校验`, style: 'NOT_A_STYLE', maxTags: 3 } },
    r => ({ ok: r.status === 400, detail: `code=${r.json?.code} message=${r.json?.message}` }));

  const pc1 = await run('B28', '明信片 latest（本人上一自然周）', '200 或明确空状态', { ...auth(TOKEN), endpoint: '/api/v1/postcards/latest' },
    r => ({ ok: r.status === 200 && r.json?.code === 'OK', detail: `hasNew=${r.json?.data?.hasNew} generating=${r.json?.data?.generating}` }));
  const pc2 = await run('B29', '明信片 latest 重复请求幂等', '与首次一致', { ...auth(TOKEN), endpoint: '/api/v1/postcards/latest' },
    r => ({ ok: r.status === 200 && JSON.stringify(r.json?.data) === JSON.stringify(pc1.json?.data),
      detail: `hasNew=${r.json?.data?.hasNew} generating=${r.json?.data?.generating}` }));
  await run('B30', '明信片列表', '200', { ...auth(TOKEN), endpoint: '/api/v1/postcards' },
    r => ({ ok: r.status === 200 && r.json?.code === 'OK', detail: `dataType=${Array.isArray(r.json?.data) ? 'array' : typeof r.json?.data}` }));

  const stats = await run('B31', '管理员媒体统计（FFmpeg/磁盘）', '200', { ...auth(ADMIN), endpoint: '/api/v1/admin/media/stats' },
    r => ({ ok: r.status === 200 && r.json?.code === 'OK',
      detail: `ffmpegAvailable=${r.json?.data?.ffmpegAvailable} usableDiskBytes=${r.json?.data?.usableDiskBytes} pendingCount=${r.json?.data?.pendingCount}` }));

  // 用户可见文案不得出现内部字样（取本轮所有 4xx 与建议类响应）。
  const leaked = cases.filter(c => /提示词|模型原文|engineMode|fallbackReason|https?:\/\/|Internal Server|Exception|堆栈/.test(c.detail));
  cases.push({ caseId: 'B32', name: '用户可见文案不含内部字样', method: 'CHECK',
    endpoint: '(aggregate)', expect: '0 处泄露', status: 200, durationMs: 0,
    ok: leaked.length === 0, detail: `leaked=${leaked.length}` });

  const summary = { runId: RUN_ID, base: BASE, time: new Date().toISOString(),
    environment: { loadHost: os.hostname(), node: process.version,
      entry: '公网 Tailscale Funnel HTTPS 入口；Node fetch 直连' },
    imageId: img, videoId: vid,
    total: cases.length, passed: cases.filter(c => c.ok).length,
    failed: cases.filter(c => !c.ok).length,
    failedCases: cases.filter(c => !c.ok).map(c => ({ caseId: c.caseId, name: c.name, status: c.status, detail: c.detail })),
    cases };
  fs.writeFileSync(path.join(OUT, 'media-real-results.json'), JSON.stringify(summary, null, 2), 'utf8');
  const pendingPath = path.join(OUT, 'boundary-pending-media.json');
  let prior = [];
  try { prior = JSON.parse(fs.readFileSync(pendingPath, 'utf8')).mediaIds || []; } catch { /* 首次写入 */ }
  fs.writeFileSync(pendingPath,
    JSON.stringify({ runId: RUN_ID, mediaIds: [...new Set([...prior, ...createdPending])] }, null, 2), 'utf8');

  const d = stats.json?.data || {};
  const coverBytes = cases.find(c => c.caseId === 'B10')?.detail || '';
  const hlsDetail = cases.find(c => c.caseId === 'B11')?.detail || '';
  const ffmpegCheck = [
    'M03 云端 FFmpeg / 视频抽帧部署检查',
    `时间: ${new Date().toISOString()}`,
    `入口: ${BASE}（公网 Tailscale Funnel；负载机 ${os.hostname()}，Node ${process.version}）`,
    `runId: ${RUN_ID}，已发布视频 mediaId=${vid}`,
    '',
    '1) GET /api/v1/admin/media/stats',
    `   ffmpegAvailable=${d.ffmpegAvailable}  storageWritable=${d.storageWritable}`,
    `   usableDiskBytes=${d.usableDiskBytes}  pendingCount=${d.pendingCount}  activeCount=${d.activeCount}`,
    `   imageBytes=${d.imageBytes}  videoBytes=${d.videoBytes}`,
    '',
    '2) 视频封面 / HLS 实际表现',
    `   cover(B10): ${coverBytes}`,
    `   hls(B11): ${hlsDetail}`,
    `   m3u8 首行: ${(hls.text || '').split('\n')[0] || '(空)'}`,
    `   含 EXT-X-BYTERANGE: ${(hls.text || '').includes('#EXT-X-BYTERANGE')}`,
    '',
    '3) 结论（按实际证据判定）',
    ...(d.ffmpegAvailable === true
      ? ['   ffmpegAvailable=true：云端 Java 进程已探测到可用 FFmpeg。',
         '   视频封面/HLS 走真实抽帧与转码分片路径（非标准封面卡片 / 非 RFC 8216 byterange 降级）。',
         '   需求中的「FFmpeg 抽帧预算、真实视频关键帧」在本云端部署已通过抽帧验收；',
         '   带视频关键帧的发布建议以 model-samples / 实测响应为准。']
      : [`   ffmpegAvailable=${d.ffmpegAvailable}：云端 Java 进程未探测到可用 FFmpeg。`,
         '   视频封面/HLS 走无 FFmpeg 降级路径（标准封面卡片 / RFC 8216 byterange 播放列表），不是真实视频抽帧。',
         '   需求中的「FFmpeg 抽帧预算、真实视频关键帧」在本云端部署未通过；本机 2026-12-19 的真 ffmpeg 抽帧结果不能替代云端验收。']),
    '',
    '4) 部署方检查与配置方法',
    '   在云服务器安装 FFmpeg 后，把 MOMENTS_MEDIA_FFMPEG_PATH 指向 ffmpeg 可执行文件绝对路径，再重启后端。',
    '   复查：GET /api/v1/admin/media/stats 应返回 ffmpegAvailable=true；',
    '   GET /api/v1/media/{videoId}/cover 与 /hls/index.m3u8 应给出真实抽帧封面/分片；发布建议带视频时可复验关键帧。',
    '   注：开发机 PATH 或单独脚本能抽帧不算部署完成。'
  ].join('\n') + '\n';
  fs.writeFileSync(path.join(OUT, 'ffmpeg-check.txt'), ffmpegCheck, 'utf8');
  console.log(JSON.stringify({ total: summary.total, passed: summary.passed, failed: summary.failed,
    failedCases: summary.failedCases, ffmpegAvailable: d.ffmpegAvailable, pendingMedia: createdPending }, null, 2));
}

main().catch(e => { console.error('CASES_FAILED', e); process.exitCode = 1; });
