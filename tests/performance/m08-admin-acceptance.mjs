import assert from 'node:assert/strict'
import { mkdir, readdir, writeFile } from 'node:fs/promises'
import { randomBytes } from 'node:crypto'
import { join } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'

const origin = new URL(process.env.M08_ORIGIN || 'http://127.0.0.1:38086').origin
const account = process.env.M08_ADMIN_ACCOUNT
const password = process.env.M08_ADMIN_PASSWORD
const runId = process.env.M08_RUN_ID || 'm08t' + randomBytes(5).toString('hex')
const output = process.env.M08_OUT_DIR
const mode = process.argv[2]
const loopback = /^http:\/\/127\.0\.0\.1(?::\d+)?$/.test(origin)
const cloudOrigin = process.env.M08_APPROVED_CLOUD_ORIGIN
assert.ok(loopback || origin.startsWith('https://'), 'Use loopback HTTP or an HTTPS origin')
assert.ok(loopback || origin === cloudOrigin, 'Set M08_APPROVED_CLOUD_ORIGIN to the agreed HTTPS origin')
assert.ok(account && password && output, 'Set M08_ADMIN_ACCOUNT, M08_ADMIN_PASSWORD, M08_OUT_DIR')
assert.match(runId, /^m08[a-z0-9]{5,20}$/)
assert.ok(mode === 'functional' || mode === 'load')
assert.ok(loopback || process.env.M08_CLOUD_TEST_APPROVED === 'true', 'Use the agreed cloud test window')
const rows = []
const cases = []
let admin
let fixtures

async function request(method, path, token, body) {
  const start = performance.now()
  const at = new Date().toISOString()
  try {
    const headers = { Accept: 'application/json' }
    if (token) headers.Authorization = 'Bearer ' + token
    if (body !== undefined) headers['Content-Type'] = 'application/json'
    const response = await fetch(origin + '/api/v1' + path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      redirect: 'error',
      signal: AbortSignal.timeout(5000),
    })
    const text = await response.text()
    let json
    try { json = JSON.parse(text) } catch { json = {} }
    return { at, status: response.status, code: json?.code, data: json?.data, message: json?.message,
      bytes: Buffer.byteLength(text), ms: +(performance.now() - start).toFixed(2) }
  } catch (error) {
    return { at, status: 0, code: error.name === 'TimeoutError' ? 'TIMEOUT' : 'NETWORK_ERROR',
      bytes: 0, ms: +(performance.now() - start).toFixed(2) }
  }
}

async function check(label, status, code, method, path, token, body) {
  const result = await request(method, path, token, body)
  cases.push({ label, method, path, status: result.status, code: result.code, latencyMs: result.ms })
  assert.equal(result.status, status, label + ' HTTP')
  assert.equal(result.code, code, label + ' code')
  return result
}

function pagePath(endpoint, page, pageSize = 1) {
  return '/admin/' + endpoint + '?' + new URLSearchParams({ keyword: runId, page, pageSize })
}

async function seed() {
  const users = []
  const posts = []
  fixtures = { users, posts }
  for (const suffix of ['author', 'disabled', 'observer']) {
    const username = runId + '_' + suffix
    const secret = randomBytes(18).toString('hex')
    const registered = await check('register ' + suffix, 201, 'OK', 'POST', '/auth/register',
      null, { account: username, password: secret, nickname: username })
    const user = { username, secret, id: registered.data.id }
    users.push(user)
    const logged = await check('login ' + suffix, 200, 'OK', 'POST', '/auth/login',
      null, { account: username, password: secret })
    assert.equal(logged.data.user.id, registered.data.id)
    assert.equal(logged.data.user.account, username)
    assert.equal(logged.data.user.role, 'USER')
    user.token = logged.data.accessToken
  }
  for (const [user, suffix] of [[users[0], 'delete'], [users[1], 'hide'],
    [users[2], 'keep1'], [users[2], 'keep2']]) {
    const text = runId + ' ' + suffix
    const created = await check('publish ' + suffix, 200, 'OK', 'POST', '/posts',
      user.token, { text, tags: [runId] })
    assert.ok(Number.isSafeInteger(created.data.id))
    posts.push({ id: created.data.id, authorId: user.id, text })
  }
}

