# M05 实测索引与复验说明

2026-12-26，Windows 本机，基线 `0ba83a5293bd3a6625fca00f6a5af060f6f45205`。本目录只保存合成样本、测试代码和筛选后的输出。时间按本机 UTC+8 记录，[web.json](web.json) 的 time 为 UTC。

## 运行条件与原始记录

1. 从 main 导出独立源码副本。参考 [隔离验证脚本](../../../../../src/backend/scripts/verify_mysql.ps1) 建立空的临时 MySQL 8.4.0 库，使用随机凭据、单独媒体目录、Java 21 和本轮源码的 Spring Boot 进程。执行 V1～V19。应用仅监听本机 18165，未访问共享或正式库。首次原生程序启动失败，系统临时目录也拒绝写入，改用工作区临时目录后验证完成，已停止本轮数据库和服务。
2. [构建与启动摘录](build.txt)。首次 H5 构建缺少 mediabunny。独立副本按锁文件安装，改用可写临时目录后构建成功。H5 在 src/miniapp 执行 `pnpm run build:h5:cloud` 的等价 uni build 命令，同源入口为 `/ui-preview/`，本机 18166 转发 `/api/` 到 18165。微信端从同一提交的工作树执行 `uni build -p mp-weixin`，接口指向 127.0.0.1:18165/api/v1，使用游客项目。未更改 IDE 的安全设置。
3. **原套件** 在 src/miniapp 执行 `pnpm exec vitest run --no-color`。[首轮摘录](first.txt) 187 项通过、18 项失败。构建设置的 18165 端口与测试预期的 8080 不同。独立副本不继承临时地址，[复跑摘录](vitest.txt) 显示 201 项通过，余下 4 项均在 rankings.spec.ts，模拟的 uni-app 未提供 onShow，不能据此判定线上榜单失效。
4. **补充白盒** 在原套件结束后，将 [m05-week6.spec.ts](m05-week6.spec.ts) 放入独立副本 src/miniapp/tests，执行 `pnpm exec vitest run tests/m05-week6.spec.ts --reporter=verbose --no-color`。[逐例日志](wb.txt) 显示 4 项通过。使用 [原函数](../../../../../src/miniapp/src/utils/postRules.ts) 的真实返回值，没有采集覆盖率百分比。
5. **浏览器与 HTTP** Playwright 驱动 Edge 159.0.4402.78，390 × 844，像素比 2。本机注册合成作者“湖畔拾光”，用户 2。图片为 [lake.jpg](../../../../../src/miniapp/src/static/campus/lake.jpg)。浏览器路由仅挂起或中断指定请求，没有伪造成功响应。[web.json](web.json) 中 actions 记录页面动作与故障注入，http 记录收到的响应，request 为创建参数投影，hasKey 表示请求标识存在。complete 表示脚本执行到底，不代表断言涵盖所有验收条件。
6. **微信开发者工具** 2.02.2609250 Stable，基础库 3.18.1，iPhone 12/13 (Pro) 模拟器。游客模式下接入同一临时后端。首页点“发布”，空表单点“登录”，核对两个必填提示。用另一合成账号“荔园听雨”登录，回到发布页。提交空稿被拦截，点“返回我的动态”看到 0 条，点“返回个人主页”回到“我的”。回首页打开“湖畔拾光”所发湖畔图，点图见 1 / 1，退出后回到详情。此组为 UI 观察，未录制微信端网络日志。

## 取证顺序与断言

| 步骤 | 操作与预期 | 实际观测 |
|---|---|---|
| 01 | 无会话点发布，登录后应回原页 | 登录 200，发布页可编辑 |
| 05 → 06 | 三个空格、10001 个“春”均应拒绝 | 创建请求数均为 0，提示分别为空稿与超长 |
| 02 → 03 | 两侧各两个空格的“春”、10000 个“春”应允许发布 | 规范化长度为 1、10000，动态编号为 1、2 |
| 07 → 08 | 挂起 POST /media，点发布。中断后再点发布 | 两次创建请求累计数均为 2，未增加 |
| 04 | 解除拦截，点失败项重试。旧提示应消失，再提交 | 上传 200，媒体 1。旧提示仍在，未完全通过。再次提交创建动态 3，mediaIds 为 [1] |
| 09 → 10 | 中断本人列表请求，恢复后重新加载再刷新 | 两次成功读取均为 3、2、1，创建仍为三次。返回个人主页 |
| 11 | 微信开发者工具点开同一张图，轻点退出 | 单图可见，回到原详情页。与 H5 的十项分开统计 |

## 产品图号与源图

H5 为浏览器原视口 PNG，WX 为微信开发者工具模拟器窗口内的设备显示区域，保留原比例。相同页面可按图号引用。表中“补充”表示额外证据，未单独占用正文图号。

