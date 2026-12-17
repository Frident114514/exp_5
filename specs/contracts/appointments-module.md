# 预约/报名模块接口约定

状态：M06 第四周实现（2026-12-16 确认规则）。预约只使用 M02 的 `posts` 动态模型，不创建第二套动态表，也不提供预订、下单或支付。共享环境使用组长电脑上的同一后端与数据库，当前实际库为 MySQL 8.0.41，8.4 仅计划期末隔离验证。

## 已确认规则

- 待审核固定不占名额；`AppointmentView.pendingHoldsSlot` 恒为 `false`，`slotPolicyNotice` 固定返回 `审核通过后才占名额`。
- 审核通过时，在锁定预约行的同一数据库事务内再次校验截止时间、剩余名额和已通过人数；名额不足或已截止返回 409，不得通过。
- 系统自动校验的硬性条件只有五类：已登录、账号正常、报名时间有效、没有重复有效报名、审核通过时仍有名额。
- 年级、专业、技能等没有可靠数据源的条件由申请人在 `applicantNote` 填写并随报名保存；`allowedAccounts`、`allowedUserIds`、`conditionNote` 作为作者审核时的条件快照，不在提交报名时自动拦截。
- 预约条件表保存 `condition_version`，每次实际修改条件递增。新报名使用当前版本；已通过记录保留；待审核记录保留提交时的条件、版本和申请人资料供作者审核。
- 人数上限不能低于已通过人数；剩余名额不得为负。
- 已通过报名取消/退出释放一个名额；待审核取消只关闭申请，不增加名额；重复取消幂等，不重复释放。
- 截止后停止新报名和通过审核，保留已通过记录；缺人预约的待审核记录自动改为 `CLOSED` 并保存 `closeReason`。失物没有默认自动到期时间，由作者标记已找回或关闭。
- 物品库存由作者维护，只表示剩余数量，记录每次变更且不得为负；物品库存与报名名额、容量分开管理。

## 数据字段

预约表 `appointments`：

- `post_id`：关联 `posts(id)`，一条动态最多一个预约。
- `author_id`：预约作者，创建时必须等于动态作者。
- `kind`：`HELP_WANTED`（缺人）或 `LOST_FOUND`（失物）。
- `publish_at`：预约公开时间；当前时间早于该字段时，非作者不可见。
- `deadline`：缺人预约报名截止时间；失物不使用默认到期关闭。
- `capacity`、`approved_count`、`pending_count`、`remaining_count`：人数上限、已通过、待审核、剩余报名名额。
- `visibility_status`：`SCHEDULED`、`PUBLIC`、`HIDDEN`，只表示公开状态。
- `business_status`：`OPEN`、`FULL`、`DEADLINE_PASSED`、`CLOSED`、`RESOLVED`，与公开状态分开保存。
- `allowed_accounts`、`allowed_user_ids`、`condition_note`：条件说明与审核依据。
- `condition_version`：条件版本，从 1 开始。

报名表 `appointment_registrations`：

- `status`：`PENDING`、`APPROVED`、`REJECTED`、`CANCELLED`、`CLOSED`。
- `condition_version`、`submitted_allowed_accounts`、`submitted_allowed_user_ids`、`submitted_condition_note`：提交时条件快照。
- `applicant_note`：申请人填写的年级、专业、技能等资料，最多 1000 字符，仅作人工审核依据。
- `close_reason`：截止、关闭或解决时关闭待审核申请的原因。
- `appointment_id + applicant_id` 唯一；取消、拒绝或关闭后再次报名复用同一记录。

物品库存表：

- `appointment_item_inventories`：`appointment_id` 主键、`quantity` 非负、`updated_at`、`version`。
- `appointment_item_inventory_adjustments`：只追加，记录 `delta`、变更前后数量、原因、操作者和时间。

## 接口

所有响应使用 `{code,data,message}`；分页从 1 开始，`pageSize` 为 1–50。

| 方法与路径 | 权限 | 说明 |
| --- | --- | --- |
| `POST /api/v1/appointments` | 普通用户 | 为本人动态创建预约 |
| `GET /api/v1/appointments` | 公开 | 只返回已公开、未隐藏且动态可见的预约 |
| `GET /api/v1/appointments/mine` | 普通用户 | 作者查看自己的预约 |
| `GET /api/v1/appointments/{id}` | 公开/作者 | 未公开时仅作者可见 |
| `PATCH /api/v1/appointments/{id}` | 作者 | 修改公开/截止时间、容量、条件或隐藏状态；条件变更递增版本 |
| `PATCH /api/v1/appointments/{id}/status` | 作者 | 设置 `OPEN`、`CLOSED`、`RESOLVED`；关闭/解决时关闭待审核申请 |
| `POST /api/v1/appointments/{id}/registrations` | 普通用户 | 提交报名，body 可省略或 `{ "applicantNote": "..." }`，状态为 `PENDING` |
| `GET /api/v1/appointments/{id}/registrations/me` | 普通用户 | 查看本人报名及条件快照、关闭原因 |
| `GET /api/v1/appointments/{id}/registrations` | 作者 | 分页查询报名，可按状态过滤，含 `CLOSED` |
| `PATCH /api/v1/appointments/{id}/registrations/{registrationId}` | 作者 | 审核 `APPROVE`/`REJECT`；通过时校验截止与名额 |
| `DELETE /api/v1/appointments/{id}/registrations/{registrationId}` | 报名人或作者 | 取消报名；仅已通过记录释放名额 |
| `POST /api/v1/appointments/{id}/attendance` | 作者 | 缺人预约标记已通过报名者已到位 |
| `GET /api/v1/appointments/{id}/attendance` | 作者/管理员 | 分页查看到位记录 |
| `POST /api/v1/appointments/{id}/slot-adjustments` | 作者 | 调整报名名额；旧 `/inventory-adjustments` 路径保留为兼容别名 |
| `GET /api/v1/appointments/{id}/slot-adjustments` | 作者 | 查询名额调整流水；旧 `/inventory-adjustments` 路径保留为兼容别名 |
| `POST /api/v1/appointments/{id}/item-inventory-adjustments` | 作者 | body `{ "delta": 1, "reason": "补充物资" }`，维护物品剩余库存 |
| `GET /api/v1/appointments/{id}/item-inventory-adjustments` | 作者 | 分页查询物品库存变更流水 |

