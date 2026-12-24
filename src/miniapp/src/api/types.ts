/**
 * 小程序端跨端数据契约
 *
 * 本文件合并了 M05（账号/请求层）、M06（作者流程）、M07（广场/详情）三套历史定义：
 *   - M06 的命名（ApiEnvelope、PageView、PostView、PostApi、CreatePostRequest…）保留为独立声明或别名；
 *   - M07 的命名（ApiResponse、PageResult、PostSummary、PostDetail、MediaItem、API_ERROR_CODES）保留；
 *   - 两者形状相同的类型用 `type` 别名统一，字段以 specs/contracts/api.md 为准，不为迁就命名而改服务端响应。
 * 修改字段前先改契约文档，再同步这里与三个使用方。
 */

/* ------------------------------------------------------------------ 响应信封 */

/** M06 用：已确认 code === SUCCESS_CODE 之后读取 data。 */
export interface ApiEnvelope<T> {
  code: string
  data: T
  message: string
}

/** M07 用：失败时 data 为 null，调用方需自行判空。 */
export interface ApiResponse<T> {
  code: string
  data: T | null
  message: string
}

export const SUCCESS_CODE = 'OK'

/* ------------------------------------------------------------------ 账号（M05） */

export type UserRole = 'USER' | 'ADMIN'
export type UserStatus = 'ACTIVE' | 'DISABLED'

/** 登录用户与本人资料共用的对象形状。 */
export interface AuthUser {
  id: number
  account: string
  nickname: string
  role: UserRole
  status?: UserStatus
  createdAt?: string
  /** 站内相对路径，如 /api/v1/avatars/{uuid}；可为空。 */
  avatarUrl?: string | null
}

/** `POST /auth/login` 请求体。 */
export interface LoginRequest {
  account: string
  password: string
}

/** `POST /auth/login` 响应数据：令牌有效期 12 小时。 */
export interface LoginResult {
  accessToken: string
  /** 带时区的 ISO 8601 字符串。 */
  expiresAt: string
  user: AuthUser
}

/** `POST /auth/register` 请求体；角色由服务端固定为 USER。 */
export interface RegisterRequest {
  account: string
  password: string
  nickname: string
}

export type RegisterResult = AuthUser

/** `PUT /users/me/password` 请求体（字段名待 M01 最终确认，见契约 Q1）。 */
export interface ChangePasswordRequest {
  oldPassword: string
  newPassword: string
}

/** 登录令牌有效期（小时）。 */
export const TOKEN_EXPIRE_HOURS = 12

/** 本地登录态缓存键；改版时递增版本号使旧缓存失效。 */
export const AUTH_STORAGE_KEY = 'moments.auth.v1'

/**
 * M06 的 `api/session.ts` 使用的兼容键。
 * 登录态只有一个来源（stores/auth），写入时同步两份、清理时一起删，
 * 避免作者页和账号页各读一套令牌。
 */
export const AUTH_SESSION_COMPAT_KEY = 'moments.auth.session'

/* ------------------------------------------------------------------ 动态与媒体 */

/** 作者摘要（M07 命名）。 */
export interface Author {
  id: number
  nickname: string
  avatarUrl?: string | null
}

/** M06 对作者摘要的历史命名。 */
export type PostAuthor = Author

export type MediaType = 'IMAGE' | 'VIDEO'

/** 媒体项（M07 命名）；`url` 形如 /api/v1/media/33/content。 */
export interface MediaItem {
  id: number
  type: MediaType
  url: string
  /** 列表封面/缩略图：图片为缩略图，视频为封面；缺省时回退 url。 */
  previewUrl?: string | null
}

/** M06 对媒体项的历史命名。 */
export type PostMedia = MediaItem

/** 评分摘要：无评分时 average 为 null、count 为 0，页面显示“暂无评分”。 */
export interface RatingSummary {
  average: number | null
  count: number
}

/**
 * 动态（列表项）。列表与详情当前同形状；`updatedAt` 为必填，
 * 保留给编辑页与后续“编辑时间”展示。
 */
