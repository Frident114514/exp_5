import { beijingDay, calendarDay } from './calendar'
import { ApiError, isRecord } from './http'
import type { HttpClient } from './http'
import type {
  AppointmentDetails,
  CampusRankQuery,
  CampusRankRow,
  WeeklyRanking,
  CampusEntityDecision,
  CampusEntityQuery,
  CampusEntityRow,
  CampusEntityStatus,
  BlockedHotTerm,
  HotSearchItem,
  HotSearchResult,
  HotTermBlockResult,
  LoginResult,
  PageQuery,
  PageResult,
  PostQuery,
  PostRow,
  SensitiveWordInput,
  SensitiveWordRow,
  StatisticsQuery,
  StatisticsResult,
  UserInfo,
  UserQuery,
  UserRow,
} from './models'

/*
行为：拒绝不符合已约定形状的网络数据。
实现：统一抛出响应格式错误，避免把缺失字段当作空数据或查询成功。
*/
function invalidResponse(): never {
  throw new ApiError('暂时无法读取返回的数据，请刷新重试', 200, 'INVALID_RESPONSE')
}

/*
行为：判断 ID 或计数是否为安全整数。
实现：要求整数可精确表示，ID 下界为 1，计数下界由调用方指定。
*/
function isInteger(input: unknown, minimum = 1): input is number {
  return typeof input === 'number' && Number.isSafeInteger(input) && input >= minimum
}

/*
行为：识别接口中的带时区时间。
实现：同时检查 ISO 时间的时区后缀和浏览器解析结果。
*/
export function isTimestamp(input: unknown): input is string {
  return (
    typeof input === 'string' &&
    /T.*(?:Z|[+-]\d{2}:\d{2})$/.test(input) &&
    Number.isFinite(Date.parse(input))
  )
}

/*
行为：解析登录或本人信息中的基本资料。
实现：校验所需字段、角色和可选状态，只返回前端使用的字段。
*/
export function readUserInfo(input: unknown): UserInfo {
  if (
    !isRecord(input) ||
    !isInteger(input.id) ||
    typeof input.account !== 'string' ||
    typeof input.nickname !== 'string' ||
    (input.role !== 'ADMIN' && input.role !== 'USER') ||
    (input.status !== undefined && input.status !== 'ACTIVE' && input.status !== 'DISABLED') ||
    (input.createdAt !== undefined && !isTimestamp(input.createdAt))
  ) {
    return invalidResponse()
  }
  return {
    id: input.id,
    account: input.account,
    nickname: input.nickname,
    role: input.role,
    status: input.status,
    createdAt: input.createdAt,
  }
}

/*
行为：解析用户表格所需的状态与注册时间。
实现：在基本资料校验后要求列表专用字段完整。
*/
function readUserRow(input: unknown): UserRow {
  const user = readUserInfo(input)
  if (!user.status || !user.createdAt) return invalidResponse()
  return { ...user, status: user.status, createdAt: user.createdAt }
}

/** 行为：校验评分摘要。实现：接受空均分，计数须为非负整数。 */
function isRating(value: unknown): value is PostRow['rating'] {
  return (
    isRecord(value) &&
    isInteger(value.count, 0) &&
    (value.average === null ||
      (typeof value.average === 'number' &&
        Number.isFinite(value.average) &&
        value.average >= 1 &&
        value.average <= 5))
  )
}

