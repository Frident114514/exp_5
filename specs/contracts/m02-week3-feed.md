# M02 第三周：广场与公共动态查询

最新查询口径见 [第四至六周接口](m02-week4-6.md)；原 30 天推荐窗口和全量热度已替换为北京时间自然周。

基于 M01 的兴趣目录和双向好友关系、M03 搜索、M06 预约、M07 互助状态。M05/M08 可复用原有列表及详情字段；不改原有页码、错误信封或动态写入请求。

- `GET /api/v1/posts`：原日期、标签、分类、aidStatus 与分页参数继续有效。新增 `sort=LATEST|HOT|RECOMMENDED`（默认 LATEST），`friendsOnly`、`pendingParticipation`、`unresolved`（均默认 false），M02 的 `businessStatus`（内部状态，见 [m02-week4-6.md](m02-week4-6.md)），以及 M07 的 `status`（中文对外状态，见 [mutual-aid-module.md](mutual-aid-module.md)）。好友筛选需要普通用户登录。条件取交集。
- `kind=NORMAL|HELP|HELP_WANTED|LOST_FOUND`。预约关联存在时以预约类型为准。待参与仅包含已到发布时间、未截止、库存有余且仍开放报名的预约，不代表当前用户已满足报名条件。`unresolved` 只作用于求助：未指定 `kind` 时只返回未解决求助；显式选择 `kind=HELP_WANTED/LOST_FOUND/NORMAL` 时忽略，不误伤其他类型。`businessStatus` 须与适用的 `kind` 组合；`status` 取值非法或与 `kind` 不匹配时返回 400。
- 最新按创建时间、ID 倒序；最热使用自然周热度，再按最新排序。推荐优先匹配显式兴趣名/别名或本人当周公开动态标签；无匹配时好友优先，其次热度与最新。候选最多 200 条，排序尽量交错作者；只有同作者候选时允许相邻。无登录时不读取个人画像。
- 筛选在数据库执行；最新和最热由数据库分页，推荐对过滤后的有界候选排序再分页，推荐 total 为候选数。
- 公开动态列表、详情、媒体、互动、M03 搜索与热榜复用可见性：动态及作者 ACTIVE，未到预约发布时间及已隐藏预约不公开；预约类未绑定预约时不公开。作者管理路径仍可操作自己的未发布内容。
- 定时预约须先用 `HELP_WANTED` 或 `LOST_FOUND` 创建同类型动态，再绑预约；普通公开动态只允许创建立即发布的预约。这样两次写入之间也不会提前公开正文。
- M04 榜单可直接消费 `/posts?sort=HOT` 或调用 `PostService.feed(filter, Order.HOT, false, false, false)`；M03 继续走 `PostService.publicList(filter)`，M06/M07 用各自接口写状态。

示例：`GET /api/v1/posts?tag=校园&pendingParticipation=true&sort=LATEST&page=1&pageSize=10`；返回原 `{items,page,pageSize,total}`。详情与列表继续返回 `kind`、`aidStatus`、`businessStatus`、`visibilityStatus`、`statusText`、媒体、互动与评分摘要。见联调测试数据与运行记录。
