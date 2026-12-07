import { buildApiUrl } from '../config/env.ts'
import { authStore } from '../stores/auth.ts'
import {
  createMediaUploaderCore,
  type MediaUploadTransport,
} from './mediaUploadCore.ts'

export type {
  MediaUploader,
  MediaUploadResponse,
  MediaUploadTask,
  UploadMediaOptions,
  UploadProgressEvent,
} from './mediaUploadCore.ts'

const uniUploadTransport: MediaUploadTransport = {
  upload(options) {
    const task = uni.uploadFile({
      url: options.url,
      filePath: options.filePath,
      name: 'file',
      header: options.header,
      success: (response) => options.onSuccess({ statusCode: response.statusCode, data: response.data }),
      fail: (error) => options.onFailure(error),
    })
    task.onProgressUpdate?.((event) => options.onProgress(event.progress))
    return task
  },
}

export const mediaUploader = createMediaUploaderCore(uniUploadTransport, {
  getUrl: () => buildApiUrl('/media'),
  getToken: () => authStore.token,
  onUnauthorized: () => authStore.clear(),
})