import { beijingDay, calendarDay } from '../common/data/calendar'
import type { PostRow, SensitiveWordRow, UserRow } from '../common/data/models'

const users: UserRow[] = Array.from({ length: 26 }, (_, index) => ({
  id: index + 1,
  account: index === 0 ? 'demo_admin' : `student_${String(index).padStart(3, '0')}`,
  nickname:
    index === 0 ? '演示管理员' : ['林晓', '陈雨', '周宁', '李然'][index % 4] + String(index),
  role: index === 0 ? 'ADMIN' : 'USER',
  status: index > 0 && index % 7 === 0 ? 'DISABLED' : 'ACTIVE',
  createdAt: `2026-11-${String(1 + (index % 20)).padStart(2, '0')}T02:00:00Z`,
}))

const demoNow = Date.now()
const posts: PostRow[] = Array.from({ length: 24 }, (_, index): PostRow => ({
  kind:
    index % 6 === 1
      ? 'HELP'
      : index % 6 === 3
        ? 'HELP_WANTED'
        : index % 6 === 5
          ? 'LOST_FOUND'
          : 'NORMAL',
  id: 101 + index,
  author: {
    id: 2 + (index % 4),
    nickname: ['林晓', '陈雨', '周宁', '李然'][index % 4] || '演示用户',
  },
  text:
    [
      '校园日记：午后去图书馆，读完了计划中的章节。',
      '记录运动场上的晚霞。',
      '今天的课程笔记与小组讨论。',
    ][index % 3] || '',
  tags: index % 2 === 0 ? ['校园', '日常'] : ['学习'],
  media:
    index % 3 === 0
      ? [{ id: 501 + index, type: 'IMAGE', url: `/api/v1/media/${501 + index}/content` }]
      : [],
  createdAt: `2026-11-${String(20 + (index % 6)).padStart(2, '0')}T04:30:00Z`,
  updatedAt: `2026-11-${String(20 + (index % 6)).padStart(2, '0')}T04:30:00Z`,
  rating: { average: index % 4 === 0 ? null : 4.5, count: index % 4 === 0 ? 0 : 2 },
  aidStatus: index % 6 === 1 ? (index % 12 === 1 ? 'RESOLVED' : 'UNRESOLVED') : null,
  visibilityStatus: 'PUBLIC',
  businessStatus:
    index % 6 === 3
      ? index % 12 === 3
        ? 'FULL'
        : 'OPEN'
      : index % 6 === 5
        ? 'OPEN'
        : index % 6 === 1
          ? index % 12 === 1
            ? 'RESOLVED'
            : 'UNRESOLVED'
          : null,
  appointment:
    index % 6 === 3 || index % 6 === 5
      ? {
          publishAt: new Date(demoNow - 3_600_000).toISOString(),
          deadline: new Date(demoNow + 172_800_000).toISOString(),
          capacity: 4,
          remainingCount: index % 12 === 3 ? 0 : 2,
        }
      : null,
})).sort((left, right) => right.createdAt.localeCompare(left.createdAt) || right.id - left.id)

