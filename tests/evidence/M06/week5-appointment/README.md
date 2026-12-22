# M06 第5周：预约、报名、审核、名额、库存与并发验收

- 日期：2026-12-22
- 负责人：M06
- 对应任务：[第5周最终分工](../../../../specs/第5周最终分工.md) 与 [第五周交付文档测试安排](../../../../specs/第五周交付文档测试安排.md)
- 测试入口：`src/backend/src/test/java/edu/szu/moments/appointments/AppointmentWeek5ConcurrencyIntegrationTest.java`
- 云端脚本：`tests/scripts/m06_week5_cloud.py`

## 1. 本轮验证内容

本轮不新增接口、不修改预约业务口径，只补第5周要求的多账号并发、审核、名额、库存、截止与条件快照证据：

1. 容量 1、5、20 的预约，分别由 6、10、25 个账号同时提交报名；
2. 同一批待审核记录同时审核，验证通过数不超过容量、剩余名额不为负；
3. 重复报名、重复审核返回 409，计数不重复变化；
4. 拒绝待审核记录不改变剩余名额，不扣物品库存，不写物品库存流水；
5. 取消已通过报名释放 1 个名额；容量 1/5 再补位，容量 20 云端保留 1 个名额供小程序人工验收；
6. 截止后新报名被 409 拒绝；待审核记录在截止后关闭并保存原因；
7. 条件修改与报名并发时，报名保存整份条件快照，版本与快照内容一致；
8. 管理员端能查到小程序/API 创建的同一批主活动帖 ID。

## 2. 本地完整 Spring/JPA 事务并发测试

环境：Java 21.0.4、Spring Boot 3.5.16、H2 2.3.232、`@DataJpaTest` 完整持久化上下文。  
说明：H2 不代表共享 MySQL 或公网容量；它证明当前服务事务、锁与持久化状态机在并发下保持一致性。

执行命令（`src/backend` 目录）：

```powershell
$env:JAVA_HOME='D:\Java'
$env:Path="D:\Java\bin;$env:Path"
$env:MAVEN_OPTS='-Dmaven.repo.local=<本机离线 Maven 仓库>'
$env:M06_WEEK5_EVIDENCE_DIR='<仓库>/tests/evidence/M06/week5-appointment'
.\mvnw.cmd -o "-Dtest=AppointmentWeek5ConcurrencyIntegrationTest" test
.\mvnw.cmd -o "-Dtest=Appointment*Test" test
.\mvnw.cmd -o -DskipTests package
```

结果：

- 新增并发测试类：3 项通过，0 失败、0 错误、0 跳过；
- M06 预约相关全量回归：30 项通过，0 失败、0 错误、0 跳过；
- 后端打包：BUILD SUCCESS。

本地容量核对（详见 `appointment-race-results.json`、`capacity-reconciliation.csv`）：

| 容量 | 并发报名 | 审核通过 | 预期 409 | 报名 P95 | 审核 P95 | 最终状态 |
| ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 1 | 6/6 | 1 | 5 | 77.41 ms | 51.59 ms | FULL，剩余 0 |
| 5 | 10/10 | 5 | 5 | 108.82 ms | 56.72 ms | FULL，剩余 0 |
| 20 | 25/25 | 20 | 5 | 236.48 ms | 139.15 ms | FULL，剩余 0 |

全部检查为 true：`approvedCount <= capacity`、`remainingCount = capacity - approvedCount`、库存非负、拒绝不扣物品库存、取消释放名额、截止拒绝、条件快照无错配。

证据文件：

- `appointment-race-results.json`
- `capacity-reconciliation.csv`
- `surefire/AppointmentWeek5ConcurrencyIntegrationTest.txt`

## 3. 云端真实公网小规模并发验证

