import test from 'node:test'
import assert from 'node:assert/strict'
import {
  COMMENT_MAX_LENGTH,
  checkInteraction,
  clampScore,
  countCommentChars,
  interactionHint,
  validateComment,
} from '../src/utils/interaction.ts'

test('countCommentChars 按 Unicode 码点计数', () => {
  assert.equal(countCommentChars(' 你好 '), 2)
  assert.equal(countCommentChars('😀😀'), 2)
  assert.equal(countCommentChars(''), 0)
})

test('validateComment 去除首尾空白并拒绝空白/超长', () => {
  assert.deepEqual(validateComment('  这个角度很好看  '), { ok: true, value: '这个角度很好看' })
  assert.equal(validateComment('   ').ok, false)
  assert.equal(validateComment('').ok, false)

  const max = '字'.repeat(COMMENT_MAX_LENGTH)
  assert.equal(validateComment(max).ok, true)
  assert.equal(validateComment(max + '多').ok, false)
})

test('clampScore 只接受 1–5 的整数', () => {
  assert.equal(clampScore(1), 1)
  assert.equal(clampScore(5), 5)
  assert.equal(clampScore(0), null)
  assert.equal(clampScore(6), null)
  assert.equal(clampScore(4.5), null)
})

test('checkInteraction 拒绝未登录、作者本人和管理员', () => {
  assert.equal(checkInteraction(null, 7), 'login')
  assert.equal(checkInteraction({ id: 7 }, 7), 'author')
  assert.equal(checkInteraction({ id: 8, role: 'ADMIN' }, 7), 'admin')
  assert.equal(checkInteraction({ id: 8, role: 'USER' }, 7), '')
})

test('interactionHint 给出可展示文案', () => {
  assert.match(interactionHint('login'), /登录/)
  assert.match(interactionHint('author'), /不能给自己/)
  assert.match(interactionHint('admin'), /管理员/)
  assert.equal(interactionHint(''), '')
})
