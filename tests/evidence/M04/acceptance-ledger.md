# M04 验收台账

> **M04 · 2026-12-23** [全组测试与六条演示矩阵](week5-interaction/load-1223/matrix.md) · [隔离分档](week5-interaction/load-1223/README.md) · [公网只读复验](week5-interaction/load-1223/public.md)。公开样本图片与视频可用。云端并发点赞 503 待组长确认版本与窗口后复测，未验收全系统容量。

本台账只记录已实际执行的测试。测试适配器可以证明 M04 的业务逻辑和数据库行为，但不能替代生产 JWT、主工程和小程序的真实联调。未执行或待他人确认的项目明确写为“未执行/待联调”。

## 环境

- 执行人：梁国浩；本地 Codex 辅助执行与记录整理。
- 时间：2026-11-26。
- 环境：macOS arm64、JDK 21.0.12、Maven Wrapper 3.9.9、Spring Boot 3.5.16、Docker MySQL 8.4.13。
- 命令：`bash src/backend/modules/interaction/scripts/verify_schema.sh`。
- M04 测试方法总结果：18 项通过，0 失败，0 错误，0 跳过。另随同一脚本复跑 M02 48 项，48 项通过。
- 统一证据：[2026-11-26-interaction-service.log](2026-11-26-interaction-service.log)。

## 已执行用例

| 用例编号 | 执行人 | 环境 | 操作步骤 | 实际结果 | 证据 | 复验情况 |
| --- | --- | --- | --- | --- | --- | --- |
| M04-C01 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 以 0、6、4.5、`"4"`、未知字段和合法 1、5 调用评分接口。 | 1、5 接受；其他输入返回 `400/VALIDATION_ERROR`。 | `rejectsMalformedScoresAndEnforcesActorPermissions`；`InteractionPayloadParserTest` | 2026-11-26 同一命令复验通过。 |
| M04-C02 | 梁国浩 | 上述临时 MySQL；12 线程并发 | 同一用户并发提交不同分值；清空评分后由 12 个用户并发提交 3 分。 | 同一用户同一动态最终只有 1 行；多用户平均分为 3.0、人数为 12。 | `concurrentSubmissionsKeepUniqueRatingAndCorrectAggregate`；原始日志 | 2026-11-26 通过；仅证明一致性，不证明生产容量。 |
| M04-C03 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 先查询无评分动态，再由两个用户评分，随后执行禁用用户清理。 | 无评分为 `average:null,count:0`；平均分和人数更新；清理删除该用户评分。 | `ratingSubmissionUpdatesOneRowAndReturnsLatestAggregate`；`disabledUserCleanupRemovesRatingsAndHidesCommentsInCallerTransaction` | 2026-11-26 通过；M01 正式监听器待接入。 |
| M04-C04 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 提交空白、501 字符、非字符串、1 字符和 500 个表情码点评论。 | 拒绝空白、超长和非字符串；有效边界接受并按 Unicode 码点计数。 | `validatesAndPagesCommentsWithStableVisibilityRules`；`InteractionPayloadParserTest` | 2026-11-26 同一命令复验通过。 |
| M04-C05 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 使用作者、管理员、未登录、已禁用用户访问评分/评论；将动态改为 `DELETED` 后访问三个接口。 | 作者和管理员返回 403；未登录和禁用用户按契约返回 401；已删除动态的读写返回 404。 | `rejectsMalformedScoresAndEnforcesActorPermissions`；`deletedPostsAndDisabledActorsCannotInteract` | 2026-11-26 同一命令复验通过；真实 JWT 待联调。 |
| M04-C06 | 梁国浩 | 上述临时 MySQL；HTTP 测试适配器 | 插入多条同时间评论和一条 `DELETED` 评论，按 `page=1&pageSize=2` 查询，并验证非法分页参数。 | 只返回 `ACTIVE`；按 `created_at DESC,id DESC` 稳定分页；非法分页返回 400。 | `validatesAndPagesCommentsWithStableVisibilityRules`；`commentQueryCanPageStablyAndExcludeSoftDeletedRows` | 2026-11-26 同一命令复验通过。 |
| M04-C07 | 梁国浩 | JDK 21；互动异常处理单元测试 | 分别构造数据库连接故障、瞬时数据库超时和事务连接不可用异常，调用互动模块异常映射。 | 均返回 `503/SERVICE_BUSY` 和 `Retry-After: 1`，允许客户端退避重试。 | `InteractionErrorHandlerTest.mapsTemporaryDatabaseFailuresToRetryableServiceBusy`；原始日志 | 2026-11-26 复验通过。 |
| M04-C08 | 梁国浩 | 上述临时 MySQL；两个事务线程 | 一个事务持有动态互动共享可见性锁，另一个用户对同一动态提交评分。 | 第二个用户的互动在首个事务释放共享锁前完成；共享读取没有将同一动态的互动串行化。 | `differentUsersCanInteractWithSamePostWhileSharedVisibilityLockIsHeld`；原始日志 | 2026-11-26 复验通过；仅证明锁语义，不证明生产容量。 |
| M04-C09 | 梁国浩 | 上述临时 MySQL；两个事务线程 | 一个事务持有动态互动共享可见性锁，另一个事务尝试删除该动态。 | 删除操作等待互动事务释放锁后完成，动态最终为 `DELETED`。 | `postDeletionWaitsForInteractionTransactionToFinish`；原始日志 | 2026-11-26 复验通过；证明删除互斥语义，不代表生产容量。 |

