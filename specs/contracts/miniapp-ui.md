# 小程序界面规范 v1（第 2 周定稿）

状态：2026-12-02 定稿，M05 维护。2026-12-20 统一为雾灰绿底、白色卡片和深青操作色，珊瑚色仅作小面积强调，并统一二级页标题、卡片层级与交互反馈。适用对象：M05（账号/好友）、M06（发布/编辑/我的动态）、M07（广场/详情/互动）。
配套实现：`src/miniapp/src/uni.scss`（令牌）、`src/styles/base.scss`（全局工具类）、`src/components/`（公共组件）。

**使用规则**

1. 颜色、字号、间距、圆角一律用下面列出的变量或类，**不要写死色值和 rpx**；`uni.scss` 由 uni-app 自动注入每个页面的 `<style lang="scss">`，直接引用即可。
2. 新增页面先登记 `src/config/routes.ts` 与 `src/pages.json`（`tests/routes.spec.ts` 会校验一致性）。
3. 页面里不要直接 `uni.request`；走 `src/api/http.ts` 及其业务模块，自动带令牌、统一 401 与错误提示。
4. 改公共层（令牌、组件、请求层、路由表）前先与 M05 对齐，再同步本文件。

## 1. 颜色

| 用途 | 变量 | 值 |
| --- | --- | --- |
| 品牌主色 | `$brand-primary` | `#116E69` |
| 主色按下态/深色 | `$brand-primary-dark` | `#115450` |
| 主色浅底（选中、标签） | `$brand-primary-light` | `#E5F3F1` |
| 主要操作渐变 | `--brand-gradient` | `linear-gradient(135deg, #147B75 0%, #115450 100%)` |
| 成功 | `$color-success` / `$color-success-light` | `#147B75` / `#E5F6EF` |
| 警示（"需登录"角标） | `$color-warning` / `$color-warning-light` | `#E08A00` / `#FDF4E3` |
| 危险（删除、错误） | `$color-danger` / `$color-danger-light` | `#B83D42` / `#F4F7F7` |
| 主文字 | `$text-primary` | `#15373A` |
| 次文字（说明、账号） | `$text-secondary` | `#536E70` |
| 辅助文字（时间、计数） | `$text-tertiary` | `#789091` |
| 占位文字 | `$text-placeholder` | `#A5B7B7` |
| 页面底色 | `$bg-page` | `#F4F7F7` |
| 卡片/输入框底 | `$bg-card` / `$bg-muted` | `#FFFFFF` / `#EEF5F4` |
| 描边/分隔线 | `$border-color` / `$divider-color` | `#E8EFEE` / `#E8EFEE` |

## 2. 字体

- 字体栈：`$font-family-base`（PingFang SC / Microsoft YaHei 等系统字体），不引入自定义字体。
- 字号只有五档：`$font-size-caption` 22rpx、`$font-size-body` 28rpx、`$font-size-subtitle` 32rpx、`$font-size-title` 36rpx、`$font-size-headline` 44rpx。
- 行高 `$line-height-base`（1.6）；标题字重 `$font-weight-bold`，强调用 `$font-weight-medium`。
- 正文一律 `$font-size-body`；列表主标题用 32rpx 中粗，次要信息用 22rpx 辅助色。

## 3. 间距、圆角与控件

- 间距阶梯（rpx）：`$space-xs` 8、`$space-sm` 16、`$space-md` 24、`$space-lg` 32、`$space-xl` 48。卡片内边距用 32rpx，卡片间距 24rpx。
- 圆角：`$radius-sm` 8、`$radius-md` 16（输入框/按钮）、`$radius-lg` 24（卡片）、`$radius-pill` 999（角标、胶囊）。
- 控件高度：`$control-height` 88rpx，大按钮 `$control-height-lg` 96rpx；输入框与按钮同高。
- 阴影：卡片 `$shadow-card`，浮层 `$shadow-float`；不要自定义阴影。
- 页面骨架：根节点 `class="page"`（32rpx 内边距 + 雾灰绿纯色背景）；分块用 `.section`（白底、细描边与柔和阴影卡片），二级页标题优先使用 `AppHeader`。工具类见 `styles/base.scss`：`.section__title`、`.section__desc`、`.text-caption`、`.divider`、`.row`、`.stack`、`.safe-bottom`。

> 小程序里 `<text>` 默认行内，标题和说明必须显式成块（`.section__title` / `.section__desc` 已设 `display:block`）。公共样式缺失时页面会出现"标题和说明挤在一行"，改样式后要在模拟器里看一次。

