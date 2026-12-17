# 数据模型约定 v1

本文件定义数据库实体和约束；可执行结构由 `src/backend/` 中的 Flyway 迁移文件维护。

M02 已提供 `posts`、`tags`、`post_tags` 的候选迁移，位置为 `src/backend/modules/posts/src/main/resources/db/migration-candidates/m02/posts.sql`（相对项目根目录）。正式版本号由 M01 在合入前登记；模块测试的 V1/V2 顺序仅用于独立测试库，不是全组正式版本号。动态模块使用 UTC `DATETIME(6)`，正文上限 10000 个 Unicode 码点，标签采用区分大小写的 `utf8mb4_0900_bin`；具体交接见 [M02 实施约定](posts-module.md)。

## 核心实体

| 实体 / 表名 | 关键字段 | 关系和约束 |
| --- | --- | --- |
| 用户 `users` | `id`、`account`、`password_hash`、`nickname`、`role`、`status`、`token_version`、`created_at` | `account` 唯一；密码只存 BCrypt 哈希；`role` 为 USER 或 ADMIN，`status` 为 ACTIVE 或 DISABLED |
| 动态 `posts` | `id`、`author_id`、`text`、`status`、`created_at`、`updated_at` | 多对一关联用户；作者身份由服务端写入；`status` 为 ACTIVE 或 DELETED |
| 媒体 `media` | `id`、`post_id`、`uploaded_by`、`type`、`storage_key`、`status`、`sort_order`、`created_at` | 一条动态对应零到多个媒体；上传时 `post_id` 为空、`status` 为 PENDING，绑定动态后为 ACTIVE |
| 标签 `tags` | `id`、`name` | 标签名唯一；保存前去除首尾空格，长度 1–20 字符 |
| 动态标签 `post_tags` | `post_id`、`tag_id` | 复合唯一键，防止同一动态重复挂同一标签 |
| 评分 `ratings` | `id`、`post_id`、`user_id`、`score`、`created_at`、`updated_at` | `post_id + user_id` 唯一；分值 1–5 的整数，再次评分更新原记录 |
| 评论 `comments` | `id`、`post_id`、`user_id`、`content`、`status`、`created_at` | 评论关联用户和动态；只支持一级评论，长度 1–500 字符 |
| 管理操作 `admin_operation_logs` | `id`、`admin_id`、`action`、`target_type`、`target_id`、`created_at` | 记录管理员删除用户或动态的行为 |

管理员使用同一张 `users` 表，角色为 ADMIN；初始化脚本从环境变量读取初始密码后创建管理员账号。

## 关系图

```mermaid
erDiagram
    USERS ||--o{ POSTS : publishes
    POSTS ||--o{ MEDIA : contains
    POSTS ||--o{ POST_TAGS : labeled_with
    TAGS ||--o{ POST_TAGS : belongs_to
    USERS ||--o{ RATINGS : gives
    POSTS ||--o{ RATINGS : receives
    USERS ||--o{ COMMENTS : writes
    POSTS ||--o{ COMMENTS : receives
```

## 数据和查询约束

- `posts(author_id, created_at)` 支持“我的动态”；`posts(created_at, id)` 支持时间倒序和分页。
- `post_tags(tag_id, post_id)` 支持按标签检索；日期范围使用动态的 `created_at`，按北京时间自然日包含起止日期。
- `ratings(post_id, user_id)` 唯一，平均分由有效评分记录计算并四舍五入到 1 位小数；无评分时返回 `null`、人数为 0。
- 删除动态时把 `posts.status` 设为 DELETED；动态列表、详情、评论和媒体读取均不返回已删除动态的内容。
- 删除用户时把 `users.status` 设为 DISABLED，其发布的动态设为 DELETED，其评论设为 DELETED，移除其发出的评分，`token_version` 加 1。
- 媒体访问地址由服务端生成，数据库保存存储标识；不要把用户原始文件名直接当作存储键。
- 媒体只能绑定上传者自己创建的动态，且每个媒体仅绑定一条动态。未绑定 24 小时的媒体记录与文件由清理任务移除。

## 数据库迁移规则

每次改表新增一个 Flyway 迁移文件，文件名使用 `V序号__说明.sql`。不要直接修改已被组员使用的旧迁移文件；需要变更时创建新版本并同步本文件。

2026-11-26：主工程正式迁移 V2 已用于 `admin_operation_logs`，登记为 DISABLE_USER / USER 审计记录。M02 候选 posts.sql 尚未进入主迁移目录，合入时分配 V3 或后续未占用编号。账号禁用、token_version 递增和日志同事务；M02/M04 内容清理由 UserDisabled 同步事件接入，当前未完成跨模块验收。

## M01第4周增量：V11

- `users.avatar_key`：可空UUID字符串，唯一索引，指向当前头像文件；旧头像不再被此字段引用时公开读取拒绝。
- `friend_recommendation_pool`：主键`(user_id,week_start,candidate_id)`，每用户每周最多1000个生成候选；`(user_id,week_start,rank_no)`唯一，状态索引`(user_id,week_start,state,rank_no)`；状态WAITING/SHOWN/REJECTED/ACCEPTED。
- 现有`friend_recommendations`保留5个展示槽位，接受后替换槽位候选；池内保留原候选状态，防止同周重复出现。
- V11将已有5槽位迁入SHOWN，不删除旧表与历史数据。没有后备候选的旧批次无法保证补满，下一自然周重新生成。

## M04 第四周 V12

campus_entity_ratings、campus_entity_likes 的主键为 (entity_id, month_start, user_id)。month_start 是北京时间自然月首日，旧行按 updated_at 推算。原表已覆盖的早期改分记录无法恢复。动态评分仍按动态和用户唯一。sensitive_words 以规范词 SHA-256 唯一，保存展示词、规范词、启用状态与创建/修改时间。迁移前备份，在维护窗口停止旧版本写入，启动新版由 Flyway 执行。共享主机由 M01 安排升级。


## M01 第四周追加：V15

- user_interest_state：user_id主键并引用users，保存version、updated_at、first_nonempty_at；兴趣变更与元数据同事务，同集合重复保存不加版本，首次非空时间之后不重置。
- friend_recommendation_batches.interest_initialized：默认false；首次非空兴趣后的读取允许对旧批次做一次重建，完成后true，后续本周不再因兴趣保存重建；拒绝记录在同一事务保留。
- friend_recommendations / friend_recommendation_pool.interest_similarity：默认0，约束0至1，与原tag_similarity含义分开，迁移不改旧候选状态或好友关系。
- 旧user_interests导入状态版本1，时间记迁移时刻；没有选择的账号初始无状态行。迁移前备份，旧版停止写入后启动新版执行V15，不修改V1至V14。M02读取新版user_interests及版本信息接兴趣流；画像快照另由M02负责。

## M04 评论媒体（V14）

comments.content 保持非空 VARCHAR(500)，移除最少一字符的旧检查以容纳纯图，CommentInput 校验至少具备一种内容。comment_images 以 media_id 唯一绑定，(comment_id,position_no) 唯一，序号 0–2；已绑定图片为 ACTIVE 且 post_id 为空。comment_requests 按 (user_id,request_key) 去重。删除后保留请求映射，禁止旧请求复活。升级前停止旧服务并备份，先应用 V13 再由 Flyway 执行 V14，保留旧评论。成就按有效记录实时查询，无额外积分表。