## 待联调台账

| 用例编号 | 执行人 | 环境 | 操作步骤 | 实际结果 | 证据 | 复验情况 |
| --- | --- | --- | --- | --- | --- | --- |
| M04-I01 | 待指定 | M01 主工程 + 真实 MySQL + 真实 JWT | 用户乙登录后给用户甲动态评分，再次修改评分，核对动态详情摘要。 | 未执行；不能记为通过。 | — | 待 M01/M02 提供可运行主工程和测试账号。 |
| M04-I02 | 待指定 | M01 主工程 + M07 小程序；两个真实账号 | 用户乙从小程序详情页评论，刷新并分页查看；用户甲验证本人不能评论。 | 未执行；不能记为通过。 | — | 待 M07 页面接入三个接口后复验。 |
| M04-I03 | 待指定 | M01 禁用流程 + 同一数据库事务 | 禁用有评分和评论的用户，验证动态隐藏、评论隐藏、评分删除和 JWT 失效整体提交或回滚。 | 未执行；当前仅有 M04 内部清理入口测试。 | — | 待 M01 接入同步 `UserDisabled` 监听器后复验。 |
| M04-P01 | 待指定 | 独立压测端 + 主工程部署环境 | 运行评分写入、评论读取和混合业务的并发/容量测试，记录 QPS、P95、错误率和数据库资源。 | 未执行；当前并发测试只验证数据一致性。 | — | 待全组确定容量指标和部署环境。 |

## 第三周复验与交接

执行人梁国浩，记录日期 2026-12-10。主工程用真实 JWT 与隔离 Docker MySQL 8.4，模块测试用测试适配器。命令和 Maven/Flyway 摘要见 [第三周证据](week3/README.md)。

| 用例 | 执行结果 | 验收依据 |
| --- | --- | --- |
| W3-M04-01 自然周热帖 | 点赞/撤赞幂等、北京时间边界、评论上限、封存并发、先过滤后取十及隐藏项保留历史名次通过 | `InteractionHttpIntegrationTest` 与 [模块摘要](week3/mysql84-module-final.log) |
| W3-M04-02 条目审核 | 重复条目冲突、仅被拒条目可由原提交者修订、未批准条目不可见。真实 JWT 校验未登录 401、普通用户审核 403、批准后公开 | `campusSubmissionsStayPrivateUntilAdminApprovalAndOnlyRejectedItemsCanBeRevised`、`campusEndpointsEnforceJwtAndAdminRole` |
| W3-M04-03 对象互动与红黑榜 | 评分人数门槛、权重、顺序、撤赞及关联回收、实时名次变化和月度封存通过。关联回收以测试适配器验证 | `campusRankingRequiresFiveRatersUsesContributionWeightsAndKeepsMonthlySnapshot` |
| W3-M04-04 迁移与禁用 | 旧库继续评分评论；启用候选库后验证点赞清理、评论软删和故障原子回滚。真实 JWT 在禁用后失效 | `disablingUserHidesPostsAndRemovesTheirInteractionsInOneTransaction`、`synchronousDisableFailureRollsBackUserAndAudit`；[旧库](week3/mysql84-backend-final.log)、[候选库](week3/mysql84-backend-candidate.log) |
| W3-M04-05 全组容量 | 第三周未复测，沿用 [M01 容量未通过记录](../M01/spike-2026-11-25/README.md) | 部署环境和全组混合负载待协调 |

