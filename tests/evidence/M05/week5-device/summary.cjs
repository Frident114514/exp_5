// 本地离线复算，不向公网发送请求。
const assert = require('node:assert/strict')
const events = require('./events.json')
const groups = {
  '01 账号': ['register', 'login', 'registerB', 'loginB'],
  '02 文字': ['text', 'submitText'],
  '03 图片': ['image', 'retry', 'submitImage'],
  '04 筛选': ['filter'],
  '05 搜索': ['search'],
  '06 详情': ['detail', 'reader'],
  '07 自评': ['comment'],
  '08 他评与刷新': ['reply', 'reload'],
  '09 个人页': ['profile'],
  '10 明信片': ['postcards'],
}
const ids = action => events.filter(e => e.action === action && e.method === 'POST').map(e => e.id ?? e.uid)
for (const [a, n] of Object.entries({ register:61, login:61, registerB:62, loginB:62, submitText:90, submitImage:91, retry:205, reply:29 })) {
  assert.deepEqual(ids(a), [n])
}
assert.equal(events.filter(e => e.method === 'POST' && e.path === '/api/v1/posts').length, 2)
for (const a of ['filter', 'search']) {
  assert(events.some(e => e.action === a && e.total === 2 && String(e.matches) === '91,90'))
}
assert(events.some(e => e.action === 'reload' && e.total === 1 && String(e.matches) === '29'))
assert(events.some(e => e.action === 'profile' && e.id === 61))
assert(events.some(e => e.action === 'postcards' && e.hasNew === false))
assert(events.every(e => Object.values(groups).flat().includes(e.action)))
for (const [name, actions] of Object.entries({...groups, '合计': Object.values(groups).flat()})) {
  const all = events.filter(e => actions.includes(e.action))
  const ms = all.map(e => e.ms).sort((a,b) => a-b)
  const quantile = p => ms[Math.ceil(p * ms.length) - 1]
  const rejected = all.filter(e => e.status === 403 && e.action === 'comment' && e.code === 'FORBIDDEN').length
  const ok = all.filter(e => e.status >= 200 && e.status < 300 &&
    (e.code === 'OK' || e.path.startsWith('/api/v1/media/205/'))).length
  console.log('|', [name, all.length, ok, rejected, all.length-ok-rejected, ...[.5,.95,.99].map(quantile)].join(' | '), '|')
}
