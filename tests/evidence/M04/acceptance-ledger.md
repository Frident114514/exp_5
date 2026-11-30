# M04 验收台账

本台账只记录已实际执行的测试。测试适配器可以证明 M04 的业务逻辑和数据库行为，但不能替代生产 JWT、主工程和小程序的真实联调。未执行或待他人确认的项目明确写为“未执行/待联调”。

## 环境

- 执行人：梁国浩；本地 Codex 辅助执行与记录整理。
- 时间：2026-11-26；第二周复验补充于 2026-11-30。
- 环境：macOS arm64、JDK 21.0.12、Maven Wrapper 3.9.9、Spring Boot 3.5.16、Docker MySQL 8.4.13。
- 命令：`bash src/backend/modules/interaction/scripts/verify_schema.sh`。
- M04 测试方法总结果：18 项通过，0 失败，0 错误，0 跳过。另随同一脚本复跑 M02 48 项，48 项通过。
- 统一证据：[2026-11-26-interaction-service.log](2026-11-26-interaction-service.log)。
- 第二周自动化复验：[M04 week2 证据目录](week2/README.md)。

## 已执行用例

| 用例编号 | 执行人 | 环境 | 操作步骤 | 实际结果 | 证据 | 复验情况 |
| --- | --- | --- | --- | --- | --- | --- |
| M04-C01 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 以 0、6、4.5、`"4"`、未知字段和合法 1、5 调用评分接口。 | 1、5 接受；其他输入返回 `400/VALIDATION_ERROR`。 | `rejectsMalformedScoresAndEnforcesActorPermissions`；`InteractionPayloadParserTest` | 2026-11-26 同一命令复验通过。 |
| M04-C02 | 梁国浩 | 上述临时 MySQL；12 线程并发 | 同一用户并发提交不同分值；清空评分后由 12 个用户并发提交 3 分。 | 同一用户同一动态最终只有 1 行；多用户平均分为 3.0、人数为 12。 | `concurrentSubmissionsKeepUniqueRatingAndCorrectAggregate`；原始日志 | 2026-11-26 通过；仅证明一致性，不证明生产容量。 |
| M04-C03 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 先查询无评分动态，再由两个用户评分，随后执行禁用用户清理。 | 无评分为 `average:null,count:0`；平均分和人数更新；清理删除该用户评分。 | `ratingSubmissionUpdatesOneRowAndReturnsLatestAggregate`；`disabledUserCleanupRemovesRatingsAndHidesCommentsInCallerTransaction` | 2026-11-26 通过；主工程正式联动的后续结果见 M04-I03。 |
| M04-C04 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 提交空白、501 字符、非字符串、1 字符和 500 个表情码点评论。 | 拒绝空白、超长和非字符串；有效边界接受并按 Unicode 码点计数。 | `validatesAndPagesCommentsWithStableVisibilityRules`；`InteractionPayloadParserTest` | 2026-11-26 同一命令复验通过。 |
| M04-C05 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 使用作者、管理员、未登录、已禁用用户访问评分/评论；将动态改为 `DELETED` 后访问三个接口。 | 作者和管理员返回 403；未登录和禁用用户按契约返回 401；已删除动态的读写返回 404。 | `rejectsMalformedScoresAndEnforcesActorPermissions`；`deletedPostsAndDisabledActorsCannotInteract` | 2026-11-26 同一命令复验通过；真实 JWT 的后续结果见 M04-I01、M04-I03。 |
| M04-C06 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 插入多条同时间评论和一条 `DELETED` 评论，按 `page=1&pageSize=2` 查询，并验证非法分页参数。 | 只返回 `ACTIVE`；按 `created_at DESC,id DESC` 稳定分页；非法分页返回 400。 | `validatesAndPagesCommentsWithStableVisibilityRules`；`commentQueryCanPageStablyAndExcludeSoftDeletedRows` | 2026-11-26 同一命令复验通过。 |
| M04-C07 | 梁国浩 | JDK 21；互动异常处理单元测试 | 分别构造数据库连接故障、瞬时数据库超时和事务连接不可用异常，调用互动模块异常映射。 | 均返回 `503/SERVICE_BUSY` 和 `Retry-After: 1`，允许客户端退避重试。 | `InteractionErrorHandlerTest.mapsTemporaryDatabaseFailuresToRetryableServiceBusy`；原始日志 | 2026-11-26 复验通过。 |
| M04-C08 | 梁国浩 | 上述临时 MySQL；两个事务线程 | 一个事务持有动态互动共享可见性锁，另一个用户对同一动态提交评分。 | 第二个用户的互动在首个事务释放共享锁前完成；共享读取没有将同一动态的互动串行化。 | `differentUsersCanInteractWithSamePostWhileSharedVisibilityLockIsHeld`；原始日志 | 2026-11-26 复验通过；仅证明锁语义，不证明生产容量。 |
| M04-C09 | 梁国浩 | 上述临时 MySQL；两个事务线程 | 一个事务持有动态互动共享可见性锁，另一个事务尝试删除该动态。 | 删除操作等待互动事务释放锁后完成，动态最终为 `DELETED`。 | `postDeletionWaitsForInteractionTransactionToFinish`；原始日志 | 2026-11-26 复验通过；证明删除互斥语义，不代表生产容量。 |

## 2026-11-30 第二周自动化复验

| 用例编号 | 执行人 | 环境 | 操作步骤 | 实际结果 | 证据 | 复验情况 |
| --- | --- | --- | --- | --- | --- | --- |
| M04-W2-C01 | 梁国浩 | macOS arm64；JDK 21.0.12；Docker MySQL 8.4.13；主工程隔离临时库 | 在 `src/backend` 设置临时管理员环境变量后执行 `sh ./mvnw -B -ntp verify`。 | 53 项通过，0 失败，0 错误，0 跳过；`BUILD SUCCESS`，JAR 打包完成。覆盖敏感词 HTTP 集成、模型服务失败路径和主工程回归。 | [主工程日志](week2/2026-11-30-backend-verify.log)；[修复前失败摘录](week2/2026-11-30-backend-verify-schema-mismatch.log) | 2026-11-30 修复 JPA 列类型后同一命令完成复验；不代表真实模型或跨端验收。 |
| M04-W2-C02 | 梁国浩 | macOS arm64；JDK 21.0.12；Docker MySQL 8.4.13；模块隔离临时库 | 执行 `bash src/backend/modules/interaction/scripts/verify_schema.sh`，复跑 M02 与 M04。 | M02 48 项通过；M04 18 项通过；均 0 失败、0 错误、0 跳过。 | [模块日志](week2/2026-11-30-module-verify.log)；[说明](week2/README.md) | 2026-11-30 通过；并发结果只证明一致性，不是容量压测。 |
| M04-W2-C03 | 梁国浩 | macOS arm64；Node/pnpm；Vitest；uni-app H5 构建 | 在 `src/miniapp` 执行 `pnpm type-check`、`pnpm test -- --reporter=dot`、`pnpm build:h5`、`pnpm build:mp-weixin`。 | 类型检查通过；14 个测试文件、124 项测试通过；H5 与微信小程序构建完成。 | [小程序日志](week2/2026-11-30-miniapp-verify.log)；[说明](week2/README.md) | 2026-11-30 通过；自动化测试不替代两个真实账号的页面联调。 |
| M04-W2-C04 | 梁国浩 | 主工程隔离临时 MySQL；HTTP 集成测试 | 验证敏感词管理 CRUD、管理员权限、动态/评论共享过滤、命中时不写入数据库、停用/删除后即时生效。 | `ContentHttpIntegrationTest` 3 项通过，其中敏感词 HTTP 用例验证上述行为。 | [主工程日志](week2/2026-11-30-backend-verify.log)；[内容模块说明](week2/README.md) | 2026-11-30 通过；真实后台页面联调未执行。 |
| M04-W2-C05 | 梁国浩 | JDK 21；本地 HTTP provider stub；另有本机 Ollama `qwen2.5:1.5b` 实际 provider | 验证模型请求结构、结果字段校验、输入校验、无配置、超时、非法响应和普通发布不依赖模型；再通过项目端点执行一次真实 provider 请求。 | `ModelGenerationServiceTest` 8 项通过；模型未配置时普通动态仍可发布；2026-11-30 项目 `POST /api/v1/content/generate` 真实调用返回 200 标签/摘要，未登录返回 401。 | [主工程日志](week2/2026-11-30-backend-verify.log)；[真实模型日志](week2/2026-11-30-model-live.log)；[内容模块说明](week2/README.md) | 2026-11-30 自动化和本机真实 provider 均复验通过；stub 仅证明失败路径，不代表生产模型容量或跨成员验收。 |
| M04-W2-C06 | 梁国浩 | JDK 21；Spring Boot 8080；Ollama 11434；临时普通用户 JWT | 登录后通过项目 `POST /api/v1/content/generate` 提交测试正文；另用未登录请求检查认证边界。 | 认证请求 HTTP 200，返回真实标签和摘要，耗时约 870 ms；未登录请求 HTTP 401。 | [真实模型日志](week2/2026-11-30-model-live.log) | 2026-11-30 真实模型接口复验通过；不代表远程生产模型容量。 |
| M04-W2-C07 | 梁国浩 | Spring Boot 8080；临时 MySQL；本地 H5 详情页；临时甲乙账号 | 乙评分 4 后改 2，查看摘要；补足 11 条评论并翻页；甲尝试评分/评论；再检查未登录、空白、超长和已删除动态路径。 | 评分人数保持 1、平均分 2.0；评论分页为 10+1；页面显示 `1 / 2` 和 `2 / 2`；HTTP 分别得到 401、403、400、404。 | [互动复验日志](week2/2026-11-30-live-interaction.log) | 2026-11-30 本机真实服务和页面复验通过；因未由 M07 共同执行，DEMO-04/M04-I01/M04-I02 仍待联调。 |