/*
行为：解析已有 M02 动态视图。
实现：检查作者、媒体、标签、时间和评分形状，保留接口原始业务字段。
*/
function readPostRow(input: unknown): PostRow {
  const kind = isRecord(input) ? input.kind : undefined
  const aidStatus = isRecord(input) ? input.aidStatus : undefined
  if (
    !isRecord(input) ||
    !isInteger(input.id) ||
    !isRecord(input.author) ||
    !isInteger(input.author.id) ||
    typeof input.author.nickname !== 'string' ||
    typeof input.text !== 'string' ||
    !Array.isArray(input.media) ||
    !Array.isArray(input.tags) ||
    !input.tags.every((tag) => typeof tag === 'string') ||
    !isTimestamp(input.createdAt) ||
    !isTimestamp(input.updatedAt) ||
    !isRating(input.rating) ||
    (input.visibilityStatus != null &&
      !['PUBLIC', 'SCHEDULED', 'HIDDEN'].includes(String(input.visibilityStatus))) ||
    (input.businessStatus != null &&
      !['OPEN', 'FULL', 'DEADLINE_PASSED', 'CLOSED', 'RESOLVED', 'UNRESOLVED'].includes(
        String(input.businessStatus),
      )) ||
    (kind !== 'NORMAL' && kind !== 'HELP' && kind !== 'HELP_WANTED' && kind !== 'LOST_FOUND') ||
    (aidStatus !== null &&
      aidStatus !== undefined &&
      aidStatus !== 'UNRESOLVED' &&
      aidStatus !== 'RESOLVED')
  ) {
    return invalidResponse()
  }
  const media = input.media.map((item: unknown): PostRow['media'][number] => {
    if (
      !isRecord(item) ||
      !isInteger(item.id) ||
      (item.type !== 'IMAGE' && item.type !== 'VIDEO') ||
      typeof item.url !== 'string'
    ) {
      return invalidResponse()
    }
    return { id: item.id, type: item.type, url: item.url }
  })
  return {
    id: input.id,
    author: { id: input.author.id, nickname: input.author.nickname },
    text: input.text,
    media,
    tags: input.tags,
    createdAt: input.createdAt,
    updatedAt: input.updatedAt,
    rating: { average: input.rating.average, count: input.rating.count },
    kind,
    aidStatus: aidStatus ?? null,
    visibilityStatus: (input.visibilityStatus as PostRow['visibilityStatus']) ?? undefined,
    businessStatus: input.businessStatus as PostRow['businessStatus'],
    appointment: readAppointment(
      [input.publishAt, input.deadline, input.capacity, input.remainingCount].some(
        (value) => value != null,
      )
        ? input
        : input.appointment,
    ),
  }
}

/*
行为：解析管理端动态附带的预约信息。
实现：没有预约时返回 null；有时间、名额和剩余库存时逐项校验，剩余量不能超过名额。
*/
function readAppointment(input: unknown): PostRow['appointment'] {
  if (input === null || input === undefined) return null
  if (
    !isRecord(input) ||
    !isTimestamp(input.publishAt) ||
    !isTimestamp(input.deadline) ||
    !isInteger(input.capacity) ||
    !isInteger(input.remainingCount, 0) ||
    input.remainingCount > input.capacity
  ) {
    return invalidResponse()
  }
  return {
    publishAt: input.publishAt,
    deadline: input.deadline,
    capacity: input.capacity,
    remainingCount: input.remainingCount,
  }
}

