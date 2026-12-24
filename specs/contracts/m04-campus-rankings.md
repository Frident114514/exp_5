# M04 第三周校园互动与榜单接口契约（待跨成员确认）

> 菜品独立提审（2026-12-24 更新，取代下文旧菜品关联规则）。上传本人新图片后直接提交 imageUrl，无需发帖。提交后图片归菜品独占，提审中或被拒仅管理员和本人可见，审核通过后公开。修订可保留原图或换新图。菜品不接受动态关联，旧关联不计参与人数或热度。菜品仅计原评分 80% 和点赞 15%，最高 0.95，当月 5 人评分入榜。老师规则不变。

状态：后端已在 M04 分支接入。候选迁移按当前 V1–V9 基线登记为 V10，提交供 M01 复核。参与分母、并列、红黑榜重叠及跨周修改沿用下列 M04 提案，待侯坚楷复核并签字确认。本文不能单独作为已批准的产品决策。

> **2026-12-16 已确认（优先于下文旧提案）**
> - **月榜采用“当月有效”口径**：只按当月有效评价排名；评分、点赞、关联动态均取当月有效记录；历史评价保留可查但不自动带入新月；月榜与历史总评分分开展示；用户下个月可重新评价，同月改分覆盖原评分、不重复累加；同一用户对同一对象当月仍按既定上限计分。月度周期已确认，不再按“历史评价持续参与当前排名”理解。
> - **参与范围**：所有正常用户均可参与榜单，不限好友或特定人员；权限与防重复规则继续执行。
> - **排序**：同分按名称字典序，名称相同按稳定 ID；明确字符比较方式（如 UTF-8 编码二进制字典序），各接口一致，不依赖不同数据库默认排序。
> - **门槛**：菜品、老师至少 5 名不同用户评分进入正式红黑榜；不足 5 人仍可查看、点赞、评论、评分，显示“评价人数不足，暂未入榜”，达到门槛后自动参榜；该门槛不套用于十大热门动态。
> - **计分权重不变**；十大热门动态按北京时间自然周。
> - 参与分母、红黑榜重叠等未被本轮明确提及的细节沿用现有实现，不因本节改写；M04 在实现与验收记录中写明取值依据。

## 责任边界

- M04 拥有动态点赞状态、动态周榜计算、菜品/老师条目、审核状态、对象互动、贡献计算及月度榜单快照。
- M02 拥有动态公开状态与目录查询口径。本分支在主工程提供一份共享关联表和作者确认接口，供 M02/M03/M05 对接。
- M03 提供只读候选建议，用户确认后由 M02 保存关联。候选建议不直接形成计分。
- M05 调用普通用户接口；M08 调用管理员审核接口。M01 确认正式 Flyway 编号与主工程迁移顺序。

## 数据与时间规则

- 所有时间以 UTC `DATETIME(6)` 持久化。周边界用 `Asia/Shanghai` 计算，周一 00:00（含）至下周一 00:00（不含）。
- 本周榜取本周发生且在本周结束时仍有效的点赞、评论和评分。动态创建时间不限制入榜。动态可见性由 M02 端口最终过滤。
- 每位用户每动态的当前周贡献为有效点赞 `+1`、本周有效评论存在时 `+1`、本周更新的有效评分 4/5 分 `+1`、3 分 `0`、2 分 `-1`、1 分 `-2`，三项合计截断至 `[-2,+2]`。多条评论最多计 `+1`。
- 评分以 `updated_at` 所属周作为本周评分事件；评论按 `created_at` 所属周且当前仍有效计算；点赞按当前有效点赞的激活时间计算。此前已封存的周榜不随后续撤销或改分回写。此为 M04 提出的跨周实现方案，待侯坚楷确认。
- 周榜按总贡献降序，初稿以动态 ID 升序作稳定并列键。前十名为榜单响应上限。并列名次的产品展示口径待确认。
- 菜品唯一键由校区、饭堂、楼层、菜名组成；老师唯一键由院系/学院、姓名组成。条目状态为 `PENDING`、`APPROVED`、`REJECTED`。只有已批准条目可被普通用户查询、互动和进入榜单。拒绝条目由原提交者修订后重新提交审核。
- 同一用户对同一对象最多一条有效点赞、一条可修改评分及多条评论。对象贡献的个人值为评分映射值乘 0.80，加有效点赞乘 0.15，加至少一条有效公开关联动态乘 0.05，最终个人值上限为 1。评论不计分。
- 只有至少 5 位不同用户评分的对象进入正式红/黑榜。榜单额外展示原始平均评分。参与用户分母暂定为有评分、点赞或有效关联动态的用户并集，同一用户只计一次。该口径待侯坚楷确认。
- 初稿红榜按综合贡献降序、原始评分均值降序、对象 ID 升序；黑榜按综合贡献升序、原始评分均值升序、对象 ID 升序。当前同一对象可同时出现在两榜，直至成员确认并列和重叠规则。
- 月度快照在北京时间次月 00:00 的首分钟执行一次，记录实际 `capturedAt`、名次、综合贡献均值、原始平均评分和评分人数，不重置互动。月度变动按相邻月份同方向名次计算。对象仅在快照时仍为已批准状态时入档；若服务停机错过该分钟，不使用后续现状伪造上月快照，需由负责人确认补数口径。

