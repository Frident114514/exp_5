# 校园互助模块接口约定（求助 / 缺人 / 失物）

> **2026-12-16 状态口径（优先于下文枚举命名）**：缺人对外状态统一为“招募中／已满员／已结束”——审核通过才占名额，满员后有人退出且未截止恢复“招募中”，到期或作者主动结束为“已结束”且不可重开，继续招募需新发帖；失物统一为“寻找中／已找回／已关闭”——仅发布者可标记找回或关闭，无默认自动到期时间，终态不可撤销，需继续寻找时重新发帖；状态修改、报名与取消均由服务端校验，重复请求不得重复扣减或释放名额。求助“未解决／已解决、已解决不可重开”不变。内部枚举可按语义映射，对外文案与接口状态字段以本节中文状态名为准。

状态：M07 王誉第三周后端实现，流程问题已由王誉确认（见“决策记录”）。本模块只做服务端，不实现小程序或后台页面；缺人/失物复用 M06 的预约与报名能力，不新建第二套报名表。

## 范围

- 求助：作者把“未解决”改为“已解决”，已解决不可重开；同一问题再次出现只能发布新动态。
- 缺人：人数需求、已报名、已到位、缺口状态的计算与接口。
- 失物：按确认的状态机把 `OPEN` 改为 `RESOLVED` 或 `CLOSED`，终态不可重开。
- 动态筛选：与 M02 约定 `kind`、`aidStatus`、`status` 参数；`status` 使用中文对外状态并可按类型组合查询；“未解决”只作用于求助。
- 状态查询：公开单条/批量；M08 只读管理列表与操作记录。

## 决策记录（2026-12-09，王誉确认）

| 问题 | 结论 |
| --- | --- |
| 求助创建方式 | `POST /posts` 带 `kind=HELP`，与发帖同一事务补建 `help_requests`；失败整体回滚 |
| 缺人“已到位” | 仅作者标记已通过（APPROVED）的报名者；重复标记幂等 |
| 缺口公式 | 同时给 `registrationGap` 与 `arrivalGap`，`gapStatus` 以到位为准 |
| 失物状态 | 仅作者 `OPEN` → `RESOLVED`/`CLOSED`；终态不可重开；不做认领申请与自动过期 |
| “未解决”筛选 | 只在 `kind=HELP` 时应用 `aidStatus`；缺人、失物、普通动态不受影响 |
| M08 管理范围 | 只读列表 + 操作记录；不提供处理/下架写接口 |
| 迁移编号 | `V9__mutual_aid.sql`（V8 已被 M06 appointments 占用） |
| M06 四项默认规则 | 不改动，沿用 `appointments-module.md` |

## 数据字段

### posts（M02 表，M07 只写状态列）

- `kind`：`NORMAL`（默认）、`HELP`、`HELP_WANTED`、`LOST_FOUND`。创建后不可修改。
- `aid_status`：仅 `kind=HELP` 时有值，`UNRESOLVED` / `RESOLVED`；其余分类恒为 `NULL`。

### help_requests

- `post_id` 主键并外键 `posts(id)`，一条动态最多一条求助记录。
- `status`：`UNRESOLVED` / `RESOLVED`；CHECK 约束保证 `RESOLVED` 必须同时有 `resolved_at`、`resolved_by`。
- `resolved_at`、`resolved_by`、`created_at`、`updated_at`、`version`。

### appointment_attendance（缺人“已到位”）

- `appointment_id + user_id` 唯一，每人每预约最多一行；`marked_by` 记录标记人，`created_at` 记录时间。
- `arrivedCount` 由该表统计，不额外维护计数字段。

### mutual_aid_operation_logs（只追加）

- `post_id`、`actor_id`、`action`、`from_status`、`to_status`、`detail`、`created_at`。
- `action`：`CREATE_HELP`、`RESOLVE_HELP`、`RESOLVE_LOST_FOUND`、`CLOSE_LOST_FOUND`、`MARK_ARRIVED`。
- 与状态变更同事务写入；没有更新或删除入口。

## 状态机

### 求助（`kind=HELP`）

```text
UNRESOLVED ──RESOLVE（作者）──▶ RESOLVED（终态，无 REOPEN）
```