## 4. 导航规范

- 导航栏：白底、黑字，标题与 `pages.json` 的 `navigationBarTitleText` 一致；标题用 4–6 个汉字的名词短语（如"动态广场""好友申请"）。
- 入口：`pages/home/index` 是统一入口（登录状态 + 广场/发布/我的动态/好友/个人资料）；账号与好友入口同时出现在个人资料页。
- 二级页面用系统返回箭头，不自定义返回按钮；页内跳转统一用 `utils/navigate.ts` 的 `openRoute`，不要手写路径字符串。
- 页面栈：登录成功后用 `reLaunch` 回原页面；需要登录的操作先 `requireLogin(目标路径)`。
- 列表页支持下拉刷新时在 `pages.json` 打开 `enablePullDownRefresh`，并在页面里用 `onReachBottom` 做分页加载。

## 5. 公共组件

| 组件 | 归属 | 用法要点 |
| --- | --- | --- |
| `AppButton` | M05 | 四种类型 `primary/secondary/ghost/danger`；提交类按钮必须绑 `loading`（内置 400ms 防重复提交）；危险操作配 `confirmAction` |
| `FormField` | M05 | 标签 + 必填星号 + 错误文案；`type="password"` 自带显隐；校验时机为失焦与提交，输入时清错 |
| `StateView` | M05 | `status` 四态 `loading/empty/error/ready`；`error` 必须提供重试；`ready` 渲染默认插槽 |
| `FeedPostCard` | M07 | 广场/详情卡片，`select` 事件带动态 ID |
| `PostCard` | M06 | 作者卡片，`edit`/`delete` 事件，用于我的动态 |
| `MediaPlaceholder` / `RatingSummary` / `TagRow` | M07 | 媒体占位（第一周不做真实媒体）、评分摘要（无评分显示"暂无评分"）、标签行 |
| `StatePanel` | M06/M07 | 列表加载/空/失败面板（与 `StateView` 二选一，同一页面不要混用） |

组件内样式用 `uni.scss` 变量；页面私有样式写在 `<style lang="scss" scoped>`，不要改组件内部样式。

## 6. 页面状态与交互

| 场景 | 要求 |
| --- | --- |
| 首次加载 | `StateView status="loading"` 或骨架，不能白屏 |
| 空结果 | `empty` + 说明"为什么没有、怎么产生"（如"还没有好友，先去搜索用户"） |
| 加载失败 | `error` + 服务端 `message` + 重试按钮；禁止只弹 toast 后停留空白 |
| 分页 | 切筛选重置到第 1 页并丢弃旧请求结果；底部"加载更多"按钮在加载中禁用 |
| 提交 | 按钮 `loading`；成功后 toast + 刷新对应列表；失败保留输入 |
| 破坏性操作 | `confirmAction` 二次确认（解除好友、删除动态） |
| 时间 | 统一用 `utils/format.ts` 的 `formatDateTime`（北京时间），不要直接截字符串 |
| 评分 | 无评分显示"暂无评分"，不显示伪造的 0 分 |
| 敏感信息 | 页面不展示密码、令牌、tokenVersion 等字段 |

## 7. 登录与权限

- 公开页面（广场、详情、评论列表）**不调用** `requireLogin`，未登录可浏览。
- 需要登录的页面/操作（发布、编辑、我的动态、个人资料、改密、好友全部功能）入口处调用 `requireLogin(目标路径)`；未登录跳登录页并带 `redirect`，登录后 `reLaunch` 回原页。
- 令牌过期（401）：请求层统一清理登录态并回登录页；页面不要各自处理 401。
- 管理员（ADMIN）调用好友接口返回 403，页面按错误提示展示，不隐藏为"成功"。
- 登录态只有一份：`stores/auth.ts` 是唯一写入方（键 `moments.auth.v1`），并同步兼容键 `moments.auth.session` 供作者页读取；不要另建令牌存储。

## 8. 文案与错误提示

- 错误提示直接用服务端 `message`；网络异常统一"网络连接失败，请检查网络后重试"。
- 文案用中文全角标点；按钮文案 2–4 字（"搜索""加好友""接受""拒绝""解除"）。
- 成功提示：`toastSuccess`；失败：`toastError`；表单内错误用 `FormField` 的 `error`，不要同时弹 toast 和红字。
- 不使用"操作成功"这类无信息量文案，写清对象（"已解除好友""好友申请已发送"）。

## 9. 本规范对应的实现与检查