export interface PostSummary {
  id: number
  author: Author
  text: string
  media: MediaItem[]
  tags: string[]
  /** ISO 8601，北京时间的展示由 utils/format 统一处理。 */
  createdAt: string
  updatedAt: string
  rating: RatingSummary
  /** M02 week3 起返回；旧服务端可能缺省，页面按 NORMAL 处理。 */
  kind?: PostKind
  /** 仅 kind=HELP 时有值。 */
  aidStatus?: AidStatus | null
  /** 互动摘要（M02 week4 统一批量返回）；旧服务端缺省时按 0/false 处理。 */
  likeCount?: number
  commentCount?: number
  liked?: boolean
  /** 当前用户对该动态的评分（1–5），未评分或未登录为 null。 */
  myRating?: number | null
  /** PUBLIC / SCHEDULED / HIDDEN；旧服务端缺省。 */
  visibilityStatus?: 'PUBLIC' | 'SCHEDULED' | 'HIDDEN'
  /** 业务状态（求助/失物/缺人/预约），已公开普通动态为 null。 */
  businessStatus?: string | null
  /** M07 第4周追加的服务端中文生效状态（普通动态为 null）；旧后端缺省时前端自行推导。 */
  statusText?: string | null
}

/** 详情（`GET /posts/{postId}`），当前与列表项同形状。 */
export type PostDetail = PostSummary

/** M06 的历史命名（作者流程里大量使用）。 */
export type PostView = PostSummary

/** 通用别名，供新代码使用。 */
export type Post = PostSummary

/* ------------------------------------------------------------------ 分页 */

export interface PageResult<T> {
  items: T[]
  page: number
  pageSize: number
  total: number
}

/** M06 的历史命名。 */
export type PageView<T> = PageResult<T>

/** 分页查询参数：page 从 1 开始，pageSize 默认 10、最大 50。 */
export interface PageQuery {
  page?: number
  pageSize?: number
}

export const PAGE_QUERY_DEFAULTS = {
  page: 1,
  pageSize: 10,
  maxPageSize: 50,
} as const

/** 公开列表查询：日期按北京时间自然日筛选，`from` 不得晚于 `to`。 */
export interface PostListQuery extends PageQuery {
  from?: string
  to?: string
  tag?: string
}

/* ------------------------------------------------------------------ 写操作（M06） */

/** `POST /posts` 成功返回。 */
export interface CreatedPost {
  id: number
}

export interface CreatePostRequest {
  text: string
  mediaIds: number[]
  tags: string[]
  clientRequestId?: string
  /** 第4周：普通动态/求助/缺人/失物；缺省 NORMAL。缺人、失物发布后还需创建预约。 */
  kind?: PostKind
}

/** PATCH 语义：省略的字段保持不变，不能为了改文字而顺带发空数组。 */
export interface EditPostRequest {
  text?: string
  mediaIds?: number[]
  tags?: string[]
}

/** M06 作者流程使用的接口集合（真实/模拟实现都实现它）。 */
export interface PostApi {
  create(input: CreatePostRequest): Promise<CreatedPost>
  edit(postId: number, input: EditPostRequest): Promise<PostView>
  delete(postId: number): Promise<void>
  detail(postId: number): Promise<PostView>
  mine(page: number, pageSize: number): Promise<PageView<PostView>>
}

/* ------------------------------------------------------------------ 互动与媒体上传（后续阶段） */

/** 评论图片摘要；`url`/`thumbnailUrl` 为站内路径或完整地址。 */
export interface CommentImage {
  id: number
  url: string
  thumbnailUrl?: string | null
  width?: number | null
  height?: number | null
}

export interface Comment {
  id: number
  author: Author
  content: string
  createdAt: string
  /** 第 4 周追加：0–3 张带图评论的图片；旧后端省略时按空数组处理。 */
  images?: CommentImage[]
}

export interface CommentPayload {
  content: string
  imageIds?: number[]
  clientRequestId?: string
}

export interface RatingPayload {
  score: number
}

export interface RatingResult {
  rating: RatingSummary
  myScore: number | null
}

/** `POST /media` 成功返回，`mediaId` 用于发布动态时的 mediaIds。 */
export interface MediaUploadResult {
  mediaId: number
  type: MediaType
  url: string
  mimeType?: string
  size?: number
  status?: string
  createdAt?: string
}

/* ------------------------------------------------------------------ 资料与作者（M01 week4） */

