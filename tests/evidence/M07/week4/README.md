# M07 第 4 周证据：互助对外中文状态、类型+状态筛选与共享环境数据

日期：2026-12-17。分支：`feature/wy-week4-mutual-aid`（已 rebase 到 `main` @ `5f38470`，合并 M02/M03/M04/M06 第四周改动后复跑测试）。本轮不改 M05 小程序页面、不改 M02 可见性规则、不改 M06 名额公式；未新增 Flyway 迁移（V11 已被 M01 占用、V12 已被 M04 占用、V13 已被 M06 占用，后续从 V14 起）。

## 一、实现内容

- **对外中文状态 `statusText`**：在 `HelpRequestView`、`MutualAidPostView`、互助 `AdminPostView`、`AppointmentView`、`PostView`（广场/详情/本人动态/管理动态/搜索复用的动态对象）末尾追加只读字段。
  - 求助：未解决 / 已解决。
  - 缺人：招募中 / 已满员 / 已结束；已满员以已审核通过人数达到容量判断（待审核不占名额），到期或终态为已结束。
  - 失物：寻找中 / 已找回 / 已关闭；不按截止时间自动结束。
  - 内部枚举 `helpStatus`/`aidStatus`/`businessStatus`/`gapStatus` 保留，旧调用方不受影响；`gapStatus` 仍只是到位缺口维度。
- **`GET /api/v1/posts` 新增 `status` 筛选**：支持上述中文状态并按类型组合查询；中文状态可推断 `kind`，内部枚举值须显式提供 `kind`；不匹配、非法或与 `aidStatus` 矛盾返回 400。
- **`unresolved` 只作用于求助**：未指定 `kind` 时只返回未解决求助；显式选择 `kind=HELP_WANTED/LOST_FOUND/NORMAL` 时忽略，不误伤其他类型。
- **`GET /api/v1/admin/posts`** 同样支持 `status` 并输出 `statusText`；**`GET /api/v1/admin/mutual-aid/posts`** 的 `status` 支持中文状态并在列表项输出 `statusText`。
- 与 M02 第四周合并：`PostView` 的 `visibilityStatus`、`businessStatus`、`interaction` 字段保留，`statusText` 追加在末尾并由 M02 的 `BUSINESS` 生效状态映射；`GET /posts` 与作者主页的 `status` 可与 M02 的 `businessStatus` 同时使用（取交集）；`businessStatus=ENDED` 也纳入 `RESOLVED` 终态。
- 接口约定已同步更新：`specs/contracts/mutual-aid-module.md`、`posts-module.md`、`m02-week3-feed.md`、`appointments-module.md`。

## 二、自动化测试

本机 JDK 25（编译到 Java 21）、离线 Maven，按仓库既有 Mockito `-DargLine` 方式运行。

```powershell
cd src/backend
.\mvnw.cmd -o -B -ntp "-DargLine=-javaagent:$env:USERPROFILE\.m2\repository\org\mockito\mockito-core\5.17.0\mockito-core-5.17.0.jar" `
  "-Dtest=Appointment*Test,MutualAid*Test,HelpRequestServiceTest,PostFilterKindTest" test
```

结果：**49 项通过，0 失败 0 错误 0 跳过**。

- `AppointmentMutualAidTest` 6、`AppointmentPersistenceIntegrationTest` 6、`AppointmentServiceTest` 8、`AppointmentWorkflowTest` 6
- `HelpRequestServiceTest` 5、`MutualAidContextTest` 1、`MutualAidPersistenceTest` 4、`MutualAidWeek4IntegrationTest` 5、`PostFilterKindTest` 8

其中 `MutualAidWeek4IntegrationTest` 用 H2 + 完整应用上下文，通过 HTTP 实测：
- 求助 `statusText` 与 `status=未解决/已解决`、`aidStatus`、`unresolved` 筛选及重复 RESOLVE 409；
- 失物 `statusText`、`status=寻找中/已找回/已关闭` 筛选、终态不可重开；
- 缺人状态随审核通过变为已满员、退出恢复招募中、到期/作者关闭为已结束、终态不可重开；
- 删除动态后状态接口 404，禁用作者后公开查询 404、状态写入被拒绝；
- 管理列表/管理动态列表/本人动态/批量状态接口的中文 `statusText` 与中文 `status` 过滤。

M02 独立工程（`modules/posts`）：
- `PostInputTest`：24 项通过。
- `PostIntegrationTest`：24 项因本机没有独立临时 MySQL 8.4 测试环境未执行成功（报错提示使用 `python3 scripts/run_mysql_tests.py`）；属于环境阻塞，未记为通过。

H2 测试说明：Hibernate 在 H2 上由 `AuthorRecord`/`UserAccount` 共用 `users` 表生成的方案与生产不一致，且 `daily_user_activity` 由 Flyway 建表而无实体映射；测试初始化时仅对测试库补齐 `users.id` identity、把 H2 原生 ENUM 列转为 VARCHAR、创建 `daily_user_activity`。生产环境仍由 Flyway 迁移建表，本轮未改任何迁移脚本。

## 三、共享环境真实测试数据

时间：2026-12-17 04:22:57 UTC（Asia/Shanghai 12:22）。共享 API：`http://10.168.72.228:8080/api/v1`（ZeroTier 网络 `08752e18b15004a8`）。账号：`m07_wangyu`（用户 ID 7，昵称 `王誉M07`）；不记录密码、JWT 或令牌。

- 发布 3 条普通动态：ID 3（图书馆）、4（食堂）、5（操场），标签含 `M07实测`。
- 发布 1 条求助动态：ID 6（求助搬宿舍箱子），标签含 `M07实测`、`校内求助`。
  - 解决前：`kind=HELP&aidStatus=UNRESOLVED` 与 `kind=HELP&unresolved=true` 都包含 ID 6。
  - `PATCH /help-requests/6/status {"action":"RESOLVE"}` 返回 200；重复提交返回 409。
  - 解决后：`aidStatus=RESOLVED` 包含 ID 6，`aidStatus=UNRESOLVED` 不再包含；`GET /help-requests/6` 为 RESOLVED。
- 搜索 3 个关键词（`POST /search/natural`，`targetTypes=["POST"]`）：`图书馆 → ID 3`、`食堂 → ID 4`、`操场 → ID 5`，均返回 200。
- **未完成（阻塞）**：3 个菜品 + 3 个老师评分。共享环境 `GET /campus-entities?type=DISH` 与 `type=TEACHER` 均为 `total=0`（没有已批准条目），无法提交评分；需 M04/M08 或组长先提供/审核通过的菜品和老师条目后再执行，未记为通过。

原始响应见 `shared-data.json`，精简测试数据见 `test-data.json`。共享后端在本轮代码推送前运行，**第 4 周新增的 `status`/`statusText` 尚未部署到共享主机**；其行为已在本地 H2 测试验证，共享端复验需组长拉取并重启后端。

## 四、未闭环/阻塞

1. 新代码尚未部署到共享主机，共享环境的中国状态筛选与 `statusText` 接口未做实时复验。
2. MySQL 8.4 + Flyway V1→V12 的正式迁移复验未执行（本机无 MySQL；共享环境当前仍为 MySQL 8.0.41，且本轮没有新增迁移）。
3. 跨机及换网（校园网/热点）访问结果未记录，待共享主机配合。
4. 未做 M05 页面端的人工操作验收；本轮只交付后端接口、契约与真实测试数据。
5. 菜品/老师评分测试数据被“共享环境无已批准条目”阻塞。
