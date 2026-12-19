# M04 第 1 周互动接口与数据库交接

适用周次为 2026 年 11 月 20 日至 26 日。表结构候选已随 M04 模块提供。本文依据 [API 约定](api.md)、[数据模型](data-model.md) 与 [M02 动态模块交接](posts-module.md)。本文给出的响应是接口设计样例，供 M01、M02、M07 确认后在后续周实现和联调。

## 数据表与约束

| 表 | 字段 | 约束与用途 |
| --- | --- | --- |
| `ratings` | `id`、`post_id`、`user_id`、`score`、`created_at`、`updated_at` | `UNIQUE(post_id, user_id)` 保证每个用户对每条动态只有一条评分。`score` 为 `INT`，数据库限制 1–5，服务端还须拒绝 JSON 小数和字符串。重复评分更新原行，保留 `id` 和 `created_at`。 |
| `comments` | `id`、`post_id`、`user_id`、`content`、`status`、`created_at` | 只支持一级评论。`content` 为 `VARCHAR(500)`，数据库按字符限制 1–500。`status` 为 `ACTIVE` 或 `DELETED`，公开分页只返回 `ACTIVE`。 |

两表通过有符号 `BIGINT` 外键引用 `users.id`、`posts.id`，采用 InnoDB、`utf8mb4` 与 UTC `DATETIME(6)`。评论分页使用 `(post_id, status, created_at DESC, id DESC)` 索引。两表均有 `user_id` 索引用于处理禁用用户。候选脚本须在 `users`、`posts` 之后执行。M01 负责登记正式 Flyway 版本号并安排合入顺序。

## HTTP 接口设计

| 方法与路径 | 权限和参数 | `data` 字段 |
| --- | --- | --- |
| `PUT /api/v1/posts/{postId}/rating` | 已登录且非作者的普通用户。请求体 `{ "score": 5 }`，值为 1–5 的 JSON 整数。 | `{ "score": 5, "rating": { "average": 4.5, "count": 2 } }`。`score` 是本次登录用户保存的分值。 |
| `POST /api/v1/posts/{postId}/comments` | 已登录且非作者的普通用户。请求体 `{ "content": "这个角度很好看" }`。去除首尾空白后按 Unicode 码点计算 1–500 字符，拒绝纯空白。 | `{ "id": 301, "author": { "id": 22, "nickname": "小周" }, "createdAt": "2026-11-23T12:00:00Z" }`。 |
| `GET /api/v1/posts/{postId}/comments?page=1&pageSize=10` | 公开。`page` 默认 1 且从 1 开始。`pageSize` 默认 10，允许 1–50。 | `{ "items": [...], "page": 1, "pageSize": 10, "total": 1 }`。每项含 `id`、`author`、`content`、`createdAt`。`total` 为当前动态可见评论数。空页返回 `items: []`。 |

`postId` 必须为正整数。评论按 `createdAt DESC, id DESC` 排序，同一时间以 ID 倒序打破并列。评分摘要在动态详情和列表统一使用 `rating.average`、`rating.count`。平均分按有效评分计算，四舍五入保留一位小数。无评分返回 `{"average":null,"count":0}`。评论展示应按纯文本处理。

### 评论分页成功样例

```json
{
  "code": "OK",
  "data": {
    "items": [{"id":301,"author":{"id":22,"nickname":"小周"},"content":"这个角度很好看","createdAt":"2026-11-23T12:00:00Z"}],
    "page": 1,
    "pageSize": 10,
    "total": 1
  },
  "message": ""
}
```

### 统一错误响应

| HTTP 状态与错误码 | 互动场景 |
| --- | --- |
| `400 VALIDATION_ERROR` | 路径、分页或请求体参数无效。例如 `score` 为 `4.5`、`"4"` 或 `6`，评论为空白或超过 500 字符。 |
| `401 UNAUTHENTICATED` | 提交时未登录、令牌已失效或登录用户已禁用。 |
| `403 FORBIDDEN` | 动态作者评价本人动态，或管理员身份尝试评分、评论。 |
| `404 NOT_FOUND` | 动态不存在、已删除或作者已禁用。评分提交、评论提交和评论列表都遵守此规则。 |
| `409 CONFLICT` | 确实出现数据状态冲突，客户端可刷新后重试。合法的再次评分走更新。 |

