# M06 第四周预约/报名后端验证记录

日期：2026-12-16—2026-12-17（北京时间）  
范围：预约审核、条件版本、截止关闭、取消释放、名额与物品库存分离、与 M07 互助状态边界。只负责后端与测试，不修改小程序或后台页面。

## 已实现

- 待审核固定不占名额；`AppointmentView.pendingHoldsSlot=false`，固定返回 `slotPolicyNotice=审核通过后才占名额`。
- 审核通过时在同一事务内重新校验截止、已通过人数和剩余名额；并发争最后一个名额只允许 1 路成功。
- 系统自动校验限定为：已登录、账号正常、报名时间有效、无重复有效报名、通过时仍有名额。
- 申请资料 `applicantNote` 保存并交给作者人工审核；账号/用户 ID 白名单和条件说明不再在报名提交时自动拦截。
- 预约 `conditionVersion` 随实际条件修改递增；报名保存提交时版本和条件快照，旧待审核与已通过记录不受后续改条件影响。
- 人数上限不得低于已通过人数。
- 已通过取消释放名额；待审核取消不增加名额；重复取消幂等，不重复释放。
- 缺人预约截止后自动关闭待审核记录并保存 `closeReason`；已通过记录保留；失物不自动到期，由作者标记已找回或关闭。
- 物品库存使用独立表与独立流水，数量非负，不改变报名容量与剩余名额，不增加订单、支付或预定。
- 新增 `V13__appointment_week4_rules.sql`；没有修改已使用的 V8。

## 自动化结果

环境：Windows、Java 21.0.4、Maven Wrapper 3.9.9；持久化与并发测试使用 Spring Data/JPA 和 H2 2.3.232 内存库。

```powershell
cd src/backend
.\mvnw.cmd "-Dtest=Appointment*Test" test
```

结果：26 项通过，0 失败、0 错误、0 跳过。

| 套件 | 通过 | 重点 |
| --- | ---: | --- |
| AppointmentPersistenceIntegrationTest | 6 | 真实 JPA 持久化、并发审批、截止关闭、条件快照、独立物品库存 |
| AppointmentServiceTest | 8 | 待审核不占名额、取消规则、容量下限、重复报名、截止审核、并发审批 |
| AppointmentWorkflowTest | 6 | 可见性、状态流转、已通过取消重报、待审核取消、物品库存边界 |
| AppointmentMutualAidTest | 6 | M07 复用预约时终态、失物、到位与缺口字段不回归 |

同时复跑 M07/筛选相关回归：

```powershell
.\mvnw.cmd "-Dtest=MutualAid*Test,HelpRequestServiceTest,PostFilterKindTest" test
```

结果：15 项通过，0 失败、0 错误、0 跳过。

后端打包：`.\\mvnw.cmd -DskipTests package` 成功生成可执行 JAR。

## 真实数据库与共享环境状态

- 本机没有可用 MySQL 8.0.41/8.4 实例；本轮真实 SQL 持久化使用 H2，不能写成 MySQL 验收通过。
- V13 需要在共享主机的 MySQL 8.0.41 或期末隔离 8.4 实例执行后再由 M05/M08 联调。
- 本机访问 `http://10.168.72.228:8080/api/v1/appointments` 失败，未完成 ZeroTier 跨机验收；不写入已部署或已联调通过。详见 `shared-environment.md`。
- 小程序端本人数据（3 菜品评价、3 老师评价、3 条动态、3 个关键词搜索、志愿活动报名审核）待 M05 页面和共享后端就绪后由本人账号执行，当前记阻塞，不记通过。

## 交接

接口、字段、失败状态和真实请求样例已更新到 `specs/contracts/appointments-module.md`；联调数据见 `tests/evidence/M06/appointments/test-data.json`。M05 需展示 `slotPolicyNotice`、提交 `applicantNote`、审核时展示 `submittedConditions`；M08 可读取 `itemInventory`、`conditionVersion`、`CLOSED` 状态和 `closeReason`。
