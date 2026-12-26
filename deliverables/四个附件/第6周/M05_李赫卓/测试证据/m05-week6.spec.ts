import { expect, it } from 'vitest'
import { validateEditedText } from '@/utils/postRules'

const cases = [
  ['01', '春'.repeat(10001), 0, false, 10001,
    '正文最多 10000 个字符，当前 10001 个'],
  ['02', '   ', 0, false, 0, '文字和媒体至少保留一项'],
  ['03', '   ', 1, true, 0, ''],
  ['04', '  ' + '𠮷'.repeat(10000) + '  ', 0, true, 10000, ''],
] as const

for (const [id, text, count, valid, length, message] of cases) {
  it('WB-M05-' + id, () => {
    expect(validateEditedText(text, count)).toEqual({
      valid, normalized: text.trim(), length, message,
    })
  })
}
