# M05 第4周验证记录（2026-12-17）

- 执行人：成员 05（开发助手协助自动化验证）
- 环境：Windows 11、Node v24.21.0、pnpm、ZeroTier 10.168.72.249/24、共享主机 10.168.72.228:8080
- 后端基线：初版 `main` = `5f38470`（含 M02/M03/M04 第4周与 M06 第4周合并）；M07 第4周随后以 `d064b54` 合入，M05 第4周也合并后远端 `main` = `f8affcf`。
- 前端代码：第4周分支 `feature/m05-week4` 已合并进 `main` 并推送（含 `390e4b2` 等提交），最终 `main` = `f8affcf`

## 自动化结果

| 检查 | 结果 |
| --- | --- |
| `pnpm type-check` | 退出码 0 |
| `pnpm test` | 133 项全部通过（14 个文件） |
| `pnpm test:node` | 14 项通过 |
| `pnpm test:m07` | 26 项通过 |
| `pnpm build:mp-weixin` | 成功，注册 21 个页面（含作者主页） |
| `pnpm build:h5` | 成功（H5 共享联调入口构建通过） |

## 共享后端实测（只读公开接口）

| 接口 | 观察 |
| --- | --- |
| `GET /posts?page=1&pageSize=1` | 200；文件字段含 `likeCount`、`commentCount`、`liked`、`myRating`、`visibilityStatus`、`businessStatus`、`media`、`rating`、`tags` |
| `GET /users/7/posts?page=1&pageSize=1` | 200（第4周公开作者动态接口已生效） |
| `GET /search/hot` | 200；`windowStartDate` 2026-12-14（周一）、`windowEndDate` 2026-12-20，自然周口径；响应仍带旧 `windowDays` 字段 |
| `GET /posts/6/comments?page=1&pageSize=1` | 200 |
| `GET /appointments?page=1&pageSize=5` | total=0，首屏无真实预约数据可验证 `slotPolicyNotice` |
| `GET /posts` 字段 | 初次检查时无 `statusText`；M07 合入并把主机更新到 `f8affcf` 后，已包含 `statusText`（见下节） |

### M07 合入并第二次更新主机后的复验（2026-12-17 17:06 后）

- `GET /posts?page=1&pageSize=1` 已返回 `statusText`（示例求助帖返回 `已解决`，`businessStatus=RESOLVED`）。
- 中文状态筛选：`GET /posts?kind=HELP&status=已解决` 返回 200，`total=1`；`status=未解决` 返回 `total=0`。
- `GET /mutual-aid/posts/6` 已返回 `statusText` 字段（值为 `已解决`），互助聚合字段与 M07 契约一致。
- 主机 `/appointments` 仍为 `total=0`，M06 的预约表单/审核仍需真实业务数据在页面上验证。
- 远端 `main` 为 `f8affcf`，含 M07 的 `d064b54`、M05 第4周前端与搜索建议接口事务修复 `2774062`；主机已更新到该版本。

## 本地隔离后端端到端验证（2026-12-17 16:47–16:54）

在本地独立 MySQL 8.4（数据库 `moments_m05_verify`，端口 3306）和本地后端（`main` `5f38470` + 下方修复，端口 18080，关闭 LLM）上，用两个临时普通账号按前端实际请求形状走了一遍，共 25 项检查全部通过（`PASS`）。未使用共享库，也未写共享数据。

覆盖：注册/登录、`GET /users/me`、普通动态发布与详情、跨用户点赞/评分/评论及摘要、昵称修改、头像上传、媒体上传、动态媒体 `previewUrl`、作者公开动态、求助发布与标记已解决、缺人发布 + `POST /appointments`（`slotPolicyNotice`/`pendingHoldsSlot`/`itemInventory`/`conditionVersion`）、报名提交 `applicantNote`、提交条件快照 `submittedConditions`、作者审核通过、物品库存调整、失物发布 + 预约、`POST /search/post-suggestions`、自然语言搜索、热搜自然周窗口。另验证了作者公开资料、推荐设置和好友推荐接口。

