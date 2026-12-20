# WildAgent Java 第一阶段实施规划

> 本文记录第一阶段的历史规划。当前工程的双 WebSocket 路由、认证和部署方式见 [WildAgent 连接流程](WildAgent连接流程与Netty服务发现.md)。

## 1. 交付目标

第一阶段在 `E:\JavaProject\WildAdminBackend\wild-business` 实现 WildAgent 当前 Python 服务承载的完整非 AI 功能。Java 使用 Spring MVC 提供业务 HTTP 接口，使用 Netty 管理浏览器 WebSocket 连接。业务包括账号、认证与权限、会话及历史消息、蓝图、建筑分类、PBR 资产、WILD 物品库、后台管理、额度和审计、在线状态。保留现有前端使用的路径、数据格式和业务规则。

Python 继续负责 Agent 的模型调用、设计文档与审批、LangGraph 执行、检索和反馈、生成任务、停止与恢复、事件回放及检查点。会话轮次的存取是 Java 的业务职责，轮次执行和真实生成任务状态由 Python 产生。第一阶段可以单独启动 Java 并验收全部非 AI 功能，验收不依赖模型或 Agent 运行。涉及现有 Agent 的切流有独立的联调条件，见第 7 节。

最终 Java 以 `wild-business` 注册到 Nacos，Python 以 `wild-agent` 注册到相同环境的 Nacos。Nacos 管理服务注册、发现及健康实例，应用连接与请求仍通过 HTTP 和 WebSocket。第一阶段完成 Java 自身注册配置，Python 注册及双方正式切流安排在下一阶段。

### 版本与部署起点

| 项目 | 采用版本或约定 |
| --- | --- |
| Java / Spring Boot | Java 17 / Spring Boot 3.2.10 |
| Spring Cloud / Spring Cloud Alibaba | 2023.0.3 / 2023.0.1.2 |
| Nacos | 保留现有 Discovery Starter，解析出的 Java Client 为 2.3.2 |
| 持久化与连接 | MyBatis-Plus 3.5.19、MySQL Connector/J 8.3.0、现有 Spring Data Redis 与 Lettuce |
| WebSocket | Netty 4.1.113.Final，使用现有 `netty-all` |
| Lombok 与日志 | 延用现有 POM 和 `logback.xml` |
| 进程与地址 | 单个 `wild-business` 进程，Spring MVC HTTP 监听 `7000`，Netty WebSocket 监听 `7001`。Python Agent 本地独立运行于 `7002`。浏览器通过同源代理访问 Java |

实施时补充 Boot 管理的 `spring-boot-starter-validation` 与 `spring-boot-starter-mail`，分别用于请求约束和 SMTP。选用能验证现有 scrypt 参数和编码的 Java 实现，先用历史账号样例验证。开发配置由 `application-dev.yaml` 和环境变量提供，MySQL、Redis、SMTP 与 Nacos 凭据从部署环境注入。Netty 监听配置使用 `wild.websocket` 前缀。

## 2. 包结构和命名

参考 `E:\JavaProject\IM-SpringCloud\im-auth` 的 `UserController → UserService → UserServiceImpl → UserMapper`、`domain/dto|entity|vo` 和 `resources/mapper/UserMapper.xml`。`server` 是业务接口包，具体实现位于 `server.impl`。接口路径、登录策略和返回值以 WildAgent 为准。

```text
wild-business/src/main/
├── java/com/zzzlew/
│   ├── WildBusinessApplication.java
│   ├── controller/
│   │   ├── UserController.java
│   │   ├── SessionController.java
│   │   ├── BlueprintController.java
│   │   ├── BuildingCategoryController.java
│   │   ├── AssetController.java
│   │   ├── ItemCatalogController.java
│   │   ├── AdminController.java
│   │   └── HealthController.java
│   ├── server/
│   │   ├── UserService.java
│   │   ├── SessionService.java
│   │   ├── BlueprintService.java
│   │   ├── BuildingCategoryService.java
│   │   ├── AssetService.java
│   │   ├── ItemCatalogService.java
│   │   ├── AdminService.java
│   │   ├── PresenceService.java
│   │   └── impl/                 # 对应的 XxxServiceImpl.java
│   ├── mapper/                   # UserMapper、SessionMapper、BlueprintMapper 等
│   ├── domain/
│   │   ├── dto/                  # UserLoginDTO、UserRegisterDTO、SessionUpdateDTO 等
│   │   ├── entity/               # User、ConversationSession、Blueprint 等数据库实体
│   │   └── vo/                   # AuthUserVO、SessionSummaryVO、AdminUserVO 等响应对象
│   ├── config/                   # MVC、MyBatis-Plus、邮件与 Netty 配置
│   ├── security/                 # Token 会话、Cookie 提取、HTTP 与 WebSocket 共用身份解析
│   ├── utils/                    # JSON、摘要、Redis 互斥与 GeoIP 查询
│   ├── exception/                # 业务异常与 HTTP 异常处理
│   ├── storage/                  # PBR 资产、WILD 目录的文件存储
│   └── websocket/                # Netty 启停、Pipeline、消息处理和连接管理
└── resources/
    ├── application.yaml
    ├── application-dev.yaml
    ├── logback.xml
    └── mapper/                   # XxxMapper.xml，仅放需要手写 SQL 的查询或写入
```