/*
行为：解析菜品或老师条目及其审核信息。
实现：核对类型、状态、区分字段和评分摘要，审核人和审核时间必须同时存在或同时为空。
*/
function readCampusEntityRow(input: unknown): CampusEntityRow {
  const optionalText = (value: unknown) =>
    value === null || value === undefined ? null : typeof value === 'string' ? value : undefined
  if (
    !isRecord(input) ||
    !isRecord(input.entity) ||
    !isInteger(input.entity.id) ||
    (input.entity.type !== 'DISH' && input.entity.type !== 'TEACHER') ||
    typeof input.entity.name !== 'string' ||
    !input.entity.name.trim() ||
    !['PENDING', 'APPROVED', 'REJECTED'].includes(String(input.entity.status)) ||
    !isRating(input.entity.rating) ||
    !isInteger(input.submittedBy) ||
    !isTimestamp(input.createdAt) ||
    !isTimestamp(input.updatedAt) ||
    (input.reviewedBy !== null && input.reviewedBy !== undefined && !isInteger(input.reviewedBy)) ||
    (input.reviewedAt !== null &&
      input.reviewedAt !== undefined &&
      !isTimestamp(input.reviewedAt)) ||
    (input.reviewedBy != null) !== (input.reviewedAt != null) ||
    (input.reviewReason !== null && typeof input.reviewReason !== 'string')
  ) {
    return invalidResponse()
  }
  const history = input.entity.historicalRating
  if (history != null && !isRating(history)) return invalidResponse()
  if (input.entity.rankingEligible != null && typeof input.entity.rankingEligible !== 'boolean')
    return invalidResponse()
  const text = [
    input.entity.campus,
    input.entity.cafeteria,
    input.entity.floor,
    input.entity.department,
    input.entity.imageUrl,
    input.entity.locationDescription,
    input.reviewReason,
  ].map(optionalText)
  if (text.includes(undefined)) return invalidResponse()
  return {
    id: input.entity.id,
    type: input.entity.type,
    name: input.entity.name,
    campus: text[0] ?? null,
    cafeteria: text[1] ?? null,
    floor: text[2] ?? null,
    department: text[3] ?? null,
    imageUrl: text[4] ?? null,
    locationDescription: text[5] ?? null,
    status: input.entity.status as CampusEntityStatus,
    rating: { average: input.entity.rating.average, count: input.entity.rating.count },
    rankingEligible:
      typeof input.entity.rankingEligible === 'boolean' ? input.entity.rankingEligible : undefined,
    historicalRating: history ?? undefined,
    submittedBy: input.submittedBy,
    createdAt: input.createdAt,
    updatedAt: input.updatedAt,
    reviewedBy: input.reviewedBy ?? null,
    reviewedAt: input.reviewedAt ?? null,
    reviewReason: text[6] ?? null,
  }
}

/*
行为：解析分页响应并核对所请求页码。
实现：验证页大小、总数和记录数组，逐条调用业务对象解析器。
*/
function readPage<T>(
  input: unknown,
  query: PageQuery,
  readItem: (item: unknown) => T,
): PageResult<T> {
  if (
    !isRecord(input) ||
    !Array.isArray(input.items) ||
    input.page !== query.page ||
    input.pageSize !== query.pageSize ||
    !isInteger(input.page) ||
    !isInteger(input.pageSize) ||
    input.pageSize > 50 ||
    !isInteger(input.total, 0) ||
    input.items.length > input.pageSize ||
    input.items.length > input.total
  ) {
    return invalidResponse()
  }
  return {
    items: input.items.map(readItem),
    page: input.page,
    pageSize: input.pageSize,
    total: input.total,
  }
}

/*
行为：解析可供编辑的敏感词词条。
实现：核对标识、显示文本、启用状态和时间戳。
*/
function readSensitiveWord(input: unknown): SensitiveWordRow {
  if (
    !isRecord(input) ||
    !isInteger(input.id) ||
    typeof input.word !== 'string' ||
    !input.word.trim() ||
    typeof input.enabled !== 'boolean' ||
    !isTimestamp(input.createdAt) ||
    !isTimestamp(input.updatedAt)
  )
    return invalidResponse()
  return {
    id: input.id,
    word: input.word,
    enabled: input.enabled,
    createdAt: input.createdAt,
    updatedAt: input.updatedAt,
  }
}

