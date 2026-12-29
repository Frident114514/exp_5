
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { readFile, mkdir, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

const require = createRequire(import.meta.url)
const { chromium } = process.env.M08_PLAYWRIGHT
  ? await import(pathToFileURL(resolve(process.env.M08_PLAYWRIGHT)).href)
  : require('playwright')
const adminOrigin = 'http://127.0.0.1:38587'
const h5Origin = 'http://127.0.0.1:38588'
const admin = { account: process.env.M08_ADMIN_ACCOUNT, password: process.env.M08_ADMIN_PASSWORD }
const runId = process.env.M08_RUN_ID
assert.match(runId ?? '', /^m08[a-z0-9]{5,14}$/)
assert.ok(admin.account && admin.password && process.env.M08_SOURCE_REVISION && process.env.M08_OUT_DIR)
const out = resolve(process.env.M08_OUT_DIR)
await mkdir(out, { recursive: false })
const fixtures = {}
const checks = []
const report = { sourceRevision: process.env.M08_SOURCE_REVISION, runId, startedAt: new Date().toISOString(), checks, fixtures }
const image = await readFile(process.env.M08_FIXTURE || new URL('./合成图片.png', import.meta.url))
const pw = (suffix = '') => 'Retest' + randomBytes(8).toString('hex') + suffix
const ymd = (value) => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).format(value)
const offset = (today, d) => new Date(Date.parse(today + 'T00:00:00Z') + 86400000 * d).toISOString().slice(0, 10)
const stats = (from, to) => '/admin/statistics?' + new URLSearchParams({ from, to })
const queue = (type, status, page = 1, pageSize = 10) => '/admin/campus-entities?' + new URLSearchParams({ type, status, page, pageSize })
const publicList = (type) => '/campus-entities?' + new URLSearchParams({ type, page: 1, pageSize: 50 })
function record(id, evidence) {
  checks.push({ id, ...evidence })
}
async function call(origin, method, endpoint, { token, body, status = 200, code = 'OK', id } = {}) {
  const headers = { Accept: 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  if (body && !(body instanceof FormData)) headers['Content-Type'] = 'application/json'
  const res = await fetch(origin + '/api/v1' + endpoint, { method, headers, redirect: 'error',
    body: body ? (body instanceof FormData ? body : JSON.stringify(body)) : undefined,
    signal: AbortSignal.timeout(12000) })
  const j = await res.json()
  if (id) record(id, { method, endpoint, http: res.status, code: j.code, ...(res.status >= 400 ? { message: j.message } : {}) })
  assert.equal(res.status, status, method + ' ' + endpoint + ': ' + j.code + ' ' + j.message)
  assert.equal(j.code, code, method + ' ' + endpoint)
  return j.data
}
const api = (...args) => call(adminOrigin, ...args)
const h5 = (...args) => call(h5Origin, ...args)
async function signedIn(suffix) {
  const account = runId + suffix
  const password = pw()
  const row = await h5('POST', '/auth/register', { body: { account, password, nickname: account }, status: 201 })
  const login = await h5('POST', '/auth/login', { body: { account, password } })
  assert.equal(login.user.id, row.id)
  return { account, password, id: row.id, token: login.accessToken }
}
async function upload(token) {
  const body = new FormData()
  body.set('file', new Blob([image], { type: 'image/png' }), 'synthetic-campus.png')
  return h5('POST', '/media', { token, body })
}
function waitResponse(page, method, path) {
  return page.waitForResponse(r => r.request().method() === method && new URL(r.url()).pathname === '/api/v1' + path, { timeout: 20000 })
}
async function screenshot(locator, name) {
  await locator.screenshot({ path: out + '/' + name + '.png', animations: 'disabled', timeout: 12000 })
}

let browser, step = '准备数据'
try {
  const auth = await api('POST', '/auth/login', { body: admin })
  const token = auth.accessToken, adminId = auth.user.id
  fixtures.adminId = adminId
  const author = await signedIn('a'), observer = await signedIn('b'), remove = await signedIn('c')
  Object.assign(fixtures, { author: { id: author.id, account: author.account }, observerId: observer.id, deletedAuthorId: remove.id })
  const retainedText = runId + ' 北区测试晚霞'
  const postMedia = await upload(observer.token)
  const keptPost = await h5('POST', '/posts', { token: observer.token, body: { text: retainedText, mediaIds: [postMedia.id], tags: [runId] } })
  const deletePost = await h5('POST', '/posts', { token: remove.token, body: { text: runId + ' 待删除动态', tags: [runId] } })
  const hidePost = await h5('POST', '/posts', { token: author.token, body: { text: runId + ' 禁用关联动态', tags: [runId] } })
  Object.assign(fixtures, { keptPostId: keptPost.id, deletePostId: deletePost.id, hidePostId: hidePost.id, sharedMediaId: postMedia.id })
  const shared = await api('GET', '/admin/posts?keyword=' + runId, { token })
  assert.deepEqual(shared.items.map(x => x.id).sort((a,b) => a-b), [keptPost.id, deletePost.id, hidePost.id])
  const visibleBefore = await h5('GET', '/posts?sort=LATEST&page=1&pageSize=10&tag=' + runId, { token: observer.token })
  assert.deepEqual(visibleBefore.items.map(x => x.id).sort((a,b) => a-b), [keptPost.id, deletePost.id, hidePost.id])
  for (const [label, origin, suffix] of [['admin', adminOrigin, 'cover'], ['H5', h5Origin, 'content']]) {
    const res = await fetch(origin + '/api/v1/media/' + postMedia.id + '/' + suffix)
    assert.equal(res.status, 200)
    record('R04', { check: label + ' 图片', mediaId: postMedia.id, http: res.status, contentType: res.headers.get('content-type') })
  }

  step = '建立跨页菜品和单条拒绝夹具'
  const dishIds = []
  for (let i = 1; i <= 11; i++) {
    const media = await upload(author.token)
    const row = await h5('POST', '/campus-entities', { token: author.token, body: {
      type: 'DISH', name: '复验菜品 ' + String(i).padStart(2, '0'), campus: '测试校区',
      cafeteria: '合成食堂', floor: '1F', imageUrl: media.url, locationDescription: '隔离库合成图片及菜品'
    } })
    assert.equal(row.status, 'PENDING')
    dishIds.push(row.id)
  }
  const held = await h5('POST', '/campus-entities', { token: author.token, body: { type: 'TEACHER', name: '待拒绝合成条目', department: '合成院系' } })
  fixtures.dishIds = dishIds
  fixtures.rejectId = held.id
  const ids = (page) => page.items.map(x => (x.entity ?? x).id)
  const p1 = await api('GET', queue('DISH', 'PENDING', 1), { token })
  const p2 = await api('GET', queue('DISH', 'PENDING', 2), { token })
  assert.equal(p1.total, 11)
  assert.deepEqual([p1.items.length, p2.items.length], [10, 1])
  assert.deepEqual([...ids(p1), ...ids(p2)].sort((a,b) => a-b), dishIds)
  assert.equal((await h5('GET', publicList('DISH'))).items.length, 0)
  await h5('GET', '/campus-entities/' + held.id, { status: 404, code: 'NOT_FOUND', id: 'R02' })
  browser = await chromium.launch({ headless: true, executablePath: process.env.M08_CHROMIUM || undefined })
  report.chromium = browser.version()
  const page = await browser.newPage({ viewport: { width: 1440, height: 1000 }, locale: 'zh-CN', timezoneId: 'Asia/Shanghai' })
  page.setDefaultTimeout(18000)
  await page.goto(adminOrigin + '/campus-entities')
  await page.getByPlaceholder('请输入管理员账号').fill(admin.account)
  await page.getByPlaceholder('请输入密码').fill(admin.password)
  await page.getByRole('button', { name: '登录工作空间' }).click()
  await page.getByRole('heading', { name: '条目审核', exact: true }).waitFor()
  const writes = []
  page.on('request', req => {
    const url = new URL(req.url())
    if (req.method() === 'POST' && /^\/api\/v1\/admin\/campus-entities\/\d+\/review$/.test(url.pathname)) {
      writes.push({ id: Number(url.pathname.split('/').at(-2)), ...req.postDataJSON() })
    }
  })

  step = '菜品批量跨页预览、取消和确认'
  const selectDishes = page.getByRole('button', { name: '一键通过菜品', exact: true })
  const batch = page.getByRole('dialog', { name: '确认批量通过' })
  await selectDishes.click()
  await batch.getByRole('button', { name: '确认通过 11 条' }).waitFor()
  assert.equal(await batch.locator('li').count(), 11)
  await screenshot(page, 'R01-菜品跨页预览')
  await batch.getByRole('button', { name: '取消', exact: true }).click()
  assert.equal(writes.length, 0)
  assert.equal((await api('GET', queue('DISH', 'PENDING'), { token })).total, 11)
  await selectDishes.click()
  await batch.getByRole('button', { name: '确认通过 11 条' }).click()
  await page.getByText(/批量审核完成/).first().waitFor()
  assert.deepEqual(writes.map(w => w.id).sort((a,b) => a-b), dishIds)
  assert.ok(writes.every(w => w.decision === 'APPROVE'))
  const dishes = await h5('GET', publicList('DISH'), { token: observer.token })
  assert.deepEqual(ids(dishes).sort((a,b) => a-b), dishIds)
  assert.equal((await api('GET', queue('DISH', 'PENDING'), { token })).total, 0)
  await screenshot(page, 'R01-菜品批量结果')
  record('R01', { pages: [10, 1], preview: 11, cancelWrites: 0, confirmedWrites: 11, publicIds: ids(dishes), teacherUnaffected: held.id })

  step = '单条拒绝、空理由拦截与公开端仍不可见'
  const row = page.locator('tr').filter({ hasText: '待拒绝合成条目' })
  await row.getByRole('button', { name: '拒绝', exact: true }).click()
  const reject = page.getByRole('dialog', { name: '拒绝条目' })
  const confirm = reject.getByRole('button', { name: '确认拒绝', exact: true })
  await confirm.click()
  await reject.locator('.el-form-item__error').waitFor()
  assert.equal(writes.length, 11)
  const reason = '院系信息需要核对'
  await reject.getByPlaceholder('说明条目的问题').fill(reason)
  await screenshot(page, 'R02-单条拒绝确认')
  const [rejected] = await Promise.all([waitResponse(page, 'POST', '/admin/campus-entities/' + held.id + '/review'), confirm.click()])
  assert.equal(rejected.status(), 200)
  assert.deepEqual(writes.at(-1), { id: held.id, decision: 'REJECT', reason })
  await page.getByText('条目已拒绝', { exact: true }).waitFor()
  const after = await api('GET', queue('TEACHER', 'REJECTED'), { token })
  assert.equal(after.items[0].entity.id, held.id)
  assert.equal(after.items[0].entity.status, 'REJECTED')
  assert.equal(after.items[0].reviewReason, reason)
  assert.equal(after.items[0].reviewedBy, adminId)
  const statusField = page.locator('.filter-panel .el-select__wrapper').nth(1)
  await statusField.click()
  await page.getByRole('option', { name: '已拒绝', exact: true }).click()
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await row.getByText(reason, { exact: false }).waitFor()
  await screenshot(page, 'R02-已拒绝与原因')
  await h5('GET', '/campus-entities/' + held.id, { token: observer.token, status: 404, code: 'NOT_FOUND', id: 'R02' })
  assert.equal((await h5('GET', publicList('TEACHER'), { token: observer.token })).items.length, 0)
  record('R02', { rejectId: held.id, emptyReasonWrites: 0, validWrites: 1, readbackStatus: 'REJECTED', reason, reviewedBy: adminId })

  step = '统计日期边界和 I5'
  const today = ymd(new Date())
  const one = await api('GET', stats(today, today), { token, id: 'R03' })
  assert.deepEqual(one.daily.map(d => d.date), [today])
  const from = offset(today, -365)
  const limit = await api('GET', stats(from, today), { token, id: 'R03' })
  assert.equal(limit.timezone, 'Asia/Shanghai')
  assert.deepEqual(limit.daily.map(d => d.date), Array.from({ length: 366 }, (_, i) => offset(from, i)))
  assert.equal(limit.daily[0].activeUsers, null)
  assert.ok(Number.isSafeInteger(limit.daily.at(-1).activeUsers))
  for (const [f, t] of [[offset(today, -366), today], [today, offset(today, -1)], [today, offset(today, 1)]]) {
    await api('GET', stats(f, t), { token, status: 400, code: 'VALIDATION_ERROR', id: 'R03' })
  }
  record('R03', { timezone: limit.timezone, dailyRows: limit.daily.length, firstDay: from, lastDay: today,
    firstActiveUsers: limit.daily[0].activeUsers, lastActiveUsers: limit.daily.at(-1).activeUsers, totals: limit.totals })
  for (const id of [0, -1]) {
    await api('DELETE', '/admin/users/' + id, { token, status: 400, code: 'VALIDATION_ERROR', id: 'I5' })
  }
  await api('DELETE', '/admin/users/' + adminId, { token, status: 403, code: 'FORBIDDEN', id: 'I5' })
  assert.equal((await api('GET', '/users/me', { token, id: 'I5' })).id, adminId)

  step = '同批热搜屏蔽与恢复'
  const hotTerm = '北区测试晚霞'
  const natural = '/search/natural?' + new URLSearchParams({ q: hotTerm, mode: 'KEYWORD' })
  const hot = async () => (await h5('GET', '/search/hot')).items.map(x => x.term)
  const found = async () => (await h5('GET', natural, { token: observer.token })).items.some(x => x.targetId === keptPost.id)
  assert.ok(await found())
  assert.ok((await hot()).includes(hotTerm))
  await page.goto(adminOrigin + '/hot-searches')
  const hotRow = page.locator('.hot-list li').filter({ hasText: hotTerm })
  await hotRow.getByRole('button', { name: '屏蔽', exact: true }).click()
  await page.getByPlaceholder('例如：广告引流').fill('本轮合成词条治理')
  await page.getByRole('button', { name: '确认屏蔽', exact: true }).click()
  await page.getByText('热搜词已屏蔽', { exact: true }).waitFor()
  assert.ok(!(await hot()).includes(hotTerm))
  assert.ok(await found())
  await screenshot(page, 'R04-热搜屏蔽与原因')
  await page.getByRole('button', { name: '恢复', exact: true }).click()
  await page.getByRole('button', { name: '确认恢复', exact: true }).click()
  await page.getByText('热搜词已恢复', { exact: true }).waitFor()
  assert.ok((await hot()).includes(hotTerm))
  record('R04', { check: '热搜', term: hotTerm, hiddenAfterBlock: true, keywordStillFound: true, visibleAfterRestore: true })

  step = '同一浏览器会话中删除、禁用并回读'
  await page.goto(adminOrigin + '/posts')
  await page.getByPlaceholder('搜索动态正文').fill(runId)
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await page.locator('tr').filter({ hasText: runId + ' 待删除动态' }).getByRole('button', { name: '删除', exact: true }).click()
  const [deleted] = await Promise.all([
    waitResponse(page, 'DELETE', '/admin/posts/' + deletePost.id),
    page.getByRole('button', { name: '确认删除', exact: true }).click()
  ])
  assert.equal(deleted.status(), 200)
  await page.getByText('动态已删除', { exact: true }).waitFor()
  await page.goto(adminOrigin + '/users')
  await page.getByPlaceholder('输入账号或昵称').fill(author.account)
  await page.getByRole('button', { name: '查询', exact: true }).click()
  const authorRow = page.locator('tr').filter({ hasText: author.account })
  await authorRow.getByRole('button', { name: '禁用', exact: true }).click()
  const [disabled] = await Promise.all([
    waitResponse(page, 'DELETE', '/admin/users/' + author.id),
    page.getByRole('button', { name: '确认禁用', exact: true }).click()
  ])
  assert.equal(disabled.status(), 200)
  await authorRow.getByText('已禁用', { exact: true }).waitFor()
  await api('DELETE', '/admin/users/' + author.id, { token, id: 'R04' })
  await h5('GET', '/users/me', { token: author.token, status: 401, code: 'UNAUTHENTICATED', id: 'R04' })
  await h5('POST', '/auth/login', { body: { account: author.account, password: author.password }, status: 401, code: 'UNAUTHENTICATED', id: 'R04' })
  await h5('GET', '/posts/' + hidePost.id, { token: observer.token, status: 404, code: 'NOT_FOUND', id: 'R04' })
  await h5('GET', '/posts/' + deletePost.id, { status: 404, code: 'NOT_FOUND', id: 'R04' })
  const publicAfter = await h5('GET', '/posts?sort=LATEST&page=1&pageSize=10&tag=' + runId, { token: observer.token })
  assert.deepEqual(publicAfter.items.map(x => x.id), [keptPost.id])
  record('R04', { check: '同库', before: visibleBefore.items.map(x => x.id), after: publicAfter.items.map(x => x.id), deleted: deletePost.id, disabled: author.id })
  await page.goto(adminOrigin + '/overview')
  const operations = page.locator('section').filter({ has: page.getByRole('heading', { name: '本次登录的管理操作' }) })
  await operations.getByText(author.account, { exact: false }).waitFor()
  await operations.getByText('删除动态', { exact: true }).waitFor()
  await screenshot(operations, 'R04-总览会话操作')
  await page.goto(adminOrigin + '/statistics')
  await page.getByRole('heading', { name: '每日趋势', exact: true }).waitFor()
  await page.locator('.statistics-range').waitFor()
  await screenshot(page, 'R03-真实统计页面')
  const h5Page = await browser.newPage({ viewport: { width: 780, height: 900 }, hasTouch: true, isMobile: true, deviceScaleFactor: 1, locale: 'zh-CN' })
  await h5Page.goto(h5Origin + '/#/pages/detail/index?id=' + deletePost.id)
  await h5Page.getByText('动态不存在或已删除', { exact: true }).first().waitFor()
  await screenshot(h5Page, 'R04-H5删除后')
  report.status = 'passed'
} catch (e) {
  report.status = 'failed'
  report.failedStep = step
  report.error = String(e).split('\n')[0]
  console.error(step, e)
  process.exitCode = 1
} finally {
  if (browser) await browser.close()
  report.finishedAt = new Date().toISOString()
  await writeFile(out + '/results.json', JSON.stringify(report, null, 2) + '\n')
}
