import test from 'node:test'
import assert from 'node:assert/strict'
import {
  EMPTY_FILTERS,
  buildPostFilterQuery,
  emptyStateText,
  filterSummary,
  hasActiveFilters,
  isValidDate,
  isValidDateRange,
  normalizeFilters,
} from '../src/utils/filters.ts'

test('isValidDate 只接受真实存在的 YYYY-MM-DD', () => {
  assert.equal(isValidDate('2026-11-01'), true)
  assert.equal(isValidDate('2026-02-29'), false)
  assert.equal(isValidDate('2024-02-29'), true)
  assert.equal(isValidDate('2026-13-01'), false)
  assert.equal(isValidDate('2026-1-1'), false)
  assert.equal(isValidDate(''), false)
})

test('isValidDateRange 要求 from 不晚于 to', () => {
  assert.equal(isValidDateRange('2026-11-01', '2026-11-30'), true)
  assert.equal(isValidDateRange('2026-11-30', '2026-11-30'), true)
  assert.equal(isValidDateRange('2026-12-01', '2026-11-30'), false)
  assert.equal(isValidDateRange('', '2026-11-30'), true)
  assert.equal(isValidDateRange('2026-11-30', ''), true)
  assert.equal(isValidDateRange('2026-11-31', ''), false)
})

test('normalizeFilters 去空白并丢弃非法日期', () => {
  assert.deepEqual(normalizeFilters({ from: ' 2026-11-01 ', to: '2026-13-01', tag: ' 校园 ' }), {
    from: '2026-11-01',
    to: '',
    tag: '校园',
  })
  assert.deepEqual(normalizeFilters(null), EMPTY_FILTERS)
})

test('buildPostFilterQuery 只发送非空且合法的条件', () => {
  assert.deepEqual(buildPostFilterQuery({ from: '', to: '', tag: '校园' }), { tag: '校园' })
  assert.deepEqual(buildPostFilterQuery({ from: '2026-11-01', to: '2026-11-30', tag: '' }), {
    from: '2026-11-01',
    to: '2026-11-30',
  })
  assert.deepEqual(buildPostFilterQuery({ from: '2026-12-01', to: '2026-11-30', tag: 'x' }), {})
  assert.deepEqual(buildPostFilterQuery({ ...EMPTY_FILTERS }), {})
})

test('hasActiveFilters 区分“无筛选”和“有条件”', () => {
  assert.equal(hasActiveFilters({ ...EMPTY_FILTERS }), false)
  assert.equal(hasActiveFilters({ from: '', to: '', tag: '校园' }), true)
  assert.equal(hasActiveFilters({ from: '2026-11-01', to: '', tag: '' }), true)
})

test('filterSummary 拼接日期与标签', () => {
  assert.equal(filterSummary({ from: '2026-11-01', to: '2026-11-30', tag: '校园' }), '2026-11-01 至 2026-11-30 · #校园')
  assert.equal(filterSummary({ from: '', to: '2026-11-30', tag: '' }), '截至 2026-11-30')
  assert.equal(filterSummary({ ...EMPTY_FILTERS }), '')
})

test('空结果文案区分“平台没动态”和“条件没命中”', () => {
  const empty = emptyStateText({ ...EMPTY_FILTERS })
  assert.equal(empty.title, '还没有动态')
  assert.equal(empty.actionText, '刷新试试')

  const filtered = emptyStateText({ from: '', to: '', tag: '校园' })
  assert.equal(filtered.title, '没有符合条件的结果')
  assert.equal(filtered.actionText, '清空筛选')
  assert.match(filtered.description, /清空筛选/)
})
