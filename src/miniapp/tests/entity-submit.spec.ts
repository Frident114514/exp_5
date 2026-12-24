// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import EntitySubmit from '../src/pages/entity-submit/index.vue'

const mocks = vi.hoisted(() => ({
  create: vi.fn(), submit: vi.fn(), confirm: vi.fn(), upload: vi.fn(), preview: vi.fn(),
}))
vi.mock('@dcloudio/uni-app', () => ({ onLoad: vi.fn() }))
vi.mock('../src/api/runtime', () => ({ getPostApi: () => ({ create: mocks.create }) }))
vi.mock('../src/api/media', () => ({ uploadMedia: mocks.upload }))
vi.mock('../src/api/campus', () => ({ submitCampusEntity: mocks.submit }))
vi.mock('../src/utils/navigate', () => ({ requireLogin: () => true }))
vi.mock('../src/utils/feedback', () => ({ confirmAction: mocks.confirm, toastError: vi.fn(), toastSuccess: vi.fn() }))

beforeEach(() => {
  vi.resetAllMocks()
  vi.stubGlobal('uni', {
    chooseImage: ({ success }: { success: (data: unknown) => void }) =>
      success({ tempFilePaths: ['blob:local'], tempFiles: [{ name: 'dish.jpg' }] }),
    previewImage: mocks.preview,
  })
  mocks.upload.mockResolvedValue({ mediaId: 42, type: 'IMAGE', url: '/api/v1/media/42/content' })
  mocks.confirm.mockResolvedValue(true)
  mocks.create.mockResolvedValue({ id: 75 })
  mocks.submit.mockResolvedValue({ id: 12, status: 'PENDING' })
})
afterEach(() => { vi.unstubAllGlobals() })

async function dish() {
  const wrapper = mount(EntitySubmit)
  const fields = wrapper.findAll('input')
  for (const [i, value] of ['粤海', '南区', '二楼', '番茄面'].entries()) await fields[i].setValue(value)
  await wrapper.get('.image-picker').trigger('tap')
  await flushPromises()
  return wrapper
}

describe('菜品图片提审', () => {
  it('本地预览，移除后不能提审', async () => {
    const wrapper = await dish()
    await wrapper.get('.image-preview__photo').trigger('tap')
    expect(mocks.preview).toHaveBeenCalledWith({ urls: ['blob:local'], current: 'blob:local' })
    await wrapper.get('.image-preview__remove').trigger('tap')
    await wrapper.get('.submit').trigger('tap')
    expect(mocks.create).not.toHaveBeenCalled()
    expect(mocks.submit).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('独立提审不发帖，失败重试保留原图', async () => {
    const wrapper = await dish()
    mocks.submit.mockRejectedValueOnce(new Error('网络错误'))
    await wrapper.get('.submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.image-preview').exists()).toBe(true)
    await wrapper.get('.submit').trigger('tap')
    await flushPromises()
    expect(mocks.confirm).not.toHaveBeenCalled()
    expect(mocks.create).not.toHaveBeenCalled()
    expect(mocks.upload).toHaveBeenCalledOnce()
    expect(mocks.submit).toHaveBeenCalledTimes(2)
    expect(mocks.submit).toHaveBeenCalledWith(expect.objectContaining({
      imageUrl: '/api/v1/media/42/content', locationDescription: '粤海 · 南区 · 二楼',
    }))
    expect(wrapper.find('.image-preview').exists()).toBe(false)
    wrapper.unmount()
  })
  it('老师提审无需图片和动态', async () => {
    const wrapper = mount(EntitySubmit)
    await wrapper.findAll('.tabs__item')[1].trigger('tap')
    await wrapper.findAll('input')[0].setValue('学院')
    await wrapper.findAll('input')[1].setValue('李老师')
    await wrapper.get('.submit').trigger('tap')
    await flushPromises()
    expect(mocks.submit).toHaveBeenCalledWith({ type: 'TEACHER', department: '学院', name: '李老师' })
    expect(mocks.create).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