## 成功请求示例

创建预约：

```json
{
  "postId": 101,
  "kind": "HELP_WANTED",
  "publishAt": "2026-12-17T08:00:00Z",
  "deadline": "2026-12-18T12:00:00Z",
  "capacity": 6,
  "allowedAccounts": ["student_a"],
  "allowedUserIds": [],
  "conditionNote": "优先软件工程专业，熟悉摄影"
}
```

提交报名（不自动校验专业或技能，由作者审核）：

```json
{
  "applicantNote": "软件工程大三，熟悉摄影和视频剪辑"
}
```

审核通过：

```json
{"action": "APPROVE"}
```

物品库存调整：

```json
{"delta": 2, "reason": "收到捐赠物资"}
```

## 响应补充字段

`AppointmentView` 在第三周字段末尾追加：

- `conditionVersion`：当前条件版本。
- `itemInventory`：物品剩余库存，默认 0。
- `pendingHoldsSlot`：固定 `false`。
- `slotPolicyNotice`：固定 `审核通过后才占名额`。

`RegistrationView` 追加：

- `conditionVersion`、`submittedConditions`、`applicantNote`、`closeReason`。

## 失败语义

- 未登录 401；角色或作者不符 403；动态/预约不可见 404。
- 重复有效报名、已满员、已截止、重复审核非待审核记录：409。
- 审核通过时过期、名额不足或预约终态：409，且待审核记录在截止场景保存 `CLOSED` 与原因。
- 修改人数上限低于已通过人数、库存调整会产生负数：409。
- 非法时间、空原因、超长申请资料或不支持的状态：400。
- 取消已通过报名重复请求返回同一 `CANCELLED` 记录，不再增加名额。

## 第 4 周对外中文状态（M07）

- `AppointmentView` 在 `registrationNotice` 之后追加只读 `statusText`：缺人为 `招募中/已满员/已结束`（到期或 `businessStatus` 为 `CLOSED/RESOLVED/DEADLINE_PASSED` 即已结束；未到期且 `approvedCount >= capacity` 为已满员；其余为招募中），失物为 `寻找中/已找回/已关闭`。内部 `businessStatus` 枚举保留，映射口径与 [mutual-aid-module.md](mutual-aid-module.md) 一致。
- 待审核不占名额，因此待审核人数不参与“已满员”判断。

## 交接给 M05/M08

- M05 页面展示 `slotPolicyNotice`，报名表单提交 `applicantNote`，审核页展示 `submittedConditions` 与 `applicantNote`；物品库存使用新 `item-inventory-adjustments` 接口，不再把名额调整当物品库存。
- M08 后台可读取 `remainingCount`、`itemInventory`、`conditionVersion`、`closed` 报名状态和关闭原因；管理员默认只读。
- 证据与实测记录见 `tests/evidence/M06/appointments/`，联调数据见该目录 `test-data.json`。

## 2026-12-17 跨模块固定样例（M03/M04）

固定作者 `69001`、标签 `m06reg`、关键词 `预约媒体回归`：

| postId | appointmentId | 预期 |
| ---: | ---: | --- |
| 69101 | 69201 | PUBLIC + OPEN，未截止且 remaining=2；仅此条满足“还能报名” |
| 69102 | 69202 | FULL，remaining=0；不满足“还能报名” |
| 69103 | 69203 | deadline 已过，动态状态 DEADLINE_PASSED；不满足“还能报名” |
| 69104 | 69204 | CLOSED；不满足“还能报名” |
| 69105 | 69205 | SCHEDULED + 媒体 69305；公开前不可经动态、作者主页、搜索、媒体摘要或正文读取，公开后可读 |

- M03 自然语言“还能报名/可以报名/仍可报名”必须映射为 M02 `pendingParticipation=true`，不得只靠模型摘要声称可报名；预期只返回 `69101`。当前 `main` 的 M03 解析器尚未包含该结构化字段，为待 M03 接入项。
- M04 个人互动统计/成就：未公开、隐藏、已删除或作者禁用不计入；公开后按同一规则计入；FULL、DEADLINE_PASSED、CLOSED、RESOLVED 仅结束业务，不等于内容删除。
- 完整证据与 JSON 样例：`tests/evidence/M06/week4-regression-2026-12-17/`。
