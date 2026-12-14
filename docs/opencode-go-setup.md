# OpenCode Go 接入教程（Windows）

> 适用项目：`platform-server`
> 对话模型：`deepseek-v4.1-flash`
> 对话 endpoint：`https://opencode.ai/inference/go/openai/v1/chat/completions`
> Embedding：`qwen3.7-text-embedding-flash`（DashScope 原生接口，1024 维）
> Rerank：`qwen3.7-text-rerank`（DashScope 原生接口）

---

## 1. 已经改好的配置

[application.yml](../platform-server/src/main/resources/application.yml) 中：

```yaml
spring:
  ai:
    openai:
      # 顶层 key 只用于 OpenAI 自动配置的 audio/image 等模型做非空校验
      api-key: ${OPENCODE_GO_API_KEY:test-key}

      chat:
        # 注意：不要带 /v1，Spring AI 会自动追加 /v1/chat/completions
        base-url: https://opencode.ai/inference/go/openai
        api-key: ${OPENCODE_GO_API_KEY:test-key}
        options:
          model: deepseek-v4.1-flash
          temperature: 0.1
          max-tokens: 4096

      # qwen3.7-text-embedding-flash 只有 DashScope 原生接口，
      # 不兼容 OpenAI /v1/embeddings，所以关闭并改由 QwenEmbeddingConfig 接管
      embedding:
        enabled: false

qwen:
  embedding:
    endpoint: https://cn-beijing.maas.qianwenaiapi.com/api/v1/services/embeddings/text-embedding/text-embedding
    api-key: ${QIANWEN_API_KEY:demo-key}
    model: qwen3.7-text-embedding-flash
    dimensions: 1024

reranker:
  endpoint: https://cn-beijing.maas.qianwenaiapi.com/api/v1/services/rerank/text-rerank/text-rerank
  api-key: ${QIANWEN_API_KEY:demo-key}
  model: qwen3.7-text-rerank
  timeout-ms: 5000
  top-n: 5
```

新增了 [OpenCodeChatConfig.java](../platform-server/src/main/java/com/jiangwei/platform/config/OpenCodeChatConfig.java)：

- 手动构建 `OpenAiApi` / `OpenAiChatModel`
- 自动加 `x-opencode-session` 请求头（否则 OpenCode 返回 `400 MissingSessionID`）
- 默认 `User-Agent: platform-server/1.0`

新增 [QwenEmbeddingConfig.java](../platform-server/src/main/java/com/jiangwei/platform/rag/QwenEmbeddingConfig.java) 和 [QwenEmbeddingModel.java](../platform-server/src/main/java/com/jiangwei/platform/rag/QwenEmbeddingModel.java)：

- 直接调用 DashScope 原生 embeddings 接口
- 输出 1024 维向量，匹配现有 `vector(1024)`
- Redis 缓存前缀切到 `emb:qwen37:v1:`，避免复用旧模型向量

> `x-opencode-session` 当前是“每个进程一个稳定 UUID”。如果后续要做按会话隔离，可以把 conversationId 透传进去。

---

## 2. 前置条件

1. 有 OpenCode Console 账号，并订阅 **Go / Go Plus / Go Teams**。
2. 在 **Console → Account → Personal API keys** 创建 key，复制 `oc_sk_...`。
   - key 只显示一次，建议设置过期时间。
3. 如果在中国大陆访问 `deepseek-v4.1-flash`：
   - 该模型在 Go 文档中属于受限模型；
   - 需要工作区管理员在 **Settings → Privacy → Regions** 中允许 **Global**，否则可能 403。

参考：

- https://opencode.ai/docs/console/go
- https://opencode.ai/docs/console/api/inference

---

## 3. Windows 环境变量（重点）

### 方式 A：只在当前 PowerShell 窗口生效（临时，适合先试）

```powershell
$env:OPENCODE_GO_API_KEY = "oc_sk_你的key"
$env:QIANWEN_API_KEY     = "sk-你的DashScopeKey"   # 索引/检索/reranker 需要
```

然后直接启动：

```powershell
cd D:\AAAA-ProjectAgent\platform-server
java -jar target\platform-server-1.0.0.jar
```

关闭窗口后失效。

### 方式 B：写进 Windows 用户环境变量（推荐，永久）

```powershell
[Environment]::SetEnvironmentVariable("OPENCODE_GO_API_KEY", "oc_sk_你的key", "User")
[Environment]::SetEnvironmentVariable("QIANWEN_API_KEY",     "sk-你的DashScopeKey", "User")
```

**设置完必须关闭并重新打开终端 / IDE**，新的进程才能读到。

