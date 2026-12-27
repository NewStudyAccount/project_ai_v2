# scaffold-app 管理 API

[系统说明](../README.md) · [通用契约](../../scaffold/contracts/README.md) · [认证中心 v1](../../auth-center/contracts.md)

本系统前缀为 `/api/scaffold-app/v1/system`。调用方为本站 SPA，使用 Bearer 访问令牌和 `scaffold-app.api`。除已建档且无需引导的本人上下文外，管理端操作逐次内省。所有本地主键及引用 ID 均使用 18 位十进制字符串（`^[1-9][0-9]{17}$`，例如 `"202612270905030042"`），服务端在转换前严格拒绝无引号 JSON 数字及科学计数法；版本字段（字符串正整数）、权限码、中心主体 `sub` 与复合审计目标沿用各自契约，时间为 UTC。管理写入需要原因，无自动重放。

[OpenAPI 3.1.1](openapi.yaml) 为本实例字段与方法的唯一入口。请求首批不传 cursor，后续沿用过滤条件及 nextCursor，末页省略。删除操作在 JSON 请求体提交原因。版本使用详情响应的 ETag 原值。目录关闭时使用本地 ID，中心成功返回但缺项显示“不可用用户”，依赖故障按 503 处理，用户访问令牌失效按 401 处理。

## 业务扩展检查

1. 在业务模块实现 `modules.rbac.facade.Extension`，返回稳定模块名、启停开关、页面、权限、允许范围与可选固定角色。先通过新增受控 SQL 同步 CODE 定义和固定规则。对已存在的 MENU 码只接入同页同用途，检查已有范围与角色。新增权限默认零分配。
2. 在 `/api/scaffold-app/v1/<module>` 对每个方法声明 `@Guard`，使用 PUBLIC、AUTHENTICATED 或 PERMISSION。公开端点仅允许逐项登记的固定路径。多项权限明确 ALL 或 ANY。未显式降级或任一权限为敏感时实时内省。无效登记拒绝启动。
3. 从 actor 取得成员，关键写入、后台执行和下载前通过 Access.current 重取当前授权。按操作调用 Identity.scopes 获取范围，业务模块在自己的 SQL 中先过滤再计数、分页和导出。对象检查用 ResourceAccess.permits，变更归属核对原目标与新目标，另验业务前态。自定义范围声明模块前缀，Resolver.lock 与目标删除使用同一行锁，删除事务内调用 Access.ensureUnreferenced。
4. 先关闭扩展并验证基础管理页，再清理其菜单、绑定、授权和模块声明，保留历史审计。接口、菜单及权限码不得复用于其他含义。前端在 pages 路由清单中显式登记并接入控件，禁止从权限码推断接口。
