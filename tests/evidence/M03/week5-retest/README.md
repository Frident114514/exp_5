# M03 云端整改后复测（2026-12-22 23:00–23:20）

对应首轮证据：`tests/evidence/M03/week5-real/README.md`（提交 `45730f9`）。
本轮只做 M03 媒体、模型建议与明信片边界复测；未改任何他人代码或云端配置。

## 1. 复测口径与脚本改动

| 项 | 实际值 |
| --- | --- |
| runId | `m03retest1222` |
| 入口 | `https://iz6zu9k0toofjez.tail68f89b.ts.net/`（Tailscale Funnel，响应头 `Via: 1.1 Caddy`），公网入口，不外推内网直连性能 |
| 代码基线 | GitHub `main` `45730f9` + 本轮两处测试脚本改动（仅新增可选参数，不改运行代码） |
| 合成素材 | 账号 `m03c1222u1`/`u2`（沿用首轮）；图片 `214`（34671B JPEG，深大图书馆 512）、视频 `215`（64029B / 6s / 320×240 MP4），公开动态 `94`/`95`，复测后已删除 |
| 网络出口 | Funnel 返回两个 IPv4 出口（`.217`、`.153`），实测 `.153` TLS 握手持续超时、`.217` 间歇超时；两脚本新增可选 `M03_RESOLVE_IP`，本轮固定 `.217` |
| 连接层重试 | 仅边界用例脚本新增 `M03_CONNECT_RETRIES`（默认 2），**只重试 `status=0` 的客户端连接层失败**，不重试已收到的业务响应；本轮 30 个用例 `attempts` 全为 1，无重试掩盖。负载脚本不加重试，真实记录错误率 |
| AI 调用配额 | 4 次串行样本 + 6 次并发上限检查 = **10 次**，严格不超过分工「最多 10 次」 |

脚本改动仅涉及 `tests/performance/m03-media-cloud-load.mjs`（`M03_RESOLVE_IP`、`M03_SUGGESTION_KINDS`）与 `tests/performance/m03-media-cloud-cases.mjs`（`M03_RESOLVE_IP`、`M03_CONNECT_RETRIES`、记录 `attempts`）。

## 2. 复测结论总览（与首轮对比）

| 复测项 | 首轮（16:14–16:45） | 本轮（23:00–23:20） | 判定 |
| --- | --- | --- | --- |
| FFmpeg | `ffmpegAvailable=false` | **`ffmpegAvailable=false`** | **仍未通过** |
| 云端 LLM（纯文字） | 0 次模型成功 | **模型成功**（`engineMode=LLM`，19.9s，3 标签 0 泄露） | **文字链路已修好** |
| 云端 LLM（图片/视频帧） | 0 次模型成功 | 想法+图片 `FALLBACK_KEYWORD`（10.9s）；只有媒体无正文 400 可操作文案（33.1s）；「想法+视频关键帧」虽 `LLM` 成功但无真实帧，等同纯文字 | **多模态看图仍未通过** |
| 读混合 10 VU | 529 样本全成功，0 个 5xx，RPS 8.82，P50 481ms / P95 4565ms | 318 样本，211 成功 + **105 个 502**，RPS 5.30，P50 805ms / P95 6551ms | **退化，不通过** |
| 25/50 VU 档 | 错误率 6.8%–14.7%，P95 7.5–10.3s | 未升档：10 VU 已触发共同规则停止条件 | 按规则保留未执行 |
| 边界用例 | 30/30（IPv4 修正后） | **30/30**（attempts 全为 1） | 通过 |
| 429 有界拒绝 | 6 并发 0 次 429 | 6 并发 **0 次 429**（1 次 LLM、5 次规则回退） | 仍未触发，不记通过 |

## 3. 逐项证据与归因

### 3.1 FFmpeg：仍未安装/未探测到（`ffmpeg-check.txt`）
`GET /api/v1/admin/media/stats` 仍返回 `ffmpegAvailable=false`；视频 `215` 封面 4883B `image/jpeg` 是标准封面卡片，HLS 210B 含 `#EXT-X-BYTERANGE`，均为无 FFmpeg 降级路径。真实视频抽帧、抽帧预算与视频关键帧发布建议**本轮仍未通过**。修复方式不变：云端安装 FFmpeg 后设 `MOMENTS_MEDIA_FFMPEG_PATH` 绝对路径并重启后端，复查 stats 为 `true`。

### 3.2 AI 联合建议（`model-samples.json`、`concurrency-results.json`）
严格配额内 4 个代表样本 + 6 并发上限检查，共 10 次 `post-suggestions`，用户可见文案 0 处泄露内部字样：

| 样本 | 结果 | 耗时 | 说明 |
| --- | --- | --- | --- |
| S01 文字 | `LLM` 模型成功 | 19927ms | 云端文字模型链路已通 |
| S02 想法+图片 | `FALLBACK_KEYWORD` | 10875ms | 带 `image_url` 请求未成功，按文字回退 |
| S03 只有媒体没有正文 | 400 可操作文案 | 33095ms | 「暂时无法根据素材生成建议，请补充文字想法或稍后重试」，未凭空生成 |
| S04 想法+视频关键帧 | `LLM` 模型成功 | 19598ms | 因 `ffmpegAvailable=false` **无真实关键帧**，实为纯文字成功，不能记为「视频理解通过」 |