function publicFixtures() {
  return {
    users: fixtures.users.map(({ username, id }) => ({ username, id })),
    posts: fixtures.posts,
  }
}

function expectPage(data, page, pageSize, total, ids) {
  assert.equal(data.page, page)
  assert.equal(data.pageSize, pageSize)
  assert.equal(data.total, total)
  assert.deepEqual(data.items.map((row) => row.id), ids)
}

async function functional() {
  await seed()
  const [owner, disabled, observer] = fixtures.users
  const [deletedPost, hiddenPost] = fixtures.posts
  const userPath = '/admin/users/' + disabled.id
  const postPath = '/admin/posts/' + deletedPost.id
  for (const [name, method, path] of [
    ['users', 'GET', pagePath('users', 1)],
    ['posts', 'GET', pagePath('posts', 1)],
    ['statistics', 'GET', '/admin/statistics'],
    ['disable', 'DELETE', userPath],
    ['delete post', 'DELETE', postPath],
  ]) {
    await check('anonymous ' + name, 401, 'UNAUTHENTICATED', method, path)
    await check('ordinary user ' + name, 403, 'FORBIDDEN', method, path, observer.token)
  }
  for (const [page, user] of fixtures.users.slice().reverse().entries()) {
    const { data } = await check('admin user pagination', 200, 'OK', 'GET', pagePath('users', page + 1), admin.token)
    expectPage(data, page + 1, 1, 3, [user.id])
    assert.equal(data.items[0].account, user.username)
    assert.equal(data.items[0].status, 'ACTIVE')
  }
  const listPosts = async (label, ids, path, token) => {
    const { data } = await check(label, 200, 'OK', 'GET', path, token)
    expectPage(data, 1, 10, ids.length, ids)
  }
  const postIds = fixtures.posts.map(({ id }) => id).reverse()
  const publicList = '/posts?sort=LATEST&page=1&pageSize=10&tag=' + runId
  await listPosts('admin posts before', postIds, pagePath('posts', 1, 10), admin.token)
  await listPosts('H5 feed before', postIds, publicList)
  for (const post of [deletedPost, hiddenPost]) {
    const { data } = await check('H5 detail before', 200, 'OK', 'GET', '/posts/' + post.id)
    assert.equal(data.author.id, post.authorId)
    assert.equal(data.text, post.text)
  }
  await check('admin delete', 200, 'OK', 'DELETE', postPath, admin.token)
  await check('delete again', 404, 'NOT_FOUND', 'DELETE', postPath, admin.token)
  await check('admin disable', 200, 'OK', 'DELETE', userPath, admin.token)
  await check('disable again', 200, 'OK', 'DELETE', userPath, admin.token)
  const user = await check('read disabled status', 200, 'OK', 'GET',
    '/admin/users?keyword=' + disabled.username, admin.token)
  expectPage(user.data, 1, 10, 1, [disabled.id])
  assert.equal(user.data.items[0].status, 'DISABLED')
  await check('disabled old token', 401, 'UNAUTHENTICATED', 'GET', '/users/me', disabled.token)
  await check('disabled new login', 401, 'UNAUTHENTICATED', 'POST', '/auth/login', null,
    { account: disabled.username, password: disabled.secret })
  for (const post of [deletedPost, hiddenPost]) {
    await check('H5 detail after', 404, 'NOT_FOUND', 'GET', '/posts/' + post.id)
  }
  await listPosts('admin posts after', postIds.slice(0, 2), pagePath('posts', 1, 10), admin.token)
  await listPosts('H5 feed after', postIds.slice(0, 2), publicList)

  const word = runId + 'guard'
  const wordPath = '/admin/sensitive-words'
  const created = await check('create word', 201, 'OK', 'POST', wordPath, admin.token, { word, enabled: true })
  assert.equal(created.data.word, word)
  assert.equal(created.data.enabled, true)
  const itemPath = wordPath + '/' + created.data.id
  const payload = { text: runId + ' ' + word, tags: [runId] }
  const posted = []
  try {
    const rejected = await request('POST', '/posts', owner.token, payload)
    cases.push({ label: 'enabled word blocks publish', method: 'POST', path: '/posts',
      status: rejected.status, code: rejected.code, latencyMs: rejected.ms })
    if (rejected.status === 200 && rejected.data?.id) posted.push(rejected.data.id)
    assert.equal(rejected.status, 400)
    assert.equal(rejected.code, 'VALIDATION_ERROR')
    assert.match(rejected.message, /敏感词/)
    const off = await check('disable word', 200, 'OK', 'PATCH', itemPath + '/status', admin.token, { enabled: false })
    assert.equal(off.data.enabled, false)
    const allowed = await check('disabled word permits publish', 200, 'OK', 'POST', '/posts', owner.token, payload)
    posted.push(allowed.data.id)
    const on = await check('restore word', 200, 'OK', 'PATCH', itemPath + '/status', admin.token, { enabled: true })
    assert.equal(on.data.enabled, true)
  } finally {
    try {
      for (const id of posted) {
        await check('remove probe by author', 200, 'OK', 'DELETE', '/posts/' + id, owner.token)
      }
    } finally {
      await check('remove word', 200, 'OK', 'DELETE', itemPath, admin.token)
    }
  }
  return { auditExpected: [
    { adminId: admin.id, action: 'DELETE_POST', targetType: 'POST', targetId: deletedPost.id },
    { adminId: admin.id, action: 'DISABLE_USER', targetType: 'USER', targetId: disabled.id },
  ], sensitiveWordId: created.data.id }
}

