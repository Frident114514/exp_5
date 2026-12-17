# M02 第四至六周：公开动态与验收

- `GET /api/v1/users/{authorId}/posts`：公开，按作者读取；支持 `from,to,tag,kind,businessStatus,status,sort,page,pageSize`，其中 `status` 为 M07 的中文对外状态筛选，其余参数同广场。未知或禁用作者返回空页；本人未公开内容只在原本人管理入口查看。
- `GET /api/v1/posts` 新增可选 `businessStatus`，与原有筛选取交集，数据库先筛后分页。省略或 `ALL` 不限；具体状态须带适用的 `kind`，不适用返回 400。求助 `UNRESOLVED/RESOLVED`；失物 `OPEN/RESOLVED/CLOSED`；缺人 `OPEN/FULL/DEADLINE_PASSED/CLOSED/ENDED`（`ENDED` 匹配 `CLOSED`、`DEADLINE_PASSED` 和 `RESOLVED` 等主动结束/截止终态）。`unresolved=true` 只作用于求助：未指定 `kind` 时只返回未解决求助，显式选择 `kind=HELP_WANTED/LOST_FOUND/NORMAL` 时忽略；`pendingParticipation=true` 仅匹配公开、仍可提交报名的预约。
- M07 第 4 周补充：`GET /posts`（含作者主页）和管理列表支持 `status` 中文对外状态筛选（`kind` 可与中文状态一起推断/校验，详见 [mutual-aid-module.md](mutual-aid-module.md)）；动态对象在 `businessStatus` 之后附只读 `statusText`。`status` 与 `businessStatus` 同时出现时取交集。
- 动态列表及详情附 `visibilityStatus` 与 `businessStatus`，M07 另附 `statusText`。公开状态是 `PUBLIC/SCHEDULED/HIDDEN`；已公开普通动态的业务状态为 null。预约状态按当前时间、库存、终态计算；失物仅由作者操作变更终态，不因截止时间自动变为关闭或找到。报名仍以预约接口校验为准。预约响应附 `registrationNotice`，按当前库存规则返回提示；共享配置采用审核通过才占名额。
- 已有作者头像、媒体、标签、`likeCount/commentCount/rating.average/rating.count` 继续复用批量组装。无评分均值为 null。每项 `media` 增加 `previewUrl`，图片为缩略图、视频为封面；`url` 仍是原文件，首图和图片张数可从有序 `media` 得出。原图和封面仍走同一可见性校验。
- 广场最热按本自然周有效评论、评分人数与点赞数之和排序，时间并列按动态 ID 倒序。推荐仍先兴趣/标签、再好友、再热度和最新；本人发帖标签只取本自然周。自然周按北京时间周一 00:00 至下周一 00:00（右开）。M04 十大热帖及月榜独立沿用其计分和 UTF-8 字典序契约，M03 热搜由 M03 维护。
- 示例：`GET /api/v1/users/42/posts?kind=HELP_WANTED&businessStatus=ENDED&page=1&pageSize=10` 返回 `data.items/page/pageSize/total`；`kind=NORMAL&businessStatus=FULL` 返回 400。`GET /api/v1/admin/posts` 原有预约四字段不变。
