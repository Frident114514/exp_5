import { get, put } from './http.ts'
import type { NotificationView, PageQuery, PageResult } from './types.ts'

export function listNotifications(query: PageQuery = {}): Promise<PageResult<NotificationView>> {
  return get<PageResult<NotificationView>>('/notifications', {
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function getNotificationUnreadCount(): Promise<number> {
  return get<number>('/notifications/unread-count')
}

export function markNotificationRead(id: number): Promise<number> {
  return put<number>(`/notifications/${id}/read`)
}

export function markNotificationsRead(): Promise<number> {
  return put<number>('/notifications/read-all')
}