const csvHeader = [
  'run_id', 'endpoint', 'target_rps', 'phase', 'at_utc', 'duration_s', 'page', 'status',
  'business_code', 'latency_ms', 'bytes', 'in_flight', 'item_id', 'total', 'result',
]
const rates = [10, 25, 50]
const roundSeconds = Number(process.env.M08_SAMPLE_SECONDS || 60)
const warmSeconds = Number(process.env.M08_WARMUP_SECONDS || 30)
const p = (list, q) => list.length ? list.slice().sort((a, b) => a - b)[Math.ceil(list.length * q) - 1] : null

function stats(records, seconds) {
  const success = records.filter((r) => r.result === 'ok')
  const times = success.map((r) => r.ms)
  const skipped = records.filter((r) => r.result === 'client-cap').length
  return {
    requests: records.length - skipped, successful: success.length, durationSec: seconds,
    actualRps: +((records.length - skipped) / seconds).toFixed(2),
    successRps: +(success.length / seconds).toFixed(2),
    failures: records.length - success.length,
    fiveXX: records.filter((r) => r.status >= 500).length,
    transportErrors: records.filter((r) => r.status === 0).length,
    timeouts: records.filter((r) => r.code === 'TIMEOUT').length,
    skipped,
    p50Ms: p(times, .50), p95Ms: p(times, .95), p99Ms: p(times, .99),
    maxInFlight: Math.max(0, ...records.map((r) => r.inFlight)),
  }
}

