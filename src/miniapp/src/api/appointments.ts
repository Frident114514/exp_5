/**
 * 预约与报名 · 维护人：M05（页面）
 *
 * 契约：origin/m06-week3 的 specs/contracts/appointments-module.md（M06）。
 * 该分支尚未合入 main，URL 与字段以契约为准；合入前页面调用会 404，按“待联调”处理。
 *
 *   POST   /appointments                                   为本人动态创建预约
 *   GET    /appointments                                   公开列表（已到公开时间、未隐藏）
 *   GET    /appointments/mine                              作者自己的预约
 *   GET    /appointments/registrations/me                  本人参与记录
 *   GET    /appointments/{id}                              详情（未公开时仅作者可见）
 *   PATCH  /appointments/{id}                              修改时间/容量/条件/隐藏
 *   PATCH  /appointments/{id}/status                       作者设置 OPEN/CLOSED/RESOLVED
 *   POST   /appointments/{id}/registrations                提交报名（PENDING）
 *   GET    /appointments/{id}/registrations/me             本人报名
 *   GET    /appointments/{id}/registrations?status          作者分页查看报名
 *   PATCH  /appointments/{id}/registrations/{rid}          审核 APPROVE/REJECT
 *   DELETE /appointments/{id}/registrations/{rid}          报名人或作者取消
 *   POST   /appointments/{id}/inventory-adjustments        追加/减少名额
 *   GET    /appointments/{id}/inventory-adjustments        库存流水
 *
 * 规则：待审核默认不占名额；报名用例必须靠服务端唯一键与事务防重，前端只做防连点。
 */

import { del, get, patch, post } from './http.ts'
import type {
  AppointmentBusinessStatus,
  AppointmentParticipationView,
  AppointmentView,
  CreateAppointmentRequest,
  PageQuery,
  PageResult,
  RegistrationStatus,
  RegistrationView,
  UpdateAppointmentRequest,
} from './types.ts'

export type RegistrationReviewAction = 'APPROVE' | 'REJECT'

export const APPOINTMENT_ENDPOINTS = {
  root: '/appointments',
  mine: '/appointments/mine',
  participations: '/appointments/registrations/me',
  detail: (appointmentId: number) => `/appointments/${appointmentId}`,
  status: (appointmentId: number) => `/appointments/${appointmentId}/status`,
  registrations: (appointmentId: number) => `/appointments/${appointmentId}/registrations`,
  myRegistration: (appointmentId: number) => `/appointments/${appointmentId}/registrations/me`,
  registration: (appointmentId: number, registrationId: number) =>
    `/appointments/${appointmentId}/registrations/${registrationId}`,
  inventory: (appointmentId: number) => `/appointments/${appointmentId}/inventory-adjustments`,
} as const

/** 预约/报名 ID 必须是正整数，避免拼出 /appointments/undefined。 */
export function requireAppointmentId(id: number): number {
  if (!Number.isInteger(id) || id <= 0) {
    throw new Error(`预约 ID 必须是正整数，收到：${String(id)}`)
  }
  return id
}

/** 为本人刚发布的动态创建预约；作者必须等于动态作者。 */
export function createAppointment(input: CreateAppointmentRequest): Promise<AppointmentView> {
  return post<AppointmentView>(APPOINTMENT_ENDPOINTS.root, input)
}