interface DemoCampusEntityRow {
  id: number
  type: 'DISH' | 'TEACHER'
  name: string
  campus: string | null
  cafeteria: string | null
  floor: string | null
  department: string | null
  imageUrl: string | null
  locationDescription: string | null
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  rating: { average: number | null; count: number }
  submittedBy: number
  createdAt: string
  updatedAt: string
  reviewedBy: number | null
  reviewedAt: string | null
  reviewReason: string | null
}
const campusEntities: DemoCampusEntityRow[] = [
  {
    id: 14,
    type: 'DISH',
    name: '黄焖鸡米饭',
    campus: '粤海校区',
    cafeteria: '南区食堂',
    floor: '二楼',
    department: null,
    imageUrl: '/api/v1/media/601/content',
    locationDescription: '3 号窗口',
    status: 'PENDING',
    rating: { average: null, count: 0 },
    submittedBy: 4,
    createdAt: '2026-12-10T02:10:00Z',
    updatedAt: '2026-12-10T02:10:00Z',
    reviewedBy: null,
    reviewedAt: null,
    reviewReason: null,
  },
  {
    id: 13,
    type: 'TEACHER',
    name: '陈明',
    campus: null,
    cafeteria: null,
    floor: null,
    department: '计算机学院',
    imageUrl: null,
    locationDescription: null,
    status: 'PENDING',
    rating: { average: null, count: 0 },
    submittedBy: 6,
    createdAt: '2026-12-10T01:40:00Z',
    updatedAt: '2026-12-10T01:40:00Z',
    reviewedBy: null,
    reviewedAt: null,
    reviewReason: null,
  },
  {
    id: 12,
    type: 'DISH',
    name: '麻辣香锅',
    campus: '粤海校区',
    cafeteria: '北区食堂',
    floor: '一楼',
    department: null,
    imageUrl: '/api/v1/media/602/content',
    locationDescription: '靠窗排队处',
    status: 'APPROVED',
    rating: { average: 4.5, count: 12 },
    submittedBy: 3,
    createdAt: '2026-12-08T06:00:00Z',
    updatedAt: '2026-12-08T08:00:00Z',
    reviewedBy: 1,
    reviewedAt: '2026-12-08T08:00:00Z',
    reviewReason: null,
  },
  {
    id: 11,
    type: 'TEACHER',
    name: '同名教师',
    campus: null,
    cafeteria: null,
    floor: null,
    department: '示例学院',
    imageUrl: null,
    locationDescription: null,
    status: 'REJECTED',
    rating: { average: null, count: 0 },
    submittedBy: 5,
    createdAt: '2026-12-07T06:00:00Z',
    updatedAt: '2026-12-07T09:00:00Z',
    reviewedBy: 1,
    reviewedAt: '2026-12-07T09:00:00Z',
    reviewReason: '信息有误',
  },
]

const wordRows: SensitiveWordRow[] = [
  {
    id: 2,
    word: '样例词乙',
    enabled: false,
    createdAt: '2026-11-27T00:00:00Z',
    updatedAt: '2026-11-27T00:00:00Z',
  },
  {
    id: 1,
    word: '样例词甲',
    enabled: true,
    createdAt: '2026-11-27T00:00:00Z',
    updatedAt: '2026-11-27T00:00:00Z',
  },
]
let nextWordId = 3

interface DemoBlockedTerm {
  term: string
  normalizedTerm: string
  reason: string
  blockedBy: number
  createdAt: string
}
const hotTermCounts = [
  { term: '晚霞', heatCount: 18 },
  { term: '食堂', heatCount: 12 },
  { term: '图书馆', heatCount: 9 },
  { term: '期中考试', heatCount: 7 },
  { term: '校运会', heatCount: 5 },
]
const blockedHotTerms: DemoBlockedTerm[] = [
  {
    term: '广告引流',
    normalizedTerm: '广告引流',
    reason: '广告',
    blockedBy: 1,
    createdAt: '2026-12-08T06:20:00Z',
  },
]

/*
行为：生成遵守项目响应信封的演示响应。
实现：将虚构对象序列化为 JSON，并保留调用方指定的 HTTP 状态。
*/
function reply(data: unknown, status = 200, code = 'OK', message = ''): Response {
  return new Response(JSON.stringify({ code, data, message }), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

/*
行为：模拟可取消的网络等待。
实现：使用短定时器，完成或取消后清理监听，取消时返回 AbortError。
*/
async function waitForResponse(signal?: AbortSignal | null): Promise<void> {
  await new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('请求已取消', 'AbortError'))
      return
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', cancel)
      resolve()
    }, 350)
    /*
    行为：停止演示请求等待。
    实现：取消定时器和监听，再报告取消原因。
    */
    function cancel(): void {
      clearTimeout(timer)
      signal?.removeEventListener('abort', cancel)
      reject(new DOMException('请求已取消', 'AbortError'))
    }
    signal?.addEventListener('abort', cancel, { once: true })
  })
}

