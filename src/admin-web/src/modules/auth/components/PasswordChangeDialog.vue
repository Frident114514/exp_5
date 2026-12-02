<script setup lang="ts">
import { ElDialog } from 'element-plus'
import { onScopeDispose, reactive, ref, shallowRef, watch } from 'vue'

import { auth } from '../../../app/services'
import { ApiError } from '../../../common/data/http'
import { validatePasswordChange } from '../logic/password'

const emit = defineEmits<{ close: [] }>()
const fields = reactive({ oldPassword: '', newPassword: '', confirmation: '' })
const validation = shallowRef<ReturnType<typeof validatePasswordChange>>(null)
const feedback = ref('')
const submitting = ref(false)
let controller: InstanceType<typeof globalThis.AbortController> | null = null

/*
行为：丢弃这一次密码表单。
实现：取消等待、清空输入与反馈，离开页面后不会显示旧请求结果。
*/
function resetForm(): void {
  controller?.abort()
  controller = null
  fields.oldPassword = ''
  fields.newPassword = ''
  fields.confirmation = ''
  validation.value = null
  feedback.value = ''
  submitting.value = false
}

/*
行为：取消密码修改。
实现：提交期间保持对话框，其他时候立即清除输入并关闭。
*/
function closeDialog(): void {
  if (submitting.value) return
  resetForm()
  emit('close')
}

/*
行为：校验并提交一次密码修改。
实现：确认字段只在本地使用；明确失败留在表单，其他退出交由会话逻辑。
*/
async function submitChange(): Promise<void> {
  if (submitting.value) return
  feedback.value = ''
  validation.value = validatePasswordChange(
    fields.oldPassword,
    fields.newPassword,
    fields.confirmation,
  )
  if (validation.value) return
  const request = new globalThis.AbortController()
  controller = request
  submitting.value = true
  try {
    await auth.changePassword(fields.oldPassword, fields.newPassword, request.signal)
  } catch (failure) {
    if (request.signal.aborted) return
    feedback.value =
      failure instanceof ApiError && (failure.status === 429 || failure.status === 503)
        ? '服务繁忙，请稍后重试。'
        : '密码未修改，请检查密码要求后重试。'
  } finally {
    if (controller === request) {
      submitting.value = false
      controller = null
    }
  }
}

watch(
  auth.version,
  () => {
    resetForm()
    emit('close')
  },
  { flush: 'sync' },
)
onScopeDispose(resetForm)
</script>

<template>
  <el-dialog
    :model-value="true"
    title="修改密码"
    width="min(440px, calc(100vw - 36px))"
    :show-close="!submitting"
    :close-on-press-escape="!submitting"
    :close-on-click-modal="false"
    @update:model-value="!$event && closeDialog()"
  >
    <p class="password-hint">修改后需要用新密码重新登录。密码至少 8 个字符，最多 72 字节。</p>
    <el-alert v-if="feedback" :title="feedback" type="error" :closable="false" show-icon />
    <el-form
      label-position="top"
      :disabled="submitting"
      class="password-form"
      @submit.prevent="submitChange"
    >
      <el-form-item
        label="原密码"
        :error="validation?.field === 'oldPassword' ? validation.message : ''"
      >
        <el-input
          v-model="fields.oldPassword"
          name="oldPassword"
          type="password"
          autocomplete="current-password"
        />
      </el-form-item>
      <el-form-item
        label="新密码"
        :error="validation?.field === 'newPassword' ? validation.message : ''"
      >
        <el-input
          v-model="fields.newPassword"
          name="newPassword"
          type="password"
          autocomplete="new-password"
        />
      </el-form-item>
      <el-form-item
        label="确认新密码"
        :error="validation?.field === 'confirmation' ? validation.message : ''"
      >
        <el-input
          v-model="fields.confirmation"
          name="confirmation"
          type="password"
          autocomplete="new-password"
        />
      </el-form-item>
      <div class="password-actions">
        <el-button :disabled="submitting" @click="closeDialog">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="submitting" :disabled="submitting">
          确认修改
        </el-button>
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.password-hint {
  color: var(--el-text-color-secondary);
  margin: 0 0 16px;
}
.password-form {
  margin-top: 16px;
}
.password-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 24px;
}
</style>
