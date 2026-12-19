import { get, post } from './http.ts'
import { authStore } from '../stores/auth.ts'
import { openRoute } from '../utils/navigate.ts'

export interface Postcard {
  id: number
  weekStartDate: string
  weekEndDate: string
  title: string
  body: string
  postCount: number
  topTags: string[]
  backgroundUrl?: string
  backgroundAttribution?: string
  read: boolean
}

interface Latest {
  hasNew: boolean
  generating: boolean
  postcard: Postcard | null
}

export const latest = () => get<Latest>('/postcards/latest', {}, { timeout: 25000 })
export const historyCards = () => get<{ items: Postcard[] }>('/postcards')
export const markRead = (id: number) => post<{ read: boolean }>('/postcards/' + id + '/read')

const pending = new Set<string>()
const shown = new Set<string>()

export async function remind(): Promise<void> {
  const token = authStore.token
  const user = authStore.user
  if (!user || !authStore.isLoggedIn || authStore.isAdmin || pending.has(token)) return
  pending.add(token)
  try {
    let result = await latest()
    if (result.generating) {
      await new Promise(resolve => setTimeout(resolve, 13000))
      if (token !== authStore.token) return
      result = await latest()
    }
    const card = result.postcard
    if (!result.hasNew || !card || card.read || token !== authStore.token) return
    const key = 'postcard.seen.' + user.id
    const week = card.weekStartDate
    if (shown.has(key + week) || uni.getStorageSync(key) === week) return
    if (getCurrentPages().slice(-1)[0]?.route === 'pages/postcards/index') return
    uni.showModal({
      title: '收到一张记忆明信片',
      content: card.title,
      confirmText: '查看',
      cancelText: '稍后再看',
      success: ({ confirm }) => {
        if (authStore.token !== token) return
        if (confirm) openRoute('postcards', { id: card.id })
        else void markRead(card.id).catch(() => {})
      },
      fail: () => {
        shown.delete(key + week)
        uni.removeStorageSync(key)
      },
    })
    shown.add(key + week)
    uni.setStorageSync(key, week)
  } catch {
    // 提醒失败不打断登录，用户仍可主动打开历史。
  } finally {
    pending.delete(token)
  }
}