/*
行为：为界面检查提供显式演示数据，模拟登录、查询与管理操作。
实现：只供开发 demo 模式装配，使用虚构账号，失败场景保持失败响应。
*/
export const demoFetch: typeof globalThis.fetch = async (input, init) => {
  await waitForResponse(init?.signal)
  const url = new URL(String(input), 'http://demo.local')
  const method = init?.method || 'GET'
  const token = new Headers(init?.headers).get('Authorization')
  const isAdmin = token === 'Bearer demo-admin'
  const actor = isAdmin ? users[0] : token === 'Bearer demo-user' ? users[1] : undefined
  if (method === 'POST' && url.pathname.endsWith('/auth/login')) {
    const body: unknown = JSON.parse(String(init?.body))
    if (
      typeof body !== 'object' ||
      body === null ||
      !('account' in body) ||
      !('password' in body)
    ) {
      return reply(null, 400, 'VALIDATION_ERROR', '账号和密码不能为空')
    }
    if (
      body.password !== 'demo1234' ||
      !['demo_admin', 'demo_user'].includes(String(body.account))
    ) {
      return reply(null, 401, 'UNAUTHENTICATED', '账号或密码错误')
    }
    const adminLogin = body.account === 'demo_admin'
    const user = adminLogin ? users[0] : users[1]
    if (user?.status !== 'ACTIVE') {
      return reply(null, 401, 'UNAUTHENTICATED', '账号或密码错误')
    }
    return reply({
      accessToken: adminLogin ? 'demo-admin' : 'demo-user',
      expiresAt: new Date(Date.now() + 12 * 60 * 60 * 1000).toISOString(),
      user,
    })
  }
  if (actor?.status !== 'ACTIVE')
    return reply(null, 401, 'UNAUTHENTICATED', '登录已失效，请重新登录')
  if (method === 'GET' && url.pathname.endsWith('/users/me')) return reply(actor)
  if (!isAdmin) return reply(null, 403, 'FORBIDDEN', '当前账号无后台访问权限')

  if (method === 'GET' && url.pathname.endsWith('/admin/statistics')) return statisticsDemo(url)
  const booking = /^\/api\/v1\/(mutual-aid\/posts|appointments)\/(\d+)$/.exec(url.pathname)
  if (method === 'GET' && booking) {
    const isLink = booking[1] === 'mutual-aid/posts'
    const post = posts.find((item) => item.id === Number(booking[2]) - (isLink ? 0 : 1000))
    if (!post?.appointment) return reply(null, 404, 'NOT_FOUND', '预约不存在')
    const id = post.id + 1000
    if (isLink) return reply({ postId: post.id, appointmentId: id })
    return reply({
      id,
      postId: post.id,
      pendingCount: 1,
      approvedCount: post.appointment.capacity - post.appointment.remainingCount,
      remainingCount: post.appointment.remainingCount,
      conditionVersion: 1,
      itemInventory: 0,
      slotPolicyNotice: '审核通过后才占名额',
    })
  }
  if (method === 'GET' && url.pathname.endsWith('/rankings/campus')) {
    // 演示榜单固定使用一个已通过的样例。真实模式直接显示服务端的排名。
    const entity = campusEntities.find((item) => item.id === 12)
    const rows =
      entity && url.searchParams.get('type') === entity.type
        ? [{ rank: 1, entity, contributionAverage: 0.72, ratingAverage: 4.5, ratingCount: 12 }]
        : []
    const page = Number(url.searchParams.get('page') || 1)
    const pageSize = Number(url.searchParams.get('pageSize') || 10)
    return reply({
      items: rows.slice((page - 1) * pageSize, page * pageSize),
      total: rows.length,
      page,
      pageSize,
    })
  }
  if (method === 'GET' && url.pathname.endsWith('/rankings/posts/weekly')) {
    const { monday, nextMonday } = demoWeek()
    return reply({
      weekStart: monday,
      weekEnd: nextMonday,
      items: posts
        .slice(0, 3)
        .map((post, index) => ({ rank: index + 1, postId: post.id, score: 8 - index })),
    })
  }
  if (method === 'GET' && url.pathname.endsWith('/search/hot')) return hotSearchDemo()
  if (/\/admin\/search\/hot\/(?:block|blocked)$/.test(url.pathname)) {
    return hotSearchAdminDemo(url, method, init?.body)
  }
  if (/\/admin\/sensitive-words(?:\/[1-9]\d*(?:\/status)?)?$/.test(url.pathname)) {
    return sensitiveWordsDemo(url, method, init?.body)
  }
  if (/\/admin\/campus-entities(?:\/[1-9]\d*\/review)?$/.test(url.pathname)) {
    return campusEntitiesDemo(url, method, init?.body)
  }
  if (method === 'DELETE') return updateDemoData(url.pathname)
  if (method !== 'GET') return reply(null, 404, 'NOT_FOUND', '接口不存在')

  const keyword = url.searchParams.get('keyword') || ''
  if (keyword === '请求失败') return reply(null, 500, 'INTERNAL_ERROR', '演示请求失败，请重试')
  const page = Number(url.searchParams.get('page') || 1)
  const pageSize = Number(url.searchParams.get('pageSize') || 10)
  let rows: (UserRow | PostRow)[]
  if (url.pathname.endsWith('/admin/users')) {
    rows = users.filter((user) => user.account.includes(keyword) || user.nickname.includes(keyword))
  } else if (url.pathname.endsWith('/admin/posts')) {
    const authorId = url.searchParams.get('authorId')
    const from = url.searchParams.get('from')
    const to = url.searchParams.get('to')
    const tag = url.searchParams.get('tag')
    const kind = url.searchParams.get('kind')
    const aidStatus = url.searchParams.get('aidStatus')
    const enabledAuthors = new Set(
      users.filter((user) => user.status === 'ACTIVE').map((user) => user.id),
    )
    rows = posts.filter((post) => {
      const day = new Date(Date.parse(post.createdAt) + 8 * 60 * 60 * 1000)
        .toISOString()
        .slice(0, 10)
      return (
        enabledAuthors.has(post.author.id) &&
        post.text.includes(keyword) &&
        (!authorId || post.author.id === Number(authorId)) &&
        (!from || day >= from) &&
        (!to || day <= to) &&
        (!tag || post.tags.includes(tag)) &&
        (!kind || post.kind === kind) &&
        (!aidStatus || post.aidStatus === aidStatus)
      )
    })
  } else {
    return reply(null, 404, 'NOT_FOUND', '接口不存在')
  }
  return reply({
    items: rows.slice((page - 1) * pageSize, page * pageSize).map((row) => {
      if (!('appointment' in row)) return row
      const { appointment, ...post } = row
      return {
        ...post,
        publishAt: null,
        deadline: null,
        capacity: null,
        remainingCount: null,
        ...appointment,
      }
    }),
    page,
    pageSize,
    total: rows.length,
  })
}

