## Purpose

定义 `blog-app` 作为首个从 `scaffold-app` 复制演进的独立业务系统所需满足的系统隔离、统一认证接入、网关转发、脚手架底座复用及启动数据库守护校验行为，确保新系统独立运行且不影响既有脚手架实例与认证中心。

## ADDED Requirements

### Requirement: 独立业务系统隔离与零侵扰复制
The system SHALL 作为独立业务系统部署在 `systems/blog-app/` 与 `docs/blog-app/`，拥有独立的 Maven 坐标、Java 根包、端口、HTTP API 前缀（`/api/blog-app/`）、Nacos 分组（`BLOG_APP_GROUP`）、Redis 限流键前缀（`<env>:blog-app:gw:rate:`）及专属 MySQL 逻辑库（`blog_app`），并 MUST NOT 修改 `systems/scaffold-app/` 或 `docs/scaffold-app/` 的任何内容。

#### Scenario: 独立工程与基础组件配置隔离
- **WHEN** 检出仓库并检查 `systems/blog-app/`、`systems/scaffold-app/` 及系统配置
- **THEN** `systems/blog-app/` 内全部模块目录名与完整 `artifactId` 均以 `blog-app-` 开头，前端、网关、主服务分别使用端口 `5175`、`18200`、`18201` 且统一通过 HTTP 通信，`systems/scaffold-app/` 与 `docs/scaffold-app/` 保持未修改状态

### Requirement: 统一认证接入与逐次内省鉴权
The system SHALL 通过 HTTP 接入统一认证中心（`blog-app-web` 授权码 + PKCE、`blog-app-api` 受众、`blog-app-introspection` 内省客户端），网关 MUST 原样透传 `Authorization: Bearer` 令牌与 `X-Request-Id`，主服务 MUST 对所有受保护请求执行本地 JWT 验签、实时内省核验及本系统成员权限授权，且 SHALL NOT 缓存内省结果或降级放行。

#### Scenario: 有效令牌与权限校验通过
- **WHEN** 已在认证中心准入且具备对应 `blog.*` 权限的成员携带有效访问令牌请求 `/api/blog-app/v1/**`
- **THEN** 网关转发至 `blog-app-server`，主服务完成本地验签、认证中心内省及本地角色授权后返回受保护响应，并附加 `Cache-Control: no-store`

#### Scenario: 权限不足或认证依赖故障拒绝写入
- **WHEN** 仅具只读权限的成员发起写请求，或认证中心内省不可用、内省凭据未配置
- **THEN** 权限不足时返回 `403`，认证依赖故障返回 `503`，且系统 MUST NOT 执行任何数据库或对象存储写入

### Requirement: 脚手架底座能力复用与启动守护校验
The system SHALL 完整保留源自脚手架的成员、角色、权限目录、菜单、数据字典、操作审计及对象存储能力，并在主服务启动时通过 `SchemaRequirement` 校验全部 19 张表（含 4 张 `blog_*` 表）、全库零物理外键与 18 位主键发号状态。

#### Scenario: 缺失博客表或存在物理外键时阻止启动
- **WHEN** `blog-app-server` 连接到未执行完整 `schema.sql` 或存在非法外键约束的数据库启动
- **THEN** 启动守护校验立即失败并中止应用启动，日志输出缺失表或违规约束明细

### Requirement: 18 位时间序列主键与字符串接口传输
The system SHALL 对全部自建博客业务表使用同库 `id_sequence` 分配的 18 位 `BIGINT UNSIGNED` 主键，在 OpenAPI 契约、HTTP JSON 载荷、URL 路径及前端类型中 MUST 全程以字符串形式传输和校验，并拒绝数字类型的 JSON ID。

#### Scenario: 请求体传入数字类型 ID 被拒绝
- **WHEN** 客户端提交创建或更新博客资源的 JSON 请求体，其中 `categoryId`、`parentId` 或 `coverFileId` 为 JSON 数字而非字符串
- **THEN** 服务端拒绝该请求并返回 `400` 统一错误体（包含 `code`、`message`、`traceId`）
