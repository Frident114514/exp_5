# M07 第二周（S3）证据说明

日期：2026-12-02

本次自动化验证：

| 命令 | 结果 |
| --- | --- |
| pnpm test:m07（node tests/index.ts） | 40 项通过 / 0 失败（新增筛选、互动、播放重试用例） |
| pnpm type-check（vue-tsc --noEmit） | 通过 |
| 真实 HTTP 集成（mock 8080） | 4/4 通过（列表/详情/404/空与失败） |

**截图待补**：本机沙箱禁止 esbuild 子进程（spawn EPERM），pnpm dev:h5 与 pnpm dev:mp-weixin 无法启动。
请在普通终端按 docs/第二周-筛选完善记录.md、docs/第二周-播放兼容性核对.md、docs/第二周-互动反馈核对.md 的步骤启动后，补以下文件：

- S3-filter-date.png、S3-filter-empty.png
- S3-video-loading.png、S3-video-error.png
- S3-rating-submit.png、S3-comment-failure-keeps-input.png