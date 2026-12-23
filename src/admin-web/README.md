# 管理员 Web 后台

后端与管理 Web 在同一台机器验收时，按[第四周同机验收](doc/第四周同机验收.md)启动。

M08（叶天豪）负责的 Vue 3 / TypeScript 管理后台已支持管理员登录、会话恢复、个人改密、总览、用户查询和禁用、动态组合筛选、媒体预览和删除、条目审核、统计概览、敏感词管理及热搜管理。

## 启动与检查

要求 Node.js 22.12+，使用该版本配套的 npm。依赖版本已固定在 `package.json` 和 `package-lock.json`；使用 nvm 时先在工程目录按 `.nvmrc` 切换版本，再安装和启动：

```sh
cd src/admin-web
nvm use
node -v && npm -v
npm ci && npm run dev:demo
```

若提示 `nvm: command not found`，先执行 `source "$HOME/.nvm/nvm.sh"`；若提示尚未安装对应版本，执行 `nvm install` 后再 `nvm use`。其他 Node 管理方式也需确认 `node -v` 满足 22.12+；本机验证环境为 Node.js 22.23.1、npm 10.9.8。`.nvmrc` 不会自行切换终端版本，每个新终端启动前都需确认。

若 `npm ci` 报 `Cannot read property '@element-plus/icons-vue' of undefined`，先检查 Node/npm 版本：2026-11-26 本机日志确认 Node.js 12.22.12、npm 6.14.16 在读取 v3 锁文件时失败，依赖未装好，随后启动才出现 `vite: command not found`。切换到上述版本后重新执行 `npm ci`；保留锁文件，也无需全局安装 Vite。使用 `&&` 可使安装失败时停止后续启动。

浏览器打开 `http://127.0.0.1:5173`。演示模式仅用于检查前端；所有数据均为虚构，顶部持续标明“样例演示”。管理员账号为 `demo_admin`，普通用户为 `demo_user`，密码均为 `demo1234`。在用户或动态管理页输入不存在的关键词查看空结果，输入 `请求失败` 查看失败状态。禁用、删除和词条编辑只更改内存样例，刷新浏览器后恢复。演示会话使用独立存储键，生产构建不装配演示请求。

```sh
npm run typecheck
npm run lint
npm run format:check
npm test
npm run build
npm run preview
```

`preview` 在 `http://127.0.0.1:4173` 查看构建产物，不提供 API 代理，也不作为最终部署服务。实际服务联调与最终部署见下文。

## 接入同一套服务端

复制 `.env.example` 为 `.env.local`，并执行 `npm run dev`。默认前端请求 `/api/v1`，Vite 将 `/api` 转发到 `http://127.0.0.1:8080`，不改变请求路径。小程序和管理员网站共用这一套 Spring Boot，数据库与实际权限校验由服务端负责。

```dotenv
VITE_ADMIN_API_BASE_URL=/api/v1
VITE_ADMIN_DEV_PORT=5173
ADMIN_API_PROXY_TARGET=http://127.0.0.1:8080
```

也可将 `VITE_ADMIN_API_BASE_URL` 配置为完整服务地址，此时需要服务端允许浏览器来源的 CORS；配置改变后重启 Vite。`ADMIN_API_PROXY_TARGET` 只在开发服务器使用，不注入页面。前端环境变量不能存放 JWT 签名密钥或数据库密码。

| 接口                              | 本前端采用的字段                                                                    | 状态                                                  |
| --------------------------------- | ----------------------------------------------------------------------------------- | ----------------------------------------------------- |
| `POST /api/v1/auth/login`         | 输入 `account`、`password`；输出 `accessToken`、ISO 时间 `expiresAt`、`user`        | 本地 M01 真实响应已联调，普通用户和测试管理员均为 200 |
| `GET /api/v1/users/me`            | `id`、`account`、`nickname`、`role`；可选 `status`、`createdAt`                     | 本地真实身份复核通过，M01 当前返回四个基本字段        |
| `GET /api/v1/admin/users`         | `keyword`、`page`、`pageSize`；每项含上述基本资料及必填 `status`、`createdAt`       | 2026-12-02 真实查询、搜索、分页通过                   |
| `GET /api/v1/admin/posts`         | `keyword`、`authorId`、`from`、`to`、`tag`、`page`、`pageSize`；返回 M02 `PostView` | 2026-12-02 真实查询、组合筛选、分页通过               |
| `DELETE /api/v1/admin/users/{id}` | 路径中的用户 ID，无请求体；成功为 `200 / OK / data:null`                            | 真实禁用及失效检查通过                                |
| `DELETE /api/v1/admin/posts/{id}` | 路径中的动态 ID，无请求体；成功为 `200 / OK / data:null`                            | 真实删除及分页回退通过                                |
| `GET /api/v1/media/{id}/content`  | 公开读取图片或视频二进制，视频支持 `Range`                                          | 真实图片、视频播放和跳转通过                          |
| `PUT /api/v1/users/me/password`   | `oldPassword`、`newPassword`；成功为 `200 / OK / data:null`                         | 真实改密、新密码登录、旧会话失效通过                  |