**发现并修复一个后端缺陷**：`POST /search/post-suggestions` 和 `POST /search/entity-suggestions` 在 `main` 上返回 500。原因是 `SiteSearchService.suggestPostDraft`/`suggestEntities` 调用了要求已有事务的 `PostIdentityAdapter.lockActiveActor`（`@Transactional(propagation = MANDATORY)`），但方法自身没有 `@Transactional`。已给两个方法补上 `@Transactional`，本地复测返回 `OK`（降级 `FALLBACK_KEYWORD`，`autoApplied=false`）。该修复已随 `2774062` 进入 `main`（`f8affcf`），共享主机更新到该提交后生效；页面上的建议按钮仍需用本人账号在共享环境点一次确认。

说明：作者本人给本人动态点赞/评分/评论返回 403 是后端既有规则，验证脚本改为由第二个账号完成互动。

## 未执行（需本人账号与页面操作）

以下项目没有用测试账号冒充本人、也没有向共享库灌入测试数据，**未执行，不记为通过**：

- 本人账号注册、登录、昵称编辑、头像裁剪上传
- 图片/视频发布、上传进度、失败重试与标签建议
- 广场点赞/评论/评分、卡片数量刷新、详情评论分页与置顶去重
- 作者主页公开资料与公开动态
- 报名表单 `applicantNote` 提交、审核页 `submittedConditions`/`applicantNote` 展示
- 第4周本人实测数据：3 条动态、3 个菜品与 3 个老师各 1 次评分、3 个关键词搜索
- 共享环境 A—F 验收与微信开发者工具/真机页面检查

## 说明

- 详情页的 `slotPolicyNotice` 在旧后端缺省时回退为“审核通过后才占名额”；M06 第4周后端生效后以服务端值为准。
- 动态/互助状态的 `statusText` 优先采用服务端值，旧后端缺省时前端按内部枚举推导；主机 M07 生效后已复验字段与中文筛选接口，页面级显示仍需在本人账号流程中确认。
- 发布页已支持选择日常/求助/缺人/失物；缺人、失物在发布动态后调用 `POST /appointments` 创建预约（公开时间、截止时间、人数上限、允许账号、条件说明），预约创建失败时保留已发布动态并支持单独重试。该流程的真实请求需在页面用本人账号实测。

## 2026-12-17 第四周追加整改本机验证

本节只记录本机自动化与本机构建，不把真机或共享环境结果计入通过。

| 检查 | 结果 |
| --- | --- |
| `vue-tsc --noEmit` | 退出码 0 |
| `pnpm test` | 18 个文件、151 项全部通过 |
| `pnpm test:node` | 14 项通过 |
| `pnpm test:m07` | 26 项通过 |
| `pnpm build:mp-weixin` | 成功 |
| `pnpm build:h5` | 成功 |

新增/补充的自动化覆盖：评论请求纯文字兼容、`imageIds`/`clientRequestId` 请求体、四图拒绝、`GET /users/me/post-stats` 路径；作者主页关系读取 M01 `GET /users/{id}/relationship` 并保留收到申请的 `requestId`、本人及未登录分支；媒体临时路径格式判断；搜索请求使用 25000ms 专用超时；用户错误文案过滤。

本机代码完成范围：图片/视频发布格式判断与失败保留、带图评论（最多 3 张、进度、失败重试、预览）、作者主页申请好友与接受/拒绝、吉祥物轻点/拖动分离、搜索短介绍/真实卡片/25 秒专用客户端超时、30 秒本地代理/取消与迟到响应丢弃、兴趣保存后立即刷新推荐动态、我的动态累计互动与最多 3 个成就、可见技术性文案清理。

**未验证**：真实手机浏览器、微信开发者工具、真实上传/播放、评论图片权限与生命周期、搜索延迟/取消真机表现、共享主机 M01/M03/M04 新增接口部署后的页面级联调。搜索卡片按 `POST` 结果调用 `GET /posts/{id}` 读取权威详情，不能代替共享环境验收；搜索结果简要介绍来自 M03 `parsedIntent.intentSummary`。