/** 公开预约列表：只返回已到公开时间、未隐藏且动态可见的预约。 */
export function listPublicAppointments(query: PageQuery = {}): Promise<PageResult<AppointmentView>> {
  return get<PageResult<AppointmentView>>(APPOINTMENT_ENDPOINTS.root, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 作者查看自己创建的预约（含未公开）。 */
export function listMyAppointments(query: PageQuery = {}): Promise<PageResult<AppointmentView>> {
  return get<PageResult<AppointmentView>>(APPOINTMENT_ENDPOINTS.mine, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 当前用户提交过的全部报名，包含已结束预约和已处理记录。 */
export function listMyRegistrations(query: PageQuery = {}): Promise<PageResult<AppointmentParticipationView>> {
  return get<PageResult<AppointmentParticipationView>>(APPOINTMENT_ENDPOINTS.participations, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function getAppointment(appointmentId: number): Promise<AppointmentView> {
  return get<AppointmentView>(APPOINTMENT_ENDPOINTS.detail(requireAppointmentId(appointmentId)))
}

/** 修改公开时间、截止时间、容量、条件或隐藏状态。 */
export function updateAppointment(
  appointmentId: number,
  input: UpdateAppointmentRequest,
): Promise<AppointmentView> {
  return patch<AppointmentView>(APPOINTMENT_ENDPOINTS.detail(requireAppointmentId(appointmentId)), input)
}

/** 作者设置业务状态；FULL / DEADLINE_PASSED 由服务端自动计算。 */
export function setAppointmentStatus(
  appointmentId: number,
  status: Extract<AppointmentBusinessStatus, 'OPEN' | 'CLOSED' | 'RESOLVED'>,
): Promise<AppointmentView> {
  return patch<AppointmentView>(APPOINTMENT_ENDPOINTS.status(requireAppointmentId(appointmentId)), { status })
}

/**
 * 提交报名，状态为 PENDING；同一预约重复报名由服务端唯一键拦截。
 * `applicantNote` 为年级、专业、技能等申请资料，仅作作者人工审核依据（最多 1000 字）。
 */
export function registerAppointment(appointmentId: number, applicantNote?: string): Promise<RegistrationView> {
  const note = (applicantNote ?? '').trim()
  return post<RegistrationView>(APPOINTMENT_ENDPOINTS.registrations(requireAppointmentId(appointmentId)), {
    ...(note ? { applicantNote: note } : {}),
  })
}

/** 本人报名；未报名时服务端返回 404，页面用 isNotFound 判定为 null。 */
export function getMyRegistration(appointmentId: number): Promise<RegistrationView> {
  return get<RegistrationView>(APPOINTMENT_ENDPOINTS.myRegistration(requireAppointmentId(appointmentId)))
}

/** 作者分页查看报名，可按状态过滤。 */
export function listRegistrations(
  appointmentId: number,
  status?: RegistrationStatus,
  query: PageQuery = {},
): Promise<PageResult<RegistrationView>> {
  return get<PageResult<RegistrationView>>(APPOINTMENT_ENDPOINTS.registrations(requireAppointmentId(appointmentId)), {
    status,
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 作者审核：仅 PENDING → APPROVED/REJECTED，通过前再次检查名额。 */
export function reviewRegistration(
  appointmentId: number,
  registrationId: number,
  action: RegistrationReviewAction,
): Promise<RegistrationView> {
  return patch<RegistrationView>(
    APPOINTMENT_ENDPOINTS.registration(requireAppointmentId(appointmentId), requireAppointmentId(registrationId)),
    { action },
  )
}

/** 报名人或作者取消；重复取消幂等，已拒绝报名不能取消。 */
export function cancelRegistration(appointmentId: number, registrationId: number): Promise<RegistrationView> {
  return del<RegistrationView>(
    APPOINTMENT_ENDPOINTS.registration(requireAppointmentId(appointmentId), requireAppointmentId(registrationId)),
  )
}

/** 追加/减少名额；任何会导致负数或低于已占名额的调整会被拒绝。 */
export function adjustAppointmentInventory(
  appointmentId: number,
  delta: number,
  reason: string,
): Promise<AppointmentView> {
  return post<AppointmentView>(APPOINTMENT_ENDPOINTS.inventory(requireAppointmentId(appointmentId)), {
    delta,
    reason,
  })
}

/** 第4周：物品库存调整（与报名名额分开管理）。 */
export function adjustItemInventory(
  appointmentId: number,
  delta: number,
  reason: string,
): Promise<{ appointmentId: number; quantity: number; updatedAt: string }> {
  return post<{ appointmentId: number; quantity: number; updatedAt: string }>(
    `/appointments/${requireAppointmentId(appointmentId)}/item-inventory-adjustments`,
    { delta, reason },
  )
}

/** 第4周：作者标记已通过报名者已到位（仅缺人预约，body 为报名者 userId）。 */
export function markAttendance(appointmentId: number, userId: number): Promise<unknown> {
  return post<unknown>(`/appointments/${requireAppointmentId(appointmentId)}/attendance`, { userId })
}