/*
行为：解析总量与每日统计，保留真实的零值与历史缺口。
实现：校验北京时区、连续日期、查询边界以及统计启用前后的活跃数据。
*/
function readStatistics(input: unknown, query: StatisticsQuery): StatisticsResult {
  if (
    !isRecord(input) ||
    input.timezone !== 'Asia/Shanghai' ||
    !isTimestamp(input.trackingStartedAt) ||
    !isRecord(input.totals) ||
    !Array.isArray(input.daily) ||
    input.daily.length > 366
  )
    return invalidResponse()
  const { userCount, postCount, commentCount, ratingCount } = input.totals
  if (
    !isInteger(userCount, 0) ||
    !isInteger(postCount, 0) ||
    !isInteger(commentCount, 0) ||
    !isInteger(ratingCount, 0)
  ) {
    return invalidResponse()
  }
  const trackingDay = beijingDay(new Date(input.trackingStartedAt))
  let previousDay: number | null = null
  const daily = input.daily.map((item: unknown) => {
    if (
      !isRecord(item) ||
      typeof item.date !== 'string' ||
      !isInteger(item.newUsers, 0) ||
      !isInteger(item.newPosts, 0) ||
      (item.date < trackingDay ? item.activeUsers !== null : !isInteger(item.activeUsers, 0))
    )
      return invalidResponse()
    const day = calendarDay(item.date)
    if (day === null || (previousDay !== null && day !== previousDay + 1)) return invalidResponse()
    previousDay = day
    return {
      date: item.date,
      newUsers: item.newUsers,
      newPosts: item.newPosts,
      activeUsers: item.activeUsers as number | null,
    }
  })
  if (
    daily.length &&
    ((query.from && daily[0]?.date !== query.from) || (query.to && daily.at(-1)?.date !== query.to))
  ) {
    return invalidResponse()
  }
  return {
    timezone: input.timezone,
    trackingStartedAt: input.trackingStartedAt,
    totals: { userCount, postCount, commentCount, ratingCount },
    daily,
  }
}

