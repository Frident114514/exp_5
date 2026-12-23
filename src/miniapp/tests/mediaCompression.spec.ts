import { afterEach, describe, expect, it, vi } from 'vitest'
import { compressChosenVideo, savesTime } from '@/utils/choosePostMedia'

const original = {
  path: 'wxfile://video.mp4',
  kind: 'video' as const,
  size: 10_000_000,
  name: 'video.mp4',
  mime: 'video/mp4',
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('视频轻度压缩选择', () => {
  it('用户关闭时保留原片', async () => {
    const result = await compressChosenVideo(original, false)
    expect(result).toEqual(original)
  })

  it('仅压缩后确实更小才替换原片', async () => {
    vi.stubGlobal('uni', {
      getFileSystemManager: () => ({ stat: (o: { success: (r: unknown) => void }) => o.success({ stats: { size: 8_000_000 } }) }),
      compressVideo: (options: { success: (result: { tempFilePath: string; size: string }) => void }) => {
        options.success({ tempFilePath: 'wxfile://compressed.mp4', size: '500' })
      },
    })
    await expect(compressChosenVideo(original, true)).resolves.toMatchObject({
      path: 'wxfile://compressed.mp4',
      size: 8_000_000,
    })
  })

  it('编码抵消节省时间或体积仅少 5% 时保留原片', () => {
    expect(savesTime(original.size, 8_000_000, 2300)).toBe(false)
    expect(savesTime(original.size, 9_500_000, 20)).toBe(false)
  })

  it('压缩失败时回退原片', async () => {
    vi.stubGlobal('uni', {
      compressVideo: (options: { fail: () => void }) => options.fail(),
    })
    await expect(compressChosenVideo(original, true)).resolves.toEqual(original)
  })
})
