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
