# scaffold-app · 脚手架独立实例

[验收记录](ACCEPTANCE.md) · [源码](../../systems/scaffold-app/) · [后端](backend/README.md) · [管理端](frontend/README.md) · [接口](contracts/README.md) · [通用设计](../scaffold/README.md)

[数据库现状](DATABASE.md) · [数据库改造设计](DATABASE_REDESIGN.md)　实例负责实际建库、初始化、升级和验收。通用设计目录的建表草案仅供参考。

[对象存储设计](oss/README.md) · [文件管理与存储配置原型](oss/oss.html) · [数据库与事务](oss/database.md) · [接口示例](oss/contracts.md)　原型已确认，已接入管理端与后端，联调结果待验证。

本系统独立管理成员、角色、权限、菜单、操作审计和[数据字典](backend/dictionary-design.md)。启用新版本前须按[全新安装](DATABASE.md)完成安装。唯一浏览器调用方为本站 SPA。系统内扩展通过本地门面复用授权，当前不安装内容模块。后端由 `scaffold-app-gateway/`、`scaffold-app-server/`、`scaffold-app-common/` 和 `scaffold-app-module/` 组成，模块职责与启动命令见[后端说明](backend/README.md)。

## 认证接入

按[中心 v1 契约](../auth-center/contracts.md)登记系统 `scaffold-app`、公共客户端 `scaffold-app-web`、受众 `scaffold-app-api` 与机密客户端 `scaffold-app-introspection`。主服务的内省客户端 ID 和密钥统一在 Nacos 中维护，见[部署与轮换说明](backend/introspection-rotation.md)。中心本地发行方 `http://localhost:8443`，可信 JWKS 位于该发行方的 `/oauth2/jwks`。

本地 HTTP 入口使用 `http://localhost:5174/`，精确回调为 `http://localhost:5174/oauth/callback`。授权码加 PKCE S256，申请 `openid profile scaffold-app.api`。完整成员管理需同时为 SPA 开通 `directory.read` 和为资源服务器开启目录。本地未开通时仍可首登建档和按 ID 查询。所有受保护请求均须内省并按本站角色授权。

## 运行

按[环境记录](../standards/local-env.md)核对 MySQL、Redis、Nacos，两端独立空库完成初始化。由认证中心登记客户端并在首次启用时选择本站管理员，然后依次启动主服务、网关、前端。验收按[独立验收表](../scaffold/RBAC.md#独立验收)执行。
