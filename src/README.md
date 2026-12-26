# 实现目录与三端运行说明

> 只想在本地预览小程序？直接看 [本地预览环境清单](本地预览环境清单.md)（约 10 分钟，不需要装 MySQL）。
>
> 整体启动顺序、环境变量样例与媒体存储配置由 **成员 03（潘铭伟）** 维护；各端工程的具体启动命令由对应负责人（M01 服务端主工程、M05 小程序、M08 管理后台）合入后共同核对。技术栈与系统边界以 [`../specs/design.md`](../specs/design.md) 为准。

---

## 1. 目录结构与当前模块状态

- [`miniapp/`](miniapp/README.md)：用户小程序（uni-app + Vue 3 + TypeScript，已由 M05/M06/M07 合并为统一工程，含发布媒体上传、视频播放与 H5 代理）。
- [`backend/`](backend/README.md)：服务端主工程与模块化源码（Java 21 + Spring Boot 3.5.16 + Flyway `V1`–`V6` + MySQL 8.4）。
  - [`backend/modules/posts/`](backend/modules/posts/README.md)：**M02（锡汉唐）动态、标签与检索模块**，已完成独立工程与 48 项测试，已纳入主工程编译。
  - [`backend/modules/media/`](backend/modules/media/README.md)：**M03（潘铭伟）媒体上传、视频 Range/HLS 读取、缩略图、绑定与清理模块**，已纳入主工程装配与安全放行配置，独立模块通过 30 项单元与跨模块（M02+M03）集成测试，主工程全量编译打包通过。
  - [`backend/modules/interaction/`](backend/modules/interaction/README.md)：**M04（梁国浩）评分与评论模块**，已纳入主工程编译。
- [`admin-web/`](admin-web/README.md)：要求 Node.js 22.12+。第二周已通过真实管理员登录、用户禁用、动态删除、媒体预览、改密、统计与敏感词联调；敏感词需要含 M04 接口的后端。详见 [第二周实测与截图](../tests/evidence/M08/week2/README.md)。
- [`.env.example`](.env.example) / [`backend/.env.example`](backend/.env.example)：环境变量样例（仅含变量名与占位示例值，不含任何真实密钥）。

---

## 2. 环境准备清单

| 组件 | 版本要求 | 检查命令 | 用途说明 |
| --- | --- | --- | --- |
| **JDK** | Java 21 LTS | `java -version` | 服务端及各后端模块编译运行 |
| **Maven** | 3.6.3+（推荐 3.9+） | `mvn -v` | 服务端依赖管理与测试执行 |
| **MySQL** | MySQL 8.4 LTS | `mysqld --version` | 业务数据与媒体元数据持久化（字符集 `utf8mb4`） |
| **Node.js** | 管理后台要求 22.12+；小程序按其工程要求 | `node -v && npm -v` | 小程序端与管理员 Web 后台构建，使用对应 Node 配套的 npm |
| **微信开发者工具** | Stable 稳定版 | 图形界面启动 | 导入 `src/miniapp` 进行小程序预览与视频播放调试 |

---

## 3. 本机运行、公网部署与历史共享环境

本机独立运行和公网 H5 不要求安装 ZeroTier。开发机可通过 Vite 代理访问本机后端，公网 H5 通过同源 /api/v1 访问服务。微信真机需要配置实际可访问的合法 HTTPS 域名。只有沿用[早期组长电脑共享方案](../specs/联调设置/00_共享环境配置说明.md)时才需要该私网。

[第6周运行整改与验收](../deliverables/第6周交付指南/06-运行整改与源码提交.md)由 M03 负责。下文保留旧版开发记录，实际后端变量以 [application.yml](backend/src/main/resources/application.yml) 为准，独立解压复现待验收。

---

## 4. 本地开发环境变量说明

复制 [`src/.env.example`](.env.example) 为本地 `.env`（已被 `.gitignore` 忽略，切勿提交真实密码或私钥）：

| 变量名 | 示例占位值 | 负责/使用方 | 说明 |
| --- | --- | --- | --- |
| `DB_URL` | `jdbc:mysql://127.0.0.1:3306/moments_db?...` | M01–M04 | MySQL 8.4 JDBC 连接串（UTC 时区） |
| `DB_USERNAME` | `moments_app` | M01–M04 | 数据库用户名 |
| `DB_PASSWORD` | `CHANGE_ME_DB_PASSWORD_PLACEHOLDER` | M01–M04 | 数据库密码占位符 |
| `JWT_SECRET` | `CHANGE_ME_AT_LEAST_32_BYTES_...` | M01 | JWT 签名密钥占位符 |
| `ADMIN_INIT_PASSWORD` | `CHANGE_ME_ADMIN_INIT_PASSWORD_...` | M01 | 初始化管理员账号密码占位符 |
| `MEDIA_STORAGE_DIR` | `./data/media-storage` | **M03** | 本地媒体文件物理存储目录（映射 `moments.media.storage-dir`） |
| `MEDIA_MAX_IMAGE_BYTES` | `10485760` | **M03** | 单张图片大小上限（10 MB，支持 JPEG/PNG/WebP） |
| `MEDIA_MAX_VIDEO_BYTES` | `52428800` | **M03** | 单个 MP4 视频大小上限（50 MB，支持 Range 206） |
| `MEDIA_PENDING_EXPIRE_HOURS` | `24` | **M03** | 未绑定或编辑移除解绑后 `PENDING` 媒体的过期清理小时数 |
| `MOMENTS_LLM_API_KEY` | 由服务端统一配置 | **M03** | 项目使用统一模型 API 配置；小程序、管理网页和体验成员不配置模型密钥 |
| `MOMENTS_LLM_BASE_URL` | 服务端默认模型 API 地址，可由 M05 统一覆盖 | **M03** | 模型网关地址，超时由 `MOMENTS_LLM_TIMEOUT_MS`（默认 3000ms）与每日额度控制 |
| `VITE_MINIAPP_API_BASE_URL` | `http://127.0.0.1:8080/api/v1` | M05–M07 | 小程序请求的后端 API 基础路径 |
| `VITE_ADMIN_API_BASE_URL` | `http://127.0.0.1:8080/api/v1` | M08 | Web 管理后台请求的后端 API 基础路径 |