async function phase(endpoint, target, expected, name, seconds) {
  const start = performance.now()
  const pending = new Set()
  const measured = []
  let stopReason = null
  let nextWindow = 10
  let consecutiveSlow = 0
  for (let tick = 0; tick < target * seconds; tick++) {
    const delay = start + tick * 1000 / target - performance.now()
    if (delay >= 1) await sleep(delay)
    const elapsed = (performance.now() - start) / 1000
    if (elapsed >= nextWindow) {
      const recent = measured.filter((r) => r.elapsed >= nextWindow - 10 && r.elapsed < nextWindow)
      const summary = stats(recent, 10)
      consecutiveSlow = summary.p95Ms >= 1000 ? consecutiveSlow + 1 : 0
      if (recent.length && (summary.fiveXX + summary.transportErrors) / recent.length > .01) {
        stopReason = '5xx or transport errors >1% over 10 s'
      } else if (consecutiveSlow >= 2) {
        stopReason = 'P95 >=1000 ms in two consecutive 10 s windows'
      }
      nextWindow += 10
      if (stopReason) break
    }
    const page = tick % 4 + 1
    if (pending.size >= 64) {
      measured.push({ at: new Date().toISOString(), page, elapsed, inFlight: pending.size, result: 'client-cap' })
      stopReason = '64 in-flight client limit'
      break
    }
    const inFlight = pending.size + 1
    const job = request('GET', pagePath(endpoint, page), admin.token).then((r) => {
      let result = 'ok'
      try {
        assert.equal(r.status, 200)
        assert.equal(r.code, 'OK')
        const item = expected[page - 1]
        expectPage(r.data, page, 1, expected.length, item ? [item.id] : [])
        if (item && endpoint === 'users') assert.equal(r.data.items[0].account, item.username)
        if (item && endpoint === 'posts') {
          assert.equal(r.data.items[0].author.id, item.authorId)
          assert.equal(r.data.items[0].text, item.text)
        }
      } catch {
        result = r.status === 200 ? 'pagination-check' : 'http-or-network'
      }
      measured.push({ at: r.at, status: r.status, code: r.code, ms: r.ms, bytes: r.bytes,
        itemId: r.data?.items?.[0]?.id, total: r.data?.total, page, elapsed, inFlight, result })
    })
    pending.add(job)
    void job.finally(() => pending.delete(job))
  }
  const measuredSec = stopReason ? +((performance.now() - start) / 1000).toFixed(3) : seconds
  await Promise.all(pending)
  measured.sort((a, b) => a.elapsed - b.elapsed)
  for (const r of measured) {
    rows.push([runId, endpoint, target, name, r.at, measuredSec, r.page, r.status, r.code,
      r.ms, r.bytes, r.inFlight, r.itemId, r.total, r.result].join(','))
  }
  return { endpoint, targetRps: target, phase: name, startedAt: new Date(Date.now() -
    (performance.now() - start)).toISOString(), ...stats(measured, measuredSec), stopReason }
}

async function load() {
  assert.ok(Number.isInteger(roundSeconds) && roundSeconds >= 10 && roundSeconds <= 60)
  assert.ok(Number.isInteger(warmSeconds) && warmSeconds >= 5 && warmSeconds <= 30)
  const reports = []
  for (const endpoint of ['users', 'posts']) {
    const expected = fixtures[endpoint].slice().reverse()
    for (const rate of rates) {
      const warm = await phase(endpoint, rate, expected, 'warmup', warmSeconds)
      reports.push(warm)
      console.log(JSON.stringify(warm))
      if (warm.stopReason || warm.failures) break
      const sample = await phase(endpoint, rate, expected, 'sample', roundSeconds)
      reports.push(sample)
      console.log(JSON.stringify(sample))
      if (sample.stopReason || sample.failures || sample.p95Ms >= 1000) break
    }
  }
  return reports
}

await mkdir(output, { recursive: true })
assert.equal((await readdir(output)).length, 0, 'Use an empty output directory')
const startedAt = new Date().toISOString()
const report = { runId, origin, mode, startedAt, sourceRevision: process.env.M08_SOURCE_REVISION || null }
try {
  const signIn = await check('administrator login', 200, 'OK', 'POST', '/auth/login', null, { account, password })
  assert.equal(signIn.data.user.role, 'ADMIN')
  admin = { id: signIn.data.user.id, token: signIn.data.accessToken }
  const { data } = await check('administrator identity', 200, 'OK', 'GET', '/users/me', admin.token)
  assert.equal(data.id, admin.id)
  assert.equal(data.role, 'ADMIN')
  if (mode === 'functional') Object.assign(report, await functional())
  else {
    await seed()
    report.stages = await load()
  }
  report.status = mode === 'load' && (report.stages.length !== 12 ||
    report.stages.some((s) => s.stopReason || s.failures || (s.phase === 'sample' && s.p95Ms >= 1000))) ?
    'incomplete-or-failed' : 'passed'
  if (report.status !== 'passed') process.exitCode = 1
} catch (error) {
  report.status = 'failed'
  report.error = error.message
  process.exitCode = 1
} finally {
  report.finishedAt = new Date().toISOString()
  report.cases = cases
  if (fixtures) report.fixtures = publicFixtures()
  const name = mode === 'functional' ? 'admin-audit-results' : 'admin-latency-summary'
  await writeFile(join(output, name + '.json'), JSON.stringify(report, null, 2) + '\n', { flag: 'wx' })
  if (mode === 'load') await writeFile(join(output, 'admin-latency.csv'),
    [csvHeader.join(','), ...rows].join('\n') + '\n', { flag: 'wx' })
  console.log(mode + ' ' + report.status + ' (' + runId + ')')
}