| 产品图号 | 功能与状态 | 来源及文件 |
|---|---|---|
| 补充 | FD-M05-01 回到发布页 | [FD-M05-01-back-H5.png](../图片素材/FD-M05-01-back-H5.png) |
| 1（右） | FD-M05-01 回到发布页 | [FD-M05-01-back-WX.png](../图片素材/FD-M05-01-back-WX.png) |
| 1（左） | FD-M05-01 首页 | [FD-M05-01-home-WX.png](../图片素材/FD-M05-01-home-WX.png) |
| 补充 | FD-M05-01 登录表单 | [FD-M05-01-login-H5.png](../图片素材/FD-M05-01-login-H5.png) |
| 补充 | FD-M05-01 登录表单 | [FD-M05-01-login-WX.png](../图片素材/FD-M05-01-login-WX.png) |
| 1（中） | FD-M05-01 账号与密码必填 | [FD-M05-01-required-WX.png](../图片素材/FD-M05-01-required-WX.png) |
| 补充 | FD-M05-02 全空白 | [FD-M05-02-05-H5.png](../图片素材/FD-M05-02-05-H5.png) |
| 2（中） | FD-M05-02 超长 | [FD-M05-02-06-H5.png](../图片素材/FD-M05-02-06-H5.png) |
| 2（左） | FD-M05-02 空稿提示 | [FD-M05-02-empty-WX.png](../图片素材/FD-M05-02-empty-WX.png) |
| 补充 | FD-M05-02 标签及发布按钮 | [FD-M05-02-form-WX.png](../图片素材/FD-M05-02-form-WX.png) |
| 补充 | FD-M05-02 单字成功 | [FD-M05-02-ok02-H5.png](../图片素材/FD-M05-02-ok02-H5.png) |
| 2（右） | FD-M05-02 上限成功 | [FD-M05-02-ok03-H5.png](../图片素材/FD-M05-02-ok03-H5.png) |
| 3（中） | FD-M05-03 请求失败 | [FD-M05-03-error-H5.png](../图片素材/FD-M05-03-error-H5.png) |
| 3（右） | FD-M05-03 重试成功后保留旧提示 | [FD-M05-03-retry-H5.png](../图片素材/FD-M05-03-retry-H5.png) |
| 3（左） | FD-M05-03 等待上传 | [FD-M05-03-wait-H5.png](../图片素材/FD-M05-03-wait-H5.png) |
| 4（左） | FD-M05-04 图片帖创建成功 | [FD-M05-04-created-H5.png](../图片素材/FD-M05-04-created-H5.png) |
| 5（中） | FD-M05-04 公开详情 | [FD-M05-04-detail-WX.png](../图片素材/FD-M05-04-detail-WX.png) |
| 4（中） | FD-M05-04 请求失败 | [FD-M05-04-error-H5.png](../图片素材/FD-M05-04-error-H5.png) |
| 4（右） | FD-M05-04 恢复本人列表 | [FD-M05-04-list-H5.png](../图片素材/FD-M05-04-list-H5.png) |
| 5（左） | FD-M05-04 本人空列表 | [FD-M05-04-mine-WX.png](../图片素材/FD-M05-04-mine-WX.png) |
| 5（右） | FD-M05-04 单图预览 | [FD-M05-04-preview-WX.png](../图片素材/FD-M05-04-preview-WX.png) |
| 补充 | FD-M05-04 返回个人主页 | [FD-M05-04-profile-H5.png](../图片素材/FD-M05-04-profile-H5.png) |
| 补充 | FD-M05-04 返回个人主页 | [FD-M05-04-profile-WX.png](../图片素材/FD-M05-04-profile-WX.png) |
| 补充 | FD-M05-04 刷新回读 | [FD-M05-04-reload-H5.png](../图片素材/FD-M05-04-reload-H5.png) |
| 补充 | FD-M05-04 退出预览 | [FD-M05-04-return-WX.png](../图片素材/FD-M05-04-return-WX.png) |

## 源码与交接

[登录表单](../../../../../src/miniapp/src/pages/login/index.vue) · [导航](../../../../../src/miniapp/src/utils/navigate.ts) · [发布](../../../../../src/miniapp/src/pages/publish/index.vue) · [上传](../../../../../src/miniapp/src/api/media.ts) · [本人列表](../../../../../src/miniapp/src/pages/my-posts/index.vue) · [图片预览](../../../../../src/miniapp/src/components/MediaPlaceholder.vue) · [后端创建](../../../../../src/backend/modules/posts/src/main/java/edu/szu/moments/posts/PostService.java) · [发布请求去重](../../../../../src/backend/src/main/java/edu/szu/moments/posts/DatabasePostPublishRequests.java) · [数据库迁移](../../../../../src/backend/src/main/resources/db/migration/)

重试问题定位到 retryMedia 与 submitHint。复测时须在再次点击发布前检查页底状态。重试成功后只有与上传相关的旧提示应清除，其他字段提示仍须保留。榜单测试的替身与页面生命周期应由当前前端维护者一起核对。两项均无修复后记录。