- Controller 负责 HTTP 参数、Cookie、响应状态与响应头，调用 `server` 接口。`AdminController` 调用 `AdminService`，后台蓝图和分类操作复用 `BlueprintService`、`BuildingCategoryService` 的业务规则。
- `server.impl` 负责权限复核、状态变更、并发控制和 `@Transactional`。HTTP 与 Netty 都复用身份解析和资源访问判断。文件 I/O 由 `storage` 执行，MySQL 操作由 Mapper 执行。
- 基础数据库操作用 MyBatis-Plus 的 `BaseMapper<Entity>`。沿用库表名和主键生成方式，以 `@TableName`、`@TableId` 和必要的 JSON 类型处理器明确映射。`SessionMapper.xml` 负责游标与最新蓝图联查，`BlueprintMapper.xml` 负责锁定读取及批量操作，`UserMapper.xml` 负责管理账号锁和额度条件更新，`AuditLogMapper.xml` 负责筛选和统计。XML 的 namespace 和 statement ID 对应接口全名及方法名。
- 实体业务接口继承 MyBatis-Plus 3.5.19 的 `IService<T>`，对应实现类继承 `ServiceImpl<Mapper, T>`。文件库与在线服务使用各自的存储，不挂接表的 CRUD 接口。
- `ConversationMessageMapper`、`AgentTurnMapper` 处理现有复合键，在 XML 显式使用键的全部字段。`OperationReceiptMapper` 保存幂等凭据。PBR 资产和物品目录走文件存储，不为它们添加 MySQL Mapper。
- 沿用蛇形 JSON 字段、数字类型、分页结构和原始返回体。DTO 与 VO 单独映射，实体不会直接作为响应返回。Patch DTO 保留缺失字段与显式 `null` 的区别。

## 3. 第一阶段 HTTP 接口清单

以下 45 个方法对应当前 `wild-server/app/api/http/` 实际挂载的路由。路径中的 `{filename}` 可包含现有日期目录，须按路径段处理。`/health/ready` 是新增的 Java 进程就绪检查，独立于这 45 个方法。

| 业务 | 方法与路径 | Java 入口和实现要点 |
| --- | --- | --- |
| 登录与注册 | `POST /api/auth/login`、`/email-code`、`/register`、`/guest`、`/logout`，`GET /api/auth/session` | `UserController → UserService`。邮箱与密码登录、邮箱验证码、注册并登录、游客会话、读取登录态和退出。注册 `201`，匿名 session `200`，响应体为 JSON `null`，退出返回 `{ "ok": true }` |
| 会话 | `GET/POST /api/sessions`，`GET/PUT/DELETE /api/sessions/{session_id}` | `SessionController → SessionService`。列表、游标、搜索、分类、恢复定位、创建草稿、详情、修改和删除 |
| 会话消息 | `GET/POST /api/sessions/{session_id}/messages` | `SessionController → SessionService`。按顺序读取，追加支持单条和数组，响应 `status`、`message_count` |
| 会话轮次 | `GET/PUT /api/sessions/{session_id}/turns` | `SessionController → SessionService`。读取与合并轮次快照，PUT 接受数组或 `{ "turns": [...] }`，响应 `status`、`turn_count` |
| 蓝图 | `GET /api/scenes`，`GET/PUT/DELETE /api/scenes/{filename}` | `BlueprintController → BlueprintService`。摘要列表、读取原始 WILD JSON、保存和管理员删除，保留 `ETag`、`304`、gzip 协商及缓存响应头 |
| 建筑分类 | `GET /api/building-categories`，`POST /api/admin/building-categories`，`PATCH/DELETE /api/admin/building-categories/{category_id}` | `BuildingCategoryController → BuildingCategoryService`。公开分类列表、管理员新增、重命名和删除，删除成功 `204` |
| PBR 资产 | `POST /api/assets/pbr`，`GET /api/assets`，`GET/DELETE /api/assets/{asset_id}`，`GET /api/assets/{asset_id}/files/{filename}` | `AssetController → AssetService`。multipart 上传、列表、manifest、公开文件及隐藏资产，隐藏成功 `204` |
| WILD 物品库 | `GET /api/item-catalog`，`GET/DELETE /api/item-catalog/{item_id}`，`POST /api/item-catalog/import` | `ItemCatalogController → ItemCatalogService`。目录摘要、物品详情、multipart `.wild` 导入、移除已导入物品 |
| 后台概览与用户 | `GET /api/admin/stats`、`/users`，`PATCH/DELETE /api/admin/users/{user_id}` | `AdminController → AdminService`。统计、搜索及分页、角色和状态、额度、逻辑删除 |
| 后台审计 | `GET/DELETE /api/admin/logs`，`GET/DELETE /api/admin/logs/{log_id}` | `AdminController → AdminService`。列表、详情、删除单条与清空，单条删除 `204`，清空返回 `deleted` |
| 后台蓝图 | `GET /api/admin/blueprints`，`POST /api/admin/blueprints/classify`、`/delete`，`GET /api/admin/blueprints/{filename}/metrics`，`PATCH /api/admin/blueprints/{filename}` | `AdminController → BlueprintService`。筛选分页、批量分类和删除、锁定解锁及确定性的蓝图几何统计 |

共用 HTTP 契约

