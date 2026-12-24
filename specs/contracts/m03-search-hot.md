# M03 第三周接口契约与热搜确认方案

> 2026-12-24 更新：动态关联建议只返回老师，仅请求 DISH 时返回空建议。普通搜索仍能检索已通过审核的菜品。

> 基础路径 `/api/v1`；沿用现有 JWT 与统一响应包装 `{code, data, message}`。  
> 协作方：**M01（侯坚楷，迁移号与热搜规则确认）**、**M02（锡汉唐，检索与实体目录对接）**、**M04（梁国浩，敏感词接入）**、**M05（全部小程序前端）**、**M08（管理后台）**。

> **2026-12-16 已确认（优先于下文）**：热搜按北京时间自然周（周一 00:00 至下周一 00:00）统计，不再用“滚动最近 7 天”；同一账号对同一个规范化搜索词每自然周最多贡献 1 次热度（匿名不计），不再按自然日去重；手机号、邮箱等明显隐私内容、敏感词、纯符号与明显无意义词不进入公开热搜；管理员屏蔽后立即从公开热搜隐藏；过滤热搜不等同于禁止用户进行相关搜索；少于 10 条显示实际条数，无记录显示空态，不编造。热搜持久化须落在共享环境重启后仍保留的位置，避免多份不一致的本地统计文件。

---

> **2026-12-17 追加（本轮整改，优先于下文示例）**：
>
> - `POST /api/v1/search/natural` 与 `GET /api/v1/search/natural` 新增可选 `mode`：`AUTO`（默认，模型理解 + 有界回退）或 `KEYWORD`（保证零模型调用，只做真实关键词检索，返回 `engineMode: "KEYWORD"`、`status: "OK"`/`"EMPTY"`）。GET 用法：`?q=晚霞&mode=KEYWORD`。
> - 时间预算：模型总等待 `moments.search.llm-timeout-ms` 默认 **15000ms**（可用 `MOMENTS_LLM_TIMEOUT_MS` 覆盖）；服务端整次响应目标上限 **20000ms**；搜索专用 HTTP 客户端与代理读取超时至少 **25000ms**（M05 侧配合）。超时/不可用后服务端只走一次真实关键词检索，不重复调用模型；`GET /search/natural` 也走同一入口，不再被误当成“纯关键词回退”。
> - 服务端记录 `mode / llmMs / totalMs / status / hits` 日志用于诊断；日志不记录密钥或原始模型输出。
> - `parsedIntent.intentSummary` 是用户可见的**结果性短介绍，最多 80 字**：只说与什么内容相关，禁止出现模型、检索过程、匹配分数、engineMode、fallbackReason、提示词、原始模型回答或接口名。前端不得展示 `engineMode` / `fallbackReason`，加载提示统一为“正在查找…”，无结果统一为“暂时没找到相关动态，换个关键词试试”，失败统一为“暂时无法搜索，请稍后再试”。
> - 相关度排序：精确短语/对象名命中 > 标题或标签命中 > 正文相关命中；同相关度按发布时间倒序、再按 ID 倒序。整句无命中时只允许用原查询中的最长词重试一次，日期/标签/类型硬条件不变，对外仍展示原关键词，扩展词不覆盖用户原词。

---

## 一、交侯坚楷（M01）确认的三项热搜规则

### 1. 热搜统计时间窗
- 采用 **北京时间（`Asia/Shanghai`）自然周**（每周一 `00:00` 至下周一 `00:00`），统计当前自然周内各热搜词的去重热度，取 **Top 10**（少于 10 条返回实际条数，无记录返回空列表，不编造）。
- 排序规则：`heatCount` 降序 → 最近一次搜索时间 `lastSearchedAt` 降序 → `normalizedTerm` UTF-8 字典序升序。
- 与 M04「十大热帖」严格分离：十大热搜统计的是 **用户真实搜索词条热度**；十大热帖是动态点赞/评论/评分维度榜单。

### 2. 同一用户重复搜索的去重方式（防刷榜）
- **去重口径**：同一登录 `ACTIVE USER` 在同一北京时间自然周内对同一个规范化搜索词搜索多次，**该自然周内只计 1 次热度**（底层按 `user_id + normalized_term` 在当前自然周 `[周一 00:00, 下周一 00:00)` 内去重）。
- **匿名口径**：未登录游客可执行搜索，但**不计入热搜统计**，防止脚本无账号刷榜。
- **单周/单日防刷**：同一账号在同一自然周内对同一词仅贡献 1 次热度；同时保留单日上限防批量刷冷门词。

