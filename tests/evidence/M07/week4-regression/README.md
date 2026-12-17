# M07 第 4 周追加回归：互助状态搜索样例、筛选与终态可见性

日期：2026-12-17。仓库基线：`main` @ `d92c076`。环境：共享后端 `http://10.168.72.228:8080/api/v1`（ZeroTier 网络 `08752e18b15004a8`）。数据账号：作者 `m07_wangyu`（用户 ID 7，昵称“王誉M07”）；评论账号 `m07_reg_reader`（用户 ID 12，昵称“M07回归读者”）。不记录密码、JWT 或令牌。

本轮只做 M07 相关回归与样例交付，没有修改 M05 页面，也没有修改 M03 搜索实现；发现的问题已经按接口结果记录，供 M03/M04 处理。

## 一、固定样例（供 M03 搜索准确性）

六条样例共用标签 `M07状态回归` 和正文前缀 `M07状态回归样例`，正文与标签**不包含状态词**；每条都绑定 1 张真实上传的图片，并由 `m07_reg_reader` 预置 1 条文本评论。状态通过真实接口产生：

| key | postId | 类型 | 实际对外状态 `statusText` | 内部状态 | appointmentId | mediaId |
| --- | --- | --- | --- | --- | --- | --- |
| help_unresolved | 11 | HELP | 未解决 | UNRESOLVED | - | 4 |
| help_resolved | 12 | HELP | 已解决 | RESOLVED | - | 5 |
| wanted_recruiting | 13 | HELP_WANTED | 招募中 | OPEN | 1 | 6 |
| wanted_ended | 14 | HELP_WANTED | 已结束 | CLOSED | 2 | 7 |
| lost_searching | 15 | LOST_FOUND | 寻找中 | OPEN | 3 | 8 |
| lost_found | 16 | LOST_FOUND | 已找回 | RESOLVED | 4 | 9 |

状态产生方式：ID 12 执行 `PATCH /help-requests/12/status` 的 `RESOLVE`；ID 14 执行 `PATCH /appointments/2/status` 的 `CLOSED`；ID 16 执行 `PATCH /mutual-aid/posts/16/status` 的 `RESOLVE`。其余保持初始状态。

负样例（仅用于验证删除/隐藏后不可见，不应被搜索返回）：

| key | postId | 操作 | 后续读取结果 |
| --- | --- | --- | --- |
| deleted_normal | 17 | 作者删除普通动态（带媒体与评论） | `GET /posts/17`、评论列表、媒体内容均 404 |
| hidden_wanted | 18 | 作者隐藏缺人预约（appointment 5） | `GET /posts/18`、评论列表、媒体内容均 404 |

## 二、M02 真实查询层状态筛选验证

对六条样例执行 `GET /posts?tag=M07状态回归&kind=...&status=...`（中文状态 URL 编码）：

| 查询 | 期望 ID | 实际 ID | 结果 |
| --- | --- | --- | --- |
| `kind=HELP&status=未解决` | 11 | 11 | 通过 |
| `kind=HELP&status=已解决` | 12 | 12 | 通过 |
| `kind=HELP_WANTED&status=招募中` | 13 | 13 | 通过 |
| `kind=HELP_WANTED&status=已结束` | 14 | 14 | 通过 |
| `kind=LOST_FOUND&status=寻找中` | 15 | 15 | 通过 |
| `kind=LOST_FOUND&status=已找回` | 16 | 16 | 通过 |

六条均精确命中目标 ID，未返回反例。M02 的 `status` 条件在真实 SQL 查询层执行，`DatabasePublicPostQuery` 使用 `BUSINESS` 生效状态表达式。

## 三、终态后的媒体与评论可见性

六条样例在终态操作后均满足：

- `GET /posts/{id}` 仍返回 200，`statusText` 与预期一致，`media` 保留 1 张；
- 媒体内容 URL 返回 200；
- `GET /posts/{id}/comments` 返回 200，预置评论仍在。

已解决（12）、已结束（14）、已找回（16）只结束业务状态，没有删除动态、媒体或评论。

负样例的删除/隐藏结果见上表：动态、评论和媒体均返回 404；说明真正删除或隐藏时按既有公开规则统一拒绝读取。

**未完成/阻塞：**

1. **带图评论**：2026-12-17 20:30 复测时，共享后端 `POST /api/v1/posts/11/comments` 携带 `imageIds` 仍返回 HTTP 400 `VALIDATION_ERROR`，消息为“不支持的字段：imageIds”；`GET /api/v1/users/me/post-stats` 仍为 404。M04 的评论图片与个人统计实现此时已合入 `main` @ `d92c076`，但共享主机尚未更新，因此“带图评论在终态后仍可读”暂无法验证，记为阻塞，不能写成通过；待共享后端部署 M04 实现后复测。文本评论的终态可读性已验证。
2. **禁用作者负样例**：缺少管理员账号，无法在共享环境禁用测试作者，未执行。

## 四、M03 搜索准确性实测结果（当前缺口）

通过 `POST /api/v1/search/natural`（`targetTypes=["POST"]`、`pageSize=50`）对同一标签执行以下查询。**七个查询均返回全部六条样例 ID**（16、15、14、13、12、11），包括与查询状态相反的结果：

| 查询 | 期望只返回 | 实际返回样例 ID |
| --- | --- | --- |
| `M07状态回归` | 11–16 全部 | 16,15,14,13,12,11 |
| `M07状态回归 未解决的求助` | 11 | 16,15,14,13,12,11（含已解决 12） |
| `M07状态回归 已解决的求助` | 12 | 16,15,14,13,12,11（含未解决 11） |
| `M07状态回归 招募中的缺人` | 13 | 16,15,14,13,12,11（含已结束 14） |
| `M07状态回归 已结束的缺人` | 14 | 16,15,14,13,12,11（含招募中 13） |
| `M07状态回归 寻找中的失物` | 15 | 16,15,14,13,12,11（含已找回 16） |
| `M07状态回归 已找回的失物` | 16 | 16,15,14,13,12,11（含寻找中 15） |

本次七次请求均显示 `status=TIMEOUT_FALLBACK`、`engineMode=FALLBACK_KEYWORD`（模型等待超时后回退）；`parsedIntent.keyword` 只是把状态词拼入普通关键词，`parsedIntent` 没有状态字段，最终查询未向 M02 传递状态条件。因此当前**不能**满足“模型简介说未解决、实际不返回已解决内容”的要求。

问题归属：M03 的搜索意图解析/查询参数组装未传递互助状态；M07 的状态数据与 M02 的 `status`/`businessStatus` 查询本身已验证正确。建议 M03 在 `ParsedSearchIntent` 增加业务状态并在 `SiteSearchService.safeParseFilter`/M02 查询中传入 `PostFilter.status`，用上表固定 ID 做正反断言；M07 不修改页面和 M03 搜索代码，如需状态解析口径可复用 [M07 接口约定](../../../../specs/contracts/mutual-aid-module.md)。

## 五、数据文件

- `regression-results.json`：本次完整 API 结果（样例、直接筛选、终态检查、负样例、带图评论探测、搜索 7 次结果、findings/blockers）。
- `search-samples.json`：给 M03 使用的精简固定样例与期望结果。
- 样例标签：`M07状态回归`；样例 ID：11–16；负样例 ID：17、18。

原始接口约定见 `specs/contracts/mutual-aid-module.md` 与 `specs/contracts/m02-week4-6.md`。共享环境当前实际库仍为 MySQL 8.0.41；本次未执行 MySQL 8.4 隔离迁移验证。
