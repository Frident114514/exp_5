# 内容辅助服务交接约定

本文档只记录 M04 新增内容辅助接口，不改变动态、互动三份主契约的既有文字。动态正文和评论正文必须先经过同一套启用敏感词规则；大模型只提供推荐标签和摘要，不能替代敏感词拦截。

## 公共敏感词过滤

`SensitiveWordPort.check(String text)` 返回 `FilterResult(matched, word)`。M02 的动态创建/编辑和 M04 的评论提交都调用同一 Spring Bean；命中时返回 `400/VALIDATION_ERROR`，且不得写入对应业务表。后台新增、修改、启用、停用或删除词条后，下一次请求立即读取当前数据库状态，不需要重启服务。

词条由主工程新增 Flyway `V7__sensitive_words.sql` 建表，字段为 `id`、`word`、`normalized_word`、`normalized_word_hash`、`enabled`、`created_at`、`updated_at`。规范化后可能超过原词 100 码点，因此使用 `TEXT` 完整保存，SHA-256 十六进制列建唯一约束。V7 在本分支空库验证通过，合入前由 M01 登记编号。

## 管理接口

仅 `ADMIN` 可以访问；沿用主契约 `{ "code", "data", "message" }` 响应包络。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/api/v1/admin/sensitive-words?page=1&pageSize=10` | 倒序分页查询 |
| `POST` | `/api/v1/admin/sensitive-words` | `{ "word": "词", "enabled": true }` |
| `PATCH` | `/api/v1/admin/sensitive-words/{id}` | 可修改 `word` 和 `enabled` |
| `PATCH` | `/api/v1/admin/sensitive-words/{id}/status` | `{ "enabled": false }` |
| `DELETE` | `/api/v1/admin/sensitive-words/{id}` | 删除词条 |

词条去除首尾空白后按 Unicode 码点限制为 1–100 字符；规范化比较使用 Unicode NFKC 和小写；重复词返回 `409/CONFLICT`。`POST` 默认启用，成功返回 HTTP 201；两种 `PATCH` 成功返回 HTTP 200。新增和修改的 `data` 为 `{id, word, enabled, createdAt, updatedAt}`，列表的 `data` 为 `{items, page, pageSize, total}`，删除成功的 `data` 为 `null`。无对应 ID 时返回 `404/NOT_FOUND`。

## 大模型生成接口

`POST /api/v1/content/generate` 需要登录，输入 `{ "text": "..." }`，正文去除首尾空白后为 1–10000 个 Unicode 码点。成功 HTTP 200；示例：

```json
{
  "code": "OK",
  "data": {"tags": ["校园", "周末"], "summary": "周末在校园参加活动。"},
  "message": ""
}
```

`tags` 允许 0–5 个不重复的标签，每项 1–20 个 Unicode 码点；`summary` 为 1–120 个 Unicode 码点。空白或超长输入返回 `400/VALIDATION_ERROR`。该结构供 M06 对接，页面字段仍待共同确认。

服务端只从 `MOMENTS_MODEL_BASE_URL`、`MOMENTS_MODEL_NAME`、`MOMENTS_MODEL_API_KEY`、`MOMENTS_MODEL_TIMEOUT_MS` 读取模型配置；密钥不进入仓库、请求正文或响应。模型未配置、超时、非 2xx 或返回结构不符合约定时返回 `503/MODEL_UNAVAILABLE`，普通动态发布仍可用。模型供应商使用 OpenAI 兼容 `POST /chat/completions`，请求中的 `response_format` 为 `{ "type": "json_object" }`。
