import { describe, expect, it } from 'vitest'
import { captionNotice } from '../src/utils/captionSuggestion'

const draft = '今天下课了'
const base = { autoApplied: false, suggestedText: draft, suggestedTags: [] }

describe('发布文案展示', () => {
  it.each(['今日个人模型调用额度已用完', '智能建议响应超时', '模型理解已关闭', 'internal error'])('回退保留草稿且不泄露原因原文 %s', (fallbackReason) => {
    const notice = captionNotice({ ...base, engineMode: 'FALLBACK_KEYWORD', fallbackReason }, draft)
    expect(notice).toContain('已保留原文')
    expect(notice).not.toContain(fallbackReason)
    expect(notice).not.toContain('标签')
    expect(notice).not.toContain('写得不错')
  })

  it('区分模型原样返回和实际改写', () => {
    expect(captionNotice({ ...base, engineMode: 'LLM' }, ' ' + draft)).toBe('你的文案已经写得不错，可以直接用。')
    expect(captionNotice({ ...base, engineMode: 'LLM', suggestedText: null, suggestedTags: ['校园'] }, draft)).toBe('')
    expect(captionNotice(base, draft)).not.toContain('写得不错')
    expect(captionNotice({ ...base, engineMode: 'LLM', suggestedText: '下课啦！' }, draft)).toBe('')
  })
})
