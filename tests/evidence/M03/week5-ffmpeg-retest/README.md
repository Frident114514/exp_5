# M03 第5周云端 FFmpeg 整改后复测（2026-12-23）

- 入口：`https://iz6zu9k0toofjez.tail68f89b.ts.net`（Tailscale Funnel），固定出口 `103.84.155.217`。
- runId：`m03ffmpeg1223`；账号：M03 合成账号 `m03c1222u1/u2` 与管理员 `dev_admin`。
- AI 真实调用严格 10 次（样本 2 + 30 边界用例中 8），符合分工「最多 10 次」。
- 本轮只改测试脚本 `tests/performance/m03-media-cloud-cases.mjs` 的 `ffmpeg-check.txt` 动态判定文案与 B10 用例名；**无后端运行代码改动，云端不需要因 M03 更新**。

## 1. 结论总览

| 项 | 结果 | 证据 |
| --- | --- | --- |
| `ffmpegAvailable` | ✅ `true` | `ffmpeg-check.txt`、`media-real-results.json` |
| 视频真实抽帧封面 | ✅ 通过：6864B JPEG 320×240（此前降级为 4883B 标准卡片） | `ffmpeg-check.txt`、`ffmpeg-verify.json` |
| HLS 真实转码分片 | ✅ 通过：`#EXT-X-TARGETDURATION:6` + `seg_000.ts` 71816B `video/mp2t`，无 `EXT-X-BYTERANGE` | `ffmpeg-verify.json` |
| 视频关键帧发布建议 | ✅ 通过（抽帧链路）：`engineMode=LLM`，200，21.2s；文案偏泛，未逐帧描述 | `model-samples.json` |
| 30 个边界用例 | ✅ 30/30 | `media-real-results.json` |
| 带图多模态建议 | ⚠️ 部分通过：存在超时长尾（本轮 1 次 32.73s 回退 `FALLBACK_KEYWORD`；15:42 另 1 次 21.8s `LLM` 且描述准确） | `model-samples.json` |
| 25 VU 并发 | ❌ 未达验收线：50 请求 5 次超时，P95≈9.8s（>1s SLA） | `concurrency-check.json` |
| 清理 PENDING | ⏳ 未执行：`pendingCount=189`、`expiredPendingCount=0`，待 24h 过期 | `cleanup-plan.json` |

## 2. 与昨天（12-22）对比

- 12-22 23:25 复测：`ffmpegAvailable=false`、封面 4883B 标准卡片、HLS 210B byterange、10 VU 读混合 105/318 个 502。
- 12-23 15:43 复测：`ffmpegAvailable=true`、封面 6864B 320×240 真实抽帧、HLS 117B + 71816B TS 分片、10 VU 20/20 成功（P95 3.88s）、25 VU 45/50 成功（P95 9.77s）。
- 组长本轮**确实完成了 FFmpeg 安装与路径配置**（第 1 条销账）；LLM 网关文字与图片多模态已通但长尾超时仍在（第 2 条部分销账）；Funnel/TLS 并发限制有改善但未达验收线（第 3 条仍未通过）；PENDING 清理仍需到期后执行（第 4 条未做）。

## 3. 遗留问题（需主机维护者）

1. **25 VU 仍不达验收线**：P95≈9.8s、成功率 90%（要求 ≥99%、P95<1s）。需查 Caddy/Funnel 并发建连与回源超时，并提供云主机 CPU/内存、DB 活跃/等待连接、慢查询日志以分离「Funnel 往返」与「服务端处理耗时」。
2. **多模态网关超时长尾**：同一素材曾 21.8s `LLM` 成功、也曾 32.73s 超时回退。需核对网关读超时与出网稳定性。
3. **到期清理**：约 12-23 16:45 后执行 `/api/v1/admin/media/cleanup`，清理 182 个合成媒体 ID（见 `cleanup-plan.json`）；本轮不记为「已清理」。
4. **未执行项**：100/200/500 VU 高档容量、429 有界拒绝复核、明信片「上周有公开动态/删除后可见性」两组场景、真实 MySQL 8.4 升级。

## 4. 清理与数据卫生

- 本轮新建动态 99/100 已由作者删除；合成媒体 223/224/225/226 与历史 178 个合并为 182 个，列在 `cleanup-plan.json`。
- 未改动任何其他成员代码或云端配置；未采集或写入令牌等敏感信息。