## 待联调台账

| 用例编号 | 执行人 | 环境 | 操作步骤 | 实际结果 | 证据 | 复验情况 |
| --- | --- | --- | --- | --- | --- | --- |
| M04-I01 | 梁国浩（M04 本机自测；M02/M01 交叉验收待执行） | 2026-11-30 本机 Spring Boot、临时 MySQL、临时甲乙账号/会话；非生产环境 | 乙对甲的动态新增 4 分，再改为 2 分，读取动态详情中的评分摘要；尝试作者本人评分、未登录评分及已删除动态评分。 | 本机执行结果：平均分由 4.0 更新为 2.0，人数保持 1；作者 403、未登录 401、已删除动态 404。此为本机局部复验，不代表 M02/M01 共同验收或生产 JWT 验收。 | [本机互动日志](week2/2026-11-30-live-interaction.log) | M04 于 2026-11-30 本机复验；待 M02 确认详情摘要接入、M01 复核认证/删除边界并共同签认。 |
| M04-I02 | 梁国浩（M04 本机自测；M07 共同验收待执行） | 2026-11-30 本机 Spring Boot、临时 MySQL、H5 详情页、临时甲乙账号/会话；非生产环境 | 访客提交评论并补足 11 条，分别查看每页 10 条和剩余 1 条；作者尝试评论；检查未登录、空白、501 字符及已删除动态提交/查询。 | 本机执行结果：评论分页为 10+1，H5 页码从 1/2 切至 2/2；作者 403、未登录 401、空白/501 字评论 400、已删除动态读写 404。此为 M04 本机页面/API 复验，不代表 M07 共同验收。 | [本机互动日志](week2/2026-11-30-live-interaction.log) | M04 于 2026-11-30 本机复验；待 M07 在实际协作环境用不同账号共同执行、复核并签认后关闭。 |
| M04-I03 | M01（11-26 原测）；M04（11-30 本机自动化复跑） | Spring Boot 主工程、独立 MySQL 8.4.13、真实 JWT | 管理员禁用有动态或互动的用户，检查动态/评论状态、评分行及旧 JWT；使后续监听器失败并检查事务回滚。 | 正式同步监听器已接入；清理、JWT 拒绝与事务回滚均有集成测试证据。此项未共同签认。 | [M01 原始证据](../M01/integration-2026-11-26/README.md)；[本周主工程复跑](week2/2026-11-30-backend-verify.log)（`AuthIntegrationTest`） | 2026-11-30 本机复跑通过；待 M01/M04 共同复核签认。 |
| M04-P01 | 待指定 | 独立压测端 + 主工程部署环境 | 运行评分写入、评论读取和混合业务的并发/容量测试，记录 QPS、P95、错误率和数据库资源。 | 未执行；当前并发测试只验证数据一致性。 | — | 待全组确定容量指标和部署环境。 |
