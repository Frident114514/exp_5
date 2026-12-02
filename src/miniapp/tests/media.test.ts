import test from 'node:test'
import assert from 'node:assert/strict'
import { buildRetrySrc } from '../src/utils/media.ts'

test('buildRetrySrc 首次请求保持原地址', () => {
  assert.equal(buildRetrySrc('http://127.0.0.1:8080/api/v1/media/33/content', 0), 'http://127.0.0.1:8080/api/v1/media/33/content')
})

test('buildRetrySrc 重试时追加参数且保留原有查询串', () => {
  assert.equal(
    buildRetrySrc('http://127.0.0.1:8080/api/v1/media/33/content', 2),
    'http://127.0.0.1:8080/api/v1/media/33/content?_retry=2',
  )
  assert.equal(
    buildRetrySrc('http://127.0.0.1:8080/api/v1/media/33/content?x=1', 1),
    'http://127.0.0.1:8080/api/v1/media/33/content?x=1&_retry=1',
  )
  assert.equal(buildRetrySrc('', 2), '')
})
