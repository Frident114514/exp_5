<template>
  <view class="sub">
    <view v-if="!fixedType" class="tabs">
      <view class="tabs__item" :class="{ 'tabs__item--active': type === 'DISH' }" @tap="switchType('DISH')">菜品</view>
      <view class="tabs__item" :class="{ 'tabs__item--active': type === 'TEACHER' }" @tap="switchType('TEACHER')">老师</view>
    </view>

    <view class="form">
      <template v-if="type === 'DISH'">
        <input v-model="campus" class="field" placeholder="校区，如 粤海校区" :maxlength="40" />
        <input v-model="cafeteria" class="field" placeholder="饭堂，如 南区食堂" :maxlength="40" />
        <input v-model="floor" class="field" placeholder="楼层，如 二楼" :maxlength="20" />
        <input v-model="dishName" class="field" placeholder="菜名" :maxlength="40" :disabled="submitting" />
        <view class="image-field">
          <view v-if="photo" class="image-preview">
            <image class="image-preview__photo" :src="photo.preview" mode="aspectFill" @tap="previewDishImage" />
            <view class="image-preview__remove" @tap="removeDishImage">移除</view>
          </view>
          <view v-else class="image-picker" :class="{ 'image-picker--busy': imageUploading }" @tap="chooseDishImage">
            <text>{{ imageUploading ? '图片上传中…' : '＋ 上传菜品图片' }}</text>
          </view>
          <text class="image-hint">支持 JPG、PNG、WebP。图片仅用于菜品，审核通过后公开。</text>
        </view>
        <input v-model="location" class="field" placeholder="位置描述（默认使用校区、饭堂和楼层）" :maxlength="80" />
      </template>
      <template v-else>
        <input v-model="department" class="field" placeholder="院系/学院" :maxlength="40" />
        <input v-model="name" class="field" placeholder="老师姓名" :maxlength="40" />
      </template>

      <text class="hint">提交后进入审核，管理员通过后公开并参与榜单互动</text>
      <view class="submit" :class="{ 'submit--busy': submitting || imageUploading }" @tap="submit">{{ submitting ? '提交中…' : imageUploading ? '上传中…' : '提交审核' }}</view>
    </view>

    <view v-if="result" class="result">
      <text class="result__title">已提交</text>
      <text class="result__text">ID {{ result.id }} · 状态 {{ result.status }}，审核通过后可查看，满 5 人当月评分后入榜</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/** 菜品/老师条目提交 · M05（POST /campus-entities） */
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { submitCampusEntity } from '@/api/campus.ts'
import { uploadMedia } from '@/api/media.ts'
import type { SubmitDishRequest, SubmitTeacherRequest } from '@/api/campus.ts'
import { describeError } from '@/api/errors.ts'
import { requireLogin } from '@/utils/navigate.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'

const type = ref<'DISH' | 'TEACHER'>('DISH')
const fixedType = ref<'DISH' | 'TEACHER' | null>(null)
const campus = ref('')
const cafeteria = ref('')
const floor = ref('')
const name = ref('')
const location = ref('')
const dishName = ref('')
const photo = ref<{ preview: string; url: string } | null>(null)
const imageUploading = ref(false)
const department = ref('')
const submitting = ref(false)
const result = ref<{ id: number; status: string } | null>(null)

onLoad((query) => {
  if (query?.type === 'TEACHER') {
    type.value = 'TEACHER'
    fixedType.value = 'TEACHER'
  } else if (query?.type === 'DISH') {
    type.value = 'DISH'
    fixedType.value = 'DISH'
  }
})

function switchType(next: 'TEACHER' | 'DISH'): void {
  if (submitting.value || imageUploading.value || type.value === next) return
  type.value = next
  result.value = null
}