- 失败返回 `{"detail": ...}`，保留原有状态码和 `detail` 的字符串、对象或数组形状。验收覆盖 `400` 参数、`401` 未登录写入、`403` 游客写入或权限不足、`404` 缺失或不可见、`409` 冲突、`413` 超限、`422` 校验、`423` 蓝图锁、`429` 限流或额度不足以及 `503` 依赖不可用。保留 `204/304` 空响应体。
- 已登录的有效账号共享会话和蓝图。匿名用户和游客只读公共资料，公共资料的 `owner_id` 为 `NULL`。不要将现有账号共享语义改成仅所有者可见。写请求需要 `editor`，管理接口和场景删除还要求 `identity=2`。后台用户操作、蓝图保存及锁相关变更须在事务中再次检查权限。
- 现有 `.wild` 路径允许 `文件名.wild` 或 `YYYY-MM-DD/文件名.wild`，包含中文时各段分别编码。路由保留动态路径和 `/metrics` 后缀，禁止目录穿越，文件名不与服务器任意路径拼接。Web 下载按原协议返回弱 ETag、`Vary: Accept-Encoding`，命中返回 `304`。保留列表不缓存、资产详情和素材文件的 immutable 缓存语义。

前端直接使用的字段

| 业务 | 入参与出参 |
| --- | --- |
| 认证 | 登录 `email/password`，发验证码 `email`，注册 `username/email/password/confirm_password/code`。账号响应 `id/username/email/identity/role/is_admin/usage`，游客响应 `username/role`，验证码响应 `resend_after/expires_in` |
| 会话 | 新建返回 `session_id`，删除返回 `status/session_id/blueprint_files`。摘要含 `session_id/filename/name/building_type/category_id/created_at/updated_at/elements_count/components_count/status/locked`，`status` 为 `draft` 或 `saved`。消息和轮次读取返回 JSON 数组 |
| 分类和后台分页 | 分类写入 `{ "name": "..." }`，返回 `id/name`，列表按 ID 排序。用户、审计和后台蓝图分页均返回 `items/total/page/page_size`，默认每页 20，最大 100 |
| 后台用户和审计 | 用户列表支持 `query/status/page/page_size`，用户修改允许 `identity/status/operations_remaining/ai_remaining/operations_daily_limit/ai_daily_limit`。审计列表支持 `user_id/action/query/since/until/include_details/page/page_size`，时间使用毫秒 |
| 后台蓝图 | 列表筛选 `query/locked/category_id/page/page_size`。分类提交 `filenames/category_id`，`category_id=null` 表示取消分类，返回 `updated`。批量删除提交 `filenames`，返回 `deleted`。锁定提交 `locked`，返回 `filename/locked` |
| PBR 和物品上传 | PBR 必传 `name/material_name/license/base_color`，贴图可选字段 `normal/roughness_map/metalness_map/ambient_occlusion`。物品导入字段为 `file`，物品详情返回完整 WILD JSON，删除成功返回 `ok/id` |

## 4. 业务规则和数据落地

### 账号、认证、额度与审计

- **登录采用 Redis 会话 Token。** `UserController` 接收 `POST /api/auth/login`，调用 `UserService.login` 校验凭据。成功后由 `security` 包的 `TokenSessionService` 生成 32 字节安全随机数，按 Base64URL 无填充编码为不透明 Token，并使用 `Set-Cookie` 写入 `wild_session`。HTTP 响应仍为原有用户 VO，浏览器通过 Cookie 自动携带凭据。注册和游客登录复用签发入口。Token 不出现在响应 JSON、URL、WebSocket 消息体或日志里。 [浏览器 Set-Cookie 规则](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie)
- `wild_session` 使用 `Path=/`、HttpOnly、SameSite=Lax，HTTPS 时 Secure，确保同源 `/api` 和 `/ws` 都能接收。Redis 键为现有配置前缀 `wild:` 加 `auth:session:` 和 Token 的 SHA-256。普通账号会话值保留 `{"id": "..."}`，游客保留 `username` 和 `role`。默认 43,200 秒 TTL，新登录或注册轮换请求携带的旧 Token，退出撤销当前 Token 并清除 Cookie。不同设备可以保有独立 Token。
- HTTP 认证入口和 Netty 握手都调用 `TokenSessionService.resolve`，从 Redis 读取会话，再从 MySQL 读取当前账号与角色。公开读允许无有效 Token 的匿名访问，受保护请求仍区分未登录、游客和有效账号。MySQL 或 Redis 查询失败返回服务不可用。账号封禁、删除和权限变化对后续受保护 HTTP 请求与 WebSocket 消息生效。Cookie 写接口与 WebSocket 握手沿用同源入口，服务端核验可信来源。
- 继续验证现有 `scrypt$<saltHex>$<digestHex>` 密码，参数 `N=16384, r=8, p=1, dkLen=32`。注册校验邮箱、用户名、密码确认及 6 位验证码，普通账号 `identity=1`。邮件用 SMTP，复用现有邮箱验证码、冷却和限流语义。默认验证码 600 秒、重发冷却 60 秒，错误累计 5 次作废，成功消费一次。保持邮箱唯一约束，旧密码、验证码和 Cookie 兼容应使用跨语言固定样例验收。
- 后台支持 `active/blocked/deleted`。删除写入 `deleted` 状态并保留归属和审计，当前登录管理员不得自禁、自删、降级，且至少保留一位有效管理员。检查管理员集合与目标账号时采用稳定加锁顺序。
- 手动额度和 AI 额度作为账号业务数据保留，默认每日分别 20、5，按 `Asia/Shanghai` 零点补齐余额。`usage.operations/ai` 保留 `remaining`、`used`、`daily_limit`、`resets_at`。有效管理员不限额，公开 `remaining`、`daily_limit` 为 `null`。Java 第一阶段实现读、重置、管理员配置及手动写入扣费。现有生成执行链的 AI 请求扣费在 Python 侧继续执行，直到双方约定统一额度写入接口并完成切换。
- 管理操作和蓝图操作写 `audit_logs`，后台列表保留时间、账号、动作、文字检索、`include_details`、分页和详情。沿用 `auth.login`、`auth.register`、`auth.logout`、`blueprint.view`、`blueprint.edit`、`blueprint.save`、`blueprint.lock`、`blueprint.unlock` 等动作值。统计按 `statistics()` 的现有口径，包括有效、被封禁、已删除用户、管理员、近 7 天注册、近 24 小时活跃、蓝图与锁定蓝图数量及操作记录数。Logback 运行日志不作为审计查询数据源。