/*
行为：更新当前演示页面的虚构账号或动态。
实现：只更改内存样例，按资源类型与 ID 匹配管理端点。
*/
function updateDemoData(path: string): Response {
  const match = /\/admin\/(users|posts)\/([1-9]\d*)$/.exec(path)
  if (!match) return reply(null, 404, 'NOT_FOUND', '接口不存在')
  const id = Number(match[2])
  if (match[1] === 'users') {
    const user = users.find((item) => item.id === id)
    if (!user) return reply(null, 404, 'NOT_FOUND', '用户不存在')
    if (user.role === 'ADMIN') return reply(null, 403, 'FORBIDDEN', '不能禁用管理员账号')
    user.status = 'DISABLED'
  } else {
    const index = posts.findIndex((post) => post.id === id)
    if (
      index < 0 ||
      users.find((user) => user.id === posts[index]?.author.id)?.status !== 'ACTIVE'
    ) {
      return reply(null, 404, 'NOT_FOUND', '动态不存在')
    }
    posts.splice(index, 1)
  }
  return reply(null)
}

/*
行为：在样例会话中模拟条目审核的查询、通过和拒绝。
实现：按真实规则校验只有待审核条目可以审核，拒绝必须填写理由。
*/
function campusEntitiesDemo(url: URL, method: string, rawBody?: BodyInit | null): Response {
  if (method === 'GET') {
    const status = url.searchParams.get('status')
    const type = url.searchParams.get('type')
    const page = Number(url.searchParams.get('page') || 1)
    const pageSize = Number(url.searchParams.get('pageSize') || 10)
    const rows = campusEntities.filter(
      (item) => (!status || item.status === status) && (!type || item.type === type),
    )
    return reply({
      items: rows.slice((page - 1) * pageSize, page * pageSize).map((item) => ({
        entity: {
          id: item.id,
          type: item.type,
          name: item.name,
          campus: item.campus,
          cafeteria: item.cafeteria,
          floor: item.floor,
          department: item.department,
          imageUrl: item.imageUrl,
          locationDescription: item.locationDescription,
          status: item.status,
          rating: item.rating,
          historicalRating: item.rating,
          rankingEligible: item.status === 'APPROVED' && item.rating.count >= 5,
        },
        submittedBy: item.submittedBy,
        createdAt: item.createdAt,
        updatedAt: item.updatedAt,
        reviewedBy: item.reviewedBy,
        reviewedAt: item.reviewedAt,
        reviewReason: item.reviewReason,
      })),
      page,
      pageSize,
      total: rows.length,
    })
  }
  const match = /\/admin\/campus-entities\/([1-9]\d*)\/review$/.exec(url.pathname)
  const item = campusEntities.find((row) => row.id === Number(match?.[1]))
  if (method !== 'POST' || !match) return reply(null, 404, 'NOT_FOUND', '接口不存在')
  if (!item) return reply(null, 404, 'NOT_FOUND', '条目不存在')
  if (item.status !== 'PENDING') return reply(null, 409, 'CONFLICT', '只有待审核条目可以审核')
  const body = JSON.parse(String(rawBody)) as { decision?: unknown; reason?: unknown }
  const reason = typeof body.reason === 'string' ? body.reason.trim() : ''
  if (body.decision === 'REJECT' && (!reason || Array.from(reason).length > 500)) {
    return reply(null, 400, 'VALIDATION_ERROR', 'reason 长度须为 1–500 字符')
  }
  if (body.decision !== 'APPROVE' && body.decision !== 'REJECT') {
    return reply(null, 400, 'VALIDATION_ERROR', 'decision 不合法')
  }
  const now = new Date().toISOString()
  Object.assign(item, {
    status: body.decision === 'APPROVE' ? 'APPROVED' : 'REJECTED',
    reviewedBy: 1,
    reviewedAt: now,
    updatedAt: now,
    reviewReason: body.decision === 'APPROVE' ? null : reason,
  })
  return reply({ id: item.id, status: item.status })
}

