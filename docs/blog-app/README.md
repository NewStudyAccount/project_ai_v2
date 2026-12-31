# blog-app · 博客业务系统

[交互原型](prototype/index.html) · [业务与架构设计](design.md) · [数据库设计与 ER 图](database.md) · [系统清单](../../systems/README.md) · [技术栈规范](../standards/tech-stack.md)

`blog-app` 是基于 `systems/scaffold-app` 脚手架复制演进的首套独立业务系统，定位为**管理后台一体化博客内容平台**（含 Markdown 撰稿、分栏实时预览、目录大纲、文章阅读预览、多级树形分类、标签管理，并完整复用脚手架 RBAC、数据字典、操作审计与对象存储能力）。

> [!IMPORTANT]
> **系统隔离原则**：`blog-app` 的源码、数据库、Nacos 分组、缓存键前缀与认证客户端完全独立，实施时由 `systems/scaffold-app` 复制重命名而来，**严禁修改 `systems/scaffold-app/` 及 `docs/scaffold-app/` 中的任何内容**。

## 1. 系统标识与环境规划

| 配置项 | 规划值 | 说明 |
| --- | --- | --- |
| 系统标识 | `blog-app` | 用于目录、Maven 坐标、服务名、API 前缀与认证登记 |
| 源码目录 | `systems/blog-app/` | 独立 `frontend/` 与 `backend/` |
| Java 根包 | `com.projectai.blogapp` | 去掉连字符，各子模块目录与 `artifactId` 一致 |
| HTTP API 前缀 | `/api/blog-app/` | 统一使用 HTTP，遵循[应用通信协议](../standards/tech-stack.md#6-应用通信协议) |
| 前端开发端口 | `http://localhost:5175/` | 精确回调 `http://localhost:5175/oauth/callback` |
| 网关服务与端口 | `blog-app-gateway` / `18200` | WebFlux / Netty，转发 `/api/blog-app/**` 至 `lb://blog-app-server` |
| 主服务与端口 | `blog-app-server` / `18201` | 聚合 `system`、`audit`、`oss` 与新增 `blog` 四个业务域 |
| Nacos 命名空间 / Group | `local` / `BLOG_APP_GROUP` | Data ID：`blog-app-gateway.yaml`、`blog-app-server.yaml` |
| 专属 MySQL 库 | `blog_app` | `utf8mb4` / `utf8mb4_0900_ai_ci`、UTC 时区、零物理外键、禁 Flyway |
| Redis 限流键前缀 | `local:blog-app:gw:rate:` | 无 ACL 用户名时省略 `username` |

## 2. 认证中心接入规划

按[统一认证中心 v1 契约](../auth-center/contracts.md)独立登记：

- 系统标识：`blog-app`
- 公共客户端（SPA）：`blog-app-web`（授权码 + PKCE `S256`，申请 `openid profile blog-app.api`）
- 资源受众：`blog-app-api`
- 机密内省客户端：`blog-app-introspection`（凭据统一维护在 Nacos `blog-app-server.yaml`）
- 发行方与 JWKS：`http://localhost:8443` 及 `http://localhost:8443/oauth2/jwks`

## 3. 文档导航

| 文档 | 内容说明 | 状态 |
| --- | --- | --- |
| [prototype/index.html](prototype/index.html) · [prototype/home.html](prototype/home.html) | 可离线打开的完整交互原型（博客全模块与管理端统计看板首页） | 已确认 |
| [design.md](design.md) | 博客业务域划分、页面路由、状态机、层级分类与标签规则、Markdown 组件与 OSS 协同、权限清单 | 已完成 |
| [database.md](database.md) | 博客业务数据库 ER 图、4 张新增表 DDL 约束、事务锁序与 OSS 引用协同规则 | 已完成 |
| [backend/README.md](backend/README.md) · [schema.sql](backend/schema.sql) · [init.sql](backend/init.sql) | 后端模块与表归属、19 张表受控 DDL 与 87 条初始种子 | 已完成 |
| [frontend/README.md](frontend/README.md) | 管理端博客模块路由、源码职责与 `md-editor-v3` 集成说明 | 已完成 |
| [contracts/openapi.yaml](contracts/openapi.yaml) | 博客业务域 OpenAPI 3.1.1 接口契约 | 已完成 |
