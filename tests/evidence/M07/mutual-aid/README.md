# M07 第三周校园互助后端验证记录

日期：2026-12-09  
范围：求助状态、缺人已到位/缺口、失物状态机、`kind`/`aidStatus` 筛选、状态查询与管理查看、操作记录。按本周任务不实现小程序或后台页面。

## 已交付

- 后端模块：`src/backend/src/main/java/edu/szu/moments/mutualaid/`（求助、到位、失物状态机、聚合查询、管理接口、操作记录）。
- 预约模块增量：`ArrivalRegistry`、`AppointmentService.markArrived/listAttendance`、`AppointmentView` 新增 `arrivedCount`/`registrationGap`/`arrivalGap`/`gapStatus`、`setStatus` 终态拦截、失物不再进入 `FULL`/`DEADLINE_PASSED`。
- 动态模块增量：`PostEntity.kind/aidStatus`、`PostPayloadParser` 接受 `kind`、`PostFilter`/`PostSpecifications`/`PostController` 支持 `kind`、`aidStatus`、`PostView` 增加两个只读字段、`PostAccess.snapshot/setAidStatus`。
- 数据库迁移：`V9__mutual_aid.sql`（`posts` 两列、`help_requests`、`appointment_attendance`、`mutual_aid_operation_logs` 及 CHECK/唯一约束）。
- 接口约定：[mutual-aid-module.md](../../../specs/contracts/mutual-aid-module.md)，含决策记录、状态机、示例与错误码。
- 联调数据：同目录 `test-data.json`；Surefire 文本报告见 `surefire/`。

## 已执行测试

环境：Windows 10、Maven Wrapper 3.9.9、H2 2.3.232（内存库）。**JDK 用 25.0.1**：本机未安装 JDK 21，工程仍按 `<java.version>21</java.version>` 编译到 21 字节码；正式验收应回到 Java 21。

受控环境（DSH 沙箱）下 Mockito 无法自附加代理，需显式挂 javaagent 运行：

```powershell
cd src/backend
$agent = "$env:USERPROFILE\.m2\repository\org\mockito\mockito-core\5.17.0\mockito-core-5.17.0.jar"
.\mvnw.cmd -o -B -ntp "-DargLine=-javaagent:$agent" "-Dtest=Appointment*Test,MutualAid*Test,HelpRequestServiceTest,PostFilterKindTest" test
```

结果：**37 项通过，0 失败、0 错误、0 跳过**（M06 基线 16 项 + 本轮新增 21 项）。

| 测试类 | 项数 | 结果 |
| --- | --- | --- |
| `AppointmentServiceTest`（M06 基线） | 7 | 通过 |
| `AppointmentWorkflowTest`（M06 基线） | 6 | 通过 |
| `AppointmentPersistenceIntegrationTest`（M06 基线） | 3 | 通过 |
| `AppointmentMutualAidTest`（新增） | 6 | 通过 |
| `HelpRequestServiceTest`（新增） | 5 | 通过 |
| `MutualAidPersistenceTest`（新增，H2 持久化） | 4 | 通过 |
| `MutualAidContextTest`（新增，完整应用上下文，H2 + 关闭 Flyway） | 1 | 通过 |
| `PostFilterKindTest`（新增） | 5 | 通过 |

| 验收点 | 覆盖测试 | 实测结果 |
| --- | --- | --- |
| 求助已解决不可重开 | `HelpRequestServiceTest.resolvedHelpCannotBeResolvedAgain` | 第二次 RESOLVE 返回 409，且不再写日志 |
| 求助权限 | `HelpRequestServiceTest.nonAuthorCannotResolve`、`nonHelpPostIsRejected` | 非作者 403；非求助分类 400；删除动态由 PostAccess 统一 404 |
| 无重开接口 | `HelpRequestServiceTest.reopenActionIsNotSupported` | `action=REOPEN` 返回 400 |
| 求助状态与镜像列同事务 | `HelpRequestServiceTest.authorResolveWritesStatusMirrorAndOperationLog` | 写入 RESOLVED、`posts.aid_status` 与操作记录 |
| 缺人缺口 | `AppointmentMutualAidTest.viewExposesRegistrationAndArrivalGaps` | capacity 3、approved 2、arrived 1 → gap 1/2，gapStatus=OPEN |
| 已到位只能标记已通过者 | `AppointmentMutualAidTest.markingArrivedRequiresApprovedRegistration` | PENDING 报名者返回 409 |
| 已到位幂等 | `AppointmentMutualAidTest.repeatedAttendanceMarkingIsIdempotent`、`MutualAidPersistenceTest.duplicateAttendanceRowIsRejectedByDatabase` | 重复标记返回原记录；唯一键拒绝重复行 |
| 失物状态不被自动改写 | `AppointmentMutualAidTest.lostFoundNeverBecomesFullOrDeadlinePassed` | 过期后仍为 OPEN；作者关闭后保持 CLOSED |
| 终态不可重开 | `AppointmentMutualAidTest.closedOrResolvedAppointmentCannotBeReopened` | RESOLVED 再置 OPEN 返回 409 |
| “未解决”不误伤其他分类 | `PostFilterKindTest.aidStatusIsIgnoredWhenKindIsNotHelp` | 缺人/失物/普通动态的 aidStatus 条件被忽略 |
| 参数非法 | `PostFilterKindTest.unknownKindAndStatusAreRejected`、`emptyValuesBehaveLikeMissingParameters` | 非法 kind/aidStatus 400；空值等同不传 |
| 旧调用不受影响 | `PostFilterKindTest.legacyParseKeepsPreviousBehaviour` | 旧 7 参数解析行为不变 |
| 操作记录只追加 | `MutualAidPersistenceTest.operationLogRecordsEveryStatusChange` | 每次状态变更一条，可按 postId 过滤 |
| 求助记录状态字段 | `MutualAidPersistenceTest.helpRequestKeepsStatusAndResolutionFields` | RESOLVED 同时写入 resolved_at/resolved_by |
| 模块装配 | `MutualAidContextTest.mutualAidWiringIsComplete` | 完整应用上下文（H2、关闭 Flyway）能启动：求助/聚合/管理控制器、到位端口实现、发帖挂接端口均有 bean |

