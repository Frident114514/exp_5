<template>
  <view class="sub">
    <view class="tabs">
      <view class="tabs__item" :class="{ 'tabs__item--active': type === 'DISH' }" @tap="type = 'DISH'">菜品</view>
      <view class="tabs__item" :class="{ 'tabs__item--active': type === 'TEACHER' }" @tap="type = 'TEACHER'">老师</view>
    </view>

    <view class="form">
      <template v-if="type === 'DISH'">
        <input v-model="campus" class="field" placeholder="校区，如 粤海校区" :maxlength="40" />
        <input v-model="cafeteria" class="field" placeholder="饭堂，如 南区食堂" :maxlength="40" />
        <input v-model="floor" class="field" placeholder="楼层，如 二楼" :maxlength="20" />
        <input v-model="name" class="field" placeholder="菜名" :maxlength="40" />
        <input v-model="location" class="field" placeholder="位置描述（可选）" :maxlength="80" />
      </template>
      <template v-else>
        <input v-model="department" class="field" placeholder="院系/学院" :maxlength="40" />
        <input v-model="name" class="field" placeholder="老师姓名" :maxlength="40" />
      </template>

      <text class="hint">提交后进入审核，管理员通过后公开并参与榜单互动</text>
      <view class="submit" :class="{ 'submit--busy': submitting }" @tap="submit">{{ submitting ? '提交中…' : '提交审核' }}</view>
    </view>

    <view v-if="result" class="result">
      <text class="result__title">已提交</text>
      <text class="result__text">ID {{ result.id }} · 状态 {{ result.status }}，审核通过后可在榜单中看到</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/** 菜品/老师条目提交 · M05（POST /campus-entities） */
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { submitCampusEntity } from '@/api/campus.ts'
import type { SubmitDishRequest, SubmitTeacherRequest } from '@/api/campus.ts'
import { describeError } from '@/api/errors.ts'
import { requireLogin } from '@/utils/navigate.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'

const type = ref<'DISH' | 'TEACHER'>('DISH')
const campus = ref('')
const cafeteria = ref('')
const floor = ref('')
const name = ref('')
const location = ref('')
const department = ref('')
const submitting = ref(false)
const result = ref<{ id: number; status: string } | null>(null)

onLoad((query) => {
  if (query?.type === 'TEACHER') type.value = 'TEACHER'
})

async function submit(): Promise<void> {
  if (submitting.value) return
  if (!requireLogin()) return
  if (!name.value.trim()) {
    toastError('请填写名称')
    return
  }
  let payload: SubmitDishRequest | SubmitTeacherRequest
  if (type.value === 'DISH') {
    if (!campus.value.trim() || !cafeteria.value.trim() || !floor.value.trim()) {
      toastError('校区、饭堂、楼层必填')
      return
    }
    payload = {
      type: 'DISH',
      campus: campus.value.trim(),
      cafeteria: cafeteria.value.trim(),
      floor: floor.value.trim(),
      name: name.value.trim(),
      locationDescription: location.value.trim() || undefined,
    }
  } else {
    if (!department.value.trim()) {
      toastError('请填写院系')
      return
    }
    payload = { type: 'TEACHER', department: department.value.trim(), name: name.value.trim() }
  }

  submitting.value = true
  try {
    const created = await submitCampusEntity(payload)
    result.value = created
    toastSuccess('已提交审核')
  } catch (error) {
    toastError(describeError(error))
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.sub { min-height: 100vh; padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom)); background: var(--page-background); }
.tabs { display: flex; gap: 10rpx; padding: 8rpx; border-radius: 999rpx; background: #fff; }
.tabs__item { flex: 1; padding: 14rpx 0; text-align: center; border-radius: 999rpx; font-size: 26rpx; color: #536e70; }
.tabs__item--active { background: var(--brand-gradient); color: #fff; font-weight: 600; }
.form { margin-top: 22rpx; padding: 26rpx; border-radius: 22rpx; background: #fff; display: flex; flex-direction: column; gap: 16rpx; }
.field { height: 80rpx; padding: 0 22rpx; border-radius: 14rpx; background: #eef5f4; font-size: 26rpx; }
.hint { font-size: 21rpx; color: #536e70; line-height: 1.6; }
.submit { margin-top: 8rpx; padding: 24rpx 0; text-align: center; border-radius: 999rpx; background: var(--brand-gradient); color: #fff; font-size: 28rpx; font-weight: 600; }
.submit--busy { opacity: 0.7; }
.result { margin-top: 22rpx; padding: 24rpx; border-radius: 18rpx; background: var(--primary-soft); }
.result__title { font-size: 26rpx; font-weight: 600; color: var(--primary); }
.result__text { display: block; margin-top: 8rpx; font-size: 22rpx; color: #536e70; line-height: 1.6; }
</style>