/*
行为：建立管理后台的认证、查询与管理操作。
实现：以统一请求入口访问现有契约，并在网络边界解析业务对象。
*/
export function createAdminApi(http: HttpClient) {
  /*
  行为：解析热搜词条的公共字段。
  实现：名次、次数和时间为正数或有效时间，词条不能为空白。
  */
  function readHotTerm(
    input: unknown,
  ): Pick<HotSearchItem, 'term' | 'heatCount' | 'lastSearchedAt'> {
    if (
      !isRecord(input) ||
      typeof input.term !== 'string' ||
      !input.term.trim() ||
      !isInteger(input.heatCount, 0) ||
      !isTimestamp(input.lastSearchedAt)
    )
      return invalidResponse()
    return { term: input.term, heatCount: input.heatCount, lastSearchedAt: input.lastSearchedAt }
  }

  /*
  行为：提交账号密码并读取登录结果。
  实现：使用公开 POST 请求，校验令牌、有效期与用户资料。
  */
  async function login(
    account: string,
    password: string,
    signal?: AbortSignal,
  ): Promise<LoginResult> {
    const result = await http.request('/auth/login', {
      method: 'POST',
      body: { account, password },
      public: true,
      signal,
    })
    if (
      !isRecord(result) ||
      typeof result.accessToken !== 'string' ||
      !result.accessToken.trim() ||
      !isTimestamp(result.expiresAt)
    ) {
      return invalidResponse()
    }
    return {
      accessToken: result.accessToken,
      expiresAt: result.expiresAt,
      user: readUserInfo(result.user),
    }
  }

  /*
  行为：向服务端复核当前登录身份。
  实现：调用本人信息端点，返回经解析的用户资料。
  */
  async function getMe(signal?: AbortSignal): Promise<UserInfo> {
    return readUserInfo(await http.request('/users/me', { signal }))
  }

  /*
  行为：按关键词与分页查询用户。
  实现：发送服务端查询条件，解析用户列表与分页，取消信号由查询状态持有。
  */
  async function listUsers(query: UserQuery, signal?: AbortSignal): Promise<PageResult<UserRow>> {
    const result = await http.request('/admin/users', { query: { ...query }, signal })
    return readPage(result, query, readUserRow)
  }

  /*
  行为：按作者、日期、标签、关键词与分页查询动态。
  实现：沿用 M02 查询参数，解析动态列表与分页。
  */
  async function listPosts(query: PostQuery, signal?: AbortSignal): Promise<PageResult<PostRow>> {
    const result = await http.request('/admin/posts', { query: { ...query }, signal })
    return readPage(result, query, readPostRow)
  }

  /*
  行为：发送管理写请求并确认后端已处理。
  实现：只接受约定的 200 / OK / data:null，其他成功形状也视为结果未确认。
  */
  async function deleteResource(path: string, signal?: AbortSignal): Promise<void> {
    const data = await http.request(path, { method: 'DELETE', expectedStatus: 200, signal })
    if (data !== null) invalidResponse()
  }

  /*
  行为：逻辑禁用指定普通用户。
  实现：携带管理员会话调用用户管理端点。
  */
  function disableUser(id: number, signal?: AbortSignal): Promise<void> {
    return deleteResource(`/admin/users/${id}`, signal)
  }

  /*
  行为：删除指定动态。
  实现：调用管理员动态端点，后续查询读取最新的可见列表。
  */
  function deletePost(id: number, signal?: AbortSignal): Promise<void> {
    return deleteResource(`/admin/posts/${id}`, signal)
  }

  /*
  行为：分页读取待审核、已通过或已拒绝的菜品和老师条目。
  实现：沿用统一分页协议，逐项校验条目和审核信息。
  */
  async function listCampusEntities(
    query: CampusEntityQuery,
    signal?: AbortSignal,
  ): Promise<PageResult<CampusEntityRow>> {
    const result = await http.request('/admin/campus-entities', { query: { ...query }, signal })
    return readPage(result, query, readCampusEntityRow)
  }

  /*
  行为：通过或拒绝一个待审核条目。
  实现：通过时不发送 reason；拒绝时携带理由，并核对返回的编号和状态。
  */
  async function reviewCampusEntity(
    id: number,
    decision: CampusEntityDecision,
    reason: string,
    signal?: AbortSignal,
  ): Promise<void> {
    const data = await http.request(`/admin/campus-entities/${id}/review`, {
      method: 'POST',
      body: decision === 'REJECT' ? { decision, reason } : { decision },
      signal,
    })
    if (
      !isRecord(data) ||
      data.id !== id ||
      data.status !== (decision === 'APPROVE' ? 'APPROVED' : 'REJECTED')
    ) {
      invalidResponse()
    }
  }

  /*
  行为：为当前账号提交原密码和新密码。
  实现：只接受约定的 200 / OK / data:null，401 使用改密专用提示。
  */
  async function changePassword(
    oldPassword: string,
    newPassword: string,
    signal?: AbortSignal,
  ): Promise<void> {
    const data = await http.request('/users/me/password', {
      method: 'PUT',
      body: { oldPassword, newPassword },
      expectedStatus: 200,
      unauthorizedNotice: '密码未修改。请重新登录，并核对原密码。',
      signal,
    })
    if (data !== null) invalidResponse()
  }

  /*
  行为：加载指定北京日期范围内的平台统计。
  实现：把日期原字符串交给服务端，校验返回的总量和每日数据。
  */
  async function getStatistics(
    query: StatisticsQuery,
    signal?: AbortSignal,
  ): Promise<StatisticsResult> {
    const data = await http.request('/admin/statistics', { query: { ...query }, signal })
    return readStatistics(data, query)
  }

  /*
  行为：按页读取敏感词。
  实现：沿用统一分页协议并逐项校验响应字段。
  */
  async function listSensitiveWords(
    query: PageQuery,
    signal?: AbortSignal,
  ): Promise<PageResult<SensitiveWordRow>> {
    const data = await http.request('/admin/sensitive-words', { query: { ...query }, signal })
    return readPage(data, query, readSensitiveWord)
  }

  /*
  行为：新增敏感词并确认后端已保存。
  实现：提交词条和启用状态，只接受 201 和有效词条响应。
  */
  async function createSensitiveWord(
    input: SensitiveWordInput,
    signal?: AbortSignal,
  ): Promise<SensitiveWordRow> {
    return readSensitiveWord(
      await http.request('/admin/sensitive-words', {
        method: 'POST',
        body: input,
        expectedStatus: 201,
        signal,
      }),
    )
  }

  /*
  行为：保存现有词条的正文和启用状态。
  实现：使用词条 PATCH 端点，核对返回 ID 与操作目标一致。
  */
  async function editSensitiveWord(
    id: number,
    input: SensitiveWordInput,
    signal?: AbortSignal,
  ): Promise<void> {
    const row = readSensitiveWord(
      await http.request(`/admin/sensitive-words/${id}`, {
        method: 'PATCH',
        body: input,
        expectedStatus: 200,
        signal,
      }),
    )
    if (row.id !== id) invalidResponse()
  }

  /*
  行为：切换词条是否参与检查。
  实现：专用状态端点只接收 enabled，核对返回值确认状态已改变。
  */
  async function setSensitiveWordEnabled(
    id: number,
    enabled: boolean,
    signal?: AbortSignal,
  ): Promise<void> {
    const row = readSensitiveWord(
      await http.request(`/admin/sensitive-words/${id}/status`, {
        method: 'PATCH',
        body: { enabled },
        expectedStatus: 200,
        signal,
      }),
    )
    if (row.id !== id || row.enabled !== enabled) invalidResponse()
  }

  /*
  行为：删除敏感词记录。
  实现：与其他管理删除共用成功响应校验。
  */
  function deleteSensitiveWord(id: number, signal?: AbortSignal): Promise<void> {
    return deleteResource(`/admin/sensitive-words/${id}`, signal)
  }

  /*
  行为：读取公开的十大热搜。
  实现：核对统计范围与名次连续性，返回后端给出的排名和次数。
  */
  async function getHotSearches(signal?: AbortSignal): Promise<HotSearchResult> {
    const input = await http.request('/search/hot', { signal })
    if (
      !isRecord(input) ||
      !isInteger(input.windowDays) ||
      typeof input.windowStartDate !== 'string' ||
      typeof input.windowEndDate !== 'string' ||
      !isTimestamp(input.generatedAt) ||
      !Array.isArray(input.items) ||
      input.items.length > 50
    )
      return invalidResponse()
    const items = input.items.map((item: unknown, index: number): HotSearchItem => {
      if (!isRecord(item) || item.rank !== index + 1) return invalidResponse()
      return { rank: item.rank, ...readHotTerm(item) }
    })
    return {
      windowDays: input.windowDays,
      windowStartDate: input.windowStartDate,
      windowEndDate: input.windowEndDate,
      generatedAt: input.generatedAt,
      items,
    }
  }

  /*
  行为：读取管理员已屏蔽的热搜词。
  实现：仅管理员可用，逐项校验原因、操作者和屏蔽时间。
  */
  async function listBlockedHotTerms(signal?: AbortSignal): Promise<BlockedHotTerm[]> {
    const input = await http.request('/admin/search/hot/blocked', { signal })
    if (!isRecord(input) || !Array.isArray(input.items)) return invalidResponse()
    return input.items.map((item: unknown): BlockedHotTerm => {
      if (
        !isRecord(item) ||
        typeof item.term !== 'string' ||
        typeof item.normalizedTerm !== 'string' ||
        !item.normalizedTerm.trim() ||
        typeof item.reason !== 'string' ||
        !isInteger(item.blockedBy) ||
        !isTimestamp(item.createdAt)
      )
        return invalidResponse()
      return {
        term: item.term,
        normalizedTerm: item.normalizedTerm,
        reason: item.reason,
        blockedBy: item.blockedBy,
        createdAt: item.createdAt,
      }
    })
  }

  /*
  行为：屏蔽或恢复一个热搜词。
  实现：始终明确提交 blocked，并核对返回状态与请求一致，避免漏传字段被当作恢复。
  */
  async function setHotTermBlocked(
    term: string,
    blocked: boolean,
    reason: string,
    signal?: AbortSignal,
  ): Promise<HotTermBlockResult> {
    const input = await http.request('/admin/search/hot/block', {
      method: 'POST',
      body: { term, blocked, reason },
      signal,
    })
    if (
      !isRecord(input) ||
      typeof input.normalizedTerm !== 'string' ||
      !input.normalizedTerm.trim() ||
      input.blocked !== blocked ||
      typeof input.reason !== 'string'
    )
      return invalidResponse()
    return { normalizedTerm: input.normalizedTerm, blocked, reason: input.reason }
  }

  /** 行为：读取打开的动态对应的报名概况。实现：先取得预约 ID，再核对详情所属动态。 */
  async function getAppointmentDetails(
    postId: number,
    signal?: AbortSignal,
  ): Promise<AppointmentDetails> {
    const link = await http.request(`/mutual-aid/posts/${postId}`, { signal })
    if (!isRecord(link) || link.postId !== postId || !isInteger(link.appointmentId))
      return invalidResponse()
    const data = await http.request(`/appointments/${link.appointmentId}`, { signal })
    if (
      !isRecord(data) ||
      data.id !== link.appointmentId ||
      data.postId !== postId ||
      !isInteger(data.pendingCount, 0) ||
      !isInteger(data.approvedCount, 0) ||
      !isInteger(data.remainingCount, 0) ||
      !isInteger(data.itemInventory, 0) ||
      !isInteger(data.conditionVersion) ||
      typeof data.slotPolicyNotice !== 'string'
    )
      return invalidResponse()
    return {
      pendingCount: data.pendingCount,
      approvedCount: data.approvedCount,
      remainingCount: data.remainingCount,
      itemInventory: data.itemInventory,
      conditionVersion: data.conditionVersion,
      slotPolicyNotice: data.slotPolicyNotice,
    }
  }

  /** 行为：查询当前月榜。实现：沿用后端排序、五人门槛和分页信息。 */
  async function listCampusRanks(
    query: CampusRankQuery,
    signal?: AbortSignal,
  ): Promise<PageResult<CampusRankRow>> {
    const data = await http.request('/rankings/campus', { query: { ...query }, signal })
    return readPage(data, query, (row) => {
      if (
        !isRecord(row) ||
        !isInteger(row.rank) ||
        !isRecord(row.entity) ||
        !isInteger(row.entity.id) ||
        row.entity.type !== query.type ||
        typeof row.entity.name !== 'string' ||
        !row.entity.name.trim() ||
        !isInteger(row.ratingCount, 5) ||
        typeof row.ratingAverage !== 'number' ||
        !Number.isFinite(row.ratingAverage) ||
        row.ratingAverage < 1 ||
        row.ratingAverage > 5 ||
        typeof row.contributionAverage !== 'number' ||
        !Number.isFinite(row.contributionAverage)
      )
        return invalidResponse()
      return {
        rank: row.rank,
        entityId: row.entity.id,
        name: row.entity.name,
        contributionAverage: row.contributionAverage,
        ratingAverage: row.ratingAverage,
        ratingCount: row.ratingCount,
      }
    })
  }

  /** 行为：读取本周热帖。实现：验证七天区间并保留服务端返回的名次及分数。 */
  async function getWeeklyRanking(signal?: AbortSignal): Promise<WeeklyRanking> {
    const data = await http.request('/rankings/posts/weekly', { signal })
    if (
      !isRecord(data) ||
      typeof data.weekStart !== 'string' ||
      typeof data.weekEnd !== 'string' ||
      !Array.isArray(data.items) ||
      data.items.length > 10
    )
      return invalidResponse()
    const start = calendarDay(data.weekStart)
    if (start === null || calendarDay(data.weekEnd) !== start + 7) return invalidResponse()
    const items = data.items.map((row: unknown) => {
      if (
        !isRecord(row) ||
        !isInteger(row.rank) ||
        !isInteger(row.postId) ||
        typeof row.score !== 'number' ||
        !Number.isSafeInteger(row.score)
      )
        return invalidResponse()
      return { rank: row.rank, postId: row.postId, score: row.score }
    })
    return { weekStart: data.weekStart, weekEnd: data.weekEnd, items }
  }

  return {
    getAppointmentDetails,
    listCampusRanks,
    getWeeklyRanking,
    login,
    getMe,
    listUsers,
    listPosts,
    disableUser,
    deletePost,
    changePassword,
    getStatistics,
    listSensitiveWords,
    createSensitiveWord,
    editSensitiveWord,
    setSensitiveWordEnabled,
    deleteSensitiveWord,
    getHotSearches,
    listBlockedHotTerms,
    setHotTermBlocked,
    listCampusEntities,
    reviewCampusEntity,
  }
}

export type AdminApi = ReturnType<typeof createAdminApi>
