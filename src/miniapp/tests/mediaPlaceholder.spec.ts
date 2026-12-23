// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import type { MediaItem } from '../src/api/types'
import MediaPlaceholder from '../src/components/MediaPlaceholder.vue'

const image: MediaItem = { id: 1, type: 'IMAGE', url: '/1.jpg', previewUrl: '/small.jpg' }
const video: MediaItem = { id: 2, type: 'VIDEO', url: '/2.mp4', previewUrl: '/cover.jpg' }

function render(media: MediaItem[], variant: 'card' | 'detail') {
  return mount(MediaPlaceholder, { props: { media, variant } })
}

function measure(element: Element, width: number, height: number) {
  const event = element.tagName === 'VIDEO' ? 'loadedmetadata' : 'load'
  element.dispatchEvent(new CustomEvent(event, { detail: { width, height } }))
  return nextTick()
}

afterEach(() => { vi.unstubAllGlobals() })

describe('动态媒体自适应高度', () => {
  it.each([[1600, 900, 56.25], [900, 1600, 1600 / 9], [640, 640, 100], [640, 2560, 400]])(
    '列表按 %i × %i 缩略图比例撑开',
    async (width, height, percent) => {
      const card = render([image, video], 'card')
      const cover = card.get('.card-media__image')
      expect(cover.attributes('src')).toContain('/small.jpg')
      await measure(cover.element, width, height)
      expect(parseFloat((card.get('.card-media').element as HTMLElement).style.paddingTop)).toBeCloseTo(percent)
      expect(card.get('.card-media__count').text()).toBe('2张')
    },
  )

  it('缺失或重复的视频封面不能退回原片', () => {
    for (const previewUrl of [null, video.url]) {
      const card = render([{ ...video, previewUrl }], 'card')
      expect(card.html()).not.toContain(video.url)
      expect(card.text()).toContain('暂无预览')
    }
  })

  it('混合媒体分别定高，预览只含可用图片并定位到当前原图', async () => {
    const previewImage = vi.fn()
    vi.stubGlobal('uni', { previewImage })
    const detail = render([image, video, { ...image, id: 3, url: '/3.jpg' }], 'detail')
    const tiles = detail.findAll('.media__tile')
    const player = detail.get('video')
    expect(player.attributes('poster')).toContain('/cover.jpg')
    expect(player.attributes('object-fit')).toBe('contain')
    await measure(player.element, 900, 1600)
    await measure(tiles[0].get('.media__image').element, 100, 400)
    expect((tiles[0].element as HTMLElement).style.paddingTop).toBe('400%')
    expect(parseFloat((tiles[1].element as HTMLElement).style.paddingTop)).toBeCloseTo(1600 / 9)
    await tiles[2].get('.media__image').trigger('tap')
    const { urls, current } = previewImage.mock.calls[0][0]
    expect(urls).toEqual([expect.stringContaining('/1.jpg'), expect.stringContaining('/3.jpg')])
    expect(current).toBe(urls[1])
    await player.trigger('error')
    await tiles[0].get('.media__image').trigger('error')
    expect(detail.findAll('.media__fallback')).toHaveLength(2)
    await tiles[2].get('.media__image').trigger('tap')
    expect(previewImage.mock.calls[1][0].urls).toEqual([current])
  })
})
