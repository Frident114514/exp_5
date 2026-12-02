<script setup lang="ts">
import { ElDialog } from 'element-plus'
import { onBeforeUnmount, ref, useTemplateRef } from 'vue'

import type { PostRow } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'

defineProps<{ post: PostRow; demo: boolean }>()
const emit = defineEmits<{ close: [] }>()
const failedIds = ref<number[]>([])
const mediaContainer = useTemplateRef('mediaContainer')

/*
行为：限制预览请求只读取当前媒体的同源内容。
实现：校验列表 URL 与媒体 ID 一致，拒绝外部地址、额外参数和路径变体。
*/
function mediaUrl(item: PostRow['media'][number]): string | undefined {
  const path = `/api/v1/media/${item.id}/content`
  return item.url === path ? path : undefined
}

/*
行为：关闭预览时中断视频播放与下载。
实现：移除原生媒体地址并重新加载空资源，让浏览器释放原请求。
*/
function releaseVideo(): void {
  for (const player of mediaContainer.value?.querySelectorAll('video') ?? []) {
    player.pause()
    player.removeAttribute('src')
    player.load()
  }
}

onBeforeUnmount(releaseVideo)
</script>

<template>
  <el-dialog
    :model-value="true"
    title="动态预览"
    width="min(720px, calc(100vw - 36px))"
    top="5vh"
    @update:model-value="!$event && emit('close')"
  >
    <article class="post-preview">
      <header>
        <strong>{{ post.author.nickname }}</strong>
        <span>动态 #{{ post.id }} · {{ formatTime(post.createdAt) }}（北京时间）</span>
      </header>
      <p v-if="post.text" class="preview-text">{{ post.text }}</p>
      <div v-if="post.tags.length" class="tag-list">
        <el-tag v-for="tag in post.tags" :key="tag" type="info" effect="plain" size="small">{{
          tag
        }}</el-tag>
      </div>
      <p v-if="demo && post.media.length" class="preview-note">
        样例只提供正文预览，连接真实后台后可查看图片和视频。
      </p>
      <div
        v-else-if="post.media.length"
        ref="mediaContainer"
        class="preview-media"
        aria-label="动态媒体"
      >
        <template v-for="(item, index) in post.media" :key="item.id">
          <div
            v-if="!mediaUrl(item) || failedIds.includes(item.id)"
            class="media-fallback"
            role="status"
          >
            {{ item.type === 'IMAGE' ? '图片' : '视频' }}暂时无法加载，请关闭预览后刷新列表重试。
          </div>
          <img
            v-else-if="item.type === 'IMAGE'"
            :src="mediaUrl(item)"
            :alt="`动态图片 ${index + 1}`"
            decoding="async"
            @error="failedIds.push(item.id)"
          />
          <video
            v-else
            :src="mediaUrl(item)"
            controls
            playsinline
            preload="metadata"
            aria-label="动态视频"
            @error="failedIds.push(item.id)"
          />
        </template>
      </div>
    </article>
    <template #footer>
      <el-button @click="emit('close')">关闭预览</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.post-preview {
  display: grid;
  gap: 14px;
  max-height: 68vh;
  overflow-y: auto;
  overflow-wrap: anywhere;
  padding: 0 4px;
}
.post-preview header {
  display: grid;
  gap: 4px;
}
.post-preview header span,
.preview-note {
  color: var(--el-text-color-secondary);
}
.preview-text {
  margin: 0;
  white-space: pre-wrap;
  line-height: 1.7;
}
.preview-media {
  display: grid;
  gap: 10px;
  justify-items: center;
}
.preview-media img,
.preview-media video {
  display: block;
  max-width: 100%;
  max-height: 50vh;
  border-radius: 8px;
  object-fit: contain;
}
.preview-media video {
  width: 100%;
  background: #101614;
}
.media-fallback {
  width: 100%;
  padding: 12px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
}
</style>
