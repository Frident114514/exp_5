// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ratePost } from '../../src/api/interaction'
import type { PostRatingResult } from '../../src/api/types'
import PostActionSheet from '../../src/components/PostActionSheet.vue'

vi.mock('../../src/api/interaction', () => ({ ratePost: vi.fn() }))

const props = { visible: true, mode: 'rating', postId: 27 } as const
const global = { stubs: { slider: { template: '<div />' } } }

describe('动态评分面板', () => {
  beforeEach(() => { vi.mocked(ratePost).mockReset() })

  it('预选原分，点星与拖动同步预览，取消不写入', async () => {
    const wrapper = mount(PostActionSheet, { global, props: { ...props, initialRating: 2 } })
    expect(wrapper.get('.sheet__score').text()).toBe('2 分')
    await wrapper.findAll('.rating__step')[4].trigger('tap')
    expect(wrapper.get('.sheet__slider').attributes('value')).toBe('5')
    wrapper.get('.sheet__slider').element.dispatchEvent(new CustomEvent('changing', { detail: { value: 4 } }))
    await flushPromises()
    expect(wrapper.get('.rating__step--selected').text()).toBe('4')
    await wrapper.get('.sheet-btn--ghost').trigger('tap')
    expect(wrapper.emitted('update:visible')).toEqual([[false]])
    expect(ratePost).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('失败保留选择，重试期间锁定分值和重复确认，按服务端摘要更新', async () => {
    let finish!: (result: PostRatingResult) => void
    vi.mocked(ratePost).mockRejectedValueOnce(new Error('请求失败'))
      .mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const wrapper = mount(PostActionSheet, { global, props })
    expect(wrapper.get('.sheet__score').text()).toBe('3 分')
    await wrapper.findAll('.rating__step')[3].trigger('tap')
    const confirm = wrapper.get('.sheet-btn--primary')
    await confirm.trigger('tap')
    await flushPromises()
    expect(wrapper.find('.sheet__error').exists()).toBe(true)
    await confirm.trigger('tap')
    await wrapper.findAll('.rating__step')[0].trigger('tap')
    await confirm.trigger('tap')
    expect(wrapper.get('.sheet__score').text()).toBe('4 分')
    expect(vi.mocked(ratePost).mock.calls).toEqual([[27, 4], [27, 4]])
    const result = { score: 4, rating: { average: 3.5, count: 2 } }
    finish(result)
    await flushPromises()
    expect(wrapper.emitted('rating-updated')).toEqual([[result]])
    expect(wrapper.emitted('update:visible')).toEqual([[false]])
    wrapper.unmount()
  })
})