除媒体内容外，API 使用 `{ code, data, message }`；列表 `data` 为 `{ items, page, pageSize, total }`，页码从 1 开始、每页 10/20/50 条。网络响应在数据入口校验，字段不一致会显示错误，不会回退成成功或样例。日期按北京时间自然日发送，界面时间按 Asia/Shanghai 展示。

前端保存登录令牌，公开登录不附加旧令牌；刷新后先向 `/users/me` 复核管理员身份，再挂载管理页面。401 撤销当前会话并回登录；列表查询返回 403 时清除列表并提示无权限，写入被拒绝时保留后端原因。退出只清当前标签页会话，当前契约没有服务端退出端点。实际权限校验由后端完成。

管理操作确认后只提交一次，成功后保留已提交筛选重新查询。删空当前末页时回退到有效页；写入成功但刷新失败，或写入结果暂时无法确认时，使用「刷新列表」重新查询。2026-12-02 使用隔离 MySQL 验证这些行为，见 [第二周实测与截图](../../tests/evidence/M08/week2/README.md)。

动态列表的「查看」显示完整正文和标签，打开后浏览器才通过同源 `/api/v1/media/{id}/content` 读取媒体。即使 JSON API 使用完整服务地址，后台 Web 的同源 `/api` 仍需转发媒体。改密成功后返回登录页；改密收到 401 时提示重新登录并核对原密码。演示模式可查看样例正文，真实媒体和改密需连接后端。

## 总览、统计与敏感词

