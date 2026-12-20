# WildAgent 双 WebSocket 连接流程

## 1. 当前服务结构

浏览器通过 HTTP 登录 Java。登录后的业务请求继续访问 Spring Boot，在线状态连接 Java Netty，Agent 对话连接 Python FastAPI。Vite 与 Nginx 统一对外提供网站地址，并根据请求路径选择后端。

```mermaid
flowchart LR
    B["浏览器"] --> P["Vite 或 Nginx"]
    P -->|"HTTP 业务 API"| J["Spring Boot 7000"]
    P -->|"WebSocket /ws/presence"| N["Java Netty 7001"]
    P -->|"WebSocket /ws/agent 与 Agent HTTP"| A["Python FastAPI 7002"]
    J --> D["PostgreSQL 与 Redis"]
    N --> D
    A --> D
```

| 浏览器请求路径 | 目标 | 职责 |
| --- | --- | --- |
| `/api/auth/**`、`/api/sessions/**`、`/api/scenes/**` 等 | Java 7000 | 登录、会话、蓝图和其他业务 |
| `/ws/presence` | Java 7001 | 在线人数、用户活动、在线状态心跳 |
| `/ws/agent` | Python 7002 | 对话、生成、停止、任务恢复和流式事件 |
| `/api/designs/**`、`/api/config/llm/**`、`/api/rag/feedback` | Python 7002 | Agent 相关 HTTP |

开发环境的 [Vite 配置](E:/ThreejsProject/wild-web/vite.config.ts) 使用本机回环地址和对应端口。部署环境使用 [前端 Nginx 配置](E:/ThreejsProject/wild-web/nginx.conf)，按同样的路径转发，并保留浏览器的 Cookie 和 WebSocket Upgrade 请求头。Java 根目录的 [nginx.conf](../nginx.conf) 与前端配置一致。

## 2. Java 登录与 Python 鉴权

用户输入邮箱和密码后，前端调用 Java 的 `POST /api/auth/login`。Java 验证密码，生成随机 Token，将对应会话存到 Redis，并通过 HTTP 响应中的 `Set-Cookie` 返回 `wild_session`。这个 Cookie 的路径为 `/`，具有 HttpOnly 属性。

浏览器打开两条同源 WebSocket 时，会自动在符合 Cookie 策略的握手请求中携带登录凭据。Python 和 Java 共用 Redis 库、键前缀及 PostgreSQL 数据库。

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant J as Java 7000
    participant R as Redis
    participant P as Python 7002
    participant D as PostgreSQL

    B->>J: POST /api/auth/login
    J->>R: 保存 Token 摘要对应的用户会话
    J-->>B: Set-Cookie wild_session
    B->>P: WebSocket 握手携带 Cookie 和 Origin
    P->>P: 校验 Origin
    P->>R: 查询 Token 摘要对应的会话
    P->>D: 查询账号状态和角色
    P-->>B: 101 Switching Protocols
```

Python 在 `agent_websocket()` 调用 `ws.accept()` 前依次校验来源、Redis 登录会话、账号有效性和编辑角色。校验失败时拒绝握手。前端只在收到 Python WebSocket 的 `onopen` 事件后显示 Agent 已连接。

心跳和任务命令会检查当前登录状态。Java 退出登录或撤销账号会话时发布 Redis 通知，Python 据此关闭对应的 Agent 订阅。Python 的 Agent HTTP 写请求也检查来源和编辑权限。

源码阅读顺序为 [UserController](../wild-business/src/main/java/com/zzzlew/controller/UserController.java) → [TokenSessionService](../wild-business/src/main/java/com/zzzlew/security/TokenSessionService.java) → [Python 身份校验](E:/AgentProject/wild-server/app/api/dependencies.py) → [Agent WebSocket](E:/AgentProject/wild-server/integration/api/websocket.py)。

## 3. 两条连接如何管理

Java 的 `NettyWebSocketServer` 实现 Spring 的 `SmartLifecycle`，由 Spring 容器启动和关闭。其 Pipeline 校验请求路径、来源和登录 Cookie，随后完成 `/ws/presence` 的 WebSocket 握手。每个浏览器对应一个 Channel，`WebSocketConnectionRegistry` 按账号维护多个标签页的连接。 [Netty 启动类](../wild-business/src/main/java/com/zzzlew/websocket/NettyWebSocketServer.java) · [握手处理](../wild-business/src/main/java/com/zzzlew/websocket/WebSocketChannelInitializer.java) · [在线状态处理](../wild-business/src/main/java/com/zzzlew/websocket/WebSocketFrameHandler.java)

前端有两个连接管理入口。 [PresenceConnection](E:/ThreejsProject/wild-web/src/extensions/presence/connection.ts) 发送在线状态、展示名与活动信息。[AgentBridge](E:/ThreejsProject/wild-web/src/agent/agentBridge.ts) 只处理对话和生成任务。二者共用 [WebSocketConnection](E:/ThreejsProject/wild-web/src/services/websocketConnection.ts) 的应用层心跳、退避重连、连接超时和页面可见性处理，各自维护自己的连接状态。

编辑账号进入工作台后建立 Agent 连接。游客和未登录用户通过 Java 在线状态接口参与在线统计。两个接口各自发送 `ping` 和接收 `pong`。Python 停止运行时，Agent 状态会显示未连接并自动重试，Java 的在线状态连接可以继续工作。

## 4. Agent 请求和蓝图生成

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant A as Python Agent
    participant D as PostgreSQL
    participant J as Java HTTP

    B->>A: user_message
    A->>D: 登记生成任务
    A-->>B: generation_accepted
    loop LangGraph 执行
        A->>D: 写入持久化关键事件
        A-->>B: agent_step 等实时事件
    end
    A->>D: 保存 WILD 蓝图
    A-->>B: blueprint_generated
    B->>J: GET /api/scenes/...
    J->>D: 查询蓝图
    J-->>B: 返回蓝图内容
```

