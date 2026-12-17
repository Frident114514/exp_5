export type UserRole = 'ADMIN' | 'USER'
export type UserStatus = 'ACTIVE' | 'DISABLED'

/** 登录身份由服务端提供，status 和 createdAt 取决于本人信息接口。 */
export interface UserInfo {
  id: number
  account: string
  nickname: string
  role: UserRole
  status?: UserStatus
  createdAt?: string
}

export interface UserRow extends UserInfo {
  status: UserStatus
  createdAt: string
}

export interface LoginResult {
  accessToken: string
  /** 带时区的 ISO 8601 时间，表示服务端令牌到期时刻。 */
  expiresAt: string
  user: UserInfo
}

export type PostKind = 'NORMAL' | 'HELP' | 'HELP_WANTED' | 'LOST_FOUND'
export type AidStatus = 'UNRESOLVED' | 'RESOLVED'

/** 带预约的动态才返回；时间由服务端给出，剩余库存为 0 表示已满。 */
export interface PostAppointment {
  /** 预约开放时间，之前不对非作者公开。 */
  publishAt: string
  deadline: string
  capacity: number
  remainingCount: number
}

export type PostVisibility = 'PUBLIC' | 'SCHEDULED' | 'HIDDEN'
export type BusinessStatus =
  'OPEN' | 'FULL' | 'DEADLINE_PASSED' | 'CLOSED' | 'RESOLVED' | 'UNRESOLVED'

export interface AppointmentDetails {
  pendingCount: number
  approvedCount: number
  remainingCount: number
  itemInventory: number
  conditionVersion: number
  slotPolicyNotice: string
}

export interface PostRow {
  visibilityStatus?: PostVisibility
  businessStatus?: BusinessStatus | null
  id: number
  author: { id: number; nickname: string }
  text: string
  media: { id: number; type: 'IMAGE' | 'VIDEO'; url: string }[]
  tags: string[]
  createdAt: string
  updatedAt: string
  rating: { average: number | null; count: number }
  kind: PostKind
  /** 仅求助动态使用，其他类型为 null。 */
  aidStatus: AidStatus | null
  appointment: PostAppointment | null
}

export interface PageResult<T> {
  items: T[]
  /** API 页码从 1 开始，每页 1–50 条。 */
  page: number
  pageSize: number
  total: number
}

export interface PageQuery {
  page: number
  pageSize: number
}

export interface UserQuery extends PageQuery {
  keyword?: string
}

export interface PostQuery extends UserQuery {
  authorId?: number
  /** 日期按北京时间自然日解释，格式为 YYYY-MM-DD，包含起止日。 */
  from?: string
  to?: string
  tag?: string
  kind?: PostKind
  /** 服务端只在 kind 为 HELP 时使用该条件。 */
  aidStatus?: AidStatus
}

export type CampusEntityType = 'DISH' | 'TEACHER'
export type CampusEntityStatus = 'PENDING' | 'APPROVED' | 'REJECTED'
export type CampusEntityDecision = 'APPROVE' | 'REJECT'

export interface CampusEntity {
  id: number
  type: CampusEntityType
  name: string
  /** 以下区分字段仅菜品使用。 */
  campus: string | null
  cafeteria: string | null
  floor: string | null
  /** 仅老师使用。 */
  department: string | null
  imageUrl: string | null
  locationDescription: string | null
  status: CampusEntityStatus
  rating: { average: number | null; count: number }
}

export interface CampusEntityRow extends CampusEntity {
  rankingEligible?: boolean
  historicalRating?: { average: number | null; count: number }
  submittedBy: number
  createdAt: string
  updatedAt: string
  reviewedBy: number | null
  reviewedAt: string | null
  reviewReason: string | null
}

export interface CampusEntityQuery extends PageQuery {
  type?: CampusEntityType
  status?: CampusEntityStatus
}

export interface CampusRankQuery extends PageQuery {
  type: CampusEntityType
  direction: 'RED' | 'BLACK'
}

export interface CampusRankRow {
  rank: number
  entityId: number
  name: string
  contributionAverage: number
  ratingAverage: number
  ratingCount: number
}

export interface WeeklyRanking {
  weekStart: string
  weekEnd: string
  items: { rank: number; postId: number; score: number }[]
}

export interface StatisticsQuery {
  from?: string
  to?: string
}

export interface StatisticsDay {
  date: string
  newUsers: number
  newPosts: number
  activeUsers: number | null
}

export interface StatisticsResult {
  timezone: 'Asia/Shanghai'
  trackingStartedAt: string
  totals: { userCount: number; postCount: number; commentCount: number; ratingCount: number }
  daily: StatisticsDay[]
}

export interface SensitiveWordInput {
  word: string
  enabled: boolean
}

export interface SensitiveWordRow extends SensitiveWordInput {
  id: number
  createdAt: string
  updatedAt: string
}

export interface HotSearchItem {
  /** 从 1 开始的名次。 */
  rank: number
  term: string
  heatCount: number
  lastSearchedAt: string
}

export interface HotSearchResult {
  windowDays: number
  /** 北京时间自然日，格式为 YYYY-MM-DD，包含起止日。 */
  windowStartDate: string
  windowEndDate: string
  generatedAt: string
  items: HotSearchItem[]
}

export interface BlockedHotTerm {
  term: string
  /** 后端规范化后的词条，恢复时以此为准。 */
  normalizedTerm: string
  reason: string
  blockedBy: number
  createdAt: string
}

export interface HotTermBlockResult {
  normalizedTerm: string
  blocked: boolean
  reason: string
}