- 「总览」是登录后的默认页面。四项指标中，用户总数、动态总数和今日活跃用户取自 `GET /api/v1/admin/statistics`，启用敏感词数量由 `GET /api/v1/admin/sensitive-words` 逐页累计。趋势图复用统计接口，可切换近 7 天和近 30 天。「本次登录的管理操作」只记录当前浏览器标签页在本次登录中成功的禁用、删除和词条操作，保存在 sessionStorage，退出登录或会话失效后清空；服务端操作日志目前没有查询接口。
- 「用户管理」的全部、正常、已禁用页签在当前页内筛选，数量也按当前页统计；用户列表接口暂不支持按状态查询，也没有启用接口，因此已禁用用户只提供查看。
- 「动态管理」的内容列显示首个媒体的缩略图、内容类型（纯文字、图片、视频）、媒体数量和动态编号。图片和视频都请求 `GET /api/v1/media/{id}/cover`，由后端返回宽度不超过 480 像素的封面，浏览器缓存 5 分钟。缩略图只对与媒体 ID 一致的同源地址生成；加载失败和演示模式显示类型图标。
- 「动态管理」可按业务类型（普通、求助、缺人、失物招领）筛选。求助状态（未解决、已解决）只在类型为求助时可用，因为服务端只对求助动态使用该条件。列表和预览显示服务端业务状态，缺人动态显示开放与截止时间、总名额和剩余名额，失物显示公开时间和寻找状态。打开预约预览时按动态取得预约编号，读取报名人数、物品库存和条件版本。管理员列表沿用公开可见范围。
- 「校园榜单」查看菜品、老师当月红黑榜和本周热门动态，按服务端顺序显示。已通过条目的本月入榜资格和历月评分可从「条目审核 → 详情」查看。
- 「条目审核」用 `GET /api/v1/admin/campus-entities` 按类型和状态查看用户提交的菜品和老师条目，默认显示待审核。待审核条目可以“通过”或“拒绝”：通过只发送决定，拒绝必须填写 1–500 个字符的理由，两者都调用 `POST /api/v1/admin/campus-entities/{id}/review`。已审核的条目只能查看详情。条目图片使用项目媒体的内容地址，列表显示同一媒体的封面；演示模式没有真实媒体文件，显示本地生成的样例图。
- 「统计概览」调用 `GET /api/v1/admin/statistics`，使用 Apache ECharts 绘制新增用户、发布动态和每日活跃用户趋势，可展开查看每日数据。默认最近 30 天，日期按北京时间且含起止日，最多 366 天。四项总量独立于日期筛选；活跃记录启用前显示「未统计」，与启用后当日无人活跃的 0 区分。见 [M01 统计契约](../../specs/contracts/m01-social-statistics.md)。
- 「敏感词管理」的列表与表单并排：在右侧表单新增词条，点击行内「编辑」后在同一表单修改。启用、停用和删除仍在行内操作并需要确认。勾选词条后可批量启用或批量停用，后端没有批量接口，前端逐条调用单条状态接口，已是目标状态的词条不提交；中途失败时提示成功、失败和待核对的数量，已成功的词条不会回滚。保存前去除词条首尾空白并检查 1–100 个 Unicode 字符；重复词保留输入并提示。启用词条参与后端对新提交动态和评论的检查。完整请求参数见 [演示接口列表](doc/演示文档.md#接口列表)。
- 「热搜管理」左侧用 `GET /api/v1/search/hot` 显示用户端的热搜榜，右侧用 `GET /api/v1/admin/search/hot/blocked` 显示已屏蔽词条及原因。行内「屏蔽」必须填写原因，「恢复」使用后端规范化后的词条，两者都调用 `POST /api/v1/admin/search/hot/block` 并明确提交 `blocked`。屏蔽只影响热搜榜，用户仍可搜索该词。页面能否操作以管理员接口为准，普通用户和未登录会被服务端拒绝。接口说明见 [M03 搜索与热搜约定](../../specs/contracts/m03-search-hot.md)。

2026-12-09 的页面检查在演示模式下完成，结果、截图和接口缺口见 [第三周页面优化记录](../../tests/evidence/M08/week3/README.md)。

2026-12-02 的远端主分支 `1ec0a17` 已有 M01 统计接口。敏感词联调使用 M04 `feature/m04-week2`（`c4b7cc9`）；启动真实敏感词管理时，后端须包含 M04 的接口、迁移和业务检查。见 [联验结果与截图](../../tests/evidence/M08/week2/README.md#统计敏感词与-h5-联验2026-12-02)。

## 文件与代码规范

```text
src/
├── app/                 应用装配、路由与后台布局
├── modules/
│   ├── auth/logic/      会话、身份复核与密码校验
│   ├── auth/components/ 改密弹窗
│   ├── auth/pages/      登录表单
│   ├── overview/        总览指标、趋势范围与词条数量
│   ├── users/pages/     用户查询、详情与禁用
│   ├── posts/           动态查询、缩略图、预览与删除
│   ├── campus-entities/ 菜品与老师条目的审核
│   ├── statistics/      统计查询、趋势图和每日数据
│   ├── sensitive-words/ 敏感词表单、列表与批量启停
│   └── hot-searches/    热搜榜、已屏蔽词条与屏蔽恢复
├── common/data/         API、响应解析与共用模型
├── common/logic/        查询条件、分页、管理操作状态与本次登录的操作记录
├── common/components/   共用列表、确认弹窗与状态页
├── demo/                仅开发演示模式使用的虚构请求
└── styles/              全局布局与主题
tests/                   认证、请求、查询、页面集成和组件按需注册检查
```

参考 aireader 的代码规范：页面管理展示和交互；外部请求和数据解析集中在 data；认证和异步规则集中在 logic；目录与函数使用简单英文；具名函数和类具有中文“行为/实现”或“职责/概览”头部注释。沿用 TypeScript、Vue 工具约定，2 空格缩进，单引号，无分号，由 ESLint 和 Prettier 检查。共用查询入口负责取消旧请求、隔离旧会话和避免晚到响应覆盖新结果。

## 最终部署

共享云端把管理页面挂在 `/admin/`，H5 和管理端共用域名根路径下的 `/api/v1`。在 `src/admin-web/.env.production.local` 写入以下两行，执行 `npm ci` 和 `npm run build`：

```dotenv
VITE_ADMIN_BASE_PATH=/admin/
VITE_ADMIN_API_BASE_URL=/api/v1
```

把 `dist/` 的内容放入云端现有的管理端静态目录。Web 服务器应将 `/admin/posts` 等页面路径回退到 `/admin/index.html`。刷新该页面时，入口脚本应来自 `/admin/assets/`，登录后的动态查询应发往同源 `/api/v1/admin/posts`。本地开发及根路径部署沿用默认页面路径 `/`。

执行 `npm run build` 后将 `dist/` 放入 Nginx 静态目录。前端以 `/api/v1` 请求同域接口，由 Nginx 转发到同一套 Spring Boot。下面是部署在域名根路径的配置示例，路径由运行环境负责人替换：

```nginx
server {
    listen 80;
    server_name _;
    root /srv/moments/admin-web;
    index index.html;

    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

`proxy_pass` 没有附加尾部 `/`，保留 `/api/v1` 路径。history 路由通过 `index.html` 回退，支持刷新 `/users` 与 `/posts`。真机或公开演示的 HTTPS 由运行环境负责人配置。此配置仅为交接示例，本次未部署服务器。
