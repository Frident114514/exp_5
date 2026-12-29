# M03 第 6 周独立复现与源码提交记录

- 操作者：M03 潘铭伟；日期：2026-12-26。
- 整改提交：`9c0c266`（`fix(m03): 统一运行环境变量、移除硬编码凭据并重写运行说明`），基于 `9c0c266` 导出源码候选件。
- 本机环境：Windows 11、JDK 21.0.7、Node 22.23.4、npm 10.9.9、pnpm 12.29.0、Maven Wrapper 3.9.9；**未安装 MySQL 8.4 与 FFmpeg**，3306 端口无监听。
- 依据：[第 6 周指南 06](../../../../deliverables/第6周交付指南/06-运行整改与源码提交.md)、[三端运行说明](../../../../src/README.md)。

## 整改内容

| 文件 | 修改原因 |
| --- | --- |
| `src/backend/src/main/resources/application.yml` | `moments.search.llm-api-key` 默认值内嵌了真实模型密钥，改为空默认 `${MOMENTS_LLM_API_KEY:}`，只由部署环境注入 |
| `src/backend/.env.example` | 同上，移除真实模型密钥，改为空值并注明留空时的降级行为 |
| `src/.env.example` | 原文件使用后端不读取的 `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`/`JWT_SECRET`/`MEDIA_STORAGE_DIR` 等旧名，按 `application.yml` 与三端实际读取点改为 `MOMENTS_*`、`VITE_*`、`ADMIN_API_PROXY_TARGET` |
| `src/README.md` | 重写为以新电脑解压为起点的完整步骤：软件版本、建空库与授权、环境注入、三端启动、测试账号、最小验证、停止与排错、FFmpeg/模型缺失影响、本机必需与线上可选条件；小程序命令改用 pnpm；更新旧的"唯一共享环境"与 `V1–V6` 表述 |
| `src/本地预览环境清单.md` | 文中写有真实本机数据库密码与管理密码（且第 207 行自注"不入库"），统一替换为占位符 |

检索结论：已跟踪源码未见旧网段（169.254/10.147）、个人绝对路径或固定云主机硬编码；`127.0.0.1:8080` 仅为本机开发默认值，H5 生产打包强制同源 `/api/v1`，小程序与后台代理目标均可由环境变量覆盖。两个 PowerShell 脚本不含中文字符，在 Windows PowerShell 5.1 下无编码问题。程序本身无需改代码，主要修文档、示例变量与凭据。

## 脚本与锁文件验证（2026-12-26 通过）

| 命令 | 结果 |
| --- | --- |
| `cd src/miniapp && pnpm install --frozen-lockfile --offline` | 通过，636 个包，锁文件一致 |
| `cd src/miniapp && pnpm run build:h5:cloud` | 通过，`DONE Build complete.` |
| `cd src/miniapp && pnpm run build:mp-weixin` | 通过，`DONE Build complete.` |
| `cd src/admin-web && npm ci --no-audit --no-fund` | 通过，新增 291 个包 |
| `cd src/admin-web && npm run build` | 通过（含 `typecheck`），`✓ built in 1.50s`，仅有 >500 kB 分包提示 |

## 独立复现验收表

| 编号 | 责任人 | 状态 | 结果 |
| --- | --- | --- | --- |
| R01 | M03 | 通过 | `git archive 9c0c266 src/` 导出 730 个文件，解压到全新目录；无 `.env.local`、`node_modules`、`target`、`dist`、日志，无真实凭据或仓库外配置；上述三端脚本在干净目录按锁文件运行 |
| R02 | M03 | 阻塞 | 本机未安装 MySQL 8.4。尝试用 H2 2.3.232（`MODE=MySQL`）替代：Flyway 在 `V6__friends_and_daily_activity.sql` 的 `GENERATED ALWAYS AS (...) STORED` 处报语法错误；关闭 Flyway 改用 Hibernate `ddl-auto=update` 后，`users.id` 未生成自增主键，注册返回 500。H2 不能替代 MySQL 迁移验收，按指南记阻塞 |
| R03 | M05 | 未执行 | 非 M03 责任，待 M05 在具备 MySQL 8.4 的环境执行 |
| R04 | M08 | 未执行 | 非 M03 责任，待 M08 执行 |
| R05 | M03 | 阻塞 | 依赖 R02 的完整后端服务；本机无 MySQL 8.4 与 FFmpeg，无法完成 HTTP 端到端核对。已有分列证据见下节，不混记为本项通过 |
| R06 | M05、M08 | 未执行 | 非 M03 责任，待对应成员按端记录 |
| R07 | M01 | 未执行 | 非 M03 责任，待 M01 用最终交付包独立复跑 |

解除阻塞的条件：在新电脑安装 MySQL 8.4 LTS 与 Node 22.12+，按 `src/README.md` 第 4、5 节建空库并注入环境变量，再执行 R02 与 R05；若有 FFmpeg 则同时核对真实抽帧与 HLS 切片，否则记录降级行为。

## 已有分列证据（不可替代本次独立复现）