再次 `RESOLVE` 返回 409；没有“重新打开”接口。删除动态或被禁用作者的求助查询、更新一律 404。

### 缺人（`kind=HELP_WANTED`）

业务状态仍由 `appointments.business_status` 决定，报名/审核/取消/名额完全复用 M06：

- `requiredCount = capacity`
- `registeredCount = approvedCount`（已审核通过的报名人数）
- `arrivedCount` = `appointment_attendance` 中该预约的记录数
- `registrationGap = max(0, capacity - approvedCount)`
- `arrivalGap = max(0, capacity - arrivedCount)`
- `gapStatus`：
  - `OPEN`：还缺报名（`approvedCount < capacity`）
  - `FILLED`：报名已满但未全部到位
  - `COMPLETE`：到位人数达到需求
  - `CLOSED`：`CLOSED` 或 `DEADLINE_PASSED`
  - `RESOLVED`：`RESOLVED`

已到位只能标记状态为 `APPROVED` 的报名者；重复标记返回原记录且不重复写日志。

### 失物（`kind=LOST_FOUND`）

```text
OPEN ──RESOLVE（作者）──▶ RESOLVED（终态）
  └──CLOSE（作者）──────▶ CLOSED（终态）
```

- 失物不使用 `FULL`、`DEADLINE_PASSED`；`refreshStatus` 对失物只保持 `OPEN`，状态只由作者操作改变。
- 不做“认领人提交申请 + 作者确认”，也不做 N 天自动关闭。
- 终态后再次操作返回 409；删除动态或禁用作者返回 404。

### 对外中文状态（`statusText`）与 `status` 筛选（2026-12-17，第 4 周）

- 内部字段保留：`helpStatus`/`aidStatus`、`businessStatus`、`gapStatus` 继续按原枚举输出，供旧调用方与回归测试使用。
- 所有互助视图末尾追加只读中文状态 `statusText`：`HelpRequestView`、`MutualAidPostView`、`AdminPostView`（互助管理列表）、`AppointmentView`、`PostView`（公开列表/详情/本人动态/管理动态列表）。普通动态的 `statusText` 为 `null`。
- M02 第四周已在 `PostView` 提供 `visibilityStatus`（公开状态）与 `businessStatus`（内部生效状态）；`statusText` 追加在它们之后，由 `businessStatus` 按类型映射。`GET /posts` 的 `status` 与 M02 的 `businessStatus` 可同时使用，条件取交集。
- `statusText` 的生效规则：
  - 求助：`UNRESOLVED → 未解决`，`RESOLVED → 已解决`。
  - 缺人：`businessStatus` 为 `CLOSED`、`RESOLVED`、`DEADLINE_PASSED`，或已到 `deadline` → `已结束`；未到期且 `approvedCount >= capacity` → `已满员`；其余 → `招募中`。待审核不占名额，不参与“已满员”判断。
  - 失物：`CLOSED → 已关闭`，`RESOLVED → 已找回`，其余（`OPEN`）→ `寻找中`；失物不按 `deadline` 自动结束。
- 状态以服务端计算的生效结果为准，不新增数据库列；`statusText` 由生效状态即时映射，不依赖 M06 是否已刷新保存的 `business_status` 列。
- `GET /api/v1/posts` 新增可选参数 `status`：
  - 标准中文值为：求助 `未解决/已解决`；缺人 `招募中/已满员/已结束`；失物 `寻找中/已找回/已关闭`。也兼容对应内部值：求助 `UNRESOLVED/RESOLVED`；缺人 `OPEN/FULL/DEADLINE_PASSED/CLOSED/RESOLVED`；失物 `OPEN/RESOLVED/CLOSED`。
  - 中文状态名在省略 `kind` 时可以推断 `kind`（例如 `status=已找回` 等价于 `kind=LOST_FOUND&status=已找回`）；内部值省略 `kind` 时无法消歧，返回 400。
  - 状态与 `kind` 不匹配、取值非法、`aidStatus` 与 `status` 矛盾，均返回 400。
  - 旧 `unresolved=true` 保留：不指定 `kind` 时只返回未解决求助；`kind=HELP` 时只返回未解决求助；`kind=HELP_WANTED/LOST_FOUND/NORMAL` 时忽略，不误伤其他类型。