- 令牌：`src/miniapp/src/uni.scss`；全局样式：`src/styles/base.scss`；组件：`src/components/`。
- 路由：`src/config/routes.ts` + `src/pages.json`（13 个页面，`tests/routes.spec.ts` 校验）。
- 请求层：`src/api/http.ts`（唯一出口）、`api/transport.ts`（两套历史封装适配）、`api/auth.ts`、`api/friends.ts`。
- 登录态：`src/stores/auth.ts`（唯一写入方）+ `api/session.ts`（兼容读取）。
- 自检：`pnpm type-check`、`pnpm test`、`pnpm build:mp-weixin` 必须全绿；改样式或路由后要在微信开发者工具里打开受影响页面复验。


### 广场卡片最终布局（2026-12-16补充）

![用户提供的卡片样式参考](../reference/feed-card-reference.png)

参考图只用于圆角、留白及图文分区，实际按左图右文实现。

M05统一实现，M02/M04提供作者、媒体和互动摘要；只调整文档，本轮M01不代改页面。

- 卡片固定为左媒体、右白底信息区；参考图借鉴圆角、留白和层次，图片在右的方向不照搬。
- 左侧有图片时取发布动态的第一张图/缩略图，多图标注总张数；视频用该视频封面和播放标记，点击进入详情播放；纯文字用统一风格的默认背景图。保持比例裁切，不拉伸；加载失败有占位，同帖背景稳定。
- 右侧顶部为作者头像、昵称和发布时间，头像/昵称可进入作者主页；其下为正文摘要，再下方为标签及适用业务状态。背景白色，文字保持清楚。
- 信息区底部提供点赞、评分、评论三个可点击入口，同时显示点赞数、评论数、平均评分及评分人数；未评分显示“暂无评分”。点赞支持取消；评分打开1–5分整数滑动条，评论在当前页面弹出输入框并聚焦。入口点击不触发整卡跳转，未登录提示登录，权限限制明确提示。
- 列表长文截断，详情完整；多图不在列表无限展开；卡片不展示HTTP路径、内部ID、pageSize、成员编号或Mock说明。
- 手机上仍保留左图右文的基本结构，文字区可随内容增高；桌面可排列多列卡片，但卡片内部不改方向。作者、日期和三个互动入口不能被裁切或遮挡。
- 使用纯文字、1图、9图、横竖图、视频、媒体失败、长文及零/非零互动数据验证。M05记录页面实测，M02/M04核对对应接口数据，不将文档写明视为页面已通过。


### 动态列表与详情的互动交互（2026-12-16确认）

- 广场卡片显示点赞数、评论数、平均评分及评分人数；无人评分显示“暂无评分”，不显示误导性的0分。平均分显示一位小数，使用后端摘要，不由前端根据个人评分推算。
- 点击图片或正文进入详情，展示完整媒体、正文及该动态全部有效评论。评论按createdAt DESC、id DESC排序，通过分页/继续加载查看全部，不只停在第一页，也不一次拉取无限评论。
- 点赞按钮在当前卡片直接点赞/取消点赞，成功后更新数量和选中状态；点击互动按钮不得同时触发整卡跳转。
- 点击评论在当前页面底部弹出文本框并自动聚焦，手机调起键盘，桌面聚焦输入；提供发送与取消，避开键盘及底部导航。空白或超限内容不得提交，沿用1—500字符约定。
- 评论发送成功后清空并收起输入框，更新评论数；详情评论列表将新增评论置顶，处理与后续分页的去重。失败时保留草稿并显示原因，等待用户主动重试。
- 点击评分弹出评分面板，用最小1、最大5、步长1的滑动条选择整数，实时显示所选分值。已有评分预选原值；首次无评分可默认3分，但只有按“确认评分”才提交，取消不写入。
- 拖动滑块不发送请求；确认后提交一次，等待期间阻止重复点击。成功后刷新本人评分、平均分和评分人数；修改已有评分不重复增加人数。失败保留选择并提示。
- 未登录的互动先引导登录并保留目标动态位置；作者自身评分/评论权限沿用后端约定，受限时明确说明，不静默无响应。
- M05实现所有页面交互；M04提供评论倒序分页、评分修改及权威摘要；M02将列表/详情摘要统一批量返回，避免逐卡请求。
- 验收覆盖：超过1页评论、相同时间排序、发布后置顶去重、零评分/已有评分/改分、滑块拖动不发请求、取消不提交、重复点击、失败保留草稿、未登录回跳、本人操作受限及手机键盘遮挡。