前端发送 `user_message` 时提供 `session_id`、`request_id` 和场景上下文。Python 识别当前登录用户，校验会话和任务标识，并由 `GenerationJobService` 执行持久化任务。生成任务通过 `DurableEventSink.send_json()` 发布事件，关键事件写入 PostgreSQL，实时通知可以通过 Redis 分发给其他 Python 实例。

蓝图最终保存到共享 PostgreSQL。前端收到 `blueprint_generated` 后，通过 Java 的场景 API 读取生成结果。 [Python 任务服务](E:/AgentProject/wild-server/integration/generation/jobs.py) · [蓝图持久化](E:/AgentProject/wild-server/integration/generation/delivery.py) · [前端产物读取](E:/ThreejsProject/wild-web/src/services/agentApi.ts)

## 5. 断线续传

以 `request_id=req_demo_01` 为例。假设浏览器已经处理到 `event_seq=42`，随后 Python 连接断开。

1. Python 的持久化任务可以在没有 WebSocket 订阅者时继续执行。
2. 浏览器的 Agent 连接退避重试。重新握手后，前端发出带原任务 ID 和 `last_event_seq=42` 的 `resume_generation`。
3. Python 的 `resume_or_replay()` 查询任务，将新连接附着到任务并补发 `43` 之后的持久事件。
4. 前端根据连续事件序号去重，发现缺口时重新建立 Agent 连接并请求补发。
5. 如果 Python 进程退出，恢复机制尝试重新执行兼容的未完成任务。LangGraph 的检查点存储在 PostgreSQL 的 `wild_agent_checkpoints` schema 中。

与用户主动发送 `stop_generation` 相比，连接断开只解除订阅，后台任务的生命周期由 Python 管理。 [前端恢复逻辑](E:/ThreejsProject/wild-web/src/agent/agentBridge.ts) · [Python 任务恢复](E:/AgentProject/wild-server/integration/generation/jobs.py)

## 6. 启动与部署

本机分别启动 Java 7000/7001、Python 7002 和前端 Vite。Python 使用 [启动说明](E:/AgentProject/wild-server/README.md) 中的依赖命令，编辑账号登录后自动建立 Agent 连接。

容器部署使用当前 Java Compose 的 `wildadminbackend_default` 网络。Nginx 通过 Docker DNS 访问 `wild-business` 和 `wild-agent`。Python 容器需使用 `wild-agent` 网络别名，并设置 `AGENT_HOST=0.0.0.0`。部署在其他机器时，在 Nginx 中配置可访问的后端内网地址。

```dotenv
AGENT_HOST=0.0.0.0
AGENT_PORT=7002
AGENT_ALLOWED_ORIGINS=https://zzzlew.asia,https://www.zzzlew.asia
```

上面的来源列表是域名部署示例。若通过 IP 或其他端口访问，需包含实际页面的完整来源。来源校验使用明确的许可列表。 [WebSocket 身份和来源校验](https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html)

Java 重新打包时执行 `mvn clean package`，使 JAR 只包含现有代码和依赖。部署新的前端产物及 Nginx 配置后，执行 `docker exec nginx nginx -t` 检查配置语法，再按现有部署流程重载 Nginx。

## 7. 联调定位

| 现象 | 检查位置 |
| --- | --- |
| 登录和业务 API 无法使用 | Java 7000、Nginx 的业务 HTTP 路由 |
| 在线人数未连接 | `/ws/presence` 是否成功升级，Java 7001 是否监听 |
| Agent 面板未连接 | `/ws/agent` 握手是否成功，Python 7002、Cookie 和 Origin 是否满足要求 |
| 已连接但生成不正常 | Python 日志、`/health/ready`、模型与 RAG 状态 |
| 生成事件正常但蓝图无法加载 | `blueprint_generated.file_url`、Java 的 `/api/scenes/` 和 PostgreSQL |

浏览器开发者工具的 Network → WS 中可以看到两个独立的连接。浏览器到 Python 的业务事件通过 Agent 连接传输，在线状态和活动消息通过 Presence 连接传输。