/*
行为：为演示统计生成明确标记的虚构序列。
实现：从同一段样例时间构造连续日期，起点前保留空活跃值。
*/
function statisticsDemo(url: URL): Response {
  const to = url.searchParams.get('to') || beijingDay()
  const end = calendarDay(to)
  const from = url.searchParams.get('from')
  const start = from ? calendarDay(from) : end === null ? null : end - 29
  if (end === null || start === null || start > end || end - start >= 366) {
    return reply(null, 400, 'VALIDATION_ERROR', '日期范围无效')
  }
  const demoToday = calendarDay(beijingDay()) ?? end
  const trackingDay = demoToday - 16
  const trackingStartedAt = new Date(trackingDay * 86_400_000).toISOString()
  return reply({
    timezone: 'Asia/Shanghai',
    trackingStartedAt,
    totals: {
      userCount: users.filter((user) => user.role === 'USER').length,
      postCount: posts.filter(
        (post) => users.find((user) => user.id === post.author.id)?.status === 'ACTIVE',
      ).length,
      commentCount: 18,
      ratingCount: 24,
    },
    daily: Array.from({ length: end - start + 1 }, (_, index) => {
      const day = start + index
      const offset = demoToday - day
      const hasData = offset >= 0 && offset <= 29
      return {
        date: new Date(day * 86_400_000).toISOString().slice(0, 10),
        newUsers: hasData ? (offset * 7 + 1) % 5 : 0,
        newPosts: hasData ? (offset * 3 + 4) % 9 : 0,
        activeUsers: day < trackingDay ? null : hasData ? (offset * 5 + 2) % 11 : 0,
      }
    }),
  })
}

