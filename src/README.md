# 实现目录与三端运行说明

> 只想在本地看页面？看 [本地预览环境清单](本地预览环境清单.md)。那份用 Mock 只检界面，**不能作为全栈复现的证据**。
>
> 整体启动顺序、环境变量与媒体存储由 **M03（潘铭伟）** 维护；各端具体命令由 M01（后端）、M05（小程序）、M08（后台）共同核对。技术栈与系统边界以 [`../specs/design.md`](../specs/design.md) 为准。

## 1. 目录结构

- [`miniapp/`](miniapp/README.md)：用户小程序（uni-app + Vue 3 + TypeScript，含 H5 与微信端），用 **pnpm** 和 `pnpm-lock.yaml`。
- [`backend/`](backend/README.md)：Spring Boot 主工程，通过 build-helper 纳入 M02/M03/M04 模块源码一起编译；各模块目录保留用于负责人自测。
  - [`backend/modules/posts/`](backend/modules/posts/README.md)：M02 动态、标签与检索。
  - [`backend/modules/media/`](backend/modules/media/README.md)：M03 上传、缩略图、Range/HLS 读取、发布建议、明信片与清理。
  - [`backend/modules/interaction/`](backend/modules/interaction/README.md)：M04 评分与互动。
- [`admin-web/`](admin-web/README.md)：Vue 3 + TypeScript 管理后台，用 **npm** 和 `package-lock.json`，要求 Node.js 22.12+。
- [`backend/src/main/resources/db/migration/`](backend/src/main/resources/db/migration)：Flyway 迁移 `V1`–`V19`，启动时自动执行，不要手动建表。
- [`.env.example`](.env.example) / [`backend/.env.example`](backend/.env.example)：环境变量清单，只含占位值，不含真实凭据。

## 2. 需要的软件与版本

以新电脑解压仓库后的目录为起点（下文用 `<repo>` 表示仓库根目录）。

| 组件 | 版本 | 安装与确认 | 本机必需 |
| --- | --- | --- | --- |
| Git | 近期版本 | `git --version` | 是 |
| JDK | 21 LTS（本机实测 21.0.7） | 安装后 `java -version` | 是 |
| Maven Wrapper | 3.9.9，仓库自带 | 无需另装 Maven，进入 `src/backend` 用 `.\mvnw.cmd` | 是 |
| MySQL | 8.4 LTS | 安装后 `mysql --version` | 是（跑真实后端） |
| Node.js | 22.12+（本机实测 22.23.4） | 安装后 `node -v && npm -v` | 是 |
| pnpm | 9+（本机实测 12.29.0） | `npm i -g pnpm` 或 `corepack enable pnpm`，`pnpm -v` | 是（小程序） |
| npm | 随 Node 安装（实测 10.9.9） | `npm -v` | 是（后台） |
| FFmpeg | 可选 | 安装后在 PATH 中可用 `ffmpeg -version` | 否 |
| 模型网关 | 可选 | 由部署环境注入 `MOMENTS_LLM_API_KEY` | 否 |
| 微信开发者工具 | Stable | 仅微信小程序调试需要 | 否 |

Maven Wrapper 的 jar 在首次执行时会下载依赖；前端依赖按各自锁文件安装。

## 3. 本机开发与公网部署

本机独立运行和公网 H5 都**不要求安装 ZeroTier**：开发机通过 Vite 代理访问本机后端，公网 H5 通过同源 `/api/v1` 访问服务。微信真机需要配置实际可访问的合法 HTTPS 域名。

早期组长电脑共享方案见 [`../specs/联调设置/00_共享环境配置说明.md`](../specs/联调设置/00_共享环境配置说明.md)，那份资料只适用于沿用私网主机的历史联调，不再是本机复现的前提。第 6 周整改与验收要求见 [`../deliverables/第6周交付指南/06-运行整改与源码提交.md`](../deliverables/第6周交付指南/06-运行整改与源码提交.md)。

## 4. 环境变量

后端实际读取的变量以 [`backend/src/main/resources/application.yml`](backend/src/main/resources/application.yml) 为准，`src/.env.example` 按同一套名字整理。**Spring Boot 不会自动加载 `.env` 文件**，必须把值注入启动终端或 IDE 的 Run Configuration。

后端必须设置四项：

| 变量 | 示例 | 说明 |
| --- | --- | --- |
| `MOMENTS_DB_URL` | `jdbc:mysql://127.0.0.1:3306/moments?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useUnicode=true&characterEncoding=utf8` | JDBC 连接串，UTC 时区参数不要删 |
| `MOMENTS_DB_USER` | `moments` | 建库时创建的账号 |
| `MOMENTS_DB_PASSWORD` | 自行设置 | 不写进仓库、不发群 |
| `MOMENTS_JWT_SECRET` | 32 字节随机值的 Base64 | 重启后沿用同一密钥才能保留旧会话 |

可选变量见 `src/.env.example`：媒体目录默认为 `./data/media-storage`（相对 `src/backend`），图片上限 30 MB、视频 50 MB、未绑定 `PENDING` 媒体 24 小时后清理；`MOMENTS_LLM_API_KEY` 留空时模型功能不可用，但搜索会走关键词、发布建议和明信片按真实数据规则回退，不影响启动。

