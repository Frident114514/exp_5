import type { ChosenMediaInfo, ChosenMediaKind } from './mediaRules'

export interface ChoosePostMediaOptions {
  /** 仅在用户明确开启时尝试轻度视频压缩。压缩失败或未变小时保留原片。 */
  compressVideo?: boolean
}

export function compressChosenVideo(
  chosen: ChosenMediaInfo,
  enabled: boolean,
): Promise<ChosenMediaInfo> {
  if (!enabled || chosen.kind !== 'video' || typeof uni.compressVideo !== 'function') {
    return Promise.resolve(chosen)
  }
  return new Promise<ChosenMediaInfo>((resolve) => {
    try {
      uni.compressVideo({
        src: chosen.path,
        quality: 'high',
        // 90% resolution preserves detail while making a measurable size reduction more likely.
        resolution: 0.9,
        success: (result) => {
          const compressedPath = result.tempFilePath
          const compressedSize = Number(result.size) * 1024
          if (
            typeof compressedPath === 'string' &&
            compressedPath.length > 0 &&
            Number.isFinite(compressedSize) &&
            compressedSize > 0 &&
            compressedSize < chosen.size
          ) {
            resolve({ ...chosen, path: compressedPath, size: compressedSize })
            return
          }
          resolve(chosen)
        },
        fail: () => resolve(chosen),
      })
    } catch {
      resolve(chosen)
    }
  })
}

export function choosePostMedia(
  kind: ChosenMediaKind,
  remainingImages: number,
  onChosen: (files: ChosenMediaInfo[]) => void,
  options: ChoosePostMediaOptions = {},
): void {
  if (kind === 'video') {
    uni.chooseVideo({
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
        void compressChosenVideo(chosen, options.compressVideo === true).then((result) => onChosen([result]))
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
