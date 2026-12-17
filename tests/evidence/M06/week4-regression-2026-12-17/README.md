# M06 2026-12-17 带媒体预约与搜索硬条件回归

日期：2026-12-17（北京时间）  
范围：仅预约业务后端关联回归，不新增前端、订单、支付或第二套名额系统。

## 自动化验证

```powershell
cd src/backend
.\mvnw.cmd -Dtest=AppointmentMediaSearchRegressionTest test
```

结果：本类 1 项完整应用上下文测试通过；合并后执行 `.\\mvnw.cmd "-Dtest=Appointment*Test" test` 共 27 项通过、0 失败、0 错误，后端打包成功。测试使用完整 Spring Boot 上下文、Spring Security 上下文与 H2 2.3.232；不是 MySQL 实测。

已验证：

- 待公开带媒体招募 `postId=69105` 在公开前：公共可见性返回空、作者公开主页不返回、搜索候选不返回、媒体摘要为空、媒体正文读取失败。
- 公开后：动态和作者主页可读，媒体摘要返回 `mediaId=69305`，正文读取返回原始示例字节。
- 预约编辑失败（人数上限改为 0）返回校验失败后，`media.post_id` 仍为 69105 且状态仍为 `ACTIVE`，已有绑定未被破坏。
- 对固定样例执行 M02 `pendingParticipation=true` 硬过滤，只返回 `postId=69101`，排除满员、已截止、已关闭和未公开样本。

## 固定测试样例

详见 `search-fixtures.json`。ID 与自动化测试一致：

| postId | appointmentId | 状态 | 公开前/后 | “还能报名”预期 |
| ---: | ---: | --- | --- | --- |
| 69101 | 69201 | OPEN，未来截止，capacity=2，remaining=2 | 已公开 | 保留 |
| 69102 | 69202 | FULL，remaining=0 | 已公开 | 排除 |
| 69103 | 69203 | deadline 已过，M02 计算 DEADLINE_PASSED | 已公开 | 排除 |
| 69104 | 69204 | CLOSED | 已公开 | 排除 |
| 69105 | 69205 | SCHEDULED，带媒体 69305 | 公开前不可见；公开后可读 | 公开前排除 |

关键词统一使用 `预约媒体回归` 和标签 `m06reg`；作者固定 ID 为 69001。

## 交接 M03

M06 已提供固定样例，并验证 M02 `PostService.feed(..., pendingParticipation=true, ...)` 的硬过滤正确。当前 `main` 的 M03 自然语言解析中尚无 `pendingParticipation` 结构化字段，`RuleBasedQueryParser` 也未把“还能报名/可以报名”等短语映射到该过滤条件，`SiteSearchService` 仍以 `pending=false` 调用 M02。因此“自然语言中的还能报名真的过滤”尚待 M03 接入，不能写成已验收。

M03 接入要求：将“还能报名/仍可报名/可以参加”等意图映射为 M02 的 `pendingParticipation=true`，不要只改模型摘要；返回条目的 `targetId` 应只含 `69101`，不含 `69102/69103/69104/69105`。

## 交接 M04

个人累计互动与成就口径：预约未公开、隐藏、已删除或作者禁用时，不计入本人累计互动；到公开时间且内容可公开后按统一规则计入；业务状态为 FULL、DEADLINE_PASSED、CLOSED、RESOLVED 只表示业务结束，不等于内容删除，仍按 M02 当前公开可见性计入已有互动。实际成就聚合由 M04 完成，M06 不另建统计。