## 普通用户 HTTP 接口

所有响应沿用 `ApiResponse`。列表沿用 `items/page/pageSize/total`，页码从 1 开始，页大小 1–50。认证身份只从已验证上下文读取。

| 方法与路径 | 权限与请求 | 成功数据 |
| --- | --- | --- |
| `PUT /api/v1/posts/{postId}/like` | 登录普通用户；本人动态禁止点赞。重复点赞幂等。 | `{ "active": true }` |
| `DELETE /api/v1/posts/{postId}/like` | 登录普通用户；重复撤赞幂等。 | `{ "active": false }` |
| `PUT /api/v1/posts/{postId}/campus-entities/{entityId}`、`DELETE /api/v1/posts/{postId}/campus-entities/{entityId}` | 登录普通用户，动态作者确认或解除关联。确认要求公开动态及已批准条目。同一关联重复操作幂等。 | `{"active":true}` 或 `{"active":false}` |
| `GET /api/v1/rankings/posts/weekly` | 公开，返回当前北京时间周榜。 | `{ "weekStart": "2026-12-07", "weekEnd": "2026-12-14", "items": [{"rank":1,"postId":101,"score":4}] }` |
| `GET /api/v1/rankings/posts/weekly/{weekStart}` | 公开，`weekStart` 必须是周一。已结束周读取封存快照；当前周等价于实时榜。 | 同当前周响应。 |
| `POST /api/v1/campus-entities` | 登录普通用户。菜品请求含 `type=DISH,campus,cafeteria,floor,name,imageUrl,locationDescription`；老师含 `type=TEACHER,department,name`。 | `{ "id": 10, "status": "PENDING" }` |
| `PUT /api/v1/campus-entities/{id}` | 仅原提交者可修订 `REJECTED` 条目并重新进入 `PENDING`。对象身份字段修订后仍受唯一约束。 | `{ "id": 10, "status": "PENDING" }` |
| `GET /api/v1/campus-entities?type=DISH&page=1&pageSize=10` | 公开，只返回 `APPROVED` 条目。 | `{ "items": [...], "page":1,"pageSize":10,"total":1 }` |
| `GET /api/v1/campus-entities/{id}` | 公开，只返回 `APPROVED` 条目。 | 条目字段、状态、原始平均评分、评分人数及 `rankingEligible`。该字段为 false 时显示“评价不足”。 |
| `PUT /api/v1/campus-entities/{id}/like` | 登录普通用户，仅已批准条目；重复点赞幂等。 | `{ "active": true }` |
| `DELETE /api/v1/campus-entities/{id}/like` | 登录普通用户；重复撤赞幂等。 | `{ "active": false }` |
| `PUT /api/v1/campus-entities/{id}/rating` | 登录普通用户，`{"score":1..5}`，重复提交更新原评分。 | `{ "score": 5, "rating": {"average":4.5,"count":5} }` |
| `POST /api/v1/campus-entities/{id}/comments` | 登录普通用户，`{"content":"..."}`，去首尾空白，按 Unicode 码点限制 1–500。 | `{ "id": 301, "content": "...", "createdAt": "...Z" }` |
| `GET /api/v1/campus-entities/{id}/comments?page=1&pageSize=10` | 公开，仅已批准对象及有效评论。 | 分页对象。 |
| `DELETE /api/v1/campus-entities/{id}/comments/{commentId}` | 评论作者软删除自己的评论，不硬删记录。 | `{ "deleted": true }` |
| `DELETE /api/v1/posts/{postId}/comments/{commentId}` | 登录普通用户；作者只能删除本人评论，动态必须仍可见；重复删除幂等。 | `{ "deleted": true }` |
| `GET /api/v1/rankings/campus?type=DISH&direction=RED&page=1&pageSize=10` | 公开，`type` 为 `DISH` 或 `TEACHER`；`direction` 为 `RED` 或 `BLACK`。 | 分页对象；榜项含 `rank,entity,contributionAverage,ratingAverage,ratingCount,participantCount,rankChange`。 |
| `GET /api/v1/rankings/campus/history?type=DISH&month=2026-11` | 公开，读取已保存月度快照。 | 分页对象；榜项含 `rank,entity,contributionAverage,ratingAverage,ratingCount,rankChange`。 |

菜品的 `imageUrl` 使用已上传到项目媒体服务的图片 URL；M03 的媒体所有权校验和真实图片上传流程需联调确认。若字段缺失或不合规则，返回 `400/VALIDATION_ERROR`。

## 管理员接口

| 方法与路径 | 权限与请求 | 成功数据 |
| --- | --- | --- |
| `GET /api/v1/admin/campus-entities?status=PENDING&type=DISH&page=1&pageSize=10` | ADMIN；状态可筛选 `PENDING/APPROVED/REJECTED`。 | 分页对象，包含提交者与审核信息。 |
| `POST /api/v1/admin/campus-entities/{id}/review` | ADMIN；请求 `{"decision":"APPROVE"}` 或 `{"decision":"REJECT","reason":"..."}`，只允许审核 `PENDING`。 | `{ "id": 10, "status": "APPROVED" }` |