6 个并发请求（带图片 `214`）全部 200：1 次 `LLM`、5 次 `FALLBACK_KEYWORD`，P50 12235ms / P95 35089ms，**0 次 429 `RATE_LIMITED`**。与首轮相比，文字模型可用了，但带图/可读媒体的多模态请求在本云端网关仍不可用，需主机维护者排查网关对 `image_url` data URL 的支持与出网超时。

### 3.3 读混合负载 10 VU（`load-read-mixed-vu10-retest-*`）：出现 502，不通过
318 个采样请求中 211 成功、105 个 `502`、2 个客户端网络错误、2 个超时；RPS 5.30、峰值在途 10、P50 805ms / P95 6551ms / P99 12983ms。按共同规则「错误率或 P95 超 SLA 且连续窗口确认」在 10 VU 档停止，未升 25/50 档。

- 105 个 502 **均匀分布在全部 13 个端点**（每端点 7–9 次），不是某一个媒体端点或应用逻辑故障；首轮 10 VU 为 0 个 5xx，本轮属于**部署后新出现的退化**。
- 串行单次探测同一端点 10 次：9 次 200（2.44–4.43s，响应头 `Via: 1.1 Caddy`）、1 次 TLS 握手超时；即并发上来后 Caddy/Funnel 回源层出现 502。
- 客户端无法采集后端 CPU/内存/DB 指标，**不能断言是 Java 应用或媒体模块故障**，但也不能宣称通过；需主机维护者检查 Caddy 回源连接数/超时、Funnel 隧道与后端健康状态。

### 3.4 边界与权限（`media-real-results.json`）
30/30 通过，含图片/视频读取、Range 与 HEAD、HLS、meta、批量摘要、PENDING 权限隔离、非允许类型与损坏视频 4xx 拒绝、发布建议四类返回、明信片空状态与幂等、关键词模式搜索与热搜、管理员统计。明信片「上周有公开动态 / 删除后可见性」两组场景仍需构造数据，未记为通过。

## 4. 仍需组长/主机维护者修改的事项（按优先级）

1. **排查 Caddy/Funnel 并发回源 502**：10 VU 下 105/318 个 502（22.3%），均匀分布在 13 个端点；串行 9/10 为 200。需查 Caddy 回源连接与超时、Funnel 隧道配置，并提供云主机 CPU/内存/DB 活跃与等待连接、慢查询日志。
2. **安装并配置 FFmpeg**：`ffmpegAvailable` 仍为 `false`，设置 `MOMENTS_MEDIA_FFMPEG_PATH` 并重启后端。
3. **排查云端网关对图像消息的支持**：纯文字 `LLM` 已成功，但带 `image_url` 的发布建议仍回退/超时；需核对网关多模态能力、出网与读超时。
4. **429 复核**：6 并发仍未触发，需在隔离实例用慢素材或更高并发复核（不占 AI 配额）。
5. **高档容量**：100/200/500 VU 与万人突发未执行，需隔离验收实例与额度。

## 5. 清理与残留

- 公开动态 `94`、`95` 已由作者删除（200）。
- `cleanup-plan.json` 列出首轮与本轮共 178 个合成媒体 ID（首轮 175 个 + 本轮 `214`/`215`/`216`）；当前 `expiredPendingCount=0`、`pendingCount=183`，因服务端 `pendingExpireHours=24` 尚未过期，需 24 小时后由定时任务或管理员执行 `/api/v1/admin/media/cleanup` 物理清理。未写「已清理」，未删他人内容。
- 复测后统计：`totalCount=217, activeCount=28, deletedCount=6, usableDiskBytes≈16.17GB, storageWritable=true, ffmpegAvailable=false`。

## 6. 复现命令（凭据经环境变量注入，示例省略具体值）

```
M03_RESOLVE_IP=103.84.155.217 M03_RUN_ID=m03retest1222 \
M03_OUT=tests/evidence/M03/week5-retest \
M03_TOKEN=<合成账号A> M03_OTHER_TOKEN=<合成账号B> M03_ADMIN_TOKEN=<管理员> \
M03_IMAGE_ID=214 M03_VIDEO_ID=215 \
M03_CONNECT_RETRIES=3 node tests/performance/m03-media-cloud-cases.mjs

M03_RESOLVE_IP=103.84.155.217 M03_RUN_ID=m03retest1222 \
M03_OUT=tests/evidence/M03/week5-retest M03_TAG=read-mixed-vu10-retest \
M03_SCENARIO=read-mixed M03_VU=10 M03_WARMUP_SEC=30 M03_DURATION_SEC=60 \
M03_TOKEN=<合成账号A> M03_IMAGE_ID=214 M03_VIDEO_ID=215 \
node tests/performance/m03-media-cloud-load.mjs
```
