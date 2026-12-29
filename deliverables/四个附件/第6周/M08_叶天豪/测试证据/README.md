# M08 第六周测试证据索引

**最新返修：**[2026-12-29，E07/E08 验收结果、失败复测和重跑方式](返修-1229/README.md)。

## 历史执行（12 月 27 日）

测试日期：2026-12-27。源码：`66afe2832155cbe1a2dedc72d341289941204dd7`。白盒追加两个测试用例，未更改业务实现。macOS 26.6.2 arm64、Node 22.23.1、npm 10.9.8、Vitest 5.1.1、Chromium 151.0.7922.34；真实服务 Spring Boot 3.5.16、Java 25.0.4（项目以 Java 21 为编译目标）、Maven 3.9.9、MySQL 8.4.9、Flyway V1～V19。运行于本机回环，无 ZeroTier、共享数据库或模型调用；图片和账号均为测试夹具。

| 证据 | 内容 |
| --- | --- |
| E01 | [Vitest 控制台](E01-vitest.txt)、[逐条结果](E01-vitest.json)、[执行截图](../图片素材/E01-Vitest执行结果.png)、[测试源码摘录](../图片素材/WB-M08-测试源码.png)。13 文件 86 项通过；白盒 guard 代码与断言见仓库 `src/admin-web/src/common/logic/useListAction.ts` 和 `src/admin-web/tests/listAction.test.ts` |
| E02 | [47 项真实 HTTP 校验](E02-HTTP.json)，批次 `m08w6http`；包含有效请求、预期 4xx、敏感词启停、对象回读和待核对审计键 |
| E03 | [Chromium 结果](E03-Chromium.json)，批次 `m08w6ui04`；[同 ID 动态](../图片素材/BB02-动态同ID.png)、[删前 H5](../图片素材/BB03-H5删除前.png)、[删后 H5](../图片素材/BB03-H5删除后.png)、[禁用状态](../图片素材/BB04-后台已禁用.png)、[H5 回登录](../图片素材/BB04-H5回到登录.png)。H5 输入使用 Chromium 触屏模拟 |
| E04 | [MySQL 查询原始输出](E04-MySQL.tsv)。按 E02/E03 对象 ID 核对 `users.status/token_version`、`posts.status`、`admin_operation_logs`，对照帖仍 ACTIVE；无账号密钥或令牌 |
| E05 | [第五周公网证据](../../../../../tests/evidence/M08/week5-cloud-admin/README.md)；日期为 2026-12-23。本周仅引用历史，线上 MySQL 审计状态不由本机替代 |
| E06 | [扩展复验](E06-扩展回归.json)、[跨页预览](../图片素材/FD05-批量审核预览.png)、[批量结果](../图片素材/BB13-批量审核结果.png)。另覆盖热搜屏蔽／恢复、搜索仍可用、统计读取，以及用户分页大小 0/50/51 |

## R04 从干净源码验证同库

1. 从基线执行 `git archive <SHA> src`，解压到空目录。管理端 `npm ci --no-audit --no-fund`，H5 `pnpm install --frozen-lockfile`，后端 `mvn -B -ntp -DskipTests package`。主仓库不提供真实配置。
2. 用独立 MySQL 空 schema、随机初始化管理员和运行时密钥启动 Spring Boot，确认 19 条迁移成功。两个 Vite 开发服务分别用 `ADMIN_API_PROXY_TARGET` 与 `VITE_DEV_API_TARGET` 指向同一后端，管理端用真实模式，H5 不使用 Mock。
3. 通过 H5 的同源代理注册并发布测试图片动态。管理员登录，从两张表查到同账号与动态 ID；核对浏览器管理端封面与 H5 原图均为 200。对另一个测试动态点取消，浏览器无写入；确认删除后 H5 刷新详情不再返回。对测试作者禁用后，H5 首页或个人页的受保护请求出现 401 并回登录，另外直接核对原令牌 `/users/me` 401、重新登录 401。观察者按批次读取，仅保留对照帖。
4. 重跑接口用例：从仓库根目录给 [m08-admin-acceptance.mjs](../../../../../tests/performance/m08-admin-acceptance.mjs) 提供 `M08_ORIGIN`、`M08_ADMIN_ACCOUNT`、`M08_ADMIN_PASSWORD`、`M08_OUT_DIR`（空目录）、`M08_SOURCE_REVISION`，执行 `node tests/performance/m08-admin-acceptance.mjs functional`。只对本机隔离库执行；依据输出对象 ID 查库。

## 失败与复跑

| 首次结果 | 处理与复跑 |
| --- | --- |
| [浏览器第 1 轮](E03-首轮浏览器失败.json)在 H5 登录框等待 placeholder 超时 | uni-app 的提示文字与真正 DOM 输入节点分开；改为定位 `uni-input input` |
| [浏览器第 2 轮](E03-第二轮登录响应超时.txt)等待 H5 登录响应超时 | 桌面普通点击选择器未命中 uni-app 组件。改用 `.app-button` 和 Chromium 触屏模式 |
| [浏览器第 3 轮](E03-第三轮浏览器失败.json)禁用后等待指定的 `/users/me` 响应超时 | 页面已被其他受保护请求的 401 带回登录页；第 4 轮分别记录浏览器观察到的 401 端点、登录页和独立的 `/users/me` 401 |
| [扩展首轮](E06-首轮批量定位失败.json)和[第 2 轮](E06-第二轮批量定位失败.json)未定位到批量审核按钮 | 按页面真实名称“一键通过老师”复跑，使用同一隔离批次的 11 条待审老师记录 |
| 全仓后台 Prettier 检查提示旧文件 `src/admin-web/doc/issue/2026-12-22-M05-M08-same-db.md` 需格式化 | 保留原文件；改动的 `listAction.test.ts` 单独 Prettier 和 ESLint 通过。此前运行的整后台 ESLint、类型检查、`/admin/` 生产构建通过；有既有 ECharts 分包体积提示 |

本轮未查公网数据库、未跑共享容量、未测微信真机。识别码仅对应隔离数据；不把真实凭据、媒体目录或数据库文件归档到仓库。