## 未执行与原因

- **MySQL 8.4 + Flyway V1→V9 未执行**：本机没有 MySQL 服务（`Get-Service *mysql*` 为空），`MOMENTS_DB_URL` 无法指向隔离空库。`V9__mutual_aid.sql` 的 CHECK 约束与真实迁移需在有 MySQL 的环境复验：设置 `MOMENTS_DB_URL/MOMENTS_DB_USER/MOMENTS_DB_PASSWORD` 后跑 `mvnw verify`。
- **真实 HTTP 联调未执行**：仓库原有的完整上下文测试（`AuthIntegrationTest`、`SocialStatisticsIntegrationTest`、`MediaMainAppIntegrationTest` 等 36 项）在本机因 `Communications link failure` 全部无法加载上下文，属数据库缺失导致的既有环境限制，与本轮改动无关。本轮只新增了一个在 H2 上关闭 Flyway 启动上下文的装配测试（`MutualAidContextTest`），它证明 bean 装配可用，但不能替代 MySQL + 真实 HTTP 联调。
- **M02 侧联调未执行**：`kind`/`aidStatus` 过滤已按约定实现并有单元测试，但 M02 未复核，也未在真实分页数据上验证 `total`。
- **小程序/后台页面未实现**（按任务要求）。

## 给 M05 的接口说明

- 列表筛选：`GET /api/v1/posts?kind=HELP&aidStatus=UNRESOLVED&page=1&pageSize=10`；`aidStatus` 只在 `kind=HELP` 时生效。
- 发布：`POST /api/v1/posts` body 增加 `"kind": "HELP" | "HELP_WANTED" | "LOST_FOUND"`；缺人/失物随后仍需 `POST /api/v1/appointments` 建报名记录。
- 状态聚合：`GET /api/v1/mutual-aid/posts/{postId}` 返回 kind、状态、人数、缺口与可执行 `actions`；批量用 `POST /api/v1/mutual-aid/posts/statuses`。
- 求助解决：`PATCH /api/v1/help-requests/{postId}/status` body `{"action":"RESOLVE"}`；再次调用 409。
- 失物状态：`PATCH /api/v1/mutual-aid/posts/{postId}/status` body `{"action":"RESOLVE"}` 或 `{"action":"CLOSE"}`。
- 已到位：`POST /api/v1/appointments/{id}/attendance` body `{"userId": 7}`（仅作者、仅 APPROVED 报名者）。
- 完整字段、示例与错误码见 [mutual-aid-module.md](../../../specs/contracts/mutual-aid-module.md)。

## 给 M08 的管理接口说明

- `GET /api/v1/admin/mutual-aid/posts?kind=&status=&page=&pageSize=`：只列 `kind<>NORMAL` 且未删除的动态，`total` 与过滤一致。
- `GET /api/v1/admin/mutual-aid/logs?postId=&page=&pageSize=`：只读操作记录。
- 均要求 `ADMIN`，普通用户 403；本轮不提供处理/下架写接口，也不新增后台页面。

## 已知限制

- 求助/失物状态变更依赖 M06 的本地锁 + 行锁；多实例部署下的跨节点并发仍以数据库行为准。
- `posts.kind` 创建后不可修改；`PATCH /posts/{id}` 中传入 `kind` 会被校验后忽略。
- 缺人/失物“发帖”和“建预约”是两次调用：第二次失败会留下没有报名记录的互助动态，需要前端重试（已写入契约）。
- 失物没有认领申请与自动过期，仅作者手动 `RESOLVE`/`CLOSE`。
