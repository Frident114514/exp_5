# M01 兴趣资料与自然周好友推荐

根路径`/api/v1`；仅ACTIVE USER使用，ADMIN为403；响应`{code,data,message}`。本版落实2026-12-17追加确认规则，替换旧“整周最多5人、周内不补位、最近7天”的说明。

| 接口 | 请求/结果 |
| --- | --- |
| GET /interests | 固定40项目录，items为id/name/category，maxSelected=12 |
| GET /users/me/interests | tagIds数组、version、updatedAt、firstNonemptyAt |
| PUT /users/me/interests | `{"tagIds":[1,2]}`，最多12个唯一合法整数，整体替换；空数组清空；返回与GET相同的版本及时间字段 |
| GET /users/me/recommendation-settings | receiveRecommendations、allowBeingRecommended，默认均true |
| PUT /users/me/recommendation-settings | 两个布尔值均必填，独立生效 |
| GET /friends/recommendations | weekStart、generatedAt、items、exhausted、message |
| DELETE /friends/recommendations/{userId} | 拒绝本周已展示候选，重复拒绝幂等200；不存在或未展示候选404 |

## 生成与补位

- 北京时间周一00:00开始新周期，每周首次读取时生成候选快照，并非要求用户等周一才能使用。标签只取本自然周开始至生成时已公开的动态，不读取预约未公开或隐藏内容。
- 共同好友数量优先；其次按“本周公开动态标签Jaccard、个人兴趣目录Jaccard”两者的较大值降序，最终用户ID升序。tagSimilarity保持原发帖标签含义，新增interestSimilarity，不混用标签ID与兴趣目录ID。共同兴趣理由只说“与你有共同兴趣”，不暴露对方完整偏好。不暴露共同好友姓名，不随机凑人。
- 共同好友、发帖标签、兴趣目录三个来源各最多500名候选，合并计算最多1500人；最终持久化候选池（含保留拒绝项）最多1000人。当前用户不同发帖标签最多128项、个人兴趣最多12项；使用倒排索引与SQL聚合，不加载所有帖子或逐候选查询。
- 同时展示最多5名，候选不足可少于5名。其余候选保存在本周有界候选池内。
- 已展示候选成功成为好友后，在下一次GET中原子补充一个有效后备候选；接受申请仍使用既有好友接口，不新增一套好友关系。仅发送申请、尚未成为好友时不补位。
- 拒绝后本周不再展示，不立即补位。全部剩余推荐被拒绝时exhausted=true，message为“本周推荐已处理完，可在设置中关闭好友推荐”。系统不自动关闭开关。
- 待处理申请、现有好友、本人、禁用用户、关闭被推荐者在读取时排除；没有有效后备候选不补人。单纯禁用或关闭被推荐不触发新的补位。
- 首次成功保存非空兴趣后，下一次GET立即初始化或重建本周推荐；即使此前已访问生成空批次也生效，不等下周。重建仅允许一次：由持久化firstNonemptyAt和批次interest_initialized判断，拒绝及已接受记录保留（本周已接受者即使解除好友也不因初始化重推），每个拒绝项继续占用一个不补位的展示名额；本人、好友、待处理申请、禁用及关闭被推荐仍排除。
- 兴趣保存仅短事务更新兴趣及版本，不在行锁内做推荐扫描。保存成功后前端立即GET推荐；不依赖定时线程。后续同周兴趣修改不重建好友快照，下一自然周首次读取使用新设置。
- 本周生成后其余新增的候选信号留到下周，不因刷新重新扫描全站。关闭接收返回空列表且不触发生成；重新打开恢复当前周的有效记录，不清除拒绝历史。下周重新生成，上一周拒绝不永久屏蔽。

## 返回示例

```json
{"code":"OK","data":{"weekStart":"2026-12-14","generatedAt":"2026-12-16T12:00:00Z","items":[{"user":{"id":7,"account":"example","nickname":"示例","role":"USER","avatarUrl":null},"mutualFriendCount":2,"tagSimilarity":0.5,"reasons":["有2位共同好友","近期发布内容的标签相似"]}],"exhausted":false,"message":null},"message":""}
```

理由和相似度是生成时快照，账号名称、禁用与推荐开关按读取时状态；推荐用户avatarUrl已随同一条批量投影读取，不要求每张卡片补查头像。

## 持久化、兼容与并发

V11保留原friend_recommendations的5个展示槽位，并增加friend_recommendation_pool。旧周记录迁入SHOWN；旧记录没有后备池时本周可能无法补足，新周自动重新生成。迁移只增加表/字段，不修改V1—V10。

SHOWN/WAITING/REJECTED/ACCEPTED状态保存于数据库。首次生成和接受后的补位每实例共享4个名额，超限立即503 SERVICE_BUSY，事务内锁当前用户并再次检查状态；跨实例由用户行锁和唯一键协调，避免重复批次及多补位。拒绝与补位使用相同用户锁。普通读取不持写锁，候选及响应都有上限；已有身份查询准入与数据库超时继续生效。

V15__first_interest_recommendation.sql新增user_interest_state和批次初始化标记、兴趣相似度列，不修改历史迁移。已有非空兴趣以迁移时刻登记firstNonemptyAt（不伪造历史保存时间），旧批次首次读取可初始化一次。新账号未保存时version=0、updatedAt=null、firstNonemptyAt=null；实际选择变化version加1、updatedAt更新，相同集合重复保存（顺序不同也算相同）不加版本；第一次非空保存写入firstNonemptyAt，以后清空/修改均保留。GET一次SQL读取标签与元数据，避免版本与内容错配。

兴趣整体替换和设置写入沿用原事务，不拆分两个独立开关。错误沿用400 VALIDATION_ERROR、401 UNAUTHENTICATED、403 FORBIDDEN、404 NOT_FOUND和503 SERVICE_BUSY。调用方保留失败，不静默反复重试。

## M05交接

展示5张以内推荐卡片；拒绝按钮调用DELETE；发送/接受好友申请后重新GET，以返回结果更新卡片。exhausted=true时显示message并提供关闭接收开关入口，不改动allowBeingRecommended。修改资料见[m01-profile.md](m01-profile.md)。


## M05/M02 追加交接（2026-12-17）

保存示例：`PUT /users/me/interests {"tagIds":[8,29]}` 返回 `{"tagIds":[8,29],"version":1,"updatedAt":"2026-12-17T10:00:00Z","firstNonemptyAt":"2026-12-17T10:00:00Z"}`（外层仍为统一响应）。字段是状态元数据，不作为用户可见的技术说明。

M05保存成功后刷新兴趣动态流及GET /friends/recommendations，失败不刷新成成功；关闭接收时不调用生成或自动开启开关。M02现有兴趣流直接查询user_interests，新保存可立即读取；本轮没有重写M02排序，后续自然周画像快照仍由M02接入。不存在“保存后后台悄悄生成、页面不用再读就会收到推送”的保证。

作者主页关系与申请见[m01-profile.md](m01-profile.md)。所有推荐理由使用固定简短结果文案，页面不展示候选生成、数据库锁、评分算法或批次重建过程。