### 会话、消息与蓝图

- 继续使用 `session_<UUID 无连字符>` 和现有 1–128 位会话标识校验。无分页参数返回数组，含 `limit/cursor/search/category_id/resume` 返回 `items`、`next_cursor`、可选 `resume_session`。默认分页 20，上限 100。游标为 `created_at:session_id`，按 `created_at DESC, session_id ASC`，同毫秒数据不能重漏。分类 `0` 查询未分类。已有蓝图时使用最新蓝图摘要的分类、名称和锁定状态。
- 会话更新允许 `name`、`building_type`、`category_id`。新增消息以消息 `id` 去重，原顺序保留。轮次以 `request_id` 合并，保留最新 100 条，已结束状态不能回退为运行或待审。已有生成历史的读显示通过只读作业状态查询补齐终态，Java 不改写 `generation_jobs`。详情与兼容列表保留消息、轮次计数。普通编辑账号可删允许修改的草稿，关联蓝图的会话删除要求管理员且会话未锁定。
- 蓝图记录由 `blueprints` 保存，已有蓝图的归属应保留，蓝图与会话、分类继续使用现有键关联。保存要求 `meta`、`geometry` 为对象，处理 `X-Operation-Id`、`X-Operation-Label`、`X-Base-Revision`、`X-Building-Category`，返回 `status`、`path`、`usage`。`X-Building-Category: 0` 表示清空分类。蓝图锁检查包含关联会话，覆盖另存、删除及并发写入，沿用 `locks.py` 约束。
- 蓝图有内容变化才扣手动额度。内容指纹忽略 `editor.revision`，缺省 `geometry.components` 按空列表规范化。幂等凭据使用原 `operation_receipts` 契约，按账号与操作 ID 定位，比较资源与规范化负载指纹。同一请求重试返回成功且不重复扣费和审计，复用 ID 写其他内容或旧版本覆盖返回 `409`。现有指纹使用 UTF-8、键排序、紧凑 JSON 的 SHA-256，跨语言验证时覆盖中文、浮点数和旧记录。
- 同一个事务内完成幂等检查、版本与锁检查、额度扣减、蓝图写入及审计。批量分类或删除先去重并锁定目标，缺失或锁定时整批失败。分类名称沿用现有规范化、长度和唯一性。有关联会话或蓝图的分类删除返回 `409`。分类更新应同步工作台与蓝图列表使用的字段。

### 资产与物品目录

- PBR 上传迁移 `app/application/assets.py` 中现有的确定性校验、注册和 WILD 补丁构造。上传成功返回 `asset`、`patch`、`trace`。沿用 multipart 字段及缺省值，基础色贴图必填，支持法线、粗糙度、金属度、AO、材质参数和许可元数据。校验真实图像格式，文件单个默认 20 MiB，总计默认 80 MiB。对齐 `pbr_...` 内容标识、文件布局、`manifest`、临时目录后原子提交及重复上传行为。
- 资产列表排除带 `.library-hidden` 标记的内容，已有资产详情和文件 URL 仍可供已保存蓝图引用。保持 `/api/assets/{asset_id}/files/{filename}`，用 manifest 约束可读取文件。迁移已有 `storage/assets` 时保留资产 ID、文件名、隐藏标记和已发布 URL。
- 物品库沿用 `storage/item_catalog/manifest.json`、`items/`、`imported/` 以及清单更新语义。导入只接受 `.wild`，单文件上限 4 MiB，检查重复 JSON 字段、现有 WILD Schema、部件引用和尺寸约束。保留 `count/categories/items` 目录响应、物品详单、现有 ID 生成及冲突策略。内置项只读。并发导入或删除不得留下半写入清单或孤立的可见文件。多实例共用目录时，保证写操作串行和原子替换。

### MySQL、Redis 与已有数据

