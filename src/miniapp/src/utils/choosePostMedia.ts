import type { ChosenMediaInfo, ChosenMediaKind } from './mediaRules'

export interface ChoosePostMediaOptions {
  /** 仅在用户明确开启时尝试轻度视频压缩。压缩失败或未变小时保留原片。 */
  compressVideo?: boolean
}

// Use a conservative first-transfer estimate on the observed slow Funnel route.
let bytesPerMs = 1024 * 1024 / 1000
// #ifdef H5
if (typeof location !== 'undefined' && location.hostname === 'iz6zu9k0toofjez.tail68f89b.ts.net') {
  bytesPerMs = 256 * 1024 / 1000
}
// #endif
export function recordUploadRate(bytes: number, ms: number): void {
  if (ms >= 200 && bytes >= 256 * 1024) bytesPerMs = Math.max(16, bytes / ms)
}

export function savesTime(before: number, after: number, elapsed: number): boolean {
  return after > 0 && after <= before * 0.9 && (before - after) / bytesPerMs > elapsed + 300
}

export async function compressChosenVideo(chosen: ChosenMediaInfo, enabled: boolean): Promise<ChosenMediaInfo> {
  if (!enabled || chosen.kind !== 'video' || chosen.size < 4 * 1024 * 1024 || chosen.size > 50 * 1024 * 1024) return chosen
  const start = Date.now()
  const budget = Math.min(15000, Math.floor(chosen.size * 0.2 / bytesPerMs))
  if (budget < 600) return chosen
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    // #ifdef H5
    if (chosen.path.startsWith('blob:')) {
      if (typeof VideoEncoder === 'undefined' || typeof VideoDecoder === 'undefined') return chosen
      const result = await Promise.race([
        (async () => {
          const { lightVideo } = await import('./lightVideo')
          if (Date.now() >= start + budget) return null
          return lightVideo(await (await fetch(chosen.path)).blob(), start + budget)
        })(),
        new Promise<null>(resolve => { timer = setTimeout(() => resolve(null), budget) }),
      ])
      if (!result || !savesTime(chosen.size, result.size, Date.now() - start)) return chosen
      return { ...chosen, path: URL.createObjectURL(result), size: result.size, name: 'video.mp4', mime: 'video/mp4' }
    }
    // #endif
    // #ifdef MP-WEIXIN
    if (typeof uni.compressVideo !== 'function') return chosen
    return await new Promise<ChosenMediaInfo>((resolve) => {
      timer = setTimeout(() => resolve(chosen), budget)
      uni.compressVideo({
        src: chosen.path, quality: 'high', resolution: 0.9,
        success: ({ tempFilePath }) => {
          if (!tempFilePath) return resolve(chosen)
          // Platform versions disagree on the units of compressVideo.size.
          uni.getFileSystemManager().stat({
            path: tempFilePath,
            success: ({ stats }) => {
              const size = Array.isArray(stats) ? 0 : stats.size
              resolve(savesTime(chosen.size, size, Date.now() - start)
                ? { ...chosen, path: tempFilePath, size, name: 'video.mp4', mime: 'video/mp4' }
                : chosen)
            },
            fail: () => resolve(chosen),
          })
        },
        fail: () => resolve(chosen),
      })
    })
    // #endif
    return chosen
  } catch {
    return chosen
  } finally {
    clearTimeout(timer)
  }
}

export function choosePostMedia(
  kind: ChosenMediaKind,
  remainingImages: number,
  onChosen: (files: ChosenMediaInfo[]) => void,
  options: ChoosePostMediaOptions = {},
): void {
  if (kind === 'video') {
    uni.chooseVideo({
      compressed: false,
      sourceType: ['album', 'camera'],
      // #ifdef H5
      extension: ['mp4', 'mov'],
      // #endif
      success: (res) => {
        // H5 includes the original File, while WeChat provides a temporary path.
        const video = res as typeof res & { name?: string; tempFile?: { name?: string; type?: string } }
        const chosen: ChosenMediaInfo = {
          path: video.tempFilePath,
          kind,
          size: video.size,
          name: video.tempFile?.name ?? video.name,
          mime: video.tempFile?.type,
        }
        if (!options.compressVideo) return onChosen([chosen])
        uni.showLoading({ title: '评估轻压缩…', mask: true })
        void compressChosenVideo(chosen, true).then((result) => {
          uni.hideLoading()
          const title = result === chosen ? '已保留原片' : '已轻压缩，减少 ' + Math.round(100 * (1 - result.size / chosen.size)) + '% 体积'
          uni.showToast({ title, icon: 'none' })
          onChosen([result])
        })
      },
    })
    return
  }

  uni.chooseImage({
    count: remainingImages,
    sizeType: ['original', 'compressed'],
    sourceType: ['album', 'camera'],
    success: (res) => {
      const files = Array.isArray(res.tempFiles) ? res.tempFiles : [res.tempFiles]
      onChosen(files.filter(Boolean).map((file) => {
        const image = file as { path?: string; size?: number; name?: string; type?: string }
        return {
          path: image.path ?? '',
          kind,
          size: image.size ?? 0,
          name: image.name,
          mime: image.type,
        }
      }))
    },
  })
}
