import { describe, expect, it } from 'vitest'
import { chosenMediaFormatError, mediaExtOf } from '@/utils/mediaRules'

describe('媒体选择格式判断', () => {
  it('H5 blob 路径 + JPEG MIME 可以识别，不误报格式不支持', () => {
    const info = { path: 'blob:http://localhost:5173/abc-123', kind: 'image' as const, size: 10, mime: 'image/jpeg' }
    expect(mediaExtOf(info)).toBe('jpg')
    expect(chosenMediaFormatError(info)).toBeNull()
  })

  it('没有扩展名也没有 MIME 时交给后端校验', () => {
    const info = { path: 'wxfile://tmp_abc', kind: 'image' as const, size: 10 }
    expect(mediaExtOf(info)).toBeNull()
    expect(chosenMediaFormatError(info)).toBeNull()
  })

  it('优先使用 MIME，其次使用原始文件名，最后使用路径', () => {
    expect(mediaExtOf({ path: 'blob:x', name: 'photo.PNG', mime: 'image/jpeg' })).toBe('jpg')
    expect(mediaExtOf({ path: 'blob:x', name: 'photo.PNG' })).toBe('png')
    expect(mediaExtOf({ path: 'http://tmp/photo.webp?x=1' })).toBe('webp')
  })

  it('data URL 可以识别类型', () => {
    expect(mediaExtOf({ path: 'data:image/jpeg;base64,AAAA' })).toBe('jpg')
    expect(mediaExtOf({ path: 'data:image/png;base64,AAAA' })).toBe('png')
  })

  it('明确不支持的图片类型给出提示', () => {
    expect(chosenMediaFormatError({ path: 'blob:x', kind: 'image', mime: 'image/heic' })).toBe(
      '图片仅支持 JPG、PNG 或 WebP 格式',
    )
    expect(chosenMediaFormatError({ path: 'blob:x', name: 'photo.gif', kind: 'image' })).toBe(
      '图片仅支持 JPG、PNG 或 WebP 格式',
    )
  })

  it('允许 MP4 和 MOV，并支持无扩展名时的后端兜底', () => {
    expect(chosenMediaFormatError({ path: 'http://tmp/a.mp4', kind: 'video' })).toBeNull()
    expect(chosenMediaFormatError({ path: 'blob:x', kind: 'video', mime: 'video/mp4' })).toBeNull()
    expect(chosenMediaFormatError({ path: 'blob:x', kind: 'video', mime: 'video/quicktime' })).toBeNull()
    expect(chosenMediaFormatError({ path: 'wxfile://tmp_a.MOV', kind: 'video' })).toBeNull()
    expect(chosenMediaFormatError({ path: 'wxfile://tmp_a', kind: 'video' })).toBeNull()
    expect(chosenMediaFormatError({ path: 'blob:x', kind: 'video', mime: 'video/x-msvideo' })).toBe(
      '视频仅支持 MP4 或 MOV 格式',
    )
  })
})