| 存储 | Java 第一阶段读写范围 | Python 关联 |
| --- | --- | --- |
| `users`、`building_categories`、`audit_logs`、`operation_receipts` | 账号、后台、手动额度、业务审计及保存幂等 | 迁移期间兼容 Python 原有 AI 额度和动作的更新，确保共用记录的事务约束 |
| `conversation_sessions`、`conversation_messages`、`agent_turns`、`blueprints` | 会话和蓝图 HTTP 业务数据，继续读已有 JSON 内容和历史轮次 | 现有生成会建立会话并写交付蓝图，最终由 Python 调 Java 的内部业务接口完成落库 |
| `generation_jobs`、`generation_events`、`design_documents`、`checkpoint_*` | `generation_jobs` 仅供轮次展示与删除保护读取 | Python 管理生成、审阅、状态、回放和检查点 |
| Redis | 登录态、验证码、限流、会话互斥锁、Presence 与节点消息广播 | 兼容阶段复用 `wild:` 前缀、登录态 JSON 和 `/ws/agent` 所需的身份语义 |
| 文件存储 | `storage/assets`、`storage/item_catalog` | Agent 如需读取素材和目录，最终走 Java 提供的业务接口 |

以 WildAgent 的 `wild-server/db/schema.sql` 为数据契约，以本仓库 `sql/schema.sql` 为实施时的 SQL 入口，实施前比对两份表、字段、索引和已有部署迁移状态。统一保留毫秒时间戳、JSON 列、外键、复合键与历史 ID。初始化脚本用于新库，已有库仅执行差异迁移，先在副本验证数据量、归属、锁和旧密码。共享数据库期间每条公网业务写路径只指向一个服务，切流验收前不要并行开放同一写接口。

## 5. Netty WebSocket 第一阶段

### Spring 容器与双监听器

`WildBusinessApplication` 启动一个 Spring `ApplicationContext`。Spring Boot 内嵌 Tomcat 在 `7000` 接收 `/api/**` 与就绪探针，Spring 管理的 `NettyWebSocketServer` 在 `7001` 接收 `/ws/agent` 的 HTTP Upgrade。入口代理在同一域名按路径转发，Cookie 跨两个监听器复用。HTTP 登录、注册和退出始终走 MVC。

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant P as 同源入口代理
    participant H as Spring MVC 7000
    participant T as TokenSessionService
    participant N as Netty 7001
    B->>P: POST /api/auth/login
    P->>H: HTTP 登录
    H->>T: 登录已校验，签发 Redis Token
    T-->>H: 会话 Token
    H-->>B: 通过代理返回用户 VO 和 Set-Cookie
    B->>P: GET /ws/agent + Upgrade + Cookie
    P->>N: WebSocket 握手
    N->>T: 校验 Token 和实时账号状态
    N-->>B: 通过代理完成升级，登记连接