也可以用 `setx`（同样只对新进程生效）：

```powershell
setx OPENCODE_GO_API_KEY "oc_sk_你的key"
setx QIANWEN_API_KEY "sk-你的DashScopeKey"
```

### 方式 C：IntelliJ IDEA

1. `Run → Edit Configurations`
2. 选中 `PlatformApplication`
3. `Environment variables` 填：

```text
OPENCODE_GO_API_KEY=oc_sk_你的key;QIANWEN_API_KEY=sk-你的DashScopeKey
```

4. Apply → 重新运行。

> 注意：IDEA 的环境变量不会自动同步到系统 PowerShell；两边要分别设置。

### 验证是否生效

```powershell
# 当前进程
$env:OPENCODE_GO_API_KEY
# 用户级持久变量（新终端里）
[Environment]::GetEnvironmentVariable("OPENCODE_GO_API_KEY", "User")
```

不要在截图/录屏里展示完整 key。

---

## 4. 启动与验证

### 4.1 启动后端

```powershell
cd D:\AAAA-ProjectAgent\platform-server
mvn package
java -jar target\platform-server-1.0.0.jar
```

健康检查：

```powershell
curl.exe http://127.0.0.1:8080/actuator/health
```

### 4.2 验证 OpenCode key / 模型

```powershell
# 模型列表（应能看到 deepseek-v4.1-flash）
curl.exe https://opencode.ai/inference/go/v1/models `
  -H "Authorization: Bearer $env:OPENCODE_GO_API_KEY"
```

直接调一次 chat completions：

```powershell
$body = '{"model":"deepseek-v4.1-flash","messages":[{"role":"user","content":"Say hi"}]}'
curl.exe https://opencode.ai/inference/go/openai/v1/chat/completions `
  -H "Authorization: Bearer $env:OPENCODE_GO_API_KEY" `
  -H "Content-Type: application/json" `
  -H "x-opencode-session: $([guid]::NewGuid().ToString())" `
  -d $body
```

- 返回 `200` + JSON：key、模型、网络都 OK。
- `401 Invalid credential`：key 错误/过期/多了空格。
- `400 MissingSessionID`：没带 `x-opencode-session`；本项目已由 `OpenCodeChatConfig` 自动加。
- `403`：免费模型在 OpenCode 外不可用，或区域/隐私设置不允许；用 Go 付费模型并开启 Global。

### 4.3 验证项目对话

1. 启动前端：`cd unified-front && npm run dev`
2. 登录 `liming / limingdemo123`
3. 在“数据问数”里提问，例如：`本月销售额`
4. 正常应返回文字 + 图表（需要真实 key）

> 知识库文档问答会用到 `QIANWEN_API_KEY`：`qwen3.7-text-embedding-flash` 做向量化，`qwen3.7-text-rerank` 做精排；只配 OpenCode key 时，销售问数可用，文档索引/检索会 401。

---

## 5. 常见问题

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 启动报 `OpenAI API key must be set` | 顶层 `spring.ai.openai.api-key` 为空 | 设置 `OPENCODE_GO_API_KEY`；项目默认 `test-key` 仅用于本地启动 |
| `400 MissingSessionID` | 缺少 `x-opencode-session` | 确认用的是 `OpenCodeChatConfig` 的 ChatModel；直接 curl 时手动加 header |
| `401 Invalid credential` | key 错/过期 | 重新在 Console 创建 key，写入环境变量，重启进程 |
| `403` | 免费模型不允许外部客户端；或区域限制 | 使用 Go 付费模型；Console 隐私设置允许 Global |
| `404` / 路径重复 `/v1/v1` | `base-url` 写成了 `.../openai/v1` | 改为 `https://opencode.ai/inference/go/openai` |
| Embedding 401 | 没配 `QIANWEN_API_KEY` | 配置 DashScope key；qwen3.7 embedding/rerank 走 DashScope 原生接口 |
| 工具调用异常 | 模型/网关兼容性问题 | 先跑一次不带工具的 chat；再试 `ChatClient` 工具调用，查看 400 响应体 |
| 思考内容丢失 | 模型返回 `reasoning_content`，Spring AI 只取正文 | 正文一般不受影响；需要 reasoning 时再扩展解析 |

---

## 6. 安全建议

- key 只放环境变量，不要写进 `application.yml`、代码、Git。
- 不要把 key 打进日志；本项目的异常日志只打印状态码/消息，不打印 Authorization。
- 如果 key 泄露：Console → Personal API keys → Revoke，重新创建。
- 生产环境建议用 **Service Account key**（CI/服务器）而不是个人 key。