- `GET /api/v1/admin/mutual-aid/posts` 的 `status` 同样接受中文值（省略 `kind` 时可推断）；`GET /api/v1/admin/posts` 也接受 `status` 并在每条动态输出 `statusText`。
- `gapStatus` 仍只表示“到位缺口”维度；`COMPLETE`（全到位）不映射为对外业务状态。

## 接口

统一响应 `{code,data,message}`；分页从 1 开始，`pageSize` 1–50；时间 ISO 8601（UTC，前端按北京时间展示）。

| 方法与路径 | 权限 | 说明 |
| --- | --- | --- |
| `POST /api/v1/posts`（body 增加 `kind`） | 普通用户 | 发布互助动态；`HELP` 同事务建 `help_requests` |
| `GET /api/v1/posts?kind=&aidStatus=&status=` | 公开 | “未解决”只作用于求助；`status` 支持求助/缺人/失物三态中文筛选 |
| `GET /api/v1/help-requests/{postId}` | 公开 | 单条求助状态，不可见动态 404 |
| `GET /api/v1/help-requests?postIds=1,2,3` | 公开 | 批量，最多 100 条；不可见项省略 |
| `PATCH /api/v1/help-requests/{postId}/status` | 作者 | body `{"action":"RESOLVE"}`；仅 UNRESOLVED → RESOLVED |
| `POST /api/v1/appointments/{id}/attendance` | 作者 | body `{"userId":7}`；仅 APPROVED 报名者，幂等 |
| `GET /api/v1/appointments/{id}/attendance` | 作者/管理员 | 分页查看到位记录 |
| `PATCH /api/v1/mutual-aid/posts/{postId}/status` | 作者 | 失物 `{"action":"RESOLVE"}` 或 `{"action":"CLOSE"}` |
| `GET /api/v1/mutual-aid/posts/{postId}` | 公开 | 聚合状态：分类、状态、人数、缺口、可执行操作 |
| `POST /api/v1/mutual-aid/posts/statuses` | 公开 | body `{"postIds":[1,2]}`，供 M05 列表；最多 100 条 |
| `GET /api/v1/admin/mutual-aid/posts` | 管理员 | 只读列表，可按 `kind`、`status` 过滤 |
| `GET /api/v1/admin/mutual-aid/logs` | 管理员 | 只读操作记录，可按 `postId` 过滤 |

预约相关接口（创建、报名、审核、取消、容量、库存流水）保持 `appointments-module.md` 的定义，本模块只新增字段与两个到位接口。

## 示例

### 发布求助

```http
POST /api/v1/posts
Authorization: Bearer <token>

{"text":"图书馆三楼捡到一张校园卡","tags":["失物"],"kind":"HELP"}
```

```json
{"code":"OK","data":{"id":101},"message":""}
```

### 标记求助已解决

```http
PATCH /api/v1/help-requests/101/status
Authorization: Bearer <token>

{"action":"RESOLVE"}
```

```json
{"code":"OK","data":{"postId":101,"status":"RESOLVED","resolvedAt":"2026-12-09T02:00:00Z","resolvedBy":7,"createdAt":"2026-12-09T01:00:00Z","updatedAt":"2026-12-09T02:00:00Z","statusText":"已解决"},"message":""}
```

再次提交同一请求：HTTP 409，`{"code":"CONFLICT","data":null,"message":"求助已解决，不能重新打开；请发布新动态"}`。

### 缺人聚合状态

```http
GET /api/v1/mutual-aid/posts/102
```

```json
{"code":"OK","data":{"postId":102,"authorId":7,"kind":"HELP_WANTED","helpStatus":null,"aidStatus":null,"appointmentId":31,"businessStatus":"OPEN","capacity":6,"approvedCount":2,"arrivedCount":1,"registrationGap":4,"arrivalGap":5,"gapStatus":"OPEN","actions":[],"statusText":"招募中"},"message":""}
```

作者本人查看时 `actions` 会包含可执行动作；公开访客为 `[]`。

### 标记已到位

