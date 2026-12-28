# scaffold-app · 脚手架独立实例

[验收记录](ACCEPTANCE.md) · [源码](../../systems/scaffold-app/) · [后端](backend/README.md) · [管理端](frontend/README.md) · [接口](contracts/README.md) · [通用设计](../scaffold/README.md)

[数据库现状](DATABASE.md) · [数据库改造设计](DATABASE_REDESIGN.md)　实例负责实际建库、初始化、升级和验收。通用设计目录的建表草案仅供参考。

本系统独立管理成员、角色、权限、菜单、操作审计和[数据字典](backend/dictionary-design.md)。启用新版本前须按[字典增量与回退](DATABASE.md#字典增量与回退)完成安装。唯一浏览器调用方为本站 SPA。系统内扩展通过本地门面复用授权，当前不安装内容模块。后端由 `gateway/`、`server/`、`common/` 和 `module/` 组成，模块职责与启动命令见[后端说明](backend/README.md)。

## 认证接入

按[中心 v1 契约](../auth-center/contracts.md)登记系统 `scaffold-app`、公共客户端 `scaffold-app-web`、受众 `scaffold-app-api` 与机密客户端 `scaffold-app-introspection`。后端密钥配置项为 `app.introspection-secret`，仅在后端私有配置填写。中心本地发行方 `https://localhost:8443`，可信 JWKS 位于该发行方的 `/oauth2/jwks`。需本机浏览器和 JVM 信任本地证书。

本地 HTTPS 入口使用 `https://localhost:5174/`，精确回调为 `https://localhost:5174/oauth/callback`。授权码加 PKCE S256，申请 `openid profile scaffold-app.api`。完整成员管理需同时为 SPA 开通 `directory.read` 和为资源服务器开启目录。本地未开通时仍可首登建档和按 ID 查询。首次建档、引导和所有管理读写逐次内省。其余本人上下文按本地身份状态核验。中心撤销后普通请求可能继续有效至令牌过期。

## 运行

按[环境记录](../standards/local-env.md)检查 MySQL、Redis、Nacos，再接通认证中心，依次启动主服务、网关、前端。先完成系统和客户端配置、准入与受控 SQL 初始化，再通过真实登录完成一次性引导。验收按[独立验收表](../scaffold/RBAC.md#独立验收)执行。