### 3. 公开热搜词的处理规则（防脏词、隐私泄露、无意义词与长句污染）
- **词条归一化**：去除首尾空格 → 连续空白合并为单空格 → 全角字符转半角 → 英文字母转小写；拒绝纯符号或纯数字词条。
- **隐私与无意义词过滤**：包含手机号、邮箱等明显隐私特征、纯符号、连续重复字符或明显无意义占位词（如 `test`、`123`、`aaa`、`null` 等）**不进入公开热搜**（仅过滤公开榜单，**不阻止**用户正常执行站内搜索）。
- **长度与长句过滤**：公开热搜词限定 **2–20 个 Unicode 字符**。用户输入的自然语言长问句（例如 `"帮我找一下最近7天南区操场晚霞的视频"`）**禁止整句上榜**，只提取语义/规则解析后的核心短关键词 `hotTerm`（如 `"晚霞"`、`"操场晚霞"`）入榜，避免把私人提问直接暴露在公开榜单上。
- **零命中不上榜**：仅当该次自然语言或普通检索**至少命中 1 条公开可见结果（`total > 0`）**时才计入热搜。
- **敏感词与管理员屏蔽**：已通过 `SearchSensitiveWordPort` 对接 M04 `SensitiveWordService`（热搜词写入前与对外返回前均调用敏感词过滤）；同时提供管理员屏蔽/恢复接口，被屏蔽词立即从公开 Top 10 隐藏。

### 4. 候选迁移说明
- 已在模块内提供候选 SQL：[`search_hot.sql`](../../src/backend/modules/media/src/main/resources/db/migration-candidates/m03/search_hot.sql)（含 `search_hot_records` 与 `search_hot_blocked_terms`）。
- 遵循小组 Flyway 纪律：**未擅自写入主工程 `db/migration/`**，待 M01 确认登记 `V8__search_hot.sql` 后迁入；迁移尚未登记前，服务自动降级使用 `${MOMENTS_MEDIA_DIR}/.search/` 原子本地文件持久化热搜，确保主工程直接可启动、可测试。

---

## 二、与 M02 的检索、实体类型及返回结构约定

1. **支持的业务类型（`targetType`）**：`POST`（动态）、`DISH`（食堂菜品）、`TEACHER`（老师）。
2. **检索逻辑复用原则**：
   - `POST` 类型检索**100% 复用 M02 公共查询 `PostService.publicList(PostFilter)`**，不另建 SQL 过滤规则，天然继承 `ACTIVE` 状态、未删除动态与未禁用作者校验，不泄露未公开或已删内容。
   - 查询理解仅产出结构化参数：`keyword`、`tag`、`dateFrom`、`dateTo`（`YYYY-MM-DD`）、`contentType`（`ALL | TEXT | IMAGE | VIDEO`）、`targetTypes`。**严禁模型直接生成或执行任何 SQL**。
   - `DISH` / `TEACHER` 通过只读端口 `CampusEntityCatalogPort` 对接 M02/M04 共同约定的菜品/老师目录；M02 尚未合入对应表前，缺省返回空目录，不影响 `POST` 检索。
3. **点击跳转约定**：每条结果均携带 `targetType`、`targetId` 与推荐跳转路径 `openPath`（如 `/pages/post/detail?id=12`），供 M05 搜索页直接点击跳转。

---

## 三、接口契约清单

