# 接口与数据约定

本目录存放小程序、后台和服务端共同遵循的契约。开始跨端实现前，先确定这些内容：

1. 身份认证方式、用户和管理员权限。
2. API 路径、方法、请求参数、成功响应、错误码和分页格式。
3. 动态、媒体、标签、评分、评论等字段及校验规则。
4. 上传文件类型和大小限制、文件访问方式、删除规则。

## 当前文档

| 文件 | 用途 |
| --- | --- |
| [api.md](api.md) | 全组 API 路径、统一响应、权限和分页约定 |
| [data-model.md](data-model.md) | 全组数据模型及字段约定 |
| [posts-module.md](posts-module.md) | M02 已实现接口的参数、PATCH 行为、样例及跨模块端口、事务和接入要求 |
| [m02-week3-feed.md](m02-week3-feed.md) | M02 第三周广场排序、兴趣推荐、组合筛选及公开查询交接 |
| [m02-week4-6.md](m02-week4-6.md) | M02 第四至六周作者主页、自然周、业务状态和媒体摘要 |
| [media-module.md](media-module.md) | M03 已实现媒体上传、Range 读取、存储键、清理规则及 `MediaPort` 端口适配约定 |
| [m01-profile.md](m01-profile.md) | M01昵称、头像、作者公开资料、权限与并发交接 |
| [m01-social-statistics.md](m01-social-statistics.md) | M01 好友、活跃与后台统计 |
| [m01-interests-recommendations.md](m01-interests-recommendations.md) | M01 兴趣目录、两个开关与每周好友推荐 |
| [interaction-module.md](interaction-module.md) | M04 评分评论与摘要 |
| [m03-search-hot.md](m03-search-hot.md) | M03 第三周自然语言搜索、热搜规则（交侯坚楷确认）、菜品/老师建议及视频封面摘要契约 |
| [miniapp-module.md](miniapp-module.md) | M05 小程序工程边界、请求层与接口模块、路由登记、登录态与待确认项 |
| [miniapp-ui.md](miniapp-ui.md) | **第 2 周定稿**：小程序颜色、字号、间距、导航、公共组件、页面状态与登录权限规范，M06/M07 共用 |
| [appointments-module.md](appointments-module.md) | 预约/报名、审核、取消、条件版本、名额与物品库存分离（2026-12-16 确认规则） |
| [mutual-aid-module.md](mutual-aid-module.md) | M07 第三周校园互助：求助状态、缺人缺口与已到位、失物状态机、`kind`/`aidStatus` 筛选与管理查询 |

当前三周范围及各端负责人见 [任务补充](../three-week-plan.md)。各模块约定的确认和验收状态见 [总任务表](../tasks.md)，文档存在不代表已联调。

接口增多时，可继续按模块拆分文档。新增接口的文档模板：

```markdown
## 接口名称
- 需求编号：U00
- 方法与路径：GET /api/example
- 权限：登录用户 / 管理员 / 公开
- 请求参数：名称、类型、必填、说明
- 成功响应：字段、类型、说明
- 失败响应：HTTP 状态、业务错误码、触发条件
- 验收样例：请求和响应示例
```

改动契约时，同步更新调用方和 `../tasks.md` 中受影响任务。接口命名、字段及示例数据是开发约定，不能直接当作已完成实现。
