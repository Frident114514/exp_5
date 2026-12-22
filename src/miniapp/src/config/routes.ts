/**
 * 页面路由注册表（合并后共 10 个页面）
 *
 * 这里与 `src/pages.json` 一一对应，`tests/routes.spec.ts` 会自动校验：
 * 路径、导航标题、负责人、登录要求任一不一致，测试直接失败。
 *
 * 归属：M05 账号页与首页，M06 作者流程，M07 广场与详情。
 * 新增页面流程：① 本文件登记；② pages.json 增加同路径页面项与标题；③ 新建页面文件。
 */

export type RouteOwner = 'M05' | 'M06' | 'M07'

export interface RouteDefinition {
  /** 以 `/` 开头，与 pages.json 的 `pages[].path` 对应（去掉前导 `/`）。 */
  readonly path: string
  /** 导航栏标题，与 pages.json 的 navigationBarTitleText 保持一致。 */
  readonly title: string
  readonly owner: RouteOwner
  /** true 表示未登录访问时应先引导登录（公开浏览页为 false）。 */
  readonly requiresAuth: boolean
  readonly requiredParams: readonly string[]
  readonly optionalParams: readonly string[]
}

export const ROUTES = {
  home: {
    path: '/pages/home/index',
    title: '多媒体朋友圈',
    owner: 'M05',
    requiresAuth: false,
    requiredParams: [],
    optionalParams: [],
  },
  square: {
    path: '/pages/square/index',
    // 第三周改为底部第一个 tab「首页」，页面内容仍是动态广场。
    title: '首页',
    owner: 'M07',
    requiresAuth: false,
    requiredParams: [],
    // 后续阶段：from/to 为 YYYY-MM-DD 的北京时间自然日，tag 为单个标签。
    optionalParams: ['tag', 'from', 'to'],
  },
  detail: {
    path: '/pages/detail/index',
    title: '动态详情',
    owner: 'M07',
    requiresAuth: false,
    // postId：动态 ID（正整数）。
    requiredParams: ['postId'],
    optionalParams: [],
  },
  publish: {
    path: '/pages/publish/index',
    title: '发布动态',
    owner: 'M06',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  myPosts: {
    path: '/pages/my-posts/index',
    title: '我的动态',
    owner: 'M06',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  edit: {
    path: '/pages/edit/index',
    title: '编辑动态',
    owner: 'M06',
    requiresAuth: true,
    requiredParams: ['postId'],
    optionalParams: [],
  },
  login: {
    path: '/pages/login/index',
    title: '登录',
    owner: 'M05',
    requiresAuth: false,
    requiredParams: [],
    // redirect：登录成功后要返回的站内路径（对应 M05-C04）。
    optionalParams: ['redirect'],
  },
  register: {
    path: '/pages/register/index',
    title: '注册',
    owner: 'M05',
    requiresAuth: false,
    requiredParams: [],
    optionalParams: ['redirect'],
  },
  profile: {
    path: '/pages/profile/index',
    // 第三周改为底部第四个 tab「我的」。
    title: '我的',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  password: {
    path: '/pages/password/index',
    title: '修改密码',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  friends: {
    path: '/pages/friends/index',
    title: '好友',
    owner: 'M05',
    // 第二周新增：好友列表与解除好友，需要登录。
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  friendRequests: {
    path: '/pages/friend-requests/index',
    title: '好友申请',
    owner: 'M05',
    // 收到的待处理申请；切换标签可看发出的申请由页面内状态处理，不走路由参数。
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  userSearch: {
    path: '/pages/user-search/index',
    title: '搜索用户',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  search: {
    path: '/pages/search/index',
    title: '搜索',
    owner: 'M05',
    // 第三周（M03）：站内自然语言搜索与热搜，公开页；`q` 用于从热搜词或外部直接带词打开。
    requiresAuth: false,
    requiredParams: [],
    optionalParams: ['q'],
  },
  friendHub: {
    path: '/pages/friend-hub/index',
    title: '好友',
    owner: 'M05',
    // 第三周新增底部 tab：好友列表、待处理申请与本周推荐集中在此页。
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  interests: {
    path: '/pages/interests/index',
    title: '兴趣与推荐',
    owner: 'M05',
    // 第三周（M01）：兴趣多选、两个推荐开关与本周好友推荐。
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  myRegistrations: {
    path: '/pages/my-registrations/index',
    title: '我的预约与报名',
    owner: 'M05',
    // 第三周（M06）：本人预约与报名记录（待 M06 分支合入 main 后联调）。
    requiresAuth: true,
    requiredParams: [],
    optionalParams: ['appointmentId', 'tab'],
  },
  notifications: {
    path: '/pages/notifications/index',
    title: '消息通知',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  entitySubmit: {
    path: '/pages/entity-submit/index',
    title: '提交条目',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: ['type'],
  },
  entity: {
    path: '/pages/entity/index',
    title: '条目详情',
    owner: 'M05',
    requiresAuth: false,
    requiredParams: ['id'],
    optionalParams: [],
  },
  postcards: {
    path: '/pages/postcards/index',
    title: '记忆明信片',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: ['id'],
  },
  footprint: {
    path: '/pages/footprint/index',
    title: '创作足迹',
    owner: 'M05',
    requiresAuth: true,
    requiredParams: [],
    optionalParams: [],
  },
  rankings: {
    path: '/pages/rankings/index',
    title: '校园榜单',
    owner: 'M05',
    // 第三周（M04）：十大热帖、菜品/老师红黑榜，公开只读。
    requiresAuth: false,
    requiredParams: [],
    optionalParams: [],
  },
  author: {
    path: '/pages/author/index',
    title: '作者主页',
    owner: 'M05',
    // 第 4 周（M01）：作者公开资料 + 作者公开动态，公开只读。
    requiresAuth: false,
    requiredParams: ['userId'],
    optionalParams: [],
  },
} as const satisfies Record<string, RouteDefinition>

export type RouteName = keyof typeof ROUTES
export type RouteParamValue = string | number | undefined
export type RouteParams = Record<string, RouteParamValue>

/**
 * 底部 tabBar 的四个页面（与 pages.json 的 tabBar.list 一致）。
 * 微信要求打开 tab 页必须用 `uni.switchTab`，用 `navigateTo` 会静默失败，
 * 因此跳转统一走 `openRoute`/`isTabRoute`，页面里不手写 navigateTo。
 */
export const TAB_ROUTE_NAMES = ['square', 'friendHub', 'publish', 'search', 'profile'] as const

export type TabRouteName = (typeof TAB_ROUTE_NAMES)[number]

export function isTabRoute(name: RouteName): name is TabRouteName {
  return (TAB_ROUTE_NAMES as readonly string[]).includes(name)
}

export function isRouteName(value: string): value is RouteName {
  return Object.prototype.hasOwnProperty.call(ROUTES, value)
}

export function getRoute(name: RouteName): RouteDefinition {
  return ROUTES[name]
}

/** pages.json 使用的相对路径（去掉前导 `/`）。 */
export function toPagePath(route: RouteDefinition): string {
  return route.path.replace(/^\//, '')
}

/** 拼接可跳转的完整路径，例如 `buildRouteUrl('detail', { postId: 12 })`。 */
export function buildRouteUrl(name: RouteName, params: RouteParams = {}): string {
  const route = getRoute(name)

  for (const key of route.requiredParams) {
    const value = params[key]
    if (value === undefined || value === null || String(value).trim() === '') {
      throw new Error(`路由 ${name} 缺少必填参数：${key}`)
    }
  }

  const search: string[] = []
  for (const [key, rawValue] of Object.entries(params)) {
    if (rawValue === undefined || rawValue === null || String(rawValue).trim() === '') {
      continue
    }
    search.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(rawValue))}`)
  }

  return search.length === 0 ? route.path : `${route.path}?${search.join('&')}`
}

/** 按 path 反查路由，未知路径返回 undefined。 */
export function findRouteByPath(path: string): RouteDefinition | undefined {
  const normalized = path.startsWith('/') ? path : `/${path}`
  return Object.values(ROUTES).find((route) => route.path === normalized)
}