```

- `NettyConfig` 通过 `@ConfigurationProperties` 绑定监听地址和端口，向服务器注入 `TokenSessionService`、`PresenceService`、连接注册表和有界业务执行器。`NettyWebSocketServer` 实现 `SmartLifecycle`，由 Spring 启停。启动时等待监听成功并更新就绪状态，绑定失败则释放已分配的资源并让启动失败。停机先撤出就绪、停止接受连接，再关闭客户端、取消心跳和订阅、释放 boss/worker EventLoopGroup，最后完成 Spring 停机回调。 [Spring Framework 6.1 SmartLifecycle](https://docs.spring.io/spring-framework/docs/6.1.13/javadoc-api/org/springframework/context/SmartLifecycle.html)
- `WebSocketChannelInitializer` 接收 Spring 注入的无状态服务，为每条连接创建带状态的 Handler；连接状态放在该 Channel 的属性或连接上下文中。Netty EventLoop 处理帧和 Channel 状态，查 Redis、MySQL 和区域库的阻塞工作由有界执行器处理。握手结果和业务响应回到所属 Channel 的执行上下文，保证同一连接的处理顺序。

### 多连接与 Token

保留浏览器同源 URL `/ws/agent`，避免修改现有 `agentBridge.ts` 的连接地址和重连协议。现有通道同时携带 Presence 和 Agent 事件。第一阶段 Netty 完成连接与 Presence。Java 单独运行时，`user_message`、`stop_generation`、`resume_generation` 返回携带原 `request_id/session_id` 的协议错误，表示 Agent 尚未接入，避免前端无反馈等待；这些消息的真实执行放在 Python 接入阶段。

| 位置 | 职责 |
| --- | --- |
| `WebSocketChannelInitializer` | 接入 `HttpServerCodec`、有上限的 HTTP 聚合、Origin 和握手 Cookie 校验、`WebSocketServerProtocolHandler`、有上限的帧聚合和空闲检测。严格匹配 `/ws/agent`，兼容现有查询参数，区分 WebSocket 控制帧与 JSON 心跳 |
| `WebSocketFrameHandler` | JSON 对象和帧大小校验，按 `type` 分派。协议版本沿用 `1.0`，返回 `protocol_version` 并回传相关标识。处理异常、空闲、关闭和慢连接背压 |
| `WebSocketConnectionRegistry` | 本实例维护 `ChannelId → 连接上下文` 和 `userId → ChannelId 集合`。同一账号的多个标签页和设备分别登记，关闭一个连接仅移除对应记录。连接上下文保存服务端解析出的身份与 Token 摘要 |
| `PresenceService` | 处理 `presence_identify`、`presence_activity`，输出 `presence_update`。复用 Java 访问策略，Redis 保存带 TTL 的连接记录，用发布订阅通知其他实例刷新快照 |

WebSocket 协议处理使用 Netty 4.1 的握手、控制帧和关闭能力。 [Netty WebSocketServerProtocolHandler](https://netty.io/4.1/api/io/netty/handler/codec/http/websocketx/WebSocketServerProtocolHandler.html)

- `ping` 返回 `pong` 并回传 `timestamp`。前端目前每 15 秒发心跳，服务端空闲超时沿用 90 秒，关闭前可发送带 `reason=heartbeat_timeout` 的 `network_error`。关闭后移除在线记录，异常退场依赖 Redis TTL 兜底。
- Presence 沿用 120 秒 TTL、60 秒会话活跃转空闲、展示名最多 24 字符、账号和游客会话去重的计数口径。活动值为 `active/idle/generating`，有效账号才能上报会话活动。广播按接收者过滤，访客只看可访问的会话位置，内部字段不下发，IP 只显示脱敏值。代理转发的客户端 IP 仅信任已配置代理。
- 握手前从 `Cookie` 读取 `wild_session`。无有效 Token 的连接按匿名访问策略接入，只可使用公共在线能力。登录后前端沿用 `WorkbenchView.vue` 的重连逻辑，带上新 Cookie 建立账号连接。受保护的消息重新确认 Redis 会话和账号状态，心跳继续维持连接但不会延长登录 TTL。
- 退出和 Token 轮换通过 Redis 广播已撤销的 Token 摘要，各 Netty 实例关闭匹配的连接。封禁、删除与权限变更按 `userId` 通知各实例清理旧连接并要求重新握手。Redis 广播用于及时通知，受保护的消息仍以实时认证结果为准。多个标签页共用被注销 Token 时一起退出，其他设备持有的独立有效 Token 可继续使用。
- Channel 保存在接入它的实例内。Redis 只维护在线记录与状态通知，每个实例向自己的连接写帧。非法 JSON、版本不匹配、资源不可见沿用前端错误信封。验收覆盖同一连接的出站顺序、慢客户端、异常断开、多标签页、多设备及跨实例撤销。

## 6. 第一阶段实施顺序和验收

| 顺序 | 实施内容 | 完成证据 |
| --- | --- | --- |
| 1 | 建包结构、MyBatis-Plus 扫描、数据库和 Redis 配置、异常映射、Java 就绪检查 | 使用现有版本编译启动。在单独 MySQL 副本校验表结构，MySQL 或 Redis 不可用时 Java 就绪检查失败。Python 未启动时 Java 仍能提供非 AI 功能 |
| 2 | 账号、SMTP 验证码、会话 Cookie、角色权限、额度与审计 | 旧账号可登录，注册 `201`、验证码消费、游客只读、匿名会话 `null`、封禁即时生效。在真实或可捕获邮件的测试 SMTP 验证发信 |
| 3 | 会话、消息、轮次、蓝图和分类 | 使用现有前端完成草稿创建、编辑、保存、重开。覆盖游标同时间戳、消息去重、终态保护、锁定、版本冲突、重复保存、午夜重置、跨语言旧 JSON 和 `ETag/304` |
| 4 | 资产、物品库和后台全部接口 | 上传与下载、隐藏仍可按旧引用读取、物品导入及内置项只读、后台分页与统计、批量操作失败回滚、最后一个管理员保护均通过 |
| 5 | Netty 和 Java 的 Nacos 注册配置 | 用真实客户端先 HTTP 登录，再携带 Cookie 握手。测试匿名、游客、多用户、同账号两个标签页与两台设备、登出只撤销对应 Token、封禁跨实例失效、心跳、重连和慢连接清理。另验收端口占用时启动失败、停机释放两个监听端口，以及 `wild-business` 可发现与注销 |
| 6 | 非 AI 路由全量验收 | 用当前前端或等价的请求样例分别回放全部 45 个方法，与 Python 参考服务核对状态、关键字段、响应头和数据库效果。保留测试数据、实际执行结果、尚未连通项 |

Java 的 `/health/ready` 检查自身 MySQL、Redis、必要存储与 Netty 监听，Python 的 `/health/ready` 继续检查 Agent/RAG。测试先用独立数据副本，以 Java 无 Agent 启动和业务闭环为第一阶段完成条件。现有用户流量的切换遵循下一节的联调条件。

### 本地联调入口

- 从 IDEA 启动 `WildBusinessApplication`。沿用 `application-dev.yaml` 下的 `wild.mysql` 和 `wild.redis`。新库先导入 `sql/schema.sql`。需验证邮件注册时，在同一文件的 `wild.mail` 中配置 SMTP，或通过 `WILD_SMTP_HOST`、`WILD_SMTP_PORT`、`WILD_SMTP_USERNAME`、`WILD_SMTP_PASSWORD` 和 `WILD_SMTP_FROM` 提供。Nacos 联调时将 `wild.nacos.enabled` 设为 `true`。
- 在 WildAgent 的 `wild-web` 运行 `npm run dev`。Vite 已将 `/api` 代理至 `http://127.0.0.1:7000`，将 `/ws` 代理至 `ws://127.0.0.1:7001`。HTTP 业务由 Axios 发送，浏览器通过同源 `wild_session` Cookie 访问两个端口。开发模式沿用 Netty 在线状态，暂时关闭 Agent 请求。Python `7002` 用于后续独立开发，第一阶段可只启动 Java 与 Vite。
- 物品清单、内置 `.wild`、WILD Schema 和 GeoIP MMDB 从 Java 的 `resources` 读取。Java 将用户导入物品、PBR 素材和清单写到 `WILD_STORAGE_ROOT`，默认是应用工作目录下的 `storage`。已有资产及导入资料可以复制到同布局的独立目录后让 Java 使用。

