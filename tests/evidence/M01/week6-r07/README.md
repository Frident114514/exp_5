# 7a9907d 解压复跑与上传重试验收

2026-12-29，M01 侯坚楷。Windows、JDK 21.0.8、MySQL 8.4.13 空库、Node 24.18.0、pnpm 11.25.0，Edge 159 移动视口 390 × 844。使用合成用户。业务代码来自交付 ZIP 解压目录。外部仅使用工具、依赖缓存与 [M05 复跑脚本](../../../../deliverables/四个附件/第6周/M05_李赫卓/测试证据/返修-1228/check.cjs)。

- 从仓库根运行 `git archive --format=zip --output=source.zip 7a9907d src/ specs/contracts/ specs/design.md tests/performance/`。交付包另附根目录 SOURCE_PACKAGE_README.md。解压后按 [src/README.md](../../../../src/README.md) 配置独立 MySQL 空库、随机凭据、临时管理员、独立媒体目录和本机 18165 端口。在 src/backend 运行 `mvnw.cmd -B -ntp -DskipTests package` 和 `java -jar target/moments-backend-0.1.0-SNAPSHOT.jar`。本次无后端全量单测结论。
- 在 src/miniapp 执行 `pnpm install --frozen-lockfile --offline`（本机使用已缓存的 pnpm store），关闭 Mock，VITE_API_BASE_URL=/api/v1，UNI_OUTPUT_DIR 指向解压根的 h5，执行 `pnpm run build:h5:cloud`。清除这两个构建变量再运行 `pnpm run build:mp-weixin`。[两端构建通过](build.txt)。源码提交前运行 `vitest run --no-color` 和 `vue-tsc --noEmit`，[29 个文件 208 项通过](vitest.txt)，类型检查退出码 0。榜单 4 项已补 onShow 模拟，另加 3 项上传提示回归。
- 将 M05 原 check.cjs 放在解压根，设置 SOURCE_COMMIT=7a9907d，执行 `node check.cjs`，不加候选参数。核查 [web.json](web.json) 的 candidate=false、complete=true 及 BB-M05-04 的 oldHintCleared=true。BB-M05-01～10 本机 H5 10/10。登录回跳、空白与超长拦截、单字和万字发布、等待与失败拦截、恢复、本人列表重载与回跳均符合预期。
- [失败时](03-error.png)和[重试成功后、再次提交前](03-retry.png)创建次数均为 2。正文保留，旧提示消失。再次发布只创建动态 3，提交 mediaIds=[1]，作者用户 2。[本人列表](04-list.png)重载和刷新均为 3、2、1。
- [启动摘录](startup.txt)与[重启前后回读](verified.txt)记录首次执行 19 条迁移和二次启动无新增迁移。使用同库同目录，管理员 GET /api/v1/admin/posts 与用户列表均包含动态 3，GET /api/v1/posts/3 正文一致，媒体 1 的 thumbnail 和 content 均为 200。首次试跑因 Java 启动器子进程占用端口，舍弃其重启读数。改用 JDK 可执行文件并核对新进程，记录采用第二次独立空库完整批次。
- R07 本机关键链路通过。管理员回读为真实接口。此轮未复验后台页面、公网、微信真机或模型服务。原版、候选及本轮按不同批次记录。
