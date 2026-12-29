# scaffold-app 管理 API

[系统说明](../README.md) · [通用契约](../../scaffold/contracts/README.md) · [认证中心 v1](../../auth-center/contracts.md)

[对象存储接口与示例](../oss/contracts.md)使用独立前缀 `/api/scaffold-app/v1/oss`，在同一份 [OpenAPI](openapi.yaml) 中按路径指定。下文系统管理路径沿用原前缀。

本系统前缀为 `/api/scaffold-app/v1/system`。调用方为本站 SPA，使用 Bearer 访问令牌和 `scaffold-app.api`。所有受保护请求逐次内省。所有本地主键及引用 ID 均使用 18 位十进制字符串（`^[1-9][0-9]{17}$`，例如 `"202612270905030042"`），服务端在转换前严格拒绝无引号 JSON 数字及科学计数法；版本字段（字符串正整数）、权限码、中心主体 `sub` 与复合审计目标沿用各自契约，时间为 UTC。管理写入需要原因，无自动重放。

`GET /me` 的 `roles` 包含一个本站内置角色和当前启用的附加角色。`permissions` 返回有效权限码，导航仅返回可见入口。成员记录的 `roles` 只含本地附加绑定。管理员另见 `systemRole`，未获准入时省略。目录的 `enrolled` 区分已建档和待首登。`pendingEnabled` 表示待确认动作，按[启停恢复](../backend/README.md#成员启停与恢复)处理。有效权限按权限码汇总来源与范围。

中心契约以[认证中心定义](../../auth-center/contracts.md)为准。401 清理会话，403 更新授权，409 与 412 需核对并重新确认。503 不沿用失效身份。扩展使用统一授权门面，ADMIN 覆盖本站活动权限的全部范围，禁用模块、未登记路由及不存在的资源仍拒绝。

[OpenAPI 3.1.1](openapi.yaml) 为本实例字段与方法的唯一入口。请求首批不传 cursor，后续沿用过滤条件及 nextCursor，末页省略。删除操作在 JSON 请求体提交原因。版本使用详情响应的 ETag 原值。目录关闭时使用本地 ID，中心成功返回但缺项显示“不可用用户”，依赖故障按 503 处理，用户访问令牌失效按 401 处理。

## 业务扩展检查

1. 在业务模块实现 `com.projectai.scaffoldapp.module.system.api.Extension`，返回稳定模块名、启停开关、页面、权限、允许范围与可选固定角色。先通过新增受控 SQL 同步 CODE 定义和固定规则。对已存在的 MENU 码只接入同页同用途，检查已有范围与角色。新增权限默认零分配。
2. 在 `/api/scaffold-app/v1/<module>` 对每个方法声明 `@Guard`，使用 PUBLIC、AUTHENTICATED 或 PERMISSION。公开端点仅允许逐项登记的固定路径。多项权限明确 ALL 或 ANY。风险级别不跳过内省。无效登记拒绝启动。
3. 从 actor 取得成员，关键写入、后台执行和下载前通过 Access.current 重取当前授权。按操作调用 Identity.scopes 获取范围，业务模块在自己的 SQL 中先过滤再计数、分页和导出。对象检查用 ResourceAccess.permits，变更归属核对原目标与新目标，另验业务前态。自定义范围声明模块前缀，Resolver.lock 与目标删除使用同一行锁，删除事务内调用 Access.ensureUnreferenced。
4. 先关闭扩展并验证基础管理页，再清理其菜单、绑定、授权和模块声明，保留历史审计。接口、菜单及权限码不得复用于其他含义。前端在 pages 路由清单中显式登记并接入控件，禁止从权限码推断接口。

## 数据字典

在上述前缀的 `/dictionaries` 下提供 [OpenAPI 操作](openapi.yaml)。操作均须实时内省，管理写仅限中心明确授予本站的 ADMIN 且同时拥有查询及维护权。引用检查失败时不允许用缓存计数放行。

| 操作 | 权限与约定 |
| --- | --- |
| 查询、详情、引用、导出 | `sys.dictionary.read`。列表按 ID 升序，每页 1–100 条。详情返回整套未退役项，按稳定值关联父项，响应 ETag 为字典整体版本 |
| 创建、复制、编辑、启停、退役、项维护、导入 | 另须 `sys.dictionary.write`。除新建外均传原始 If-Match，复制核对来源。原因 1–200 字。成功返回字典 ID 和版本，重新取详情 |
| 变更记录 | 另须 `sys.audit.read`。按目标字典限定，按 ID 降序游标分页 |
| POST options | 只读。按 `模块.资源.字段` 逐项校验对应页面查询权，不要求管理权限。混入未登记或越权字段整批 403。示例 `{"fields":["sys.member.enabled","sys.role.roleType"]}` |

项保存传 `option`、`makeDefault`、`reason`。编辑时值不可改。标签和颜色等约束见[数据字典设计](../backend/dictionary-design.md)。导出为选项数组，根项 parent 为空，子项填父值。导入示例 `{"items":[{"label":"等级一","value":"01","sort":10,"color":"blue","enabled":true}],"reason":"新增等级"}`。仅追加，单批最多 100，整套未退役不超过 500。无 ID、默认、引用及历史。缺版本 428、旧版 412，409 示例 `{"code":"STATE_CONFLICT","message":"存在引用、重复值或状态冲突，请检查后重试","traceId":"example"}`。失败后人工核对，不重放写入。
