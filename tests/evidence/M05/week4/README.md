# M05 第4周验证记录（2026-12-17）

- 执行人：成员 05（开发助手协助自动化验证）
- 环境：Windows 11、Node v24.21.0、pnpm、ZeroTier 10.168.72.249/24、共享主机 10.168.72.228:8080
- 后端基线：`main` = `5f38470`（含 M02/M03/M04 第4周与 M06 第4周合并；M07 第4周分支 `feature/wy-week4-mutual-aid` 尚未合入 main）
- 前端代码：分支 `feature/m05-week4`，提交 `390e4b2`（本地分支，尚未推送）

## 自动化结果

| 检查 | 结果 |
| --- | --- |
| `pnpm type-check` | 退出码 0 |
| `pnpm test` | 133 项全部通过（14 个文件） |
| `pnpm test:node` | 14 项通过 |
| `pnpm test:m07` | 26 项通过 |
| `pnpm build:mp-weixin` | 成功，注册 21 个页面（含作者主页） |

## 共享后端实测（只读公开接口）

| 接口 | 观察 |
| --- | --- |
| `GET /posts?page=1&pageSize=1` | 200；文件字段含 `likeCount`、`commentCount`、`liked`、`myRating`、`visibilityStatus`、`businessStatus`、`media`、`rating`、`tags` |
| `GET /users/7/posts?page=1&pageSize=1` | 200（第4周公开作者动态接口已生效） |
| `GET /search/hot` | 200；`windowStartDate` 2026-12-14（周一）、`windowEndDate` 2026-12-20，自然周口径；响应仍带旧 `windowDays` 字段 |
| `GET /posts/6/comments?page=1&pageSize=1` | 200 |
| `GET /appointments?page=1&pageSize=5` | total=0，首屏无真实预约数据可验证 `slotPolicyNotice` |
| `GET /posts` 字段 | 暂未包含 `statusText`（M07 第4周未合入 main，需其合并并重启主机后复验） |

## 本地隔离后端端到端验证（2026-12-17 16:47–16:54）

在本地独立 MySQL 8.4（数据库 `moments_m05_verify`，端口 3306）和本地后端（`main` `5f38470` + 下方修复，端口 18080，关闭 LLM）上，用两个临时普通账号按前端实际请求形状走了一遍，共 25 项检查全部通过（`PASS`）。未使用共享库，也未写共享数据。

覆盖：注册/登录、`GET /users/me`、普通动态发布与详情、跨用户点赞/评分/评论及摘要、昵称修改、头像上传、媒体上传、动态媒体 `previewUrl`、作者公开动态、求助发布与标记已解决、缺人发布 + `POST /appointments`（`slotPolicyNotice`/`pendingHoldsSlot`/`itemInventory`/`conditionVersion`）、报名提交 `applicantNote`、提交条件快照 `submittedConditions`、作者审核通过、物品库存调整、失物发布 + 预约、`POST /search/post-suggestions`、自然语言搜索、热搜自然周窗口。另验证了作者公开资料、推荐设置和好友推荐接口。

**发现并修复一个后端缺陷**：`POST /search/post-suggestions` 和 `POST /search/entity-suggestions` 在 `main` 上返回 500。原因是 `SiteSearchService.suggestPostDraft`/`suggestEntities` 调用了要求已有事务的 `PostIdentityAdapter.lockActiveActor`（`@Transactional(propagation = MANDATORY)`），但方法自身没有 `@Transactional`。已给两个方法补上 `@Transactional`，本地复测返回 `OK`（降级 `FALLBACK_KEYWORD`，`autoApplied=false`）。该修复目前只在本地分支，共享主机需要更新后才能生效。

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
- 动态/互助状态的 `statusText` 优先采用服务端值，旧后端缺省时前端按内部枚举推导；M07 第4周合并后需复验。
- 发布页已支持选择日常/求助/缺人/失物；缺人、失物在发布动态后调用 `POST /appointments` 创建预约（公开时间、截止时间、人数上限、允许账号、条件说明），预约创建失败时保留已发布动态并支持单独重试。该流程的真实请求需在页面用本人账号实测。
