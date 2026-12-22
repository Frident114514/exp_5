import { listFriendRequests } from '@/api/friends.ts'
import { getNotificationUnreadCount } from '@/api/notifications.ts'
import { authStore } from '@/stores/auth.ts'
import { ref } from 'vue'
import { TAB_ROUTE_NAMES, type TabRouteName } from '@/config/routes.ts'

export const notificationUnreadCount = ref(0)
export const pendingFriendRequestCount = ref(0)

let session = ''
let friendRevision = 0
let noticeRevision = 0
let pending: Promise<void> | undefined

export function badgeText(total: number): string {
  return total > 99 ? '99+' : String(total)
}

function renderBadge(tab: TabRouteName, total: number): void {
  // 微信只允许在 tab 页设置角标，返回 tab 页时会再次同步。
  const options = { index: TAB_ROUTE_NAMES.indexOf(tab), fail: () => {} }
  if (total > 0) uni.setTabBarBadge({ ...options, text: badgeText(total) })
  else uni.removeTabBarBadge(options)
}

export function setFriendCount(total: number): void {
  friendRevision++
  pendingFriendRequestCount.value = total
  renderBadge('friendHub', total)
}

export function setUnreadCount(total: number): void {
  noticeRevision++
  notificationUnreadCount.value = total
  renderBadge('profile', total)
}

export function refreshNotificationBadges(): Promise<void> {
  const token = authStore.isLoggedIn && !authStore.isAdmin ? authStore.token : ''
  if (token !== session || !token) {
    session = token
    pending = undefined
    setFriendCount(0)
    setUnreadCount(0)
  }
  if (!token) return Promise.resolve()
  if (pending) return pending
  const friends = friendRevision
  const notices = noticeRevision
  // 分开更新，某一项超时不阻塞另一项。换号或处理申请后，丢弃旧请求的结果。
  pending = Promise.allSettled([
    getNotificationUnreadCount().then(count => {
      if (token === authStore.token && notices === noticeRevision) setUnreadCount(count)
    }),
    listFriendRequests('incoming', { page: 1, pageSize: 1 }).then(result => {
      if (token === authStore.token && friends === friendRevision) setFriendCount(result.total)
    }),
  ]).then(() => {
    if (session === token) pending = undefined
  })
  return pending
}
