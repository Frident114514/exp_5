<script setup lang="ts">
import { ElDialog } from 'element-plus'
import { onBeforeUnmount, onMounted, ref, shallowRef, useTemplateRef } from 'vue'

import { api } from '../../../app/services'
import { getErrorMessage } from '../../../common/data/http'
import type { AppointmentDetails, PostRow } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import {
  appointmentSummary,
  businessStatusLabel,
  postMediaUrl,
  VISIBILITY_LABELS,
} from '../logic/postDisplay'

const props = defineProps<{ post: PostRow; demo: boolean }>()
const emit = defineEmits<{ close: [] }>()
const failedIds = ref<number[]>([])
const mediaContainer = useTemplateRef('mediaContainer')
const booking = shallowRef<AppointmentDetails | null>(null)
const bookingError = ref('')
const bookingLoading = ref(false)
let bookingRequest: InstanceType<typeof globalThis.AbortController> | undefined

/** 行为：打开预约预览时读取当前人数和库存。实现：只查这一条，关闭弹窗即取消请求。 */
async function loadBooking(): Promise<void> {
  if (!props.post.appointment) return
  bookingRequest?.abort()
  const request = new globalThis.AbortController()
  bookingRequest = request
  bookingError.value = ''
  bookingLoading.value = true
  try {
    const details = await api.getAppointmentDetails(props.post.id, request.signal)
    if (!request.signal.aborted) booking.value = details
  } catch (failure) {
    if (!request.signal.aborted) bookingError.value = getErrorMessage(failure)
  } finally {
    if (bookingRequest === request) bookingLoading.value = false
  }
}
onMounted(() => void loadBooking())
onBeforeUnmount(() => bookingRequest?.abort())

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
      <div v-if="post.visibilityStatus || businessStatusLabel(post)" class="tag-list">
        <el-tag v-if="post.visibilityStatus" type="info">{{
          VISIBILITY_LABELS[post.visibilityStatus]
        }}</el-tag>
        <el-tag v-if="businessStatusLabel(post)">{{ businessStatusLabel(post) }}</el-tag>
      </div>
      <p v-if="post.appointment" class="preview-note">
        {{ appointmentSummary(post.appointment, post.kind) }}（北京时间）
      </p>
      <section
        v-if="post.appointment"
        class="booking-details"
        aria-label="预约详情"
        :aria-busy="bookingLoading"
      >
        <h3>预约详情</h3>
        <p v-if="bookingLoading">正在读取预约详情…</p>
        <div v-else-if="bookingError" role="alert">
          <el-alert :title="bookingError" type="error" :closable="false" />
          <el-button @click="loadBooking">重试预约详情</el-button>
        </div>
        <template v-else-if="booking">
          <p v-if="post.kind === 'HELP_WANTED'">
            待审核 {{ booking.pendingCount }} 人 · 已通过 {{ booking.approvedCount }} 人 · 剩余名额
            {{ booking.remainingCount }}
          </p>
          <p>物品库存 {{ booking.itemInventory }} · 条件版本 {{ booking.conditionVersion }}</p>
          <p v-if="post.kind === 'HELP_WANTED'" class="preview-note">
            {{ booking.slotPolicyNotice }}
          </p>
        </template>
      </section>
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
            v-if="!postMediaUrl(item) || failedIds.includes(item.id)"
            class="media-fallback"
            role="status"
          >
            {{ item.type === 'IMAGE' ? '图片' : '视频' }}暂时无法加载，请关闭预览后刷新列表重试。
          </div>
          <img
            v-else-if="item.type === 'IMAGE'"
            :src="postMediaUrl(item)"
            :alt="`动态图片 ${index + 1}`"
            decoding="async"
            @error="failedIds.push(item.id)"
          />
          <video
            v-else
            :src="postMediaUrl(item)"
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
.booking-details {
  display: grid;
  gap: 8px;
  padding: 12px;
  background: var(--el-fill-color-light);
  border-radius: 8px;
}
.booking-details h3 {
  margin: 0;
  font-size: 14px;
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