## 7. Nacos 和 Python Agent 接入

第一阶段采用现有 Nacos Discovery Starter，`spring.application.name` 为 `wild-business`，按环境配置 `server-addr`、namespace、group 和认证。Java 的实例 HTTP 端口用于服务间业务调用，Netty 端口单独暴露给入口代理，若通过发现服务获取则使用明确的端口元数据。开发环境支持关闭注册，在单服务模式测试 Java。最终由 Python 应用启动时注册 `wild-agent`，就绪后加入发现，退出时注销。Python SDK 根据部署的 Nacos 服务端版本和协议选型，并在正式接入前验证两种客户端可注册到同一个 namespace/group。 [Spring Cloud Alibaba Nacos 快速开始](https://sca.aliyun.com/docs/2023/user-guide/nacos/quick-start/) · [Nacos Python SDK](https://nacos.io/en/docs/latest/manual/user/python-sdk/usage/)

最终路由与职责

| 请求 | 入口与执行方 |
| --- | --- |
| 第 3 节业务 HTTP | 同源代理转给 Java MVC |
| 浏览器 `/ws/agent` | 同源代理 Upgrade 转给 Java Netty。Java 本地处理心跳、身份和 Presence，通过 Nacos 选择健康 Python 实例转发 Agent 消息并回传事件 |
| `/api/designs/**`、`/api/config/llm`、`/api/config/llm/test`、`/api/rag/feedback` | Python 负责业务处理，沿用编辑与管理员授权。入口代理保留原路径 |
| Python 调业务能力 | Java 提供会话检查与创建、账号状态、AI 额度结算、资产读取及生成结果落库的受信内部接口，按用途校验身份、会话和幂等标识 |

### 跨语言 WebSocket 与断线恢复

浏览器只建立一条公网 WebSocket，Netty 同时承担公网 WebSocket 服务端和 Python 私网 WebSocket 客户端。Python 保留现有 FastAPI `/ws/agent`，只通过私网对 Netty 开放。两段连接独立建连、保活和回收。浏览器发来的 JSON 按 `type` 分派，Java 和 Python 通过版本 `1.0` 的 UTF-8 文本帧交互，保持现有字段、事件类型和序列号。

| 前端消息或事件 | 处理方式 |
| --- | --- |
| `ping`、`presence_identify`、`presence_activity` | Netty 本地处理，按接收者推送 `pong` 或 `presence_update`。所有 Java 实例靠 Redis 同步在线状态，在线人数按账号或游客会话去重 |
| `user_message`、`stop_generation`、`resume_generation` | Netty 校验当前 Token 与资源访问权限后，转发给该浏览器连接对应的 Python 上游。Python 保留任务校验、执行与结束逻辑 |
| `generation_accepted`、`generation_resumed`、生成进度、产物与终态 | Python 返回给对应的上游订阅，由 Netty 回写到同一浏览器 Channel。Netty 只按该连接和任务标识路由 Agent 事件，在线用户广播使用独立的 Presence 分支 |

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant N as Java Netty
    participant P as Python Agent
    participant S as Python 任务、事件和检查点
    B->>N: 公网 WS 握手，携带登录 Cookie
    B->>N: ping
    N-->>B: pong / presence_update
    B->>N: user_message，携带 session_id 和 request_id
    N->>P: 按需建立私网 WebSocket 并转发
    P->>S: 启动持久任务，产生带序列号的事件
    P-->>N: 推送事件至 event_seq=42
    N-->>B: 顺序回写至 event_seq=42
    Note over N,P: 私网连接中断，浏览器连接仍可处理心跳和在线状态
    P->>S: Python 进程仍运行时继续执行和写事件
    N->>P: 重连并发送 resume_generation，last_event_seq=42
    P->>S: 读取同一任务的事件和状态
    P-->>N: 补发 43 起的持久事件，再接实时事件
    N-->>B: 在原公网 WebSocket 继续推送
```

1. **上游建连与身份。** 每条已登录浏览器连接在首个需转发的 Agent 消息到达时，通过 Nacos 选择一个健康 Python 实例，按需建立一条私网连接。存活期间沿用这个实例，重连时才重新选择。HTTP 登录仍由 Java 签发，过渡期 Netty 向受信 Python 上游传递现有 `wild_session` Cookie，Python 通过共享 Redis、MySQL 验证同一凭据及会话权限。原始 Cookie 只在该浏览器 Channel 的私有桥接上下文用于上游握手，关闭时清理，跨节点连接注册表只存摘要。Python 的 Presence 在桥接部署中关闭，避免上游连接被重复计入在线人数。
2. **两段独立保活。** 浏览器发送的 `ping` 由 Netty 直接回复。Netty 向已建连的 Python 定时发送现有协议的 JSON `ping`，Python 当前应用心跳在收到文本帧时刷新。上游 `pong` 和超时消息由 Netty 消费，避免 Python 链路闪断时误把公网连接标记为断开。浏览器主动离开、会话撤销或 Channel 超时后，关闭对应上游并清理订阅。
3. **只有上游断开。** Netty 保持浏览器连接，使用退避重连，并按活跃的 `session_id/request_id` 发送 `resume_generation`。`last_event_seq` 取该浏览器 Channel 已按序写出的最后一个持久事件，保留原 `event_seq`，允许按原序重放，遇到序号缺口从最后连续序号补齐。Python 返回的 `generation_resumed.last_event_seq` 是任务的最新序号，不能当成浏览器已收到的进度。切换上游后忽略旧连接的迟到事件。首次请求是否送达不明确时，先用原 `request_id` 查恢复，确认任务不存在后保留现有 `generation_not_found` 流程，由前端按原 ID 重发一次。Netty 不重新提交生成或扣费。未发出的新命令有有界等待和明确失败反馈。
4. **浏览器连接也断开。** 浏览器沿用 `agentBridge.ts` 的重连逻辑，将自己的 `last_event_seq` 与原任务标识发给新 Netty 实例，再由它转发到 Python。恢复以浏览器发出的游标为准，Netty 的本地连接状态无需跨实例迁移。`stop_generation` 继续使用原任务标识，重连后仍能停止对应任务。
5. **任务续跑与可恢复范围。** Python 现有 `detach` 只解除 WebSocket 订阅，任务可在后台继续。多 Python 实例切换使用同一套持久任务库、事件库、检查点和 Redis 通知/租约。Python 进程故障时依赖现有恢复与任务校验机制，恢复时间取决于健康实例和作业状态。已有持久事件可补发，纯实时且未落库的增量输出可能缺失，任务终态和产物仍以持久化结果为准。

联合验收至少覆盖以下场景。

- 关闭 Java 到 Python 的连接，浏览器原 Channel 保持可用，在线人数和 `pong` 正常。重连后同一 `request_id` 补齐断线期间的持久事件，任务与 AI 额度均只记一次。
- 在生成中切换 Python 实例，验证历史补发和实时事件交接、终态、产物、停止指令及重复事件去重。确认暂时没有健康 Python 实例时，Java 的 HTTP 和在线状态仍可用。
- 关闭浏览器到 Netty 的连接，并让浏览器连到另一台 Java，验证其自带游标能恢复旧任务。关闭一个标签页不会清除同一账号其他标签页的在线记录。
- 两个账号并行生成，验证各自的认证、会话和任务路由。一个账号或 Token 被撤销时，失效连接与其上游被回收，其他用户继续在线。使用现有 Python 封禁协作完成该账号任务的停止。

正式切流前需要完成的接口交接

1. **账号与会话变更。** 现有 Python 封禁或删除用户会调用 `stop_account_jobs`，删除会话会调用 `delete_session_jobs` 并清理检查点。Java 第一阶段拥有账号和会话非 AI 操作，在接入真实任务前实现权限、锁和级联规则。共享已有 Agent 数据时，如会话还有生成记录而清理通道未接通，拒绝该次破坏性删除并返回明确错误。联调后由 Java 通知 Python 停止或清理任务，确认清理后再完成关联业务删除。保持现有会话级锁和失败可重试语义。
2. **生成结果写入与 AI 额度。** 现有 Python 生成器会直接写业务蓝图并扣 AI 额度。切流时将业务写入收敛到 Java 的受信接口，Python 继续保留任务、事件、设计和检查点。现有 `verify_ai_edit` 会用真实生成事件核验前端回传的补丁并豁免手动额度。联合部署前由 Python 提供可校验结果，Java 对会话、任务、内容和操作 ID 验证并落库。仅靠 `patch_` 前缀无法获得豁免。跨服务请求失败须可重试，避免重复扣费或写入。
3. **代理切换。** 当前 `wild-web/nginx.conf` 将业务 HTTP 与 WebSocket 都发往 Python。第一阶段保留当前线上入口，使用隔离路由或测试环境联调。确认业务 HTTP、Agent HTTP、WebSocket 和双方 readiness 后再按路由表切换，验证现有浏览器无需改变公开地址即可登录、读写、生成、断线恢复和停止任务。

## 8. 实现时的源码对照

| 范围 | 本地源码入口 |
| --- | --- |
| Python 路由装配与 Agent 接口 | `WildAgent/wild-server/app/bootstrap/app_factory.py`、`wild-server/main.py`、`wild-server/integration/api/` |
| 全部业务 HTTP 契约 | `wild-server/app/api/http/{auth,sessions,blueprints,admin,assets,item_catalog}.py`，`app/api/dependencies.py`、`app/api/middleware.py`、`app/api/exception_handlers.py` |
| 业务、事务、存储 | `wild-server/app/application/`、`app/infrastructure/persistence/repositories/`、`app/infrastructure/storage/`、`db/schema.sql` |
| 账号与 Redis 跨语言兼容 | `wild-server/app/application/accounts.py`、`app/domain/usage.py`、`app/infrastructure/redis/`、`config.py` |
| WebSocket 与前端请求 | `wild-server/integration/api/websocket.py`、`app/api/websocket/`、`app/application/presence.py`、`common/websocket.py`，以及 `wild-web/src/agent/agentBridge.ts`、`wild-web/src/views/WorkbenchView.vue`、`wild-web/src/stores/`、`wild-web/src/components/admin/` |
| 生成接入边界 | `wild-server/integration/generation/{jobs,runner,delivery}.py`、`wild-server/integration/ai_edits.py` |
| Java 结构参考 | `IM-SpringCloud/im-auth/src/main/java/com/zzzlew/controller/UserController.java`、`server/UserService.java`、`server/impl/UserServiceImpl.java`、`mapper/UserMapper.java`、`im-auth/src/main/resources/mapper/UserMapper.xml` |
