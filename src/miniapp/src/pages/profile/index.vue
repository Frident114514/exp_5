<script setup lang="ts">
/**
 * 个人资料页 · 维护人：M05（M05-S2）
 *
 * 依赖：GET /users/me（M01）；昵称修改 PATCH /users/me/profile；
 * 头像裁剪后上传 POST /users/me/avatar。需要登录。
 * 只展示账号、昵称、角色，不展示密码哈希等敏感字段；
 * 退出登录清空本地登录态，改密入口跳转修改密码页。
 */
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import Avatar from '@/components/Avatar.vue'
import AvatarCropper from '@/components/AvatarCropper.vue'
import StateView from '@/components/StateView.vue'
import { fetchMe } from '@/api/auth'
import { updateNickname, uploadAvatar } from '@/api/profile'
import { describeError } from '@/api/errors'
import { isApiError } from '@/api/http'
import { ROUTES } from '@/config/routes'
import { authStore } from '@/stores/auth'
import { badgeText, notificationUnreadCount, pendingFriendRequestCount, refreshNotificationBadges } from '@/stores/notificationBadge'
import { confirmAction, toastError, toastSuccess } from '@/utils/feedback'
import { openRoute, redirectToLogin, requireLogin } from '@/utils/navigate'

const loading = ref(true)
const loadError = ref('')

const user = computed(() => authStore.user)
const roleText = computed(() => (authStore.isAdmin ? '管理员' : '普通用户'))
const statusText = computed(() => (user.value?.status === 'DISABLED' ? '已禁用' : '正常'))

/* 昵称编辑 */
const editingNickname = ref(false)
const nicknameDraft = ref('')
const nicknameError = ref('')
const savingNickname = ref(false)

/* 头像裁剪与上传 */
const cropVisible = ref(false)
const cropSrc = ref('')
const avatarUploading = ref(false)