/** `GET /users/{id}/profile` 返回的作者公开资料，不含账号等敏感字段。 */
export interface PublicProfile {
  id: number
  nickname: string
  avatarUrl?: string | null
}

/* ------------------------------------------------------------------ 帖子互动（M04 week4） */

/** `PUT /posts/{postId}/rating` 成功返回：本人评分与最新评分摘要。 */
export interface PostRatingResult {
  score: number
  rating: RatingSummary
}

/** 本人累计互动称号；每系列只返回当前最高一级。 */
export interface PostStatsBadge {
  code: 'LIKES' | 'COMMENTS' | 'RATING' | string
  name: string
  level: number
  currentValue: number
  nextThreshold: number | null
}

/** `GET /users/me/post-stats`：仅本人可见的累计有效互动与成就。 */
export interface MyPostStats {
  totalLikes: number
  totalComments: number
  rating: RatingSummary
  ratingCount: number
  badges: PostStatsBadge[]
}

/** `POST /search/post-suggestions` 返回：仅建议、不自动采用。 */
export interface PostSuggestionResult {
  engineMode?: string
  fallbackReason?: string | null
  autoApplied: boolean
  suggestedText?: string | null
  suggestedTags: string[]
  reason?: string
}

/* ------------------------------------------------------------------ 错误 */

/** 与 specs/contracts/api.md「错误与权限边界」一致的服务端错误码。 */
export const API_ERROR_CODES = {
  VALIDATION_ERROR: 'VALIDATION_ERROR',
  UNAUTHENTICATED: 'UNAUTHENTICATED',
  FORBIDDEN: 'FORBIDDEN',
  NOT_FOUND: 'NOT_FOUND',
  CONFLICT: 'CONFLICT',
  FILE_TOO_LARGE: 'FILE_TOO_LARGE',
  UNSUPPORTED_MEDIA_TYPE: 'UNSUPPORTED_MEDIA_TYPE',
} as const

/**
 * 前端可遇到的错误码：服务端 7 个 + 请求层归一出来的网络/依赖/未知错误。
 * 用并集而不是拆分，避免各成员加错误码时互相冲突。
 */
export type ApiErrorCode =
  | (typeof API_ERROR_CODES)[keyof typeof API_ERROR_CODES]
  | 'NETWORK_ERROR'
  | 'UNKNOWN_ERROR'
  | 'DEPENDENCY_UNAVAILABLE'

/** M05 请求层抛出的错误；`message` 可直接展示。 */
export interface ApiError {
  /** HTTP 状态码，网络异常时为 0。 */
  status: number
  code: ApiErrorCode
  message: string
}

/** M06 作者流程使用的错误类型（保持 instanceof 语义）。 */
export class PostApiError extends Error {
  readonly code: ApiErrorCode

  constructor(code: ApiErrorCode, message: string) {
    super(message)
    this.name = 'PostApiError'
    this.code = code
  }
}

/* ------------------------------------------------------------------ 工具 */

export function isAdmin(user: AuthUser | null | undefined): boolean {
  return user?.role === 'ADMIN'
}

/* ==================================================================
 * 第三周新增业务类型（M02 广场/M06 预约/M07 互助/M03 搜索/M01 兴趣）
 *
 * 契约来源（按成员个人分支的最新提交）：
 *   - M02 origin/feature/m02-week3  specs/contracts/m02-week3-feed.md
 *   - M06 origin/m06-week3          specs/contracts/appointments-module.md
 *   - M07 origin/feature/wy-week3-mutual-aid specs/contracts/mutual-aid-module.md
 *   - M03 main                      specs/contracts/m03-search-hot.md
 *   - M01 main                      specs/contracts/m01-interests-recommendations.md
 * ================================================================== */

/** 动态业务类型（M02 week3）；创建后不可修改。 */
export type PostKind = 'NORMAL' | 'HELP' | 'HELP_WANTED' | 'LOST_FOUND'

/** 求助状态，仅 `kind=HELP` 时有值；已解决为终态。 */
export type AidStatus = 'UNRESOLVED' | 'RESOLVED'

/** 广场排序口径（M02 week3）：推荐 / 最新 / 最热。 */
export type FeedSort = 'LATEST' | 'HOT' | 'RECOMMENDED'

