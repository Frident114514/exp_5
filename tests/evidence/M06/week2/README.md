# M06 第二周媒体、标签与智能辅助

日期：2026-12-01

## 已实现

- 图片多选 1–9 张，支持 JPEG/PNG/WebP、单张 10 MB 上限。
- MP4 单视频选择、50 MB 上限、逐项上传进度、失败重试和上传中移除。
- 真实 `POST /api/v1/media` 上传，自动携带 M05 Bearer 令牌。
- 文字、图片、视频组合规则按 `specs/contracts/api.md` 执行，未另造限制。
- 标签添加、删除、去重、数量与长度校验；发布和编辑提交真实 `mediaIds`、`tags`。
- 编辑页回显已有媒体和标签；只改正文时仍显式提交完整媒体 ID 和标签列表。
- 视频状态支持 `PROCESSING / READY / FAILED`，M06 卡片、M07 列表与详情复用 `MediaPlaceholder` 展示。
- 推荐标签、生成摘要按钮；结果不自动覆盖，摘要与生成时正文绑定，正文改动后显示失效并要求重新生成。
- 敏感词或服务端拒绝提交时保留正文、媒体与标签，并优先展示服务端消息。
- 发布与编辑页使用 M05 的 `AppButton`、`StateView`、`page/section` 和 `uni.scss` 视觉令牌。

## 验证

| 检查 | 结果 |
| --- | --- |
| Vue / TypeScript 应用源码检查 | 通过 |
| Vue SFC 编译 | 25 个文件通过 |
| 第一周与第二周 Node 回归 | 21 项通过，0 失败 |
| 原有 M07 小程序回归 | 26 项通过，0 失败 |

回归覆盖：媒体类型/大小、图片视频混排、失败媒体阻止提交、标签数量与长度、编辑保留 mediaIds/tags、摘要正文绑定、上传失败后重试与 Bearer 令牌。

## 外部接口现状与阻塞

- 主后端已经提供真实 `POST /api/v1/media`，但当前 `main` 未提供独立的视频处理状态字段/轮询接口。前端已支持 `processingStatus` 字段和三种状态展示；真实处理状态需要 M03 返回该字段后才能端到端验证。
- 当前 `main` 未提供推荐标签、生成摘要或敏感词检测接口。前端使用可配置路径 `VITE_MINIAPP_AI_TAGS_PATH=/ai/tags`、`VITE_MINIAPP_AI_SUMMARY_PATH=/ai/summary`；接口失败时不会阻止普通发布。
- 当前 Codex 沙箱禁止 Vite 启动 esbuild 子进程，微信小程序生产构建报 `spawn EPERM`，需在普通终端执行 `pnpm build:mp-weixin`。
- 本机没有运行中的 MySQL 和后端服务，真实媒体上传、敏感词拒绝与模型接口尚未完成端到端联调。

## 普通终端复验命令

```powershell
cd "D:\AAAThirdone\software engineering\AAAhomework\exp_5\src\miniapp"
pnpm typecheck
pnpm test:node
pnpm build:mp-weixin
```