第一周台账保留执行当时的结果。M04-I03 涉及的真实禁用成功路径和故障回滚已在 W3-M04-04 复验。M04-I01 的动态详情摘要和 M04-I02 的小程序双账号完整流程仍按其验收步骤记录。

跨成员待办由 M01 登记 Flyway、M02 提供生产公开/关联端口、M03 联验菜品媒体、M05/M08 接入页面并由对接成员复核。跨周修改、分母、并列和重叠规则待侯坚楷确认，[三条真实教师数据](../../../specs/contracts/m04-campus-teacher-seeds.json)已在隔离库完成从提审到公开的验证，正式环境录入及菜品实际图片待办。

### 接入分支复验补记

代码 `eefc565` 完成 V10、生产公开可见性、确认关联以及 M03 目录。W3-M04-01 至 04 的后端结果已在真实 HTTP 或 MySQL 8.4 复验。W3-M04-05 已完成榜单专项 10,000 次混合请求，最终轮 32 工作线程、0 错误，P95 158.90 ms。全组容量、实际页面验收和真实菜品取证保留待验收。复验步骤和范围见 [主工程接入复验](week3/README.md#主工程接入复验)。

## 第四周联调

2026-12-16 21:54–22:10（北京时间），M04 梁国浩工作站，Codex 执行。隔离库基线 main 851a912 加本次补丁，macOS、JDK 21、Docker MySQL 8.4、Chrome。以下各行对应[脱敏日志](week4/results.log)中同名段落。组员现场复核另记。

| 模块及责任人 | 操作与预期 | 实际、证据与复验 |
|---|---|---|
| M01/M04 认证与清理 | 重名昵称、敏感昵称、旧令牌、禁用与回滚 | 通过。首次发现默认昵称词失效，恢复原规则后 main 106 项通过 |
| M02/M04 动态 | 两用户重复点赞、改分，比较列表和详情，再撤销 | 通过。smoke 动态 1 两处均为点赞 1、评论 1、本人 4 分、人数 1。posttest 48 项通过 |
| M03/M04 媒体与检索 | 上传绑定并比对原图，用三关键词查找虚拟动态 | 通过。smoke、virtual。AI 关闭，模型质量与热搜专项未执行 |
| M04 互动 | 非法分数、本人、游客、禁用、已删、同秒评论三条两页、并发改分 | 通过。module 24 项，含 InteractionHttpIntegrationTest。首次夹具缺 avatar_key，补列及指定插入字段后复验通过 |
| M04 周榜 | 周界、每人上限、负分、撤销、隐藏、并列、前十和封存 | 通过。module、smoke，15 条候选含榜外，同分按正文及 ID |
| M04 月榜 | 两类条目各 12 条，四人到五人、同名、换位、撤赞、月界和历史查询 | 通过。smoke、module、upgrade、assoc。关联动态 45 当月人数加一，上月、解除或删帖后归零增量 |
| M05/M08 内容过滤 | 词库增删后重试同一正文与评论 | 通过。ui、entity、main。旧版管理员 GET 404，本次列表 200，增 201，重复 409；命中 400 VALIDATION_ERROR，删除后 200。动态评论经 HTTP 验证，校园评论另验页面 |
| M05 互动页面 | H5 条目点赞撤销、改分、重发评论；动态弹窗和分页 | 条目通过，entity 显示 5→3 人数均 7。动态详情仍提示后续开放，评分评论面板和真机阻塞。门槛原文、历史分栏交 M05 复验 |
| M06/M07 预约互助 | 主工程预约、互助、权限回归 | main 对应测试类通过。第四周招募、本人求助及双端新流程未执行，等负责人证据 |
| M04 虚拟体验 | 一个虚拟账号在 H5 评分 1–3、13–15，发帖 42–44，检索晨跑、自习、社团 | virtual 通过，每词显示对应动态。本人微信操作未执行 |

### 共享环境 A–F

12 月 16 日约 22:05–22:10，M04 Mac 经 ZeroTier 访问组长主机。授权后首次请求超时，复查 H5、管理页、公开列表、详情、评论、周榜和两个月榜均 200，匿名词库 401。部署提交号待 M01 提供，详情未见新增互动字段，需部署新版再测。仅使用约定的一组测试数据。见 shared 与 shared-ui。

| 项目 | 操作、预期与实际 | 状态和接手人 |
|---|---|---|
| A | 异机注册 201、登录和本人查询 200，用户 ID 8，待后台核对相同账号 | 部分完成，M08 |
| B | 发布动态 2，详情与评论 200，H5 正文可见，待管理页核对 ID | 部分完成，M08 |
| C | 图片 1 经 8080、5173、5174 读取均为 200 且字节一致，H5 详情仅 MediaPlaceholder | 文件通过，页面阻塞，M05/M08 |
| D | 后台删除约定动态 2 后，刷新应不可见 | 未执行，等待组长操作后由 M04 复查 |
| E | 主机重启后核对保留账号、动态、媒体 | 未执行，M01 协调保留样本 |
| F | 更换网络后从原虚拟地址访问 | 未执行，M01 协调 |

### 复现和清理

在 src/backend 下通过 JDK 21 的 sh mvnw package 运行主工程；给 MOMENTS_DB_URL、MOMENTS_DB_USER、MOMENTS_DB_PASSWORD、MOMENTS_JWT_SECRET 配置单独空库和随机密钥。先安装 modules/posts，再分别在 posts、interaction 下使用主工程 Maven Wrapper 运行 test，各用独立 MySQL 和 M02_TEST_DB_*、M04_TEST_DB_*。独立用例写入并清理测试表。

另起一套空库，设置 MOMENTS_ADMIN_ACCOUNT、MOMENTS_ADMIN_PASSWORD 并关闭模型，启动本地应用。执行以下命令创建本批虚构数据并断言结果。每轮测试使用新的独立容器和媒体目录，验收后按批次移除该容器和目录。

```sh
python3 scripts/verify_m04_campus.py http://127.0.0.1:18084/api/v1 --week4
```

存量复验先执行 V1–V11，给同一测试对象写入 UTC 11 月 30 日 15:59:59.999999 的 5 分与 16:00:00 的点赞。执行 V12 后分别属于 11 月和 12 月。再写入当月 1 分后两行合计 6 分。该检查仅在隔离库执行。

## 12 月 17 日追加验收

M04 梁国浩工作站，Codex 执行。版本为 3bf355e 加本次变更，macOS、Java 21、Docker MySQL 8.4 独立实例。执行 Maven Wrapper 主工程 package 以及独立 interaction、media 的 test。各使用不同空库，独立模块先安装 posts。结果见[脱敏摘要](week4/2026-12-17.log)。主工程 126、互动 24、媒体 38，失败、错误、跳过均为 0。

| 对接项 | 操作、结果和证据 | 状态与交接 |
|---|---|---|
| M03/M04 上传及评论 | MediaMainAppIntegrationTest 真实 HTTP 上传 PNG、MP4；临时图片本人 200、他人 404。三图乱序提交并发重试只得一条，四图、重复、视频、URL 拒绝；混入他人媒体 403 后评论数为零，原图可重新绑定。纯文字、纯图、图文及跨页回读通过 | 接口通过。M05 仍只发送 content，手机选图、真机上传与预览待执行 |
| M02/M04 生命周期 | 有效图片运行清理后可读；删除评论后原图和缩略图 404，清理后 DELETED。管理员删帖、禁用作者或评论者后旧链接 404。模拟未公开帖子后统计排除且拒绝图片读取 | 隔离库通过，M03 复核共享版本 |
| M01/M04 成就 | 未登录 401，指定 userId 400。两个帖评分 5、5 与 1，排除作者后 3 条均分 3.7。撤赞回退；评论 10 条获称号，删帖或禁用后消失。PostStatsTest 检查 9/10、49/50、199/200、评分九条和十条、4.0/4.5/4.8 上下及舍入边界 | 接口通过，M05 个人页未接入 |
| M01/M05 好友及兴趣 | SocialStatisticsIntegrationTest、InterestRecommendationIntegrationTest 通过。[既有记录](../M01/week4-profile-recommendations/README.md)覆盖自然周推荐。作者主页双账号申请、首次保存立即推荐仍需页面录屏与接口证据 | 追加流程未执行 |
| M03/M05 搜索 | SearchAndHotIntegrationTest 五项通过，含超时回退、热搜过滤。尚缺追加的延迟预算、真实模型成本、至少十条命中及干扰样本准确性验证 | 专项待复验 |
| 共享主机 | ZeroTier 已授权，原测试账号登录 200，动态 2 评论页 200，GET /api/v1/users/me/post-stats 404 | 共享验收阻塞。M01 更新代码并执行 V14 后重试，M05 按接口约定接入。未新增共享测试内容 |

[已有小程序验收记录](../M05/week4/README.md)保留原版本范围。本轮未取得真机或同伴验收结果。

## 第五周创作足迹与第四周复验（2026-12-18）

基线 5301afb，M04 梁国浩。按[第五周分工](../../../specs/第5周最终分工.md#m04)和[互动契约](../../../specs/contracts/interaction-module.md)验收。足迹不生成文字、缩略图或明信片，不使用模型，无提示词。M05 对接四组字段，称号仍走累计统计。

| 层次 | 环境与操作 | 结果 |
| --- | --- | --- |
| 自动测试 | JDK 21、独立 MySQL 8.4，互动模块 | 24 项通过 |
| 自动测试 | 媒体模块默认 H2 | 51 项通过，含明信片删除来源后失效。独立 MySQL 首轮 18 项报错，明信片 6 项固定使用 sa 空密码，搜索 12 项遇到共库 Flyway V4 顺序冲突。搜索另起空库后 12 项通过，不重复累计。明信片 MySQL 测试环境待 M03 修正 |
| 真实接口 · 共享 | ZeroTier 仅登录原测试账号并只读核对 | 登录、本人、post-stats、动态 2 及评论均为 200，足迹 WEEK 返回 404。未改共享数据，待升级后复测。后台删除核对、重启、换网及 A–F 双端验收仍待协作 |
| 真机操作 | M05 小程序接线、上传图片、评论、评分改分、删除后刷新足迹与称号 | 未执行。本人 3 菜、3 师、3 动态、3 关键词仍缺真机记录，历史模拟数据不计入 |

主工程复现条件：默认空库 V1–V15 启动报缺少 memory_postcards。M03 的候选脚本要求 M01 登记正式版本。仅在隔离测试目录将 modules/media/src/main/resources/db/migration-candidates/m03/postcard.sql 复制为 V16__postcard_test_only.sql，设置 SPRING_FLYWAY_LOCATIONS=classpath:db/migration,filesystem:测试目录，再在 src/backend 执行 sh ./mvnw -B -o package。测试编号不占用正式迁移，未改预览库或共享库。

- 自动测试通过（临时迁移条件下）。主工程 139 项无失败、无跳过，打包成功。PostStatsTest 验证北京时间周一零时和跨年月界。MediaMainAppIntegrationTest 覆盖未登录、冒用 userId、重复或非法 range、他人空集、六选五标签、旧帖过滤、北京时间跨日、本人互动排除、改分人数不变、带图评论及隐藏和删除回退，复验评论图片权限和成就降级。
- 真实接口通过（独立 JAR，127.0.0.1:18084，另一套临时 MySQL）。注册三个合成用户，作者发两帖，另两人评分 5、5 和 1，第一帖获赞及评论各一次。ALL、WEEK、MONTH 均返回 200，2 帖、1 个活跃日、校园标签 2 次、均分 3.7。删除第一帖后默认查询仅余 1 帖、标签 1 次，赞评归零、评分剩 1 条 1.0 分。[脱敏请求结果](week5/local-http.log)

### 12 月 18 日足迹三项补正

- 自动测试通过。沿用上述隔离库及候选迁移，运行 sh ./mvnw -B -o -Dtest=PostStatsTest,MediaMainAppIntegrationTest package，9 项通过。两条文字、一条双图、一条视频的占比依次为 0.5、0.25、0.25。检查空用户、周月逐日零值、UTC 1 月 31 日 16 时归入北京时间 2 月、3 月无发布补零。
- [独立 JAR 真实 HTTP 通过](week5/footprint-http.log)。12 月 18 日发布两条文字，WEEK 返回 7 天、MONTH 返回 31 天、ALL 返回 2026-12 一项，均合计两帖。删帖后月计数降至 1。此前 local-http.log 保留为旧版基线。
- 共享部署及真机操作未复验。

### 2026-12-19 预约帖归期复核

M04 梁国浩，基线 3d27fd4。对照 M03 PostcardService.PUBLIC_AT，足迹筛选和分组均取创建时间与预约公开时间较晚者。正式 V16 随仓库迁移，使用独立 MySQL 8.4 空库，未加载临时迁移。

以北京时间本周一或本月 1 日零时为 T，每组通过真实登录接口建立用户，发帖后在测试库设置时间，调用 GET /api/v1/users/me/creation-footprint。两组均使用以下数据。

| 创建时间 | 预约时间 | 本周期预期 |
| --- | --- | --- |
| T | T 前 1 秒 | 计入首日，防止倒填时间回拨 |
| T 前 1 秒 | T | 计入首日，保留延迟公开 |
| T 前 2 秒 | T 前 1 秒 | 仅计入上一周期 |
| T | T 后 40 天 | 未公开，全部范围同样排除 |

旧实现的 appointmentFootprintAcrossWeek 和 appointmentFootprintAcrossMonth 均返回 1 帖，预期 2 帖。回归还检查首日 2 帖、周期内活跃 1 天、全部 3 帖分布在 2 天，以及月界前后各 1 帖和 2 帖。

修复后在 src/backend 运行 `sh ./mvnw -B -o -Dtest=PostStatsTest,MediaMainAppIntegrationTest package`。PostStatsTest 3 项、MediaMainAppIntegrationTest 8 项全部通过，失败、错误和跳过均为 0，打包成功。以上为本地自动化 HTTP 验证，未操作共享环境或真机。

### 2026-12-19 双时区复验结论

原 11 项通过记录使用显式 UTC 连接。按标准裸 URL 复现上海时区 5 项失败后，主工程统一驱动与会话 UTC。两个 JVM 时区分别执行定向 19 项及完整 142 项，四轮均无失败、错误或跳过。预约一小时后公开前四个入口不可见，到期后均可见。上周明信片 1 条、本周足迹 2 条、未公开 1 条排除。[复现与回归表](week5/timezone.md)及[实际 JSON](week5/timezone-samples.json)。本轮为本地 HTTP 自动化，未验证共享部署与真机。

### 2026-12-21 互动并发及月榜

[逐请求、统计、SQL、截图及附件索引](week5-interaction/README.md)。云端接口 126 成功、9 预期拒绝、2 次 503；浏览器详情计数正确，图片路径 404。修复前隔离批次保留 10 次 503，修复后隔离 197 成功、7 预期拒绝、0 意外失败。云端数据库未直查，部署复验与手机操作待确认。

### 2026-12-22 合库后复测

[合库后报告、截图与明细](week5-interaction/retest-1222/README.md)。旧账号样本和历史媒体可读，新三帖前后台一致，删除逐步回退。164 请求中 155 成功、7 预期拒绝、2 次多帖点赞 503。图片视频预览路径仍 404，红黑榜均空，保留待验。

## 12 月 23 日 M04 分档与合库遗留项

新增 MediaMainAppIntegrationTest.concurrentFirstLikesOnDifferentPostsMatchStoredRows，三名读者同一屏障发起两帖 2+1 点赞。先断言首轮均为 200，再重放。两轮分别核对详情、有效行数和去重人数均为 2、1。独立 MySQL 8.4 空库，关闭模型，JVM Asia/Shanghai、UTC 分别运行 sh mvnw -B -o -ntp verify，各 149 项通过。新增测试前上海基线 148 项通过，独立互动模块 sh ../../mvnw -B -o test 24 项通过，均无跳过。

[隔离分档](week5-interaction/load-1223/README.md)完成 23400 次，7 个阶段落库核对正确。启动对账连接异常批次另存。[H5 双账号](week5-interaction/load-1223/h5/README.md)通过图片评论、分页、改分、称号回退和足迹切换。[云端只读](week5-interaction/load-1223/public.md)入口、原图和视频可用。版本和窗口未确认，未写云端，503 仍待查。A–F 的新旧批次、真机和协作缺项见[全组矩阵](week5-interaction/load-1223/matrix.md)。
