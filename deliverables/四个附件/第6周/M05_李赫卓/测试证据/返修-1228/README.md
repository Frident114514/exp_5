# BB-M05-04 上传恢复后仍提示失败

2026-12-28 · 李赫卓（M05） · 多媒体朋友圈展示系统（拾光圈）

**交付源码 dcfaa4d 未通过。** 用户看到图片恢复后，页底仍要求“有媒体上传失败，请点击重试或删除后再发布”。再次点击发布才消失，容易让用户误删已上传的图片。原版截图只证明问题存在。按[第 6 周返修清单](../../../../../../specs/第6周最终分工.md)登记给 M01、M03，保留原版结论。

## 复现及对照

1. 用新账号发布单字和上限稿各一次。输入“雨后，湖边的树有了倒影。”，添加 lake.jpg。挂起 POST /api/v1/media，点“发布动态”（07）。中断上传后再点发布（08）。两次均被拦截，创建请求累计保持 2 次。
2. 恢复网络，点失败遮罩。等上传返回 200、遮罩消失，**再次点发布前**检查正文与页底（04）。两轮都保留原文，只有原版仍显示旧提示。
3. 点击一次发布，中断本人列表，重新加载后刷新并返回个人主页（09、10）。核对 POST /api/v1/posts 的 mediaIds 和两次 GET /api/v1/users/me/posts 返回的编号。两轮各创建三条动态，图文稿各一条。

| 观察点 | 交付源码，用户 2 | 加候选补丁的独立副本，用户 3 |
|---|---|---|
| 证据 | [动作与 HTTP](../web.json) · [重试后](../../图片素材/FD-M05-03-retry-H5.png) | [动作与 HTTP](候选/web.json) · [重试后](../../图片素材/FD-M05-03-candidate-H5.png) |
| oldHintCleared | false，旧提示仍可见 | true，页面没有可见字段错误 |
| 提交与刷新 | 媒体 1 → 动态 3，列表 3、2、1 | 媒体 2 → 动态 6，列表 6、5、4 |
| H5 十项 | 9 通过，04 未通过 | 10 通过，限本机候选副本 |

M01 复核发布页 retryMedia、submitHint。建议只在原提示对应上传阻断时随素材状态更新。M03 核对上传者、媒体编号和一次绑定。[候选差异](retry.patch)供审阅，未改动仓库 src。M05 在合入后复跑十项并交 M04 更新总稿。四项榜单错误另见 [M04 S02](../../../../第6周合稿/附件7_测试总稿/复测与图源/说明.md)，补模拟后的结果不计入本轮 [201/205](../vitest.txt)。

## 版本与复跑

交付源码以 M03 的 dcfaa4d 为准。为保留取证历史，原始 JSON 中 commit 是当时实际导出的 3294f83。执行 `git rev-parse dcfaa4d:src 3294f83:src 8944aa0:src`，三者均为 `ab16624ac673b4f43797e6f79209004fe99082aa`。历史微信构建 0ba83a5 与交付版的 src/miniapp 树均为 `cc88625de9d66403f5c5b1ef3dd8b2420ce6c69f`。

在干净副本根目录放置 [check.cjs](check.cjs) 和 retry.patch。脚本会注册账号、发帖和写入测试图片，仅用于本机隔离库。按[环境索引](../README.md)启动真实后端，监听 127.0.0.1:18165。安装 Node、pnpm、可由脚本加载的 Playwright 及 Edge。[本轮构建摘录](build.txt)含迁移和两次构建结果。

```powershell
$root = (Get-Location).Path
Set-Location src/miniapp
pnpm install --frozen-lockfile --ignore-scripts
pnpm exec vitest run --no-color
$env:VITE_MINIAPP_USE_MOCK='false'
$env:VITE_API_BASE_URL='/api/v1'
$env:UNI_OUTPUT_DIR="$root/h5"
pnpm exec uni build --base /ui-preview/
Set-Location $root
node check.cjs
git apply --check retry.patch
git apply retry.patch
Set-Location src/miniapp
$env:UNI_OUTPUT_DIR="$root/fixed"
pnpm exec uni build --base /ui-preview/
Set-Location $root
node check.cjs --candidate
```

原版允许记录旧提示后继续检查后续步骤，须读取 oldHintCleared 判定 04。候选轮额外断言无可见错误。输出为 capture 加用户编号，编号随库变化。归档脚本默认标注 dcfaa4d，其他版本运行前设置 SOURCE_COMMIT。白盒四项独立执行，见[逐例日志](../wb.txt)。

## 微信开发者工具共用截图

12 月 28 日，游客模式，使用上述同源码微信构建连接本机 18165。下列文件均在[微信补图](../../图片素材/微信补图/)中，按产品图号从左至右排列。只裁取模拟器显示区域。

| 图号 | 文件名（均以 -WX.png 结尾） | 操作和限制 |
|---|---|---|
| 6 | M02-filter、M02-empty、M02-mine | 首页筛选“待参与”，查看动态后为空。另从“我的”进入“我的动态”，看到一条视频帖。未操作删除。 |
| 7 | M03-01-upload、M03-02-thumb、M03-video-thumb | 登录回到发布页，首页可见图文和视频缩略图。上传入口未实际选文件。 |
| 8 | M03-video-start、M03-video-play、M03-03-hot | 本机接口上传无声 MP4 计时样片并创建动态。微信详情点播后进度读到 00:01。搜索页在首次检索前无热搜。 |
| 9 | M03-03-results、M03-suggest、M03-postcard | 搜索“倒影”命中两轮作者各一条。点“获取建议”显示服务未启用。样片发布前进入记忆明信片，显示空状态。 |

## 未执行项与补测归档

以下路径均为后续归档约定，相对 M05 个人目录，当前没有相应通过证据。

| 未执行项 | 补测人及核对点 | 归档位置 |
|---|---|---|
| 正式合入后回归 | M01、M03 确认版本，M05 重跑十项并核对多文件、删除及其他字段错误 | 测试证据/合入后回归/ |
| 微信端实际选文件及真机上传、重试、预览和视频 | M05、M03 记录机型、版本及媒体请求 | 测试证据/微信真机/ |
| 在线建议及跨周生成 | M03 核对服务启用、任务和结果，M05 补界面 | 测试证据/建议与明信片/ |
| 公网回归 | M01 确认部署版本，M05 复测并保存脱敏响应 | 测试证据/公网回归/ |
