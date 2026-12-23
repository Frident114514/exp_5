# M03 第5周云端整改后最终复测（2026-12-24 00:00–00:25）

- 入口：`https://iz6zu9k0toofjez.tail68f89b.ts.net`（Tailscale Funnel），固定出口 `103.84.155.217`。
- runId：`m03final1224`；新建公开图片 `249`/视频 `250` 与动态 `106`/`107`（复测后已删）。
- AI 真实调用 **6 次**（带图 3 + 视频关键帧 3），未超分工「最多 10 次」；本轮未重跑 30 边界用例（无代码改动，上一轮 30/30 通过）。
- 结论：**组长称「都搞好了」与实测不符——只有第 3 项清理已执行（且 2 个未到期），第 1 项并发与第 2 项多模态均未修好，并发较上轮明显退化。**

## 1. 三项整改逐项核验

| 整改项 | 上轮状态 | 本轮实测 | 判定 |
| --- | --- | --- | --- |
| 1. Caddy/Funnel 并发建连与回源超时 | 25 VU 成功率 90%、P95≈9.8s | **10 VU**：232/232 成功、0 错误，但 P50 882ms / **P95 4294ms**（>1s SLA），按共同规则停止升档；**25 VU**：661 采样中 **242 个 `NETWORK_ERROR`**（36.6% 失败，成功率 63.4%）、P95 4465ms / P99 9463ms | ❌ 未修好，25 VU 严重退化 |
| 2. LLM 网关读超时与出网稳定性 | 21.8s `LLM` 成功、32.73s 超时回退 | **6 次带素材仅 1 次 `LLM` 成功**（13.02s，描述准确）；5 次回退：`智能建议暂时不可用`×2、`智能建议响应超时`×2、`模型未产出可用建议`×1，耗时 13–34s | ❌ 未修好，稳定性和成功率均低 |
| 3. 到期后清理 PENDING 合成媒体 | `pendingCount=189`、`expiredPendingCount=0` | 管理员已执行清理：`pendingCount` 降至 **18**、`deletedCount` 由 6 升至 **191**；逐一核对清单 182 个 ID，**180 个已 404**，仅 `225`/`226`（12-23 15:44 新建，24h 未到期）仍可访问 | ✅ 已执行（剩余 2 个未到期，非漏清） |

## 2. FFmpeg（已销账，复核无回归）

`ffmpegAvailable=true`；视频封面 6864B JPEG 320×240；HLS 117B `#EXT-X-TARGETDURATION:6` + `seg_000.ts` 71816B `video/mp2t`，无 `EXT-X-BYTERANGE`。见 `ffmpeg-verify.json` / `ffmpeg-verify.txt`。

## 3. 证据文件

- `load-read-mixed-vu10-final-requests.csv`、`load-read-mixed-vu10-final-results.json`
- `load-read-mixed-vu25-final-requests.csv`、`load-read-mixed-vu25-final-results.json`
- `model-samples.json`（6 次逐条样本与回退原因）
- `cleanup-verify-pass1.json`（182 个 ID 首轮并发核对）、`cleanup-verify-final.json`（重试确认结果）
- `ffmpeg-verify.json`、`ffmpeg-verify.txt`
- `cleanup-plan.json`（本轮新增待清理 ID）

## 4. 仍需组长/主机维护者处理

1. **Caddy / Funnel 并发建连与回源超时**：25 VU 36.6% 网络错误、10 VU P95 4.3s；需调并发连接/回源连接池/超时，并提供云主机 CPU/内存、DB 活跃/等待连接、慢查询日志，以分离 Funnel 往返与服务端处理耗时。改完标志：25 VU 成功率 ≥99% 且 P95 < 1s。
2. **LLM 网关稳定性**：带素材建议 6 次仅 1 次 LLM 成功，长尾 13–34s 且出现「暂时不可用」「模型未产出可用建议」。需查网关读超时、后端健康与出网路径。改完标志：连续带图/带视频关键帧建议稳定 `engineMode=LLM`。
3. **剩余 2 个 PENDING**（225/226）：12-24 15:44 后由定时任务或管理员再清理一次即可。

## 5. 数据卫生

- 动态 106/107 已由作者删除；`stats` 终态：`pendingCount=18`、`activeCount=41`、`deletedCount=191`、`expiredPendingCount=0`、`ffmpegAvailable=true`。
- 本轮无后端运行代码改动，云端不需要因 M03 更新；未改动其他成员代码或配置。
