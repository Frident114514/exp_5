# M06 第6周测试证据索引

日期：2026-12-26  
负责人：M06  
代码依据：main `a2ead38` + `AppointmentInvariantWhiteBoxTest.java`（第6周白盒补充）

## 1. 本机自动化测试

运行目录：`src/backend`

```powershell
$env:JAVA_HOME='D:\Java'
$env:Path="D:\Java\bin;$env:Path"
$env:MAVEN_USER_HOME='<本机 Maven 用户目录>'
$env:MAVEN_OPTS='-Dmaven.repo.local=<本机离线 Maven 仓库>'
.\mvnw.cmd -o "-Dtest=AppointmentInvariantWhiteBoxTest" test
.\mvnw.cmd -o "-Dtest=Appointment*Test" test
```

结果：

- `AppointmentInvariantWhiteBoxTest`：4 项通过，0 失败、0 错误、0 跳过；
- `Appointment*Test`：31 项通过，0 失败、0 错误、0 跳过；
- 环境：Java 21.0.4、Spring Boot 3.5.16、H2 2.3.232；
- 说明：H2 只验证完整 Spring/JPA 事务与持久化行为，不写成共享 MySQL 通过。

| 测试类 | 通过数 | 重点 |
|---|---:|---|
| AppointmentInvariantWhiteBoxTest | 4 | approvePending 四条独立路径与不变量 |
| AppointmentMediaSearchRegressionTest | 1 | 公开前后可见性、媒体绑定、硬过滤 |
| AppointmentPersistenceIntegrationTest | 6 | 并发审核、截止关闭、条件快照、物品库存 |
| AppointmentServiceTest | 8 | 待审核不占名额、取消释放、容量下限、重复报名 |
| AppointmentWorkflowTest | 6 | 公开状态、业务状态、幂等取消、审批流 |
| AppointmentMutualAidTest | 6 | M07 复用预约、终态、失物与到位字段 |

原始报告：`surefire/`；汇总文本：`M06-Appointment-tests.txt`。

## 2. 云端真实接口小规模验证

- 入口：统一 HTTPS／`/api/v1`；
- `runId`：`m06w5_1222063017_d954`；
- 从成员电脑发起，不在云服务器上运行压测工具；
- 结果文件：`week5-cloud-results.json`、`week5-cloud-capacity-reconciliation.csv`。

| 容量 | 并发账号 | 审核通过 | 409 冲突 | 报名 P95 | 审核 P95 |
|---:|---:|---:|---:|---:|---:|
| 1 | 6 | 1 | 5 | 4273.97 ms | 4505.70 ms |
| 5 | 10 | 5 | 5 | 6041.68 ms | 4714.80 ms |
| 20 | 25 | 20 | 5 | 6182.53 ms | 5764.19 ms |

云端业务检查通过：重复报名/审核 409、拒绝不改变名额和物品库存、负库存 409、取消释放 1 个名额、截止后 409、条件 10 条报名快照旧版 6 条/新版 4 条且 0 错配、管理员端查到同一主活动帖 ID 81/82/83。  
**性能未通过**：P95 超过 2 秒参考线；本次未采集服务器 CPU、内存、连接池和数据库锁等待，不推断全站容量。

## 3. 仓库内原有 M06 证据

- [第四周验证记录](../../../../../tests/evidence/M06/week4/README.md)
- [带媒体预约与硬条件回归](../../../../../tests/evidence/M06/week4-regression-2026-12-17/README.md)
- [第三周预约模块记录](../../../../../tests/evidence/M06/appointments/README.md)

## 4. 本地证据文件清单

| 文件 | 内容 |
|---|---|
| `M06-Appointment-tests.txt` | 本机 31 项预约测试 Surefire 文本汇总 |
| `surefire/` | 六个测试类的原始 Surefire 报告 |
| `appointment-race-results.json` | 本地 H2 容量 1/5/20、重复、取消、截止、条件快照结果 |
| `capacity-reconciliation.csv` | 本地容量复核表 |
| `week5-cloud-results.json` | 云端真实接口正确性、延迟与失败记录 |
| `week5-cloud-capacity-reconciliation.csv` | 云端容量 1/5/20 复核表 |

测试结束后原合成作者 `M06测试00` 已由管理员端禁用，帖子 81/82/83 不再公开；原始证据保留，不把清理后的页面可见性当作测试失败或通过。
