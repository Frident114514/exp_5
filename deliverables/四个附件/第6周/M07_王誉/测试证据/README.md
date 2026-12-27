# M07 王誉｜测试证据与使用范围

## 一、版本与原始位置

- 本轮统一源码版本：`main @ 2184335`（2026-12-26 同步检查）；2026-12-27 在 `PostFilterKindTest` 新增 `blankStatusBehavesLikeMissing` 并重跑。
- M07 业务代码自修复提交 `a8f7965`（2026-12-21）之后未再修改；本目录中的测试与云端证据与当前版本适用于同一套 M07 逻辑。
- 仓库原始证据：
  - `tests/evidence/M07/week4/surefire/`（2026-12-17 单元/集成测试，Surefire）
  - `tests/evidence/M07/week4-regression/`（2026-12-17 固定样例与终态可见性）
  - `tests/evidence/M07/week5-mutual-aid/`（2026-12-21 云端状态迁移、跨入口、并发、禁用作者与负载）
  - `tests/evidence/M07/week5-mutual-aid/disabled-author-results.json` 的 `cloudReverification`（2026-12-24 18:30 云端复验）
- 2026-12-27 的定向执行日志：[postfilter-kindtest-9-20261227.log](postfilter-kindtest-9-20261227.log)；更新后的 Surefire 文本：[surefire/edu.szu.moments.posts.PostFilterKindTest.txt](surefire/edu.szu.moments.posts.PostFilterKindTest.txt)。
- 本目录的 `surefire/` 与 JSON 是上述已提交证据的副本，便于个人稿单包查看；更长说明仍以仓库原路径的 README 为准。

## 二、关键结果

| 项目 | 结果 | 文件 |
| --- | --- | --- |
| `PostFilterKindTest` | 2026-12-17 原始 8 个测试通过；2026-12-27 新增空白状态测试后 9 个测试全部通过（0 失败 / 0 错误 / 0 跳过） | [surefire/edu.szu.moments.posts.PostFilterKindTest.txt](surefire/edu.szu.moments.posts.PostFilterKindTest.txt)；[完整日志](postfilter-kindtest-9-20261227.log) |
| 顺序状态迁移（第5周） | 17/17 步骤通过 | [state-transition-results.json](state-transition-results.json) |
| 并发终态 | 3/3 通过（每组一个 200、一个 409） | 同上 `concurrent` |
| 跨入口一致 | 21/21 条动态通过 | [cross-entry-results.json](cross-entry-results.json) |
| 中文状态筛选 | 8/8 组通过 | 同上 `stateFilters` |
| 分页与负样例 | 3/3 分页、3/3 负样例 | 同上 `pagination`、`negativeVisibility` |
| 禁用作者后的修复 | 本地 2 个新增回归测试通过、44 项定向测试通过；2026-12-24 云端复验：`/appointments/27` 404，批量接口 200 且 `data=[]` | [disabled-author-results.json](disabled-author-results.json) |
| 第4周固定样例 | 六条互斥状态样例、6 组精确筛选、终态媒体/评论可读；M03 自然语言搜索状态词与禁用作者（当时）为缺口 | [week4-regression-results.json](week4-regression-results.json) |
| 读负载（第5周） | 10 RPS 采样 600/600 成功、0 错误；P50 721.67 ms、P95 1784.21 ms、P99 3258.40 ms；P95 超过 1000 ms 参考 SLA 后停止升档，25/50 RPS 未执行 | [load-read-results.json](load-read-results.json) |
| 写负载（第5周） | 5/10/20 RPS 分别 300/600/1200 次成功、0 错误；P95 分别为 1076.51 / 1100.16 / 1361.20 ms；三档均 < 2000 ms | [load-write-results.json](load-write-results.json) |

写负载 P99 分别为 1591.60 / 1671.12 / 2081.40 ms；以上数字来自原始 JSON 的 levels 数组。

## 三、证据边界

1. 单元/集成测试使用 H2（`MutualAidPersistenceTest` 关闭 Flyway、由 Hibernate 建表）；共享云端实测使用的是 MySQL 8.0.41。M07 未独立完成隔离 MySQL 8.4 的 Flyway V9 迁移验收，不把共享云端或 H2 结果写成 MySQL 8.4 验收通过。
2. 禁用作者首轮发现 3 个接口返回 500：`GET /appointments/27`、`POST /mutual-aid/posts/statuses [74,75]`、`GET /help-requests?postIds=74`。修好提交 `a8f7965`、云端复验在 2026-12-24；`postDisable` 字段保留修复前快照，最终结论看 `cloudReverification`。
3. 第4周 M03 自然语言搜索的 7 次状态词查询均返回全部 6 个样例，记录为 M03 待处理，不是 M07 已通过项。第4周“带图评论在终态仍可读”当时因共享环境未部署 M04 实现而阻塞；第5周已用带图评论样例验证可读（见 `state-transition-results.json` 第6步）。
4. 压测来自共享 Tailscale Funnel，只有 Node 客户端延迟、成功率、在途峰值和请求日志，没有云主机 CPU/内存/DB 等待数据；不作为隔离环境容量结论。
5. 2026-12-27 的 `PostFilterKindTest` 在 Java 21 编译目标、JDK 25.0.1 运行时下重跑；这是定向单元测试，不是全工程测试。WB-M07-02 的 `blankStatusBehavesLikeMissing` 已覆盖空白 status 的短路返回路径。
6. 所有账号均为合成测试账号；密码、JWT、令牌未写入本目录。

## 四、M07 快速复现入口

- 单元/集成：`src/backend` 下运行 M07 测试类；`PostFilterKindTest` 在 `src/backend/src/test/java/edu/szu/moments/posts/PostFilterKindTest.java`。
- 云端脚本：`tests/performance/m07-mutual-aid-cloud-load.mjs`（读/写需按 README 的 runId 与合成账号准备；不要对生产数据运行）。
- 原始完整说明：`tests/evidence/M07/week5-mutual-aid/README.md`、`tests/evidence/M07/week4-regression/README.md`。