/*
行为：在样例会话中模拟词条管理。
实现：内存分页、规范化去重和状态更新，刷新浏览器复原样例。
*/
function sensitiveWordsDemo(url: URL, method: string, rawBody?: BodyInit | null): Response {
  const match = /\/admin\/sensitive-words(?:\/([1-9]\d*)(\/status)?)?$/.exec(url.pathname)
  if (!match) return reply(null, 404, 'NOT_FOUND', '接口不存在')
  const id = match[1] ? Number(match[1]) : undefined
  if (method === 'GET' && id === undefined) {
    const page = Number(url.searchParams.get('page') || 1)
    const pageSize = Number(url.searchParams.get('pageSize') || 10)
    return reply({
      items: wordRows.slice((page - 1) * pageSize, page * pageSize),
      page,
      pageSize,
      total: wordRows.length,
    })
  }
  const row = wordRows.find((item) => item.id === id)
  if (id !== undefined && !row) return reply(null, 404, 'NOT_FOUND', '敏感词不存在')
  if (method === 'DELETE' && row && !match[2]) {
    wordRows.splice(wordRows.indexOf(row), 1)
    return reply(null)
  }
  if ((method === 'POST' && id === undefined) || (method === 'PATCH' && row)) {
    const body = JSON.parse(String(rawBody)) as { word?: string; enabled?: boolean }
    const updatedAt = new Date().toISOString()
    if (match[2] && row) {
      if (typeof body.enabled !== 'boolean')
        return reply(null, 400, 'VALIDATION_ERROR', '请选择启用状态')
      Object.assign(row, { enabled: body.enabled, updatedAt })
      return reply(row)
    }
    const word = body.word?.trim()
    if (!word || Array.from(word).length > 100)
      return reply(null, 400, 'VALIDATION_ERROR', '敏感词须为 1 至 100 个字符')
    const normalized = word.normalize('NFKC').toLowerCase()
    if (
      wordRows.some(
        (item) => item.id !== id && item.word.normalize('NFKC').toLowerCase() === normalized,
      )
    ) {
      return reply(null, 409, 'CONFLICT', '敏感词已存在')
    }
    const enabled = body.enabled ?? true
    if (row) return reply(Object.assign(row, { word, enabled, updatedAt }))
    const created = { id: nextWordId++, word, enabled, createdAt: updatedAt, updatedAt }
    wordRows.unshift(created)
    return reply(created, 201)
  }
  return reply(null, 404, 'NOT_FOUND', '接口不存在')
}

/** 行为：生成样例榜单周期。实现：以北京自然日推算周一、周日和下周一。 */
function demoWeek() {
  const date = new Date(beijingDay() + 'T00:00:00Z')
  date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7))
  const monday = date.toISOString().slice(0, 10)
  date.setUTCDate(date.getUTCDate() + 6)
  const sunday = date.toISOString().slice(0, 10)
  date.setUTCDate(date.getUTCDate() + 1)
  return { monday, sunday, nextMonday: date.toISOString().slice(0, 10) }
}

/*
行为：为热搜管理页生成本自然周的样例热搜榜。
实现：排除已屏蔽的样例词条，按次数排名，并返回北京时间周一至周日的范围。
*/
function hotSearchDemo(): Response {
  const { monday, sunday } = demoWeek()
  const blocked = new Set(blockedHotTerms.map((item) => item.normalizedTerm))
  const searchedAt = new Date(Date.now() - 37 * 60 * 1000).toISOString()
  const items = hotTermCounts
    .filter((item) => !blocked.has(item.term))
    .sort((left, right) => right.heatCount - left.heatCount)
    .map((item, index) => ({ rank: index + 1, ...item, lastSearchedAt: searchedAt }))
  return reply({
    windowDays: 7,
    windowStartDate: monday,
    windowEndDate: sunday,
    generatedAt: new Date().toISOString(),
    items,
  })
}

/*
行为：在样例会话中模拟已屏蔽词的查询、屏蔽和恢复。
实现：与后端一致地校验 2 至 20 个字符的词条，刷新浏览器后恢复初始样例。
*/
function hotSearchAdminDemo(url: URL, method: string, rawBody?: BodyInit | null): Response {
  const isList = url.pathname.endsWith('/admin/search/hot/blocked')
  if (isList && method === 'GET') return reply({ items: blockedHotTerms })
  if (isList || method !== 'POST') return reply(null, 404, 'NOT_FOUND', '接口不存在')
  const body = JSON.parse(String(rawBody)) as {
    term?: unknown
    blocked?: unknown
    reason?: unknown
  }
  if (typeof body.term !== 'string') return reply(null, 400, 'VALIDATION_ERROR', '热搜词不能为空')
  const normalized = body.term.trim().toLowerCase()
  const length = Array.from(normalized).length
  if (length < 2 || length > 20) {
    return reply(null, 400, 'VALIDATION_ERROR', '热搜屏蔽词长度须在 2–20 个有效字符之间')
  }
  const blocked = body.blocked === true
  const reason = typeof body.reason === 'string' ? body.reason.trim() : ''
  const index = blockedHotTerms.findIndex((item) => item.normalizedTerm === normalized)
  if (index >= 0) blockedHotTerms.splice(index, 1)
  if (blocked) {
    blockedHotTerms.unshift({
      term: body.term,
      normalizedTerm: normalized,
      reason,
      blockedBy: 1,
      createdAt: new Date().toISOString(),
    })
  }
  return reply({ normalizedTerm: normalized, blocked, reason })
}