- 2026-12-26 本机 Maven 全量常规测试：88 项执行、0 失败、0 错误、5 项条件实测默认跳过，报告归档在 `deliverables/四个附件/第6周/M03_潘铭伟/测试证据/`。范围仅 JDK 21 + H2 `MODE=MySQL` 与测试替身。
- 2026-12-23 云端真实 FFmpeg 抽帧与 30/30 边界用例通过，见 `tests/evidence/M03/week5-ffmpeg-retest/README.md`；带图请求超时回退，多模态不稳定。
- 2026-12-24 云端复测 25 VU 36.6% 网络错误、带素材建议 6 次仅 1 次 LLM 成功，见 `tests/evidence/M03/week5-final-retest/README.md`，按失败保留。

## 源码包导出

按指南命令 `git archive --format=zip --output="source-candidate-$version.zip" $version src/` 以固定提交导出；排除 `.git`、依赖目录、构建产物、缓存、私有配置、真实账号与令牌、个人媒体、日志和压测原始数据。导出前用 `grep -rE "sk-[A-Za-z0-9]{20,}|moments_dev_2026|DevAdmin-2026|DevPass-2026"` 扫描结果为空。

## 2026-12-28 补充复现（最终版本，MySQL 8.4.3）

- 依据版本：被测代码 main `3294f83`（`git diff --stat dcfaa4d 3294f83 -- src tests/performance cloud-deploy` 为空，业务代码与源码包 `dcfaa4d` 一致；其后 `aeb86df` 仅改 M01 个人稿，未改 `src/`）。
- 环境：Windows 11、JDK 21.0.7、Maven Wrapper 3.9.9（Spring Boot 3.5.16）、MySQL 8.4.3 便携版（127.0.0.1:3307，库 `moments`）、Node 22.23.4、pnpm 12.29.0、H5 开发服务器 127.0.0.1:5173、Chrome 无头（Playwright，390×844@2x）。本机**无 FFmpeg、未配置模型密钥**；测试账号、临时密码与数据库目录均在仓库外，不写入仓库。
- 启动：`src/backend` 执行 `mvnw.cmd -B -ntp -DskipTests spring-boot:run`，按 `src/README.md` 注入 `MOMENTS_DB_URL`（`127.0.0.1:3307`）、`MOMENTS_DB_USER`、`MOMENTS_DB_PASSWORD`、`MOMENTS_JWT_SECRET`、`MOMENTS_MEDIA_DIR`；Flyway 19 条迁移全部成功、失败 0，后端监听 127.0.0.1:8080；`src/miniapp` 执行 `pnpm run dev:h5`。未改任何业务代码或配置默认值。

| 编号 | 责任人 | 2026-12-28 状态 | 结果与范围 |
|---|---|---|---|
| R02 | M03 | 通过（补齐 12-26 阻塞） | 真实 MySQL 8.4.3 上 Flyway 19 条迁移全部成功，后端启动并完成下文真实 HTTP 链路；解除 12-26“仅 H2 失败”的阻塞 |
| R05 | M03 | 部分通过 | 真实后端 + MySQL 上完成 M03 核心链路：注册/登录、4 次媒体上传（3 图 1 视频）、3 次动态发布绑定、缩略图 200、视频封面降级 200、视频 Range 206、搜索热搜/自然搜索、发布建议、明信片生成；FFmpeg 真实抽帧/HLS、模型网关、微信真机与后台未覆盖，按限制保留 |

- 证据：`deliverables/四个附件/第6周/M03_潘铭伟/测试证据/页面截图-2026-12-28.md`、`真实后端实测-2026-12-28.json`、`Range-206-2026-12-28.txt`；原始页面图在 `图片素材/FD-M03-0*-H5.png`。
- 未解除项：R03（M05）、R04（M08，后续已复跑，见下文）、R06（M05、M08）、R07（M01 从最终解压件复跑）按成员分别登记；云端 25 VU 并发 36.6% 网络错误、带素材模型 6 次仅 1 次成功、共享环境旧库 V16 升级与 Linux 多实例并发继续按未通过/未执行保留，不因本次通过而改写。

## 2026-12-29 M08 补记：R04 通过

- 在交付等效源码 `6a8c58a`（`git diff --exit-code dcfaa4d 6a8c58a -- src` 返回 0）复跑：本机 Spring Boot 3.5.16、MySQL 8.4.9、Flyway V1～V19，新空库，批次 `m08r1229c`。12 月 27 日从 `66afe28` 干净导出副本完成的历史结果保留，见 [M08 证据索引](../../../../deliverables/四个附件/第6周/M08_叶天豪/测试证据/README.md)。
- H5 同源代理发布合成图文，管理端读取同一用户、动态、媒体；删除和禁用后，H5 公开广场只保留对照动态。两条操作审计由 MySQL 只读回读，复验禁用不增记。[执行和查库证据](../../../../deliverables/四个附件/第6周/M08_叶天豪/测试证据/返修-1229/README.md)。
- R04 为 M08 隔离环境实测。R03（M05 的用户端表单流程）、R06（公网按端验收）和 R07（M01 用最终 ZIP 独立解压复跑）不由本次 R04 签认。

## 2026-12-29 M01 签认 R07

交付源码 7a9907d 从 ZIP 独立解压。本机空库迁移、H5 十项、管理接口与用户端同库回读、重启后媒体读取通过。微信端仅构建，公网与后台页面不在本批范围内。详见 [R07 证据](../../M01/week6-r07/README.md)。