/* ------------------------------------------------------------------ 预约与报名（M06） */

export type AppointmentKind = 'HELP_WANTED' | 'LOST_FOUND'
export type AppointmentVisibility = 'SCHEDULED' | 'PUBLIC' | 'HIDDEN'
export type AppointmentBusinessStatus =
  | 'OPEN'
  | 'FULL'
  | 'DEADLINE_PASSED'
  | 'CLOSED'
  | 'RESOLVED'
export type RegistrationStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | 'CLOSED'
export type RegistrationCancelSource = 'APPLICANT' | 'AUTHOR'
export type MutualAidGapStatus = 'OPEN' | 'FILLED' | 'COMPLETE' | 'CLOSED' | 'RESOLVED'

/** 可核实的报名条件：账号白名单与用户 ID 白名单为 OR，空集合表示不限。 */
export interface AppointmentConditions {
  allowedAccounts: string[]
  allowedUserIds: number[]
  conditionNote: string | null
}

/** `GET /appointments/{id}` 等接口的预约视图。 */
export interface AppointmentView {
  id: number
  postId: number
  postText?: string | null
  authorId: number
  kind: AppointmentKind
  /** ISO 8601；非作者在 publishAt 之前不可见。 */
  publishAt: string
  deadline: string
  capacity: number
  approvedCount: number
  pendingCount: number
  remainingCount: number
  visibilityStatus: AppointmentVisibility
  businessStatus: AppointmentBusinessStatus
  conditions: AppointmentConditions
  createdAt: string
  updatedAt: string
  /** M07 在视图末尾追加，未合入 M06 分支时应视为缺省。 */
  arrivedCount?: number
  registrationGap?: number
  arrivalGap?: number
  gapStatus?: MutualAidGapStatus
  /** M06 第4周追加字段（旧后端缺省时按默认处理）。 */
  conditionVersion?: number
  itemInventory?: number
  pendingHoldsSlot?: boolean
  slotPolicyNotice?: string | null
  registrationNotice?: string | null
  /** M07 第4周追加的中文生效状态。 */
  statusText?: string | null
}

/** 报名记录。 */
export interface RegistrationView {
  id: number
  appointmentId: number
  applicantId: number
  status: RegistrationStatus
  cancelSource: RegistrationCancelSource | null
  createdAt: string
  reviewedAt: string | null
  cancelledAt: string | null
  updatedAt: string
  /** M06 第4周追加：提交时的条件快照、申请资料与关闭原因。 */
  conditionVersion?: number
  submittedConditions?: AppointmentConditions | null
  applicantNote?: string | null
  closeReason?: string | null
  statusText?: string | null
}

/** 当前用户参与的预约、动态摘要与本人报名记录。 */
export interface AppointmentParticipationView {
  appointment: AppointmentView | null
  registration: RegistrationView
  postText: string | null
}

export type NotificationType =
  | 'POST_LIKE'
  | 'POST_COMMENT'
  | 'POST_RATING'
  | 'REGISTRATION_SUBMITTED'
  | 'REGISTRATION_CANCELLED'
  | 'REGISTRATION_APPROVED'
  | 'REGISTRATION_REJECTED'
  | 'REGISTRATION_CLOSED'

/** 当前账号收到的动态互动或报名处理消息。 */
export interface NotificationView {
  id: number
  type: NotificationType
  postId: number
  actorNickname: string
  actorId: number
  postText: string | null
  appointmentId: number | null
  registrationId: number | null
  registrationStatus: RegistrationStatus | null
  createdAt: string
  readAt: string | null
}

/** `POST /appointments` 请求体。 */
export interface CreateAppointmentRequest {
  postId: number
  kind: AppointmentKind
  publishAt: string
  deadline: string
  capacity: number
  allowedAccounts?: string[]
  allowedUserIds?: number[]
  conditionNote?: string
}

/** `PATCH /appointments/{id}`：省略字段保持不变。 */
export interface UpdateAppointmentRequest {
  publishAt?: string
  deadline?: string
  capacity?: number
  allowedAccounts?: string[]
  allowedUserIds?: number[]
  conditionNote?: string
  hidden?: boolean
}

/* ------------------------------------------------------------------ 校园互助（M07） */

