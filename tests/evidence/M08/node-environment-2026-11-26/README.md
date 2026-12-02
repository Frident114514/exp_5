# M08 Node/npm 安装与启动排查

日期：2026-11-26（北京时间）；负责人：叶天豪（M08）。工程：`src/admin-web/`。

## 复现与原因

用户在管理员前端目录执行 `npm ci`，安装报 `Cannot read property '@element-plus/icons-vue' of undefined`；继续执行 `npm run dev:demo` 后报 `vite: command not found`。

本机 npm 日志 `2026-11-26T07_49_08_014Z-debug.log`、`2026-11-26T07_49_09_357Z-debug.log` 和 `2026-11-26T07_49_29_645Z-debug.log` 均记录 Node.js `v12.22.12`、npm `6.14.16`。安装栈位于旧 npm 的 `lock-verify/index.js:27`，读取 `plock.dependencies[name]`；项目锁文件为 `lockfileVersion: 3`，依赖位于 `packages`，没有旧格式的顶层 `dependencies`。因此安装在锁文件校验时失败，随后缺少本地 Vite 命令。项目已要求 Node.js `>=22.12.0`，并提供 `.nvmrc`，实际执行终端未切换版本。

## 处理

本机 nvm 已安装 Node.js `v22.23.1`。在工程目录加载 nvm 并执行 `nvm use` 后，`node`、`npm` 分别来自该版本的 `bin/`，版本为 `v22.23.1`、`10.9.8`。保留原 `package.json`、`package-lock.json` 和业务代码，重新安装锁定依赖。

更新管理员前端 README、演示文档与三端运行说明，明确 `nvm use`、版本检查和 `npm ci && npm run dev:demo`，同时记录 nvm 尚未加载或对应版本尚未安装的处理。修正三端环境表中管理员前端允许 Node 20 的不一致描述。

## 实际验证

下列命令均在切换到 Node.js `v22.23.1`、npm `10.9.8` 后执行；安装使用仓库外临时 npm 缓存。

| 检查 | 实际结果 |
| --- | --- |
| `nvm use`、`node -v`、`npm -v` | 成功切换到 `v22.23.1`、`10.9.8` |
| `npm ci --cache <临时缓存> --no-audit --no-fund --fetch-retries=0 --fetch-timeout=20000` | 退出码 0，安装 288 个依赖；有传递依赖 `glob@10.5.0` 弃用提示 |
| `npm test` | 退出码 0，4 个测试文件、25 项测试全部通过 |
| `npm run build` | 退出码 0，Vue 与 Vite 配置类型检查通过，Vite 生产构建成功 |
| `npm run format:check`、`npm run lint` | 均退出码 0，全部格式检查通过，ESLint 零告警 |
| `npm run dev:demo` | Vite `8.3.8` 在 `127.0.0.1:5173` 就绪，启动耗时 151 ms |
| `curl --fail --silent --show-error --max-time 10 http://127.0.0.1:5173/login` | 退出码 0，返回标题为“朋友圈管理台”的 Vite HTML 入口 |

最初离线安装因本机缓存缺少依赖报 `ENOTCACHED`；受限执行环境的联网安装报 DNS `ENOTFOUND`，npm 随后显示 `Exit handler never called!`；允许联网后安装通过。受限环境内启动服务器报监听权限 `EPERM`，本机启动及 HTTP 验证通过。这些验证环境限制与用户截图中的旧 npm 锁文件错误分别记录。测试结束已停止演示服务器，释放 5173 端口。

本次仅验证依赖安装、已有前端回归和开发服务器入口；未执行浏览器交互、真实服务端或小程序验收。后续管理接口与同伴验收状态保持未完成。