### 3.1 站内自然语言搜索
- 方法与路径：`POST /api/v1/search/natural` 与 `GET /api/v1/search/natural?q=...`
- 权限：公开 / 登录用户可选携带 JWT（`ADMIN` 可搜索但不计入热搜，无权越界查看已删动态）
- 请求示例（`POST`）：
```json
{
  "query": "帮我找一下最近7天操场晚霞的短视频",
  "targetTypes": ["POST", "DISH", "TEACHER"],
  "contentType": "ALL",
  "page": 1,
  "pageSize": 10
}
```
- 成功响应（`data`）：
```json
{
  "query": "帮我找一下最近7天操场晚霞的短视频",
  "status": "OK",
  "engineMode": "LLM",
  "fallbackReason": null,
  "displayText": "为你找到与晚霞相关的动态。",
  "parsedIntent": {
    "keyword": "晚霞",
    "tag": null,
    "dateFrom": "2026-12-03",
    "dateTo": "2026-12-09",
    "contentType": "VIDEO",
    "targetTypes": ["POST"],
    "hotTerm": "晚霞",
    "intentSummary": "为你找到与晚霞相关的动态。"
  },
  "items": [
    {
      "targetType": "POST",
      "targetId": 108,
      "title": "操场看晚霞十分钟实拍",
      "excerpt": "傍晚六点半南区操场整片天空都变成橘粉色……",
      "coverUrl": "/api/v1/media/55/cover",
      "durationSeconds": 12.5,
      "tags": ["校园", "摄影"],
      "matchReason": "正文包含“晚霞”，且含 1 段视频（12.5 秒）",
      "openPath": "/pages/post/detail?id=108",
      "author": { "id": 1, "nickname": "测试用户甲" },
      "createdAt": "2026-12-08T10:30:00Z"
    }
  ],
  "page": 1,
  "pageSize": 10,
  "total": 1,
  "empty": false,
  "emptyMessage": null
}
```
- **用户介绍 `displayText`（第5周）**：面向用户的介绍统一为 `displayText`，最多 **40 字符**，三类固定文案——有结果“为你找到与X相关的动态。”、无结果“暂时没找到相关内容，换个关键词试试。”、介绍生成失败仍按有结果短句展示且真实结果照常返回。前端**只展示 `displayText` 与真实结果卡片**，不展示 `engineMode`/`fallbackReason`/提示词/分析过程/内部相关度/接口参数；`engineMode`/`fallbackReason`/`status`/`parsedIntent` 为内部或兼容字段（`intentSummary` 同步为同一条 40 字短句）。介绍格式、长度与字段由服务端校验，不依赖提示词约束。
- **模型失败/超时/额度耗尽回退与排序**：默认按**相关度降序 → 发布时间倒序 → 稳定 ID 倒序**返回结果。`status` 明确区分 `OK` / `EMPTY` / `TIMEOUT_FALLBACK` / `DEGRADED_FALLBACK`；绝不向客户端返回内部提示词、原始模型响应或异常堆栈。若无匹配结果，`items` 为空、`empty: true`、`emptyMessage` 给出明确引导提示。

### 3.2 十大热搜榜单
- 方法与路径：`GET /api/v1/search/hot`
- 权限：公开
- 成功响应（`data`）：
```json
{
  "windowDays": 7,
  "windowStartDate": "2026-12-03",
  "windowEndDate": "2026-12-09",
  "generatedAt": "2026-12-09T05:30:00Z",
  "items": [
    { "rank": 1, "term": "晚霞", "heatCount": 18, "lastSearchedAt": "2026-12-09T05:21:00Z" }
  ]
}
```

### 3.3 管理员热搜词屏蔽、恢复与已屏蔽列表查询
- **屏蔽/恢复**：`POST /api/v1/admin/search/hot/block`
  - 权限：`ADMIN`（匿名 `401`，普通用户 `403`）
  - 请求示例：`{ "term": "不当热词", "blocked": true, "reason": "广告引流" }`
  - 成功响应（`data`）：`{ "normalizedTerm": "不当热词", "blocked": true, "reason": "广告引流" }`
- **已屏蔽词列表查询**：`GET /api/v1/admin/search/hot/blocked`
  - 权限：`ADMIN`（匿名 `401`，普通用户 `403`）
  - 说明：按屏蔽时间倒序返回全部已屏蔽词条及屏蔽原因，供 M08 管理后台展示与一键恢复。
  - 成功响应（`data`）：
```json
{
  "items": [
    {
      "term": "不当热词",
      "normalizedTerm": "不当热词",
      "reason": "广告引流",
      "blockedBy": 9,
      "createdAt": "2026-12-10T03:20:00Z"
    }
  ]
}
```