/** `GET /mutual-aid/posts/{postId}` 聚合状态。 */
export interface MutualAidStatusView {
  postId: number
  authorId: number
  kind: PostKind
  helpStatus: AidStatus | null
  aidStatus: AidStatus | null
  appointmentId: number | null
  businessStatus: AppointmentBusinessStatus | null
  capacity: number | null
  approvedCount: number | null
  arrivedCount: number | null
  registrationGap: number | null
  arrivalGap: number | null
  gapStatus: MutualAidGapStatus | null
  /** 仅作者可见的可执行动作，公开访客为空数组。 */
  actions: string[]
  /** M07 第4周追加的中文生效状态。 */
  statusText?: string | null
}

/* ------------------------------------------------------------------ 搜索与热搜（M03） */

export type SearchTargetType = 'POST' | 'DISH' | 'TEACHER'
export type SearchEngineMode = 'LLM' | 'FALLBACK_KEYWORD' | 'KEYWORD'
export type SearchContentType = 'ALL' | 'TEXT' | 'IMAGE' | 'VIDEO'
export type SearchMode = 'AUTO' | 'KEYWORD'

/** 自然语言检索解析出的结构化条件；模型不生成 SQL。 */
export interface ParsedSearchIntent {
  keyword: string | null
  tag: string | null
  dateFrom: string | null
  dateTo: string | null
  contentType: SearchContentType | null
  targetTypes: SearchTargetType[]
  hotTerm: string | null
  intentSummary: string | null
}

/** 搜索结果项：`openPath` 为服务端建议跳转路径，前端仍以同一路由表校验。 */
export interface SearchItem {
  targetType: SearchTargetType
  targetId: number
  title: string
  excerpt: string | null
  coverUrl: string | null
  durationSeconds: number | null
  tags: string[]
  matchReason: string | null
  openPath: string
  author: Author | null
  createdAt: string
}

/** `GET/POST /search/natural` 响应。 */
export interface SearchResult {
  displayText?: string
  query: string
  engineMode: SearchEngineMode
  fallbackReason: string | null
  parsedIntent: ParsedSearchIntent | null
  /** 第 4 周追加：EMPTY/OK/TIMEOUT_FALLBACK/DEGRADED_FALLBACK，仅用于诊断，不展示。 */
  status?: string
  items: SearchItem[]
  page: number
  pageSize: number
  total: number
  empty: boolean
  emptyMessage: string | null
}

export interface HotSearchTerm {
  rank: number
  term: string
  heatCount: number
  lastSearchedAt: string | null
}

/** `GET /search/hot`：滚动 7 天、游客不计数、Top 10。 */
export interface HotSearchResult {
  windowDays: number
  windowStartDate: string
  windowEndDate: string
  generatedAt: string
  items: HotSearchTerm[]
}

/** 菜品/老师关联候选；只读，用户确认后才随发帖提交。 */
export interface EntitySuggestion {
  targetType: Extract<SearchTargetType, 'DISH' | 'TEACHER'>
  entityId: number
  name: string
  subTitle: string | null
  reason: string | null
  confidence: number
}

export interface EntitySuggestionResult {
  engineMode: SearchEngineMode
  fallbackReason: string | null
  autoSaved: boolean
  suggestions: EntitySuggestion[]
}

/* ------------------------------------------------------------------ 兴趣与推荐（M01） */

export interface InterestItem {
  id: number
  name: string
  category: string
}

/** `GET /interests`：固定目录，最多选 12 项。 */
export interface InterestCatalog {
  items: InterestItem[]
  maxSelected: number
}

/** `GET/PUT /users/me/interests`。 */
export interface InterestSelection {
  tagIds: number[]
}

/** 两个独立开关，默认均为 true。 */
export interface RecommendationSettings {
  receiveRecommendations: boolean
  allowBeingRecommended: boolean
}

/** 每周好友推荐；不暴露共同好友名单。 */
export interface FriendRecommendation {
  user: AuthUser
  mutualFriendCount: number
  tagSimilarity: number
  reasons: string[]
}

export interface FriendRecommendationResult {
  weekStart: string
  generatedAt: string | null
  items: FriendRecommendation[]
  /** 本周剩余候选全部处理完；系统不自动关闭“接收好友推荐”。 */
  exhausted?: boolean
  message?: string | null
}