```json
{"code":"NOT_FOUND","data":null,"message":"动态不存在或已不可见"}
```

## 跨模块交接

| 对接方 | 现有入口与 M04 接法 | 待确认或后续验证 |
| --- | --- | --- |
| M02 动态 | 评论列表调用 `PostAccess.requireVisible(long)`。提交在事务内先由 M01 的 `IdentityPort.lockActiveActor(Actor)` 锁定当前用户，再调用 `PostAccess.lockVisibleForInteraction(long)` 检查可见性并锁定动态。根据返回的作者 ID 与当前登录用户 ID 判定能否互动。 | 已按 `PostAccess` 源码核对签名和事务边界。请 M02 复核软删除后保留关联行、经可见性检查统一返回 404 的约定。 |
| M02 评分摘要 | M04 后续实现 `RatingPort.summarize(Set<Long>)`。批量聚合并为每个请求 ID 返回 `RatingSummary`，无评分补 `null` 和 `0`，供列表和详情复用。 | M02 复核 `average` 与 `count` 字段以及空结果。真实评分聚合在接入后复验。 |
| M01 认证与禁用 | 互动用户 ID 来自已验证 JWT。M01 发起禁用事务，锁用户行，调用 M02 的 `AuthorPosts.hideByAuthor(long)`，再调用 M04 的互动清理入口。M04 在同一事务将该用户发表的评论设为 `DELETED`，删除该用户发出的评分。 | 请 M01 确认清理调用签名和正式 Flyway 版本号。禁用、动态隐藏、互动清理、令牌失效和审计须参与同一事务。 |
| M07 小程序 | 用三个端点和表内字段接入详情页。无评分显示“暂无评分”。评论刷新从第一页开始，动态不可见时按 404 展示。 | 请 M07 核对评分提交后的 `data.rating`、评论分页字段与错误提示。待服务和页面接入后，用不同账号真实联调。 |

动态删除由 M02 将 `posts.status` 改为 `DELETED`，数据库保留原评分和评论。M04 使用 M02 的读取和写入入口约束访问。写入与动态删除通过同一动态行锁协调。评分修改与首次写入共用用户到动态的锁顺序，数据库唯一约束兜底。禁用用户的清理范围按发出互动的 `user_id` 处理。

## 2026-12-16 前端互动交接补充

评论继续采用createdAt DESC、id DESC分页；“全部评论”指通过继续加载读取所有当前可见评论，不允许只展示固定第一页或取消分页限制。页间新增评论时，M05按评论id去重。

M05采用当前页弹出评论输入框和1—5整数滑动评分面板；输入/滑动过程不请求写接口，明确确认才提交。请求期间阻止重复点击，失败不自动重复发送并保留草稿/选择。已有评分修改不增加人数，成功后重新取得后端权威摘要；无人评分显示“暂无评分”。列表和详情使用相同字段，M02批量返回，M04维护计算口径。