---

## 5. 本地开发启动与复现顺序

### 第一步：初始化数据库（MySQL 8.4）
1. 启动本地 MySQL 8.4 服务，创建空数据库：
   ```sql
   CREATE DATABASE IF NOT EXISTS moments_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
   ```
2. 服务端启动时由 Flyway 按登记顺序自动执行迁移脚本（`users` → `posts`/`tags`/`post_tags` → `media` → `ratings`/`comments`）。

### 第二步：验证并运行服务端模块（`src/backend`）
1. **验证 M02 动态模块**：
   ```sh
   python3 src/backend/modules/posts/scripts/run_mysql_tests.py
   ```
2. **验证 M03 媒体模块及 M02+M03 跨模块联调**：
   ```sh
   python src/backend/modules/media/scripts/run_media_tests.py
   ```
3. **启动服务端主工程**（已整合 M01 认证/社交统计 + M02 动态 + M03 媒体与定时清理 + M04 互动，Flyway 自动执行 `V1`–`V6`；环境变量详见 [后端说明](backend/README.md)）：
   ```powershell
   cd src/backend
   $env:MOMENTS_DB_URL = 'jdbc:mysql://127.0.0.1:3306/moments'
   $env:MOMENTS_DB_USER = 'moments'
   $env:MOMENTS_DB_PASSWORD = 'CHANGE_ME_DB_PASSWORD'
   $env:MOMENTS_JWT_SECRET = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
   $env:MOMENTS_MEDIA_DIR = './data/media-storage'
   .\mvnw.cmd spring-boot:run
   ```
   确认服务监听 `http://127.0.0.1:8080`，且本地媒体目录 `MOMENTS_MEDIA_DIR` 可读写。

### 第三步：启动管理员 Web 后台（`src/admin-web`）
```sh
cd src/admin-web
nvm use
node -v && npm -v
npm ci && npm run dev
```
以上使用 nvm 按工程 `.nvmrc` 切换 Node.js；其他管理方式需先确认版本满足 22.12+。浏览器打开 `http://127.0.0.1:5173` 进入管理后台登录页。后台默认请求 `/api/v1`，开发时通过 Vite 代理到 `http://127.0.0.1:8080`。真实服务未就绪时执行 `npm run dev:demo` 检查虚构样例；版本切换、安装排错、详细配置、演示账号和部署方式见 [后台说明](admin-web/README.md)。

### 第四步：启动用户小程序（`src/miniapp`）
```sh
cd src/miniapp
npm install
npm run dev:h5          # 浏览器 H5 联调（Vite 代理 /api -> 127.0.0.1:8080）
# 或 npm run dev:mp-weixin 配合微信开发者工具导入调试
```
使用**微信开发者工具**导入编译产物目录，在“详情 → 本地设置”中勾选“不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书”，即可连接本机 `http://127.0.0.1:8080/api/v1` 进行图文视频上传、动态发布与 MP4 视频拖动播放。

---

## 6. 新环境从零复现与验收核对清单（第 5 周交付用）

供另一名组员在干净环境按步骤验证后逐项勾选：
1. [ ] 确认 `java -version` 为 JDK 21、`mvn -v` 可用、MySQL 8.4 已启动并建立空库。
2. [ ] 按 `src/backend/.env.example` 设置 `MOMENTS_DB_*`、`MOMENTS_JWT_SECRET` 与 `MOMENTS_MEDIA_DIR`，启动 `src/backend` 主工程并确认 Flyway `V1`–`V6` 成功建表。
3. [ ] 使用普通用户登录态调用 `POST /api/v1/media` 上传图片/MP4，确认在 `MOMENTS_MEDIA_DIR/yyyy/MM/dd/{uuid}.{ext}` 生成随机文件名文件，且未绑定前访问 `/api/v1/media/{id}/content` 返回 `404`。
4. [ ] 绑定发帖后验证图片原图、`GET /thumbnail`、`ETag/304`、视频 `Range: bytes=0-1023`（`206`）、越界 `Range`（`416`）及 `/hls/index.m3u8` 均可正常响应。
5. [ ] 删除动态或禁用作者后复验上述读取端点均返回 `404`；使用管理员账号验证 `GET /api/v1/admin/media/stats` 与 `POST /api/v1/admin/media/cleanup` 清理过期未绑定文件。
