// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { installUniStub } from '../helpers/uni-stub'
import Publish from '../../src/pages/publish/index.vue'
import { uploadMedia } from '../../src/api/media'

vi.mock('@dcloudio/uni-app', () => ({ onShow: vi.fn() }))
vi.mock('../../src/api/media', () => ({
  uploadMedia: vi.fn(async () => ({ mediaId: 42, url: '/sample.jpg' })),
}))
vi.mock('../../src/utils/choosePostMedia', () => ({
  choosePostMedia: (_kind: string, _limit: number, done: (items: unknown[]) => void) =>
    done([{ path: 'sample.jpg', name: 'sample.jpg', size: 2048, kind: 'image' }]),
}))

async function prepare(draft: string) {
  vi.clearAllMocks()
  const stub = installUniStub()
  const page = mount(Publish, {
    global: { stubs: { AppHeader: true, StatusPanel: true }, config: { warnHandler: (msg) => {
      if (!msg.includes('Failed to resolve component')) throw new Error(msg)
    } } },
  })
  await page.get('.post-input').setValue(draft)
  await page.get('.media-add').trigger('tap')
  await flushPromises()
  page.get('.suggest-section picker').element.dispatchEvent(new CustomEvent('change', { detail: { value: 4 } }))
  await flushPromises()
  return { page, stub }
}

describe('图文建议失败后只按文字改写', () => {
  it('仅手动重试，保留原稿、风格和图片，不重复上传；下次普通请求仍带图', async () => {
    const draft = '今天下课了'
    const { page, stub } = await prepare(draft)
    stub.respond(req => req.success?.({ statusCode: 200, data: { code: 'OK', data: {
      engineMode: 'FALLBACK_KEYWORD', suggestedText: draft, suggestedTags: ['校园日常'],
    } } }))
    await page.get('.suggest-btn').trigger('tap')
    await flushPromises()
    expect(stub.calls.requests).toHaveLength(1)
    expect(stub.calls.requests[0].data).toMatchObject({ style: 'CHUNIBYO', mediaIds: [42] })
    expect(page.text()).not.toContain('写得不错')
    stub.respond(req => req.success?.({ statusCode: 200, data: { code: 'OK', data: {
      engineMode: 'LLM', suggestedText: '今日课程，通关！', suggestedTags: [],
    } } }))
    await page.get('.suggest-retry__button').trigger('tap')
    await flushPromises()
    expect(stub.calls.requests).toHaveLength(2)
    expect(stub.calls.requests[1].data).toMatchObject({ style: 'CHUNIBYO', text: draft })
    expect(stub.calls.requests[1].data).not.toHaveProperty('mediaIds')
    expect(page.text()).toContain('未参考图片或视频')
    expect(page.text()).toContain('今日课程，通关！')
    expect((page.get('.post-input').element as HTMLTextAreaElement).value).toBe(draft)
    expect(page.findAll('.media-item')).toHaveLength(1)
    await page.get('.suggest-btn').trigger('tap')
    await flushPromises()
    expect(stub.calls.requests[2].data).toMatchObject({ mediaIds: [42] })
    expect(page.text()).not.toContain('未参考图片或视频')
    expect(uploadMedia).toHaveBeenCalledTimes(1)
    page.unmount()
  })

  it.each([
    ['LLM', '下课了', '', true],
    ['FALLBACK_KEYWORD', '下课了', '今日个人模型调用额度已用完', false],
    ['FALLBACK_KEYWORD', '', '暂时不可用', false],
  ] as const)('不误报或提供无效重试 %s %s %s', async (engineMode, draft, fallbackReason, good) => {
    const { page, stub } = await prepare(draft)
    stub.respond(req => req.success?.({ statusCode: 200, data: { code: 'OK', data: {
      engineMode, suggestedText: draft, suggestedTags: ['校园'], fallbackReason,
    } } }))
    await page.get('.suggest-btn').trigger('tap')
    await flushPromises()
    expect(page.find('.suggest-retry__button').exists()).toBe(false)
    expect(page.text().includes('写得不错')).toBe(good)
    page.unmount()
  })
})


describe('发布前的上传拦截提示', () => {
  it('两张图失败后，重试一张仍提示另一张，删除最后一张失败图后解除提示', async () => {
    vi.mocked(uploadMedia).mockRejectedValueOnce(new Error('断网')).mockRejectedValueOnce(new Error('断网'))
    const { page, stub } = await prepare('保留正文')
    await page.get('.media-add').trigger('tap')
    await flushPromises()
    await page.get('.primary-button').trigger('tap')
    expect(page.text()).toContain('有媒体上传失败')
    await page.get('.media-item__mask--failed').trigger('tap')
    await flushPromises()
    expect(page.text()).toContain('有媒体上传失败')
    await page.findAll('.media-item__remove')[1].trigger('tap')
    expect(page.text()).not.toContain('有媒体上传失败')
    expect(page.findAll('.media-item')).toHaveLength(1)
    expect(stub.calls.requests).toHaveLength(0)
    page.unmount()
  })

  it('手动重试后无需再点发布即可清除失效提示，后续上传不主动弹提示', async () => {
    vi.mocked(uploadMedia).mockRejectedValueOnce(new Error('断网'))
    const { page } = await prepare('保留正文')
    await page.get('.primary-button').trigger('tap')
    expect(page.text()).toContain('有媒体上传失败')
    await page.get('.media-item__mask--failed').trigger('tap')
    await flushPromises()
    expect(page.find('.field-error').exists()).toBe(false)
    vi.mocked(uploadMedia).mockRejectedValueOnce(new Error('断网'))
    await page.get('.media-add').trigger('tap')
    await flushPromises()
    expect(page.text()).not.toContain('有媒体上传失败')
    page.unmount()
  })

  it('上传状态变动不清除正文超长的错误', async () => {
    const { page } = await prepare('春'.repeat(10001))
    await page.get('.primary-button').trigger('tap')
    expect(page.text()).toContain('正文最多 10000')
    vi.mocked(uploadMedia).mockRejectedValueOnce(new Error('断网'))
    await page.get('.media-add').trigger('tap')
    await flushPromises()
    await page.get('.media-item__mask--failed').trigger('tap')
    await flushPromises()
    expect(page.text()).toContain('正文最多 10000')
    page.unmount()
  })
})