### 3.4 菜品/老师关联建议（只读不自动写入）
- 方法与路径：`POST /api/v1/search/entity-suggestions`
- 权限：登录 `USER`（匿名 `401`，管理员 `403`）
- 规则：**仅返回候选与理由，绝不修改数据库帖子或关联关系**；必须由用户确认后自行通过发帖/编辑接口提交。
- 请求示例：`{ "text": "今天在南区二楼吃黄焖鸡米饭太香了，顺便上了张老师的微积分课", "targetTypes": ["DISH", "TEACHER"], "maxSuggestions": 5 }`
- 成功响应（`data`）：
```json
{
  "engineMode": "LLM",
  "fallbackReason": null,
  "autoSaved": false,
  "suggestions": [
    {
      "targetType": "DISH",
      "entityId": 201,
      "name": "黄焖鸡米饭",
      "subTitle": "南区食堂二楼",
      "reason": "动态正文直接提及菜品“黄焖鸡米饭”及所在位置“南区二楼”",
      "confidence": 0.92
    }
  ]
}
```

### 3.4.1 动态文案润色与标签建议（只读不自动采用）
- 方法与路径：`POST /api/v1/search/post-suggestions`
- 权限：登录 `USER`（匿名 `401`，管理员 `403`）
- 规则：**仅返回文案建议、标签建议与理由（`autoApplied: false`），绝不自动替换正文或静默写入标签**；模型不可用时自动回退规则推荐。
- 请求示例：`{ "text": "傍晚在操场拍到了特别好看的晚霞", "existingTags": ["校园"], "maxTags": 4 }`
- 成功响应（`data`）：
```json
{
  "engineMode": "LLM",
  "fallbackReason": null,
  "autoApplied": false,
  "suggestedText": "傍晚在操场偶遇一片橘粉色晚霞，记录今日份校园浪漫。",
  "suggestedTags": ["校园晚霞", "操场"],
  "reason": "基于当前草稿提炼的润色表达与校园标签建议，请确认后采用"
}
```

### 3.5 视频封面与媒体轻量摘要（列表零完整视频下载）
- `GET /api/v1/media/{mediaId}/cover`（与 `/thumbnail` 等价）：支持图片和视频。视频优先利用本地 `ffmpeg` 抽取首帧并缓存至 `.derived/thumbs/{id}.jpg`；无 `ffmpeg` 环境时自动渲染标准视频封面卡片缓存为 JPEG，列表无需下载完整 MP4。
- `GET /api/v1/media/summaries?ids=1,2,3`（最多 50 个 ID，公开访问但严格过滤仅返回 `ACTIVE` 且关联动态/作者有效的媒体）：
```json
[
  {
    "id": 55,
    "type": "VIDEO",
    "url": "/api/v1/media/55/content",
    "coverUrl": "/api/v1/media/55/cover",
    "durationSeconds": 12.5,
    "width": 1920,
    "height": 1080
  }
]
```

---

## 四、模型配置说明与密钥安全规则

1. 模型密钥仅通过服务端环境变量注入：
   - `MOMENTS_LLM_API_KEY`（**禁止写入任何小程序代码、前端 `.env`、配置文件默认值或 Git 仓库**）
   - `MOMENTS_LLM_BASE_URL`（OpenAI 兼容接口地址，默认空，未配置时自动走本地规则回退）
   - `MOMENTS_LLM_MODEL`（默认 `gpt-4o-mini`）
   - `MOMENTS_LLM_TIMEOUT_MS`（默认 `3000` ms）
   - `MOMENTS_LLM_DAILY_GLOBAL_QUOTA` / `MOMENTS_LLM_DAILY_USER_QUOTA`（默认全站 `200` 次/天、单用户 `20` 次/天）
2. 任何超时、额度耗尽、密钥缺失或第三方 5xx/格式异常都会触发静默降级，保证搜索主链路可用，并在日志中屏蔽敏感密钥。
# 2026-12-18 发布文案与标签建议补充

`POST /api/v1/search/post-suggestions` 在原有 `text`、`existingTags`、`maxTags` 基础上增加可选 `style`。省略或空白使用 `NATURAL`；支持 `NATURAL`（自然日常）、`LITERARY`（清新文艺）、`MELANCHOLY`（含蓄伤感）、`SUNNY`（阳光积极）、`CHUNIBYO`（中二热血），其他值返回 400。风格只改变表达，不改变原意或编造经历。返回仍为 `suggestedText`、`suggestedTags` 等既有字段，标签去重并排除 `existingTags`，不自动采用、不发布动态。

建议客户端使用 25000ms 超时，普通请求保持 15000ms。模型失败时仍用原草稿和规则标签回退，不声称已经按所选风格生成成功。图片/视频联合建议尚未实现，当前接口仅分析文字；后续 `mediaIds`、素材归属校验和视频关键帧要求见第4周分工的 2026-12-18 追加章节。
