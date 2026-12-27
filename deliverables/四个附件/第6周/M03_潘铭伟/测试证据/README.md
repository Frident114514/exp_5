# M03 测试证据索引（2026-12-26 / 12-27）

- 成员与模块：M03 潘铭伟；上传、缩略图、视频读取、搜索与模型、发布建议、明信片生成。
- 源码基线：GitHub main `326eaeee7d6abc3416a009e8bf3bc548f693f99f`（`docs(m02): submit week six deliverables and test evidence`，2026-12-26）。
- 执行环境：Windows 11、JDK 21、Maven Wrapper、Spring Boot 3.5.16、Flyway + H2（`MODE=MySQL`）；合成测试数据，无真实账号、令牌或密钥。

## 本目录证据

| 文件 | 内容 |
|---|---|
| [Maven-2026-12-26.txt](Maven-2026-12-26.txt) | 当前版本全量常规测试命令、前置与分类汇总：88 项执行、0 失败、0 错误、5 项条件实测默认跳过 |
| [Maven-MediaInputAndRangeTest-2026-12-27.txt](Maven-MediaInputAndRangeTest-2026-12-27.txt) | 定向复跑 `-Dtest=MediaInputAndRangeTest test` 的完整 Maven 输出：17 项通过、0 失败、0 错误、0 跳过，对应 04 稿图 4-4 |
| [surefire/](surefire/) | 12 个测试类的 24 份 2026-12-26 Surefire XML 与 txt 报告，含 `MediaInputAndRangeTest` 17 项逐条结果 |

## 仓库相对路径证据（按 main 326eaee 查看）

| 路径 | 对应功能与结论 |
|---|---|
| `tests/evidence/M03/README.md` | 2026-12-03 历史 30 项单元/跨模块集成测试与 M03-C01～C06 映射（旧版本，仅作历史对照） |
| `tests/evidence/M03/week5-ffmpeg-retest/README.md` | 2026-12-23 云端 FFmpeg 真实抽帧通过、30/30 边界用例通过；带图请求超时回退，部分通过、不稳定 |
| `tests/evidence/M03/week5-final-retest/README.md` | 2026-12-24 云端最终复测：10 VU P95 4294ms、25 VU 36.6% 网络错误；6 次带素材建议仅 1 次 LLM 成功；清理 180/182 已 404、2 个未到期 |
| `tests/evidence/M03/week5-final-retest/model-samples.json` | 6 次带素材建议逐条样本与回退原因 |
| `tests/evidence/M03/week5-final-retest/cleanup-verify-final.json` | 182 个合成 PENDING 媒体 ID 的清理核对结果 |
| `tests/evidence/M03/week5-final-retest/ffmpeg-verify.json` | 视频封面 6864B JPEG 320×240、HLS 117B + seg_000.ts 71816B |
| `成员任务/03_媒体文件与运行环境.md` | 2026-11-18～12-24 个人工作记录、真实网关 30 次连续样本（成功 9/超时 20/回退 1）与未完成项 |

## 结论与限制

1. 本机自动化 88 项通过仅证明当前 main 在 H2 `MODE=MySQL` 与测试替身下的行为；5 项条件实测（真实 FFmpeg、真实网关）默认跳过，不进常规测试集。
2. 云端 FFmpeg 真实抽帧与 30 个边界用例通过；云端多模态（带图建议）与 25 VU 并发在 2026-12-24 复测中未通过，按实测结果保留。
3. 共享环境真实 MySQL 8.4 旧库 V16 升级、Linux 多实例并发、M05 前端接线与微信真机展示、M04 时区根因共同复验仍待协作；评论图片 COMMENT 绑定按契约由 M04 提供端口，本稿不记为已实现。
