# 记忆明信片背景图库（深圳大学实景照片）

> 负责人：潘铭伟（M03）；登记时间：2026-12-18。用于记忆明信片 `backgroundUrl` 与 `backgroundAttribution`。
> 所有图片均为 Wikimedia Commons 上真实拍摄的深圳大学校园照片，**未使用 AI 生成图片**。
> 本地文件位于 `src/backend/modules/media/src/main/resources/postcard-backgrounds/`，随主后端构建打包到 classpath。

## 图片清单与许可

| 本地文件名 | 画面 | 作者 | 许可 | 来源页面 | 本地许可链接 |
| --- | --- | --- | --- | --- | --- |
| `szu-library.jpg` | 深圳大学粤海校区汇典楼图书馆 | 写意人生 | CC BY-SA 4.0 | https://commons.wikimedia.org/wiki/File:Shenzhen_University_Library_(Huidian_building).jpg | https://creativecommons.org/licenses/by-sa/4.0/ |
| `szu-wenshan-lake.jpg` | 深圳大学文山湖与湖边步道 | Jauhnn | Public domain（公有领域） | https://commons.wikimedia.org/wiki/File:Lake_Wenshan_of_Shenzhen_University.jpg | — |
| `szu-humanities.jpg` | 深圳大学粤海校区人文学院及校园草坪 | NAN LIU | CC BY-SA 2.0 | https://commons.wikimedia.org/wiki/File:Building_of_Humanities_Yuehai_Campus,_Shenzhen_University.jpg | https://creativecommons.org/licenses/by-sa/2.0/ |

## 服务端提供方式

- 路由：`GET /api/v1/media/postcard-background/cover?name={文件名}`（实现：`PostcardBackgroundController`）。
- 白名单文件名正则 `^[a-z0-9-]+\.(jpg|jpeg|png)$`，拒绝路径穿越；缺失文件返回 404。
- 命中主工程 M01 公开白名单 `GET /api/v1/media/*/cover`，图片标签无需登录即可加载；未修改 M01 安全配置。
- 响应 `Content-Type: image/jpeg`，`Cache-Control: public, max-age=30d`。
- 默认配置（`moments.postcard.background-images`）按周稳定挑选三张之一，每张均带作者/许可/来源说明；明信片响应同时返回 `backgroundAttribution`，前端展示时应保留该署名（CC BY-SA 图片的署名要求）。

## 验收边界

- 已完成：真实照片文件、服务端路由、默认配置、响应署名、自动测试（200 图片 / 400 非法文件名 / 404 缺失）。
- 未完成/待复验：小程序端背景铺满/遮罩/对比度/字号等视觉规范由 M05 按页面方案实现并在真机验收，本轮不记通过；共享环境部署后需确认外网/局域网客户端实际加载图片成功。
