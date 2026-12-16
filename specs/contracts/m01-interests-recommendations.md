# M01 兴趣资料与每周好友推荐

基础路径 `/api/v1`；现有 JWT 与 `{code,data,message}`。仅 ACTIVE USER 使用，ADMIN 为 403；不改动 `/users/me` 既有响应。

> **2026-12-16 已确认（优先于下文）**：每周首次使用时生成，**同时最多显示 5 人**（可不足，非整周累计上限）；接受并成功成为好友后补 1 个新候选；拒绝后本周不再推荐该人、不因拒绝立即补位；全部拒绝返回提示“本周推荐已处理完，可在设置中关闭好友推荐”，由前端提供关闭入口、不自动关闭；排除本人、已有好友、待处理申请、禁用账号、已关闭被推荐者、本周已拒绝者；无合适候选不凑人数；两个开关仍独立。标签相似度统计窗口改为自然周（周一 00:00 至下周一 00:00），不再用“最近 7 天”。下文“周内不补位”“整周最多 5 人”等旧表述按本节执行。

| 接口 | 输入/结果 |
| --- | --- |
| GET /interests | 固定目录，items 为 id/name/category；maxSelected=12 |
| GET /users/me/interests | tagIds 数组；未设置为空 |
| PUT /users/me/interests | `{ "tagIds":[1,2] }`，整体替换；最多12个唯一整数；空数组清空；非法/重复/未知 ID 为400 |
| GET /users/me/recommendation-settings | receiveRecommendations/allowBeingRecommended，未设置默认均true |
| PUT /users/me/recommendation-settings | 两个boolean均必填，整体替换；即时生效 |
| GET /friends/recommendations | weekStart（北京时间周一）、generatedAt、items（最多5） |

items: user{id,account,nickname,role}、mutualFriendCount、tagSimilarity（0至1）、reasons 字符串数组。共同好友数量优先，标签相似度次之，最终用户ID升序；不暴露共同好友名单。标签相似度为生成时最近7天 ACTIVE 动态的不同标签集合 Jaccard，按现有 tags.id 匹配，不推断个人兴趣。候选须有共同好友或相同动态标签，不随机补人。

每用户每自然周首次请求生成并持久化一批，周内不补位、不因刷新重新排序；下周重新生成。本人近期不同动态标签按ID升序最多取128项作为查询特征，候选的完整近期标签数在数据库聚合后计算相似度，应用不加载全部帖子或标签关联。每个来源最多取500个候选，共同好友来源按数量优先、标签来源按重合数优先；最终在最多1000人中精排。大规模图谱时这是有界候选推荐，不承诺全站精确前5。每个请求不逐用户调用SQL。

返回前实时排除本人、好友、待处理申请、禁用账号、关闭被推荐者；接收关闭返回空列表且不触发生成。关闭被推荐立即从后续响应过滤，重新开启可恢复原周名单中的有效条目。历史拒绝申请不额外排除，下周可再次推荐。本版不增设“不感兴趣”功能。

生成时读取的共同好友数及标签理由为快照，响应标注 generatedAt；账号资料、权限开关与好友/申请排除为读取时状态。响应完成后发生并发修改，以后续请求反映。无跨请求状态缓存。

持久化周批次唯一键保证多实例不会重复生成。昂贵的首次生成每实例最多4个并发，不能立即取得则503 SERVICE_BUSY；普通已生成查询不占生成预算。事务内再次校验状态/tokenVersion，兴趣更新按用户行锁整体替换，避免并发产生混合标签。禁用及密码事务沿用现有规则。

兴趣目录覆盖运动、艺术、娱乐、学习、技术、公益与生活等领域，稳定数字ID，M05展示分类，M02使用 user_interests(user_id,interest_id) 读取；本表与自由动态tags分离，不擅自按名称合并。动态推荐映射由李赫卓/M02确认。


## M05 调用示例

```json
{"tagIds":[1,9,29,34]}
```

```json
{"receiveRecommendations":true,"allowBeingRecommended":false}
```

推荐响应示例（data）：
```json
{"weekStart":"2026-11-30","generatedAt":"2026-12-06T15:00:00Z","items":[{"user":{"id":7,"account":"example","nickname":"示例","role":"USER"},"mutualFriendCount":2,"tagSimilarity":0.5,"reasons":["有2位共同好友","近期发布内容的标签相似"]}]}
```

读取目录、兴趣、开关以及推荐均要求登录。关闭接收时 generatedAt 为 null，items 为空。错误沿用 VALIDATION_ERROR/UNAUTHENTICATED/FORBIDDEN/SERVICE_BUSY。推荐首次生成超出预算返回503，不能将该次算作成功。生成不重试数据库死锁，不在应用无限排队。跨实例并发由用户行锁和批次主键防止重复提交；4个生成名额是每实例预算，部署多实例时须按共享数据库承载能力分配总预算。

M02 后续引入预约、匿名或可见范围后，须同步调整本服务的近期动态选择条件；当前主工程只存在 ACTIVE/DELETED 的公开动态状态，未预写其他成员尚未确定的字段。好友推荐只使用现有可见动态，不与个人兴趣固定目录混算。相同tag是否映射为同一兴趣由M02/李赫卓确认。
