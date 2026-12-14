# M06 第三周预约/报名模块验证记录

日期：2026-12-07  
范围：预约发布、报名审核、取消释放、库存流水、报名条件、M02 动态可见性。按本周任务不实现小程序或后台页面。

## 已交付

- 后端模块：`src/backend/src/main/java/edu/szu/moments/appointments/`。
- 数据库迁移：`V8__appointments.sql`，包含预约、报名、库存流水三张表及非负/枚举/时间/流水一致性约束。
- 接口约定：`specs/contracts/appointments-module.md`。
- 联调数据：同目录 `test-data.json`。
- 未修改 `specs/proposal.md`、`specs/design.md`、`specs/tasks.md`；个人进度写入 M06 成员任务文档。

## 已执行测试

环境：Windows、Java 21.0.4、Maven Wrapper 3.9.9；持久化集成测试使用真实 Spring Data/JPA 持久化链路和 H2 2.3.232 内存数据库。

```powershell
cd src/backend
.\mvnw.cmd "-Dtest=Appointment*Test" test
```

结果：16 项通过，0 失败、0 错误、0 跳过。Surefire 文本报告见 surefire/，摘要见 esults.json。.\mvnw.cmd -DskipTests package 也已成功生成可执行 JAR。

| 验收点 | 覆盖测试 | 实测结果 |
| --- | --- | --- |
| 未到公开时间非作者不可见，到时可见 | `AppointmentWorkflowTest.scheduledAppointmentIsHiddenFromAnonymousButVisibleToItsAuthor`、`publishFullDeadlineAndResolvedStatusesAreNotMerged` | 通过 |
| 公开列表遵守 M02 动态/作者可见性和公开时间 | `AppointmentPersistenceIntegrationTest.publicQueryUsesPostAndAuthorVisibilityAndPublishTime` | 只返回已公开、未隐藏、动态和作者均有效的预约 |
| 待审核占名额规则可切换 | `AppointmentServiceTest.pendingHoldsSlotAndRejectReleasesIt`、`pendingCanNotHoldSlotAndApprovalConsumesIt` | 两种配置均通过 |
| 并发审核不超员 | `AppointmentServiceTest.concurrentReviewsCannotExceedCapacity`、`AppointmentPersistenceIntegrationTest.concurrentApprovalsOnPersistedAppointmentCannotExceedCapacity` | 两路并发仅 1 路通过，另 1 路返回 409；通过人数不超过容量 |
| 作者拒绝释放待审核名额，申请人可再次报名 | `AppointmentWorkflowTest.ownerRejectionReleasesHeldSlotAndApplicantCanApplyAgain` | 拒绝后名额恢复，再次报名复用原记录 |
| 新报名、审核、取消走真实持久化链路 | `AppointmentPersistenceIntegrationTest.realPersistenceFlowCoversApplyApproveAndCancelRelease` | 报名→通过→取消完整通过，数据库计数同步 |
| 报名人取消释放名额且重复取消幂等 | `AppointmentWorkflowTest.applicantCancellationReleasesHeldSlotAndRepeatedCancelIsIdempotent` | 首次释放 1 个名额，第二次不再扣减/重复写流水 |
| 已通过报名取消后可重新报名 | `AppointmentWorkflowTest.approvedCancellationFreesSlotAndCancelledApplicantCanRegisterAgain` | 通过 |
| 库存不为负且变更留痕 | `AppointmentWorkflowTest.inventoryAdjustmentRejectsNegativeRemainingAndLogsAcceptedChange`、`AppointmentServiceTest.inventoryAdjustmentNeverBecomesNegative` | 超扣返回 409，合法调整写入前后值和原因 |
| 修改条件不得排除已有有效报名 | `AppointmentServiceTest.conditionUpdateRejectsExistingApplicantWhoNoLongerMatches` | 返回 409，不保存修改 |
| 账号白名单与用户 ID 白名单按 OR 匹配 | `AppointmentServiceTest.conditionsCanRestrictByVerifiedAccountOrUserId` | 通过 |

## 前端交接

- 公开列表：`GET /api/v1/appointments?page=1&pageSize=10`
- 公开详情：`GET /api/v1/appointments/{id}`
- 本人报名：`POST /api/v1/appointments/{id}/registrations`
- 查看本人报名：`GET /api/v1/appointments/{id}/registrations/me`
- 取消报名：`DELETE /api/v1/appointments/{id}/registrations/{registrationId}`
- 作者审核：`PATCH /api/v1/appointments/{id}/registrations/{registrationId}`，body 为 `{"action":"APPROVE"}` 或 `{"action":"REJECT"}`
- 其余创建、编辑、作者列表和库存接口见 `specs/contracts/appointments-module.md`。

响应统一为 `{code,data,message}`；时间使用 ISO 8601。M08 本周不新增后台页面；若后续需要管理员处理，必须先补管理员权限和审计约定。

## 待确认与限制

- 梁国浩尚未确认的四项规则继续使用接口文档中的默认策略：待审核默认不占名额（可通过 `MOMENTS_RESERVATION_PENDING_HOLDS_SLOT` 切换）、白名单 OR 匹配、修改条件排除已有有效报名时拒绝、库存采用追加流水。
- 本机未安装 MySQL 8.4，因此本轮使用 H2 执行 JPA/Repository 持久化和并发集成测试；正式上线前仍需在隔离 MySQL 8.4 上执行 Flyway `V1`–`V8` 并复验 V8 的 CHECK 约束。
