# M01 兴趣资料与自然周好友推荐

根路径`/api/v1`；仅ACTIVE USER使用，ADMIN为403；响应`{code,data,message}`。本版落实2026-12-16确认规则，替换旧“整周最多5人、周内不补位、最近7天”的说明。

| 接口 | 请求/结果 |
| --- | --- |
| GET /interests | 固定40项目录，items为id/name/category，maxSelected=12 |
| GET /users/me/interests | tagIds数组 |
| PUT /users/me/interests | `{"tagIds":[1,2]}`，最多12个唯一合法整数，整体替换；空数组清空 |
| GET /users/me/recommendation-settings | receiveRecommendations、allowBeingRecommended，默认均true |
| PUT /users/me/recommendation-settings | 两个布尔值均必填，独立生效 |
| GET /friends/recommendations | weekStart、generatedAt、items、exhausted、message |
| DELETE /friends/recommendations/{userId} | 拒绝本周已展示候选，重复拒绝幂等200；不存在或未展示候选404 |

## 生成与补位

- 北京时间周一00:00开始新周期，每周首次读取时生成候选快照。标签只取本自然周开始至生成时已公开的动态，不读取预约未公开或隐藏内容。
- 共同好友数量优先，标签Jaccard相似度其次，最终用户ID升序。不暴露共同好友姓名，不随机凑人。
- 每来源最多500名候选，合并最多1000人，当前用户不同标签最多128项；SQL聚合后精排，不加载所有帖子或逐候选查询。
- 同时展示最多5名，候选不足可少于5名。其余候选保存在本周有界候选池内。
- 已展示候选成功成为好友后，在下一次GET中原子补充一个有效后备候选；接受申请仍使用既有好友接口，不新增一套好友关系。仅发送申请、尚未成为好友时不补位。
- 拒绝后本周不再展示，不立即补位。全部剩余推荐被拒绝时exhausted=true，message为“本周推荐已处理完，可在设置中关闭好友推荐”。系统不自动关闭开关。
- 待处理申请、现有好友、本人、禁用用户、关闭被推荐者在读取时排除；没有有效后备候选不补人。单纯禁用或关闭被推荐不触发新的补位。
- 本周生成后新增的候选信号留到下周，不因刷新重新扫描全站。关闭接收返回空列表且不触发生成；重新打开恢复当前周的有效记录，不清除拒绝历史。下周重新生成，上一周拒绝不永久屏蔽。

## 返回示例

```json
{"code":"OK","data":{"weekStart":"2026-12-14","generatedAt":"2026-12-16T12:00:00Z","items":[{"user":{"id":7,"account":"example","nickname":"示例","role":"USER","avatarUrl":null},"mutualFriendCount":2,"tagSimilarity":0.5,"reasons":["有2位共同好友","近期发布内容的标签相似"]}],"exhausted":false,"message":null},"message":""}
```

理由和相似度是生成时快照，账号名称、禁用与推荐开关按读取时状态；既有推荐投影的avatarUrl暂为null，M05可通过公开资料接口读取头像，不将其当作已批量接入头像的保证。

## 持久化、兼容与并发

V11保留原friend_recommendations的5个展示槽位，并增加friend_recommendation_pool。旧周记录迁入SHOWN；旧记录没有后备池时本周可能无法补足，新周自动重新生成。迁移只增加表/字段，不修改V1—V10。

SHOWN/WAITING/REJECTED/ACCEPTED状态保存于数据库。首次生成和接受后的补位每实例共享4个名额，超限立即503 SERVICE_BUSY，事务内锁当前用户并再次检查状态；跨实例由用户行锁和唯一键协调，避免重复批次及多补位。拒绝与补位使用相同用户锁。普通读取不持写锁，候选及响应都有上限；已有身份查询准入与数据库超时继续生效。

兴趣整体替换和设置写入沿用原事务，不拆分两个独立开关。错误沿用400 VALIDATION_ERROR、401 UNAUTHENTICATED、403 FORBIDDEN、404 NOT_FOUND和503 SERVICE_BUSY。调用方保留失败，不静默反复重试。

## M05交接

展示5张以内推荐卡片；拒绝按钮调用DELETE；发送/接受好友申请后重新GET，以返回结果更新卡片。exhausted=true时显示message并提供关闭接收开关入口，不改动allowBeingRecommended。修改资料见[m01-profile.md](m01-profile.md)。
