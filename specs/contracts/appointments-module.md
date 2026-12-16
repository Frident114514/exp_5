# 预约/报名模块接口约定

状态：M06 第三周实现，默认业务规则待梁国浩确认后定稿。预约只使用 M02 的 `posts` 动态模型，不创建第二套动态表，也不提供预订、下单或支付。

> **2026-12-16 已确认（优先于下文旧默认）**：待审核不占名额（固定，不再以开关切换），页面说明“审核通过后才占名额”；通过时在同一数据库事务内校验截止时间与剩余名额再扣减，名额不足不得通过；系统自动校验的硬性条件仅限已登录、账号正常、报名时间有效、没有重复有效报名、通过时仍有名额；年级、专业、技能等无可靠数据来源的条件由申请人填写、作者审核；修改条件对新报名生效，已通过记录保留，待审核记录保留提交时条件版本；人数上限不得低于已通过人数；已通过报名取消或退出释放名额，待审核取消不增加名额，重复操作不得重复释放；截止后停止新报名与通过审核，保留已通过记录，关闭待审核记录并说明原因；物品库存由作者更新、记录变更且不得为负，与报名名额分开管理，不增加订单、支付或库存预定。

## 数据字段

预约表 `appointments` 的关键字段：

- `post_id`：关联 `posts(id)`，一条动态最多一个预约。
- `author_id`：预约作者，创建时必须等于动态作者。
- `kind`：`HELP_WANTED`（缺人）或 `LOST_FOUND`（失物）。
- `publish_at`：预约公开时间；当前时间早于该字段时，非作者不可见。
- `deadline`：报名截止时间。
- `capacity`、`approved_count`、`pending_count`、`remaining_count`：人数上限、已通过、待审核和剩余名额，均非负。
- `visibility_status`：`SCHEDULED`、`PUBLIC`、`HIDDEN`，只表示公开状态。
- `business_status`：`OPEN`、`FULL`、`DEADLINE_PASSED`、`CLOSED`、`RESOLVED`，与公开状态分字段保存。
- `allowed_accounts`、`allowed_user_ids`：可核实的账号/用户 ID 白名单，二者匹配任意一个即可；均为空表示不限制。
- `condition_note`：报名条件说明，最多 500 字符，不作为机器校验条件。

报名表 `appointment_registrations` 使用 `appointment_id + applicant_id` 唯一键；取消或拒绝后再次报名复用同一记录，因此允许重新报名。库存流水表 `appointment_inventory_adjustments` 只追加，不更新或删除。

## 当前默认策略（待确认）

| 问题 | 当前默认 |
| --- | --- |
| 待审核是否占名额 | 默认不占；环境变量 `MOMENTS_RESERVATION_PENDING_HOLDS_SLOT=true` 可切换 |
| 可核实硬性条件 | 账号白名单、用户 ID 白名单；二者为 OR，空集合表示不限 |
| 修改条件对已有报名 | 若新条件会排除任一 `PENDING`/`APPROVED` 报名，修改以 409 拒绝 |
| 库存更新 | 追加式调整流水；`delta` 同时调整容量与剩余量，任何会导致负数或低于已占名额的调整被拒绝 |

## 接口

所有响应使用 `{code,data,message}`。分页从 1 开始，`pageSize` 为 1–50。

| 方法与路径 | 权限 | 说明 |
| --- | --- | --- |
| `POST /api/v1/appointments` | 普通用户 | 为本人动态创建预约 |
| `GET /api/v1/appointments` | 公开 | 只返回已到公开时间、未隐藏且动态可见的预约 |
| `GET /api/v1/appointments/mine` | 普通用户 | 作者查看自己的预约 |
| `GET /api/v1/appointments/{id}` | 公开/作者 | 未公开时仅作者可见 |
| `PATCH /api/v1/appointments/{id}` | 作者 | 修改公开时间、截止时间、容量、条件或隐藏状态 |
| `PATCH /api/v1/appointments/{id}/status` | 作者 | 设置 `OPEN`、`CLOSED` 或 `RESOLVED`；`FULL`/`DEADLINE_PASSED` 自动计算 |
| `POST /api/v1/appointments/{id}/registrations` | 普通用户 | 提交报名，状态为 `PENDING` |
| `GET /api/v1/appointments/{id}/registrations/me` | 普通用户 | 查看本人报名 |
| `GET /api/v1/appointments/{id}/registrations` | 作者 | 分页查询报名，可按 `status` 过滤 |
| `PATCH /api/v1/appointments/{id}/registrations/{registrationId}` | 作者 | 审核，body `{ "action": "APPROVE"|"REJECT" }` |
| `DELETE /api/v1/appointments/{id}/registrations/{registrationId}` | 报名人或作者 | 取消报名并释放名额 |
| `POST /api/v1/appointments/{id}/inventory-adjustments` | 作者 | body `{ "delta": 1, "reason": "追加名额" }` |
| `GET /api/v1/appointments/{id}/inventory-adjustments` | 作者 | 查询库存变更流水 |

## 创建请求示例

```json
{
  "postId": 101,
  "kind": "HELP_WANTED",
  "publishAt": "2026-12-08T08:00:00Z",
  "deadline": "2026-12-09T12:00:00Z",
  "capacity": 6,
  "allowedAccounts": ["student_a"],
  "allowedUserIds": [],
  "conditionNote": "仅限已验证学生账号"
}
```

## 并发与状态规则

- 修改、审核、取消、报名和库存调整按预约 ID 获取单实例本地锁，再对数据库预约行执行悲观写锁；同一预约的写操作串行化。
- 审核只允许 `PENDING → APPROVED/REJECTED`；通过前再次检查容量和剩余名额。
- 报名人取消 `PENDING/APPROVED` 或作者取消时释放对应名额；重复取消为幂等返回，已拒绝报名不能取消。
- 取消已通过报名最多使剩余名额恢复到容量，不产生负数。
- 公开状态和业务状态独立；满员、截止、关闭、解决互不覆盖。
- 公共列表按 M02 `posts`/`users` 的可见性规则过滤；详情调用 M02 `PostAccess.requireVisible`。动态被删除或作者禁用后预约不可见。

## 交接给 M05/M08

- M05 页面使用公开列表/详情、报名和本人报名接口。
- M08 后台当前不在本模块新增管理页；如需管理员管理，先补充管理员权限和审计接口，再接入。
- 所有时间使用 ISO 8601；前端按北京时间展示。