作者自身操作权限、1—500字符评论校验与既有接口方法保持。详细交互和验收见[小程序互动约定](miniapp-ui.md#动态列表与详情的互动交互2026-12-16确认)。本次只补充需求，不把未实现页面标记为完成。

## 第四周接口增量（2026-12-16）

- 列表和详情顶层增加 likeCount、commentCount、liked、myRating（未评分为 null）。保留 rating.average/count。评论按 createdAt、id 双降序。
- 管理员在 /api/v1/admin/sensitive-words 上 GET 分页、POST {word,enabled} 返回 201，PATCH /{id} 更新两字段，PATCH /{id}/status 仅传 enabled，DELETE /{id} 返回 200。响应词条含 id、word、enabled、createdAt、updatedAt。词条去首尾空白后 1–100 码点，NFKC 和 Locale.ROOT 小写后判重及子串匹配。重复 409，禁止普通账号管理 403。发布、编辑、评论命中启用词返回 400 VALIDATION_ERROR，拒绝写入。

## 12 月 17 日追加

POST /api/v1/posts/{postId}/comments 支持 {"content":"校园","imageIds":[21,22],"clientRequestId":"mobile-1"}。图片可省略或 0–3 个不同正整数，正文去首尾空白后至多 500 码点，有图可为空或省略。建议每次发送生成 1–64 位字母数字或 ._- 请求键，同用户重试原样返回，改内容或已删除返回 409；无键纯文字维持旧语义。成功 200，原评论及分页项增加 images 数组，见媒体契约。四图或空评论示例 400 {"code":"VALIDATION_ERROR","data":null,"message":"请填写评论或选择图片"}。
GET /api/v1/users/me/post-stats 仅本人普通用户，拒绝 userId。200 的 data 示例 {"totalLikes":10,"totalComments":0,"rating":{"average":null,"count":0},"ratingCount":0,"badges":[{"code":"LIKES","name":"初露人气","level":1,"currentValue":10,"nextThreshold":50}]}。最高级下一门槛为 null。评分按有效外部记录加权，一位小数仅供展示，称号按原始总分比较。未登录 401 UNAUTHENTICATED。

同用户相同 clientRequestId 只创建一次。相同键换图、换正文或换帖返回 409 CONFLICT。无键图片依靠媒体独占约束防止二次绑定。示例成功项 {"id":81,"author":{"id":9,"nickname":"测试同学"},"content":"","createdAt":"2026-12-17T08:00:00Z","images":[{"id":21,"url":"/api/v1/media/21/content","thumbnailUrl":"/api/v1/media/21/thumbnail","width":640,"height":480}]}。旧评论 images 为 []。正文与图片皆空返回 400，提交 4 张图片的提示为“最多选择三张图片”。

称号 code 为 LIKES、COMMENTS、RATING，各只取最高级。点赞与评论按 10、50、200；评分至少 10 条并用总分和记录数直接比较 4.0、4.5、4.8。currentValue 为展示数值，level 为 1–3，最高档 nextThreshold=null。统计采用单条查询，复用 M02 当前公开条件，排除本人和失效账号，按互动类型分别累计。不得提交其他人的 userId。

## 第五周 · 本人创作足迹（M04，2026-12-18）

普通用户携带 Bearer 登录凭证请求 GET /api/v1/users/me/creation-footprint?range=WEEK。仅允许一个可选参数 range，取 WEEK、MONTH 或 ALL（默认）。未登录 401，管理身份 403，非法范围、重复参数或指定 userId 等返回 400。ALL 成功响应 data 示例：

```json
{
  "overview": {"postCount":2,"activeDays":1,"textCount":1,"textRatio":0.5000,"imageCount":1,"imageRatio":0.5000,"videoCount":0,"videoRatio":0.0000},
  "trend":[{"date":"2026-12","postCount":2}],
  "topTags":[{"name":"校园","postCount":2}],
  "interactions":{"totalLikes":1,"totalComments":0,"rating":{"average":3.7,"count":3}}
}
```

按本人当前公开动态的发布时间选帖（与明信片一致，预约帖取 posts.created_at 和 appointments.publish_at 较晚者，普通帖取 posts.created_at；周期筛选、活跃日及趋势共用该时间，尚未公开的预约帖不计入）。北京时间周一或每月 1 日零时起，至下一周期零时前。ALL 不设周期限制。按有效动态附件分类，每帖只计一次，有视频归视频，否则有图归图片，其余归纯文字。Ratio 为对应帖数除以总帖数（0–1，四位小数，无帖为 0）。趋势按北京时间升序，WEEK 返回周一至周日，MONTH 返回当月全部日期（YYYY-MM-DD），包括尚未到达的日期。ALL 按月汇总，从首个有效发布月到本月（YYYY-MM），无帖返回空趋势。所有缺口补 0。标签按关联帖子数降序，平局按名称 UTF-8 字节序、ID 升序，最多五项。无帖时计数为零、标签为空。互动统计所选帖子截至查询时的有效外部互动，评分按所有有效记录等权计算，四舍五入一位，无评分 average 为 null。累计称号仍读取 post-stats，不按周期重新授予。无需模型、提示词、缓存或额外上传。M05 直接读取四组字段，M03 继续维护明信片失效机制。

### 时间存储与公开判定（2026-12-19）

主工程的 posts.created_at、appointments.publish_at 与 deadline 为 DATETIME(6)，字段保存 UTC 日历值。Connector/J 连接、MySQL 会话及 Hibernate 按 UTC 绑定和读取时刻，部署 URL 不应覆盖为本地时区。公开判断用 UTC 时刻比较，publish_at 到达后仍须通过帖子、作者及预约可见性校验。仅在划分自然周、月、日时使用北京时间。接口字段不变，历史数据不自动迁移。