## 状态、错误与并发

- 条目状态只允许 `PENDING → APPROVED` 或 `PENDING → REJECTED`；拒绝后由提交者修订进入 `PENDING`。普通查询不能泄露待审核/拒绝条目。
- 点赞使用唯一约束和数据库原子 upsert/更新实现 `ACTIVE ↔ INACTIVE` 幂等切换；评分以唯一键 upsert；评论分页稳定按 `created_at DESC,id DESC`。
- 评分评论沿用 [M04 第一周互动契约](interaction-module.md) 的认证、作者、动态可见性及错误码约定。对象互动仅允许 `USER`。
- `400 VALIDATION_ERROR` 用于非法字段、类型、分页或周起始日；`401 UNAUTHENTICATED` 用于未登录或禁用用户；`403 FORBIDDEN` 用于错误角色或不允许的作者互动；`404 NOT_FOUND` 用于隐藏资源；`409 CONFLICT` 用于重复身份条目/非法状态迁移；依赖服务不可用返回 `503 DEPENDENCY_UNAVAILABLE`。
- 周榜快照与月榜快照均具唯一键并在事务中幂等写入。快照不删除点赞、评分、评论或对象数据。周榜封存前先由 M02 过滤当前公开动态再取前十；历史响应仍按原封存名次，随后隐藏/删除动态不展示。月度快照未生成时，历史接口返回 404。主工程启动自动执行 `V10__campus_rankings.sql`。独立模块可用候选脚本测试，尚未安装候选脚本的旧库仍能使用既有评分和评论服务。

## 查询规模与端口

- 周榜在数据库聚合每人每贴贡献，并以分数和动态 ID 为游标每批最多读取 100 个候选。按 M02 公开规则过滤后取前十，隐藏候选较多时继续读取下一批。
- 红黑榜先在数据库筛选五票门槛，以条目 ID 为游标每批计算最多 100 个对象。全量有效条目仍参加排名，应用按页返回，最多 50 条。M03 建议目录按类型分别读取前 200 条已批准条目。
- 主工程关联与目录使用同一份 `campus_entities` 数据。作者可解除自己仍存在的隐藏动态关联。公开状态变化时按实时数据重新判断 5% 贡献。

## 联调交接

| 对接人 | 需要确认/提供 |
| --- | --- |
| 侯坚楷（M01/规则提出者） | 用户分母、并列展示、红黑榜重叠、跨周修改撤销、评价不足展示与正式规则结论。 |
| M02 | 复核共享关联表及确认、解除接口。生产查询已复用统一公开条件，隐藏、预约未公开、已删除动态及禁用作者均不计入榜单关联。 |
| M03 | 菜品/老师建议只读接入及媒体 URL/所有权校验字段。 |
| M05 | 普通用户请求/响应和真实页面联调。 |
| M08 | 待审核列表、批准/拒绝管理端联调。 |
| M01 | 正式迁移版本号、主工程安全规则、跨模块事务与清理接入。 |

实现验证证据见 `tests/evidence/M04/week3/README.md`；外部成员验收仅在真实执行后填写。

## 真实基础条目

- [三条教师提审请求](m04-campus-teacher-seeds.json)可逐条提交给 `POST /api/v1/campus-entities`。崔来中、王熙照、李庚辉的姓名和院系可在[深圳大学新闻网 2026-03-11 的学院公告](https://news.szu.edu.cn/info/1004/14826.htm)核验。
- 粤海校区南区餐厅三楼的炸酱热干面、三鲜豆皮和小炒黄牛肉粉可作为首批待核验菜品。名称和位置来自[后勤保障部 2025-09-21 餐厅公告](https://hqb.szu.edu.cn/info/1028/2973.htm)。提审前需确认当前供应，由提交者上传可使用的对应实拍照片，并取得项目媒体路径 `/api/v1/media/{id}/content`。
- 上线录入由普通用户提交、管理员核验后公开。条目初始评分人数为零，由真实互动达到五人门槛后进入正式榜单。

## 第四周落地口径（优先于前文初稿）

V12 按北京时间月初分桶，旧数据按 UTC updated_at 加八小时回填，每用户每对象每月一票、一份点赞状态。关联按公开动态创建月归属，解除即失效。rating 为所在月摘要，条目详情和目录增加 historicalRating（含本月的历月有效票汇总），rankingEligible 及 rankingHint 供 M05 展示。月度封存使用被封存月份。红黑榜同贡献、周榜同分按名称 UTF-8 无符号字节升序，再按 ID 升序；动态无标题，使用正文。历史快照保留原名次。

公开条目详情 GET /api/v1/campus-entities/{id}?month=YYYY-MM 可查指定月份的评分人数和均值，默认本月。未达到门槛也能查询，未来月份返回 400。