async function submit(): Promise<void> {
  if (submitting.value || imageUploading.value) return
  if (!requireLogin()) return
  if (!(type.value === 'DISH' ? dishName.value : name.value).trim()) {
    toastError('请填写名称')
    return
  }
  let payload: SubmitDishRequest | SubmitTeacherRequest
  if (type.value === 'DISH') {
    if (!campus.value.trim() || !cafeteria.value.trim() || !floor.value.trim()) {
      toastError('校区、饭堂、楼层必填')
      return
    }
    if (!photo.value) {
      toastError('请先上传菜品图片')
      return
    }
    payload = {
      type: 'DISH',
      campus: campus.value.trim(),
      cafeteria: cafeteria.value.trim(),
      floor: floor.value.trim(),
      name: dishName.value.trim(),
      imageUrl: photo.value.url,
      locationDescription: location.value.trim() || [campus.value.trim(), cafeteria.value.trim(), floor.value.trim()].join(' · '),
    }
  } else {
    if (!department.value.trim()) {
      toastError('请填写院系')
      return
    }
    payload = { type: 'TEACHER', department: department.value.trim(), name: name.value.trim() }
  }

  submitting.value = true
  result.value = null
  try {
    const created = await submitCampusEntity(payload)
    result.value = created
    if (payload.type === 'DISH') {
      photo.value = null
      dishName.value = ''
      location.value = ''
    }
    toastSuccess('已提交审核')
  } catch (error) {
    toastError(describeError(error))
  } finally {
    submitting.value = false
  }
}

function chooseDishImage(): void {
  if (imageUploading.value || submitting.value || photo.value || !requireLogin()) return
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed', 'original'],
    sourceType: ['album', 'camera'],
    success: async (result) => {
      const paths = result.tempFilePaths
      const filePath = typeof paths === 'string' ? paths : paths?.[0]
      if (!filePath || type.value !== 'DISH' || submitting.value || imageUploading.value || photo.value) return
      const file = (Array.isArray(result.tempFiles) ? result.tempFiles[0] : result.tempFiles) as { name?: string } | undefined
      imageUploading.value = true
      try {
        const uploaded = await uploadMedia(filePath, undefined, file?.name)
        if (uploaded.type !== 'IMAGE' || !uploaded.url || !uploaded.mediaId) {
          toastError('请选择图片文件')
          return
        }
        photo.value = { preview: filePath, url: uploaded.url }
        toastSuccess('图片已上传')
      } catch (error) {
        toastError(describeError(error))
      } finally {
        imageUploading.value = false
      }
    },
  })
}

function removeDishImage(): void {
  if (submitting.value) return
  photo.value = null
}

function previewDishImage(): void {
  if (!photo.value) return
  const path = photo.value.preview
  uni.previewImage({ urls: [path], current: path })
}
</script>

<style scoped>
.sub { min-height: 100vh; padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom)); background: var(--page-background); }
.tabs { display: flex; gap: 10rpx; padding: 8rpx; border-radius: 999rpx; background: #fff; }
.tabs__item { flex: 1; padding: 14rpx 0; text-align: center; border-radius: 999rpx; font-size: 26rpx; color: #536e70; }
.tabs__item--active { background: var(--brand-gradient); color: #fff; font-weight: 600; }
.form { margin-top: 22rpx; padding: 26rpx; border-radius: 22rpx; background: #fff; display: flex; flex-direction: column; gap: 16rpx; }
.field { height: 80rpx; padding: 0 22rpx; border-radius: 14rpx; background: #eef5f4; font-size: 26rpx; }
.image-field { display: flex; flex-direction: column; gap: 10rpx; }
.image-picker { height: 190rpx; display: flex; align-items: center; justify-content: center; border: 2rpx dashed #9ab8b5; border-radius: 14rpx; background: #f5f9f8; color: #397a73; font-size: 26rpx; }
.image-picker--busy { opacity: 0.65; }
.image-preview { position: relative; width: 100%; height: 300rpx; overflow: hidden; border-radius: 14rpx; }
.image-preview__photo { width: 100%; height: 100%; }
.image-preview__remove { position: absolute; top: 12rpx; right: 12rpx; padding: 8rpx 18rpx; border-radius: 999rpx; background: rgb(0 0 0 / 55%); color: #fff; font-size: 22rpx; }
.image-hint { font-size: 20rpx; color: #718987; }
.hint { font-size: 21rpx; color: #536e70; line-height: 1.6; }
.submit { margin-top: 8rpx; padding: 24rpx 0; text-align: center; border-radius: 999rpx; background: var(--brand-gradient); color: #fff; font-size: 28rpx; font-weight: 600; }
.submit--busy { opacity: 0.7; }
.result { margin-top: 22rpx; padding: 24rpx; border-radius: 18rpx; background: var(--primary-soft); }
.result__title { font-size: 26rpx; font-weight: 600; color: var(--primary); }
.result__text { display: block; margin-top: 8rpx; font-size: 22rpx; color: #536e70; line-height: 1.6; }
</style>