## 5. 从零启动顺序（本机全栈）

### 第一步：建空库与专用账号

启动 MySQL 8.4，用管理员账号执行，密码换成自己的：

```sql
CREATE DATABASE IF NOT EXISTS moments CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE USER IF NOT EXISTS 'moments'@'localhost' IDENTIFIED BY 'CHANGE_ME_DB_PASSWORD';
CREATE USER IF NOT EXISTS 'moments'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME_DB_PASSWORD';
GRANT ALL PRIVILEGES ON moments.* TO 'moments'@'localhost';
GRANT ALL PRIVILEGES ON moments.* TO 'moments'@'127.0.0.1';
FLUSH PRIVILEGES;
```

确认监听：`Get-NetTCPConnection -LocalPort 3306 -State Listen`（Linux/macOS 用 `ss -ltn`）。

### 第二步：启动后端

在 `src/backend` 打开 PowerShell：

```powershell
cd <repo>\src\backend
$env:MOMENTS_DB_URL = 'jdbc:mysql://127.0.0.1:3306/moments?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useUnicode=true&characterEncoding=utf8'
$env:MOMENTS_DB_USER = 'moments'
$env:MOMENTS_DB_PASSWORD = 'CHANGE_ME_DB_PASSWORD'
$env:MOMENTS_JWT_SECRET = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:MOMENTS_MEDIA_DIR = './data/media-storage'
.\mvnw.cmd spring-boot:run
```

Linux/macOS 用 `sh ./mvnw spring-boot:run`。首次启动由 Flyway 执行 `V1`–`V19`，JPA 校验表结构；看到监听 `http://127.0.0.1:8080` 即完成。

首次需要管理员时，在同一终端再设 `MOMENTS_ADMIN_ACCOUNT` 和 `MOMENTS_ADMIN_PASSWORD` 后启动，登录成功后可移除这两项。测试账号在前端注册页自行注册即可，仓库不提供固定账号密码。

### 第三步：启动管理后台

```powershell
cd <repo>\src\admin-web
node -v          # 须 >= 22.12.0
npm ci
npm run dev
```

浏览器打开 `http://127.0.0.1:5173`，后台默认请求 `/api/v1`，Vite 把 `/api` 代理到 `http://127.0.0.1:8080`（可由 `ADMIN_API_PROXY_TARGET` 覆盖）。`npm run dev:demo` 只看虚构样例，不连后端。

### 第四步：启动用户端

```powershell
cd <repo>\src\miniapp
pnpm install
pnpm run dev:h5
```

H5 开发代理 `/api` 到 `http://127.0.0.1:8080`（可由 `VITE_DEV_API_TARGET` 覆盖）；生产 H5 打包用 `pnpm run build:h5:cloud`，强制同源 `/api/v1`。微信小程序用 `pnpm run dev:mp-weixin` 或 `pnpm run build:mp-weixin`，再用微信开发者工具导入 `dist/dev/mp-weixin`，真机需在平台配置合法的 HTTPS 域名，不能填 `127.0.0.1`。

### 第五步：最小验证

1. 注册普通用户并登录，发布一条带图动态；确认图片原图与 `/thumbnail` 可访问。
2. 上传 MP4 并发布，拖动进度条确认 `Range` 返回 206；越界 `Range` 返回 416。
3. 删除动态或禁用作者后，原媒体地址返回 404。
4. 管理员登录后台，查看同一账号和动态 ID。
5. 查看 `GET /api/v1/search/hot` 与 `POST /api/v1/search/natural` 返回真实数据。

有 FFmpeg 时视频封面走真实抽帧、HLS 输出 `.m3u8 + .ts`；没有 FFmpeg 时封面降级标准卡片、HLS 降级 `#EXT-X-BYTERANGE`，不影响上传和播放。模型网关不可用时，搜索走关键词、发布建议与明信片按真实数量与标签回退，用户文案不暴露内部错误。

## 6. 停止与常见错误

- 停止：前端在终端按 `Ctrl+C`；后端同样 `Ctrl+C`，或用 `Get-NetTCPConnection -LocalPort 8080` 找到 PID 后停止。
- 连不上数据库：先确认 3306 在监听、`MOMENTS_DB_*` 在同一终端生效、账号对 `moments` 库有建表与读写权限；Spring Boot 不读 `.env`。
- `vite: command not found` 或锁文件报错：小程序用 `pnpm install`，后台用 `npm ci`，不要混用；先确认 `node -v` 满足 22.12+。
- `uni is not a function`：保留 `miniapp/vite.config.js` 里的 `createRequire` 写法，不要改回 default import。
- 微信真机图片不显示：手机上的 `127.0.0.1` 指向手机自身；真机必须配置 HTTPS 地址，并检查 `VITE_API_BASE_URL` 与 `VITE_MINIAPP_MEDIA_ORIGIN`。
- 模型相关功能无响应：确认是否注入了 `MOMENTS_LLM_API_KEY`；留空属预期降级，不是启动失败。

## 7. 新环境复现验收

第 6 周独立复现与源码包的逐项记录见 [`../tests/evidence/M03/week6-reproduction/README.md`](../tests/evidence/M03/week6-reproduction/README.md)。