async function refresh(): Promise<void> {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  loading.value = authStore.user === null
  loadError.value = ''
  try {
    const me = await fetchMe()
    authStore.setUser(me)
  } catch (error) {
    // 401 已由请求层清理登录态并跳登录页，这里不再重复提示。
    if (!authStore.isLoggedIn) {
      return
    }
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

// 每次进入页面都刷新，保证改密或后台禁用后状态及时反映。
onShow(() => {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  void refresh()
  void refreshNotificationBadges()
})

/** 选择图片并进入裁剪；裁剪成功后上传的是裁剪后的 JPEG。 */
function chooseAvatar(): void {
  if (avatarUploading.value) return
  uni.chooseImage({
    count: 1,
    sizeType: ['original', 'compressed'],
    sourceType: ['album', 'camera'],
    success: (res) => {
      const path = res.tempFilePaths?.[0]
      if (!path) return
      const rawFiles: unknown = res.tempFiles
      const first = Array.isArray(rawFiles) ? rawFiles[0] : rawFiles
      const file = first as { type?: string; name?: string } | undefined
      const mime = (file?.type ?? '').toLowerCase()
      const name = file?.name ?? ''
      // HEIC/HEIF 在部分 H5 浏览器与部分设备上无法解码，提前给出明确提示。
      if (
        mime.startsWith('image/heic') ||
        mime.startsWith('image/heif') ||
        /\.(heic|heif)$/i.test(name) ||
        /\.(heic|heif)$/i.test(path)
      ) {
        toastError('暂不支持 HEIC/HEIF 图片，请先转为 JPG 或 PNG 后再选择')
        return
      }
      cropSrc.value = path
      cropVisible.value = true
    },
  })
}

async function onCropped(filePath: string): Promise<void> {
  cropVisible.value = false
  avatarUploading.value = true
  try {
    let me
    try {
      me = await uploadAvatar(filePath)
    } catch (error) {
      // 共享主机头像处理并发上限较小时会短时返回 503，等待后自动重试一次。
      if (!(isApiError(error) && error.status === 503)) throw error
      await new Promise((resolve) => setTimeout(resolve, 600))
      me = await uploadAvatar(filePath)
    }
    authStore.setUser(me)
    toastSuccess('头像已更新')
  } catch (error) {
    toastError(describeError(error))
  } finally {
    avatarUploading.value = false
  }
}

function onReselect(): void {
  cropVisible.value = false
  setTimeout(() => chooseAvatar(), 120)
}

function startEditNickname(): void {
  nicknameDraft.value = user.value?.nickname ?? ''
  nicknameError.value = ''
  editingNickname.value = true
}

function cancelEditNickname(): void {
  editingNickname.value = false
  nicknameError.value = ''
}

async function saveNickname(): Promise<void> {
  if (savingNickname.value) return
  const value = nicknameDraft.value.trim()
  const count = Array.from(value).length
  if (count < 1 || count > 32) {
    nicknameError.value = '昵称需为 1–32 个字符'
    return
  }
  savingNickname.value = true
  nicknameError.value = ''
  try {
    const me = await updateNickname(value)
    authStore.setUser(me)
    editingNickname.value = false
    toastSuccess('昵称已保存')
  } catch (error) {
    nicknameError.value = describeError(error)
  } finally {
    savingNickname.value = false
  }
}

function openMyProfile(): void {
  if (!user.value?.id) return
  openRoute('author', { userId: user.value.id })
}

async function logout(): Promise<void> {
  const confirmed = await confirmAction('退出后需要重新登录才能发布或互动。', '退出登录')
  if (!confirmed) {
    return
  }
  authStore.clear()
  toastSuccess('已退出登录')
  uni.reLaunch({ url: ROUTES.square.path })
}

function goPassword(): void {
  if (requireLogin()) {
    openRoute('password')
  }
}

function goMyPosts(): void {
  if (requireLogin()) {
    openRoute('myPosts')
  }
}

function goPublish(): void {
  if (requireLogin()) {
    openRoute('publish')
  }
}

function goFriendHub(): void {
  if (requireLogin()) {
    openRoute('friendHub')
  }
}

function goNotifications(): void {
  if (requireLogin()) {
    openRoute('notifications')
  }
}

function goInterests(): void {
  if (requireLogin()) {
    openRoute('interests')
  }
}

function goMyRegistrations(): void {
  if (requireLogin()) {
    openRoute('myRegistrations')
  }
}

function goPlaza(): void {
  openRoute('square')
}
</script>

<template>
  <view class="page">
    <StateView
      flush
      :status="loading ? 'loading' : loadError ? 'error' : 'ready'"
      :description="loadError"
      retry-text="重新加载"
      @retry="refresh"
    >
      <view class="section profile">
        <image class="profile__scene" src="/static/campus/search.jpg" mode="aspectFill" aria-hidden="true" />
        <button v-if="!authStore.isAdmin" class="inbox" @tap="goNotifications">
          <image class="inbox__icon" src="/static/campus/bell.svg" aria-hidden="true" />
          <text>消息通知</text>
          <text v-if="notificationUnreadCount" class="entry__badge">{{ badgeText(notificationUnreadCount) }}</text>
        </button>
        <view class="head">
          <view class="avatar-wrap" @tap="chooseAvatar">
            <Avatar :url="user?.avatarUrl" :name="user?.nickname" :size="132" />
            <text class="avatar-tip">{{ avatarUploading ? '上传中…' : '更换头像' }}</text>
          </view>
          <view class="head__info">
            <view class="name-row">
              <text class="head__name">{{ user?.nickname ?? '未登录' }}</text>
              <text class="edit-link" @tap="startEditNickname">编辑昵称</text>
            </view>
            <text class="head__account">账号：{{ user?.account ?? '—' }}</text>
            <text class="profile-link" @tap="openMyProfile">查看我的主页 ›</text>
          </view>
        </view>

        <view v-if="editingNickname" class="nickname-editor">
          <input
            v-model="nicknameDraft"
            class="nickname-input"
            maxlength="32"
            placeholder="昵称（1–32 个字符，允许重名）"
            placeholder-class="nickname-placeholder"
            :disabled="savingNickname"
          />
          <text v-if="nicknameError" class="nickname-error">{{ nicknameError }}</text>
          <view class="nickname-actions">
            <view class="mini-btn mini-btn--ghost" @tap="cancelEditNickname">取消</view>
            <view
              class="mini-btn mini-btn--primary"
              :class="{ 'mini-btn--disabled': savingNickname }"
              @tap="saveNickname"
            >
              {{ savingNickname ? '保存中…' : '保存' }}
            </view>
          </view>
        </view>

        <view class="identity">
          <text>{{ roleText }}</text>
          <text class="identity__status">账号状态 · {{ statusText }}</text>
        </view>
      </view>

      <view class="section">
        <text class="section__title">我的内容</text>
        <view class="shortcuts">
          <button class="shortcut" @tap="goMyPosts">
            <image class="shortcut__icon" src="/static/campus/journal.svg" />我的动态
          </button>
          <button class="shortcut" @tap="openRoute('postcards')">
            <image class="shortcut__icon" src="/static/campus/mail.svg" />记忆明信片
          </button>
          <button class="shortcut" @tap="openRoute('footprint')">
            <image class="shortcut__icon" src="/static/campus/chart.svg" />创作足迹
          </button>
          <button class="shortcut" @tap="goPublish">
            <image class="shortcut__icon" src="/static/campus/compose.svg" />发布动态
          </button>
        </view>
      </view>

      <view class="section">
        <text class="section__title">社交与发现</text>
        <button class="entry" @tap="goFriendHub">
          <text>好友中心</text>
          <text v-if="pendingFriendRequestCount" class="entry__badge">{{ badgeText(pendingFriendRequestCount) }}</text>
        </button>
        <button class="entry" @tap="goInterests">兴趣与推荐</button>
        <button class="entry" @tap="openRoute('rankings')">校园榜单</button>
      </view>

      <view class="section">
        <text class="section__title">活动</text>
        <button class="entry" @tap="goMyRegistrations">我的预约与报名</button>
        <button class="entry" @tap="goPlaza">去广场看看</button>
      </view>

      <view class="section">
        <text class="section__title">账号</text>
        <button class="entry" @tap="goPassword">修改密码</button>
        <button class="entry entry--logout" @tap="logout">退出登录</button>
      </view>
    </StateView>

    <AvatarCropper
      :visible="cropVisible"
      :src="cropSrc"
      @update:visible="cropVisible = $event"
      @cropped="onCropped"
      @reselect="onReselect"
    />
  </view>
</template>

<style lang="scss" scoped>
.page {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.section {
  border: 1px solid $border-color;
}

.profile {
  position: relative;
  overflow: hidden;
  padding: 0;

  &__scene {
    display: block;
    width: 100%;
    height: 176rpx;
  }
}

.head {
  display: flex;
  position: relative;
  align-items: flex-start;
  padding: $space-md $space-lg;
  gap: $space-md;

  &__info {
    display: flex;
    flex-direction: column;
    gap: 6rpx;
    min-width: 0;
    flex: 1;
  }

  &__name {
    font-size: $font-size-headline;
    line-height: 1.25;
    overflow-wrap: anywhere;
    font-weight: $font-weight-bold;
    color: $text-primary;
  }

  &__account {
    font-size: $font-size-caption;
    color: $text-secondary;
    overflow-wrap: anywhere;
  }
}

.avatar-wrap {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8rpx;
  margin-top: -76rpx;
  padding: $space-xs;
  background: $bg-card;
  border-radius: $radius-pill;
}

.avatar-tip {
  font-size: 20rpx;
  color: var(--primary);
}

.name-row {
  display: flex;
  align-items: center;
  gap: 16rpx;
  flex-wrap: wrap;
}

.edit-link {
  font-size: 22rpx;
  color: var(--primary);
}

.profile-link {
  margin-top: $space-xs;
  font-size: $font-size-body;
  color: $brand-primary;
}

.nickname-editor {
  margin: 0 $space-lg $space-md;
  padding: 20rpx;
  border-radius: 16rpx;
  background: #f7faf9;
}

.nickname-input {
  box-sizing: border-box;
  width: 100%;
  height: 76rpx;
  padding: 0 20rpx;
  border: 1rpx solid #e8efee;
  border-radius: 14rpx;
  background: #ffffff;
  font-size: 27rpx;
  color: #15373a;
}

.nickname-placeholder {
  color: #a5b7b7;
}

.nickname-error {
  display: block;
  margin-top: 10rpx;
  font-size: 22rpx;
  color: var(--danger);
}

.nickname-actions {
  display: flex;
  gap: 16rpx;
  margin-top: 16rpx;
}

.mini-btn {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 70rpx;
  border-radius: 14rpx;
  font-size: 25rpx;
  font-weight: 600;
}

.mini-btn--ghost {
  background: #f1f5f4;
  color: #536e70;
}

.mini-btn--primary {
  background: var(--brand-gradient);
  color: #ffffff;
}

.mini-btn--disabled {
  opacity: 0.55;
}

.identity {
  @include flex-between;
  margin: 0 $space-lg;
  padding: $space-md 0;
  border-top: 1px solid $divider-color;
  color: $text-secondary;
  font-size: $font-size-caption;

  &__status { color: $brand-primary; }
}

.shortcuts {
  display: flex;
  margin: $space-md (-$space-sm) 0;
}

.shortcut, .entry {
  @include button-reset;
  @include flex-center;
  min-height: $control-height;
  color: $text-primary;
  background: transparent;
  line-height: 1.5;
  transition: background-color $duration-fast ease;

  &:active { background: $bg-muted; }
  &::after { border: 0; }
}

.shortcut {
  flex: 1;
  flex-direction: column;
  gap: $space-sm;
  font-size: 23rpx;

  &__icon {
    width: 76rpx;
    height: 76rpx;
    padding: 14rpx;
    box-sizing: border-box;
    border-radius: $radius-lg;
    background: $brand-primary-light;
  }
}

.entry {
  justify-content: space-between;
  font-size: $font-size-body;
  border-bottom: 1px solid $divider-color;

  &::before {
    content: '';
    order: 1;
    width: 12rpx;
    height: 12rpx;
    border-right: 3rpx solid $text-tertiary;
    border-top: 3rpx solid $text-tertiary;
    transform: rotate(45deg);
    margin-right: $space-xs;
  }

  &:last-child { border-bottom: none; }
  &--logout { color: $color-danger; }
  &--logout::before { display: none; }
}

.inbox {
  @include button-reset;
  position: absolute;
  top: 20rpx;
  right: 20rpx;
  display: flex;
  align-items: center;
  gap: 10rpx;
  width: auto;
  min-height: 68rpx;
  padding: 0 22rpx;
  border-radius: $radius-pill;
  background: rgba(255, 255, 255, .96);
  box-shadow: 0 6rpx 20rpx rgba(21, 55, 58, .14);
  color: $brand-primary;
  font-size: 25rpx;
  line-height: 1.4;
  font-weight: 600;

  &__icon { width: 34rpx; height: 34rpx; }
}

.entry .entry__badge { margin: 0 18rpx 0 auto; }

.entry__badge {
  min-width: 34rpx;
  padding: 2rpx 10rpx;
  border-radius: 999rpx;
  background: #d85b45;
  color: #fff;
  font-size: 19rpx;
  line-height: 30rpx;
  text-align: center;
}

@media (min-width: 760px) {
  .profile__scene { height: 166px; }
}
</style>