入口：`https://iz6zu9k0toofjez.tail68f89b.ts.net`（统一 `/api/v1`，非 mock）。  
方式：成员电脑使用 Python 标准库从公网发起并发，不在云服务器上运行压测工具；仅操作本次 `runId` 合成数据。  
本次 `runId`：`m06w5_1222063017_d954`。  
管理员端核对：3 条主活动帖 ID `81/82/83` 均能在后台查到，合成账号 26 个均可查询。  
安全：脚本不输出密码和令牌，证据中只保留 ID、状态、计数和延迟。

云端结果摘要（详见 `cloud-results.json`、`cloud-capacity-reconciliation.csv`）：

| 容量 | 帖子/预约 ID | 并发报名 | 审核通过/409 | 报名 P95 | 审核 P95 | 最终状态 |
| ---: | --- | ---: | ---: | ---: | ---: | --- |
| 1 | 81 / 28 | 6/6 | 1 / 5 | 4273.97 ms | 4505.70 ms | 已满员，剩余 0 |
| 5 | 82 / 29 | 10/10 | 5 / 5 | 6041.68 ms | 4714.80 ms | 已满员，剩余 0 |
| 20 | 83 / 30 | 25/25 | 20 / 5 | 6182.53 ms | 5764.19 ms | 招募中，剩余 1（供人工验收） |

云端业务一致性全部通过：

- 重复报名/重复审核：409；
- 拒绝待审核后：名额和物品库存均保持 3，库存流水不增加；
- 负库存调整：409；
- 取消已通过报名后剩余名额从 0 变 1、业务状态回到 OPEN；
- 容量 1/5 补位后重新 FULL；容量 20 保留 1 个名额；
- 截止后报名：409，业务状态 `DEADLINE_PASSED`；
- 条件并发：10 条报名快照中旧版 6 条、新版 4 条，版本和条件内容 0 错配；
- 管理员端与小程序/API 主活动帖 ID 完全一致。

### 性能说明（未通过参考 SLA）

通用规则对小记录写请求的参考门槛为 P95 < 2 秒。本次云端并发报名/审核 P95 约为 **4.3–6.2 秒**，**未达到参考 SLA**。  
该数字是公网入口下 6/10/25 个并发请求的客户端总耗时，包含网络、连接建立、服务排队和数据库事务；本次没有采集服务器 CPU、内存、连接池或数据库锁等待视图，因此不能判断瓶颈是公网入口、连接开销还是预约行锁，不能宣称性能验收通过。后续需要结合服务端指标定位；本轮正确性结论不因此抹掉性能失败记录。

### 待用户检查与清理

为让本人检查小程序显示，3 条主活动帖暂时保留：

- 帖子 `81`：容量 1，已满员，剩余 0；
- 帖子 `82`：容量 5，已满员，剩余 0；
- 帖子 `83`：容量 20，剩余 1，状态招募中，可用于检查报名按钮/剩余名额显示。

检查后执行清理（管理员密码只放环境变量，不写文件）：

```powershell
$env:M06_ADMIN_ACCOUNT='dev_admin'
$env:M06_ADMIN_PASSWORD='<管理员密码>'
python tests/scripts/m06_week5_cloud.py --cleanup
```

脚本会按 `cloud-cleanup.json` 只删除帖子 `81/82/83`，并禁用本次合成账号 `28–53`。


## 后续人工检查数据记录

- 2026-12-22：已从管理员端禁用原合成作者 `m06w5_1222063017_d954_u00`（昵称 M06测试00，userId=28），返回 200，状态 DISABLED；其活动帖 81/82/83 随作者禁用已不可公开访问（404）。详见 `cloud-admin-delete-m06-test00.json`。管理员端为逻辑禁用，不是物理删库。
- 作者审核演示：账号 `m06author_1222`（昵称 M06审核演示，userId=55），帖子 `87`，预约 `34`，容量 2，当前 3 条 PENDING、2 个剩余名额；3 个合成申请人已提交带说明的报名。密码不落盘，仅在聊天中单独告知。详见 `cloud-author-review.json`。检查后继续用 `--cleanup` 清理，`cloud-cleanup.json` 已包含作者演示账号和帖子。
