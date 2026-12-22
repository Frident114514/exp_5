import type { ChosenMediaInfo, ChosenMediaKind } from './mediaRules'

export function choosePostMedia(
  kind: ChosenMediaKind,
  remainingImages: number,
  onChosen: (files: ChosenMediaInfo[]) => void,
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
        onChosen([{
          path: video.tempFilePath,
          kind,
          size: video.size,
          name: video.tempFile?.name ?? video.name,
          mime: video.tempFile?.type,
        }])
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
