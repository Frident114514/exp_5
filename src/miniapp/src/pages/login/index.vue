<script setup lang="ts">
/**
 * 登录页 · 维护人：M05（M05-S2）
 *
 * 依赖：POST /auth/login（M01）。成功后写入登录态，并回到 `redirect` 指定的原页面。
 * 失败提示直接使用服务端 message；提交期间按钮进入加载态，避免重复提交。
 */
import { reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import AppHeader from '@/components/AppHeader.vue'
import FormField from '@/components/FormField.vue'
import { login } from '@/api/auth'
import { describeError } from '@/api/errors'
import { ROUTES } from '@/config/routes'
import { authStore } from '@/stores/auth'
import { toastSuccess } from '@/utils/feedback'
import { decodeRouteParam, navigateAfterLogin, openRoute } from '@/utils/navigate'
import { LOGIN_ACCOUNT_MAX_LENGTH, validateLoginAccount, validateLoginPassword } from '@/utils/validate'

type FieldKey = 'account' | 'password'

const form = reactive<Record<FieldKey, string>>({ account: '', password: '' })
const errors = reactive<Record<FieldKey, string>>({ account: '', password: '' })
const submitError = ref('')
const submitting = ref(false)
const redirect = ref('')

onLoad((options) => {
  const raw = options && typeof options.redirect === 'string' ? options.redirect : ''
  redirect.value = decodeRouteParam(raw)
})

function validateField(key: FieldKey): string {
  return (key === 'account' ? validateLoginAccount(form.account) : validateLoginPassword(form.password)) ?? ''
}

function handleBlur(key: FieldKey): void {
  errors[key] = validateField(key)
}

function clearError(key: FieldKey): void {
  errors[key] = ''
  submitError.value = ''
}

function validateAll(): boolean {
  errors.account = validateField('account')
  errors.password = validateField('password')
  return errors.account.length === 0 && errors.password.length === 0
}

async function submit(): Promise<void> {
  submitError.value = ''
  if (!validateAll()) {
    return
  }
  submitting.value = true
  try {
    const result = await login({ account: form.account.trim(), password: form.password })
    authStore.setSession(result)
    toastSuccess('登录成功')
    navigateAfterLogin(redirect.value)
  } catch (error) {
    submitError.value = describeError(error)
  } finally {
    submitting.value = false
  }
}

function goRegister(): void {
  openRoute('register', { redirect: redirect.value || undefined })
}

function browseWithoutLogin(): void {
  uni.reLaunch({ url: ROUTES.square.path })
}
</script>

<template>
  <view class="page account-page">
    <AppHeader
      eyebrow="校园社区"
      title="账号登录"
      description="回来看看，校园里又有哪些新鲜事。"
    />
    <view class="section">

      <view class="stack form">
        <FormField
          v-model="form.account"
          label="账号"
          placeholder="请输入账号"
          required
          :maxlength="LOGIN_ACCOUNT_MAX_LENGTH"
          :error="errors.account"
          @update:model-value="clearError('account')"
          @blur="handleBlur('account')"
          @confirm="submit"
        />
        <FormField
          v-model="form.password"
          label="密码"
          type="password"
          placeholder="请输入密码"
          required
          :maxlength="32"
          :error="errors.password"
          @update:model-value="clearError('password')"
          @blur="handleBlur('password')"
          @confirm="submit"
        />

        <text v-if="submitError" class="form-error">{{ submitError }}</text>

        <AppButton type="primary" size="large" :loading="submitting" @click="submit">
          {{ submitting ? '登录中…' : '登录' }}
        </AppButton>

        <view class="links">
          <text class="links__item" @tap="goRegister">还没有账号？去注册</text>
          <text class="links__item" @tap="browseWithoutLogin">先随便看看</text>
        </view>
      </view>
    </view>

    <text class="session-note">登录有效期为 12 小时，过期后请重新登录。</text>
  </view>
</template>

<style lang="scss" scoped>
.session-note {
  display: block;
  text-align: center;
  color: $text-secondary;
  font-size: $font-size-caption;
}

.links {
  display: flex;
  justify-content: space-between;
  margin-top: $space-xs;

  &__item {
    font-size: $font-size-body;
    color: $brand-primary;
  }
}
</style>