```http
POST /api/v1/appointments/31/attendance
Authorization: Bearer <token>

{"userId":7}
```

```json
{"code":"OK","data":{"appointmentId":31,"userId":7,"markedBy":1,"createdAt":"2026-12-09T03:00:00Z"},"message":""}
```

### 失物状态

```http
PATCH /api/v1/mutual-aid/posts/103/status
Authorization: Bearer <token>

{"action":"CLOSE"}
```

```json
{"code":"OK","data":{"postId":103,"authorId":7,"kind":"LOST_FOUND","helpStatus":null,"aidStatus":null,"appointmentId":32,"businessStatus":"CLOSED","capacity":1,"approvedCount":0,"arrivedCount":0,"registrationGap":1,"arrivalGap":1,"gapStatus":"CLOSED","actions":[],"statusText":"已关闭"},"message":""}
```

### 管理列表

```http
GET /api/v1/posts?kind=LOST_FOUND&status=已找回&page=1&pageSize=10
GET /api/v1/admin/mutual-aid/posts?kind=LOST_FOUND&status=寻找中&page=1&pageSize=10
GET /api/v1/admin/mutual-aid/logs?postId=101&page=1&pageSize=10
```

`GET /admin/mutual-aid/posts` 的 `status` 也兼容内部值，例如 `kind=LOST_FOUND&status=OPEN` 等价于 `status=寻找中`。

## 错误码

| HTTP | code | 触发条件 |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | `kind`/`aidStatus`/`status` 取值非法或彼此矛盾、`postIds` 为空或超过 100 条、分页越界、动态不是对应分类 |
| 401 | `UNAUTHENTICATED` | 未登录调用写接口 |
| 403 | `FORBIDDEN` | 非作者改状态、非作者/非管理员查到位记录、普通用户访问管理接口 |
| 404 | `NOT_FOUND` | 动态已删除、作者被禁用、求助或失物记录不存在、报名记录不存在 |
| 409 | `CONFLICT` | 求助已解决再次标记、失物终态再操作、标记非 APPROVED 报名者、预约已关闭/已解决 |
| 503 | `SERVICE_UNAVAILABLE` | 到位登记组件未装配（仅独立测试装配会出现） |

## 并发与一致性

- 求助状态写入使用 `help_requests` 行锁；更新 `help_requests`、`posts.aid_status` 和操作记录在同一事务。
- 到位登记依赖 `appointment_attendance` 唯一键，重复或并发登记只会保留一行，不重复写日志。
- 缺人报名、审核、取消仍使用 M06 的本地锁 + 行锁，本模块不新增锁，也不改名额公式。
- 失物状态经由 `AppointmentService.setStatus` 加锁更新，终态在服务层与实体层双重拦截。

## 迁移与兼容

- 迁移文件：`src/backend/src/main/resources/db/migration/V9__mutual_aid.sql`，包含 `posts` 两列、三张新表及 CHECK 约束。
- 对 M02 的改动：`PostEntity` 增加 `kind`/`aidStatus`，`PostPayloadParser` 接受 `kind`，`PostFilter`/`PostSpecifications`/`PostController` 增加 `kind`、`aidStatus` 过滤，`PostView` 增加两个只读字段。不带新参数时行为与原来完全一致。
- 第 4 周改动：不新增迁移（V11 已被 M01 占用、V12 已被 M04 占用、V13 已被 M06 占用，后续从 V14 开始）；`PostFilter`/`PostController` 增加 `status` 筛选，`PostView` 末尾追加 `statusText`，`AppointmentView`/互助视图末尾追加 `statusText`；旧字段与旧参数保留，`unresolved` 仅对求助生效，显式选择缺人/失物/普通动态时忽略。
- 对 M06 的改动：`AppointmentView` 末尾新增 `arrivedCount`、`registrationGap`、`arrivalGap`、`gapStatus`（旧字段保留）；`setStatus` 增加终态拦截；失物不再自动进入 `FULL`/`DEADLINE_PASSED`。M06 的 16 项基线测试不受影响。
- 未证实部分：M02 是否接受在 `posts` 上加列需 M02 复核；若 M02 改为 `mutual_aid_posts` 方案，本模块只改查询与迁移，接口不变。
