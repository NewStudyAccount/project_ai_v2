# 认证中心数据库改造与安装设计

[系统说明](README.md) · [数据模型](DATA_MODEL.md) · [接入契约](contracts.md) · [数据库规范](../../DATABASE_STANDARD.md)

本次采用空库全量安装方案：直接使用全新的 [schema.sql](backend/schema.sql) 与 [init.sql](backend/init.sql) 从空库建表和预置初始化，不保留历史 Flyway 迁移与旧版升级脚本。本版在原 17 表方案基础上进一步移除了 `ac_activation_code` 与 `ac_admin_guard`，目标结构为 **14 张应用表 + 1 张 `id_sequence`（共 15 张表）、零物理外键、17 项服务层逻辑引用校验**，构建、运行与测试均彻底禁用 Flyway。

## 1. 主键与业务标识

全部 15 张表均按[统一发号规则](../../DATABASE_STANDARD.md)独立分配 18 位 `id BIGINT UNSIGNED`。新建用户、系统、逻辑会话、注册客户端、授权和审计事件时，将主记录 18 位 ID 的十进制字符串作为对应业务标识；从表另取独立主键，通过业务标识关联主记录。API 按[防精度丢失规范](../../DATABASE_STANDARD.md)全程以字符串收发 18 位 ID，拒绝无引号数字。

| 表 | 非空唯一业务键 | 写入点与约束 |
| --- | --- | --- |
| `ac_user` | `user_id` | `Accounts` 创建 `ACTIVE` 账号（或 `init.sql` 预置首位管理员），`user_id` 作为 OIDC `sub` 与管理/目录 ID |
| `ac_user_profile`、`ac_user_credential` | 各自的 `user_id` | 建号同事务分别分配独立主键，与 `ac_user` 保持 1:1（停用保留凭据） |
| `ac_system` | `system_id` | `Access` 保留 `system_key` 唯一（禁 `auth-center`）及版本 |
| `ac_user_system_access` | `(user_id, system_id)` | 首次授予分配 ID，撤销与重授原地更新并递增版本，保留目录索引 |
| `oauth2_registered_client` | `registered_client_id` | 本地 `RegisteredClientRepository` 适配器读写，保留内部 ID 与协议 `client_id` 各自唯一 |
| `ac_client_binding` | `registered_client_id` | 保留用途约束及生成列 `spa_system_id` 唯一 |
| `ac_sso_session`、`ac_session_cleanup` | 各自的 `sso_session_id` | `Sessions` 保留会话指纹唯一，每会话至多一项清理任务 |
| `oauth2_authorization`、`ac_authorization_binding` | 各自的 `authorization_id` | 授权行解析主键，绑定行独立取号，保存安全版本与准入版本快照 |
| `ac_token_fingerprint` | `token_fingerprint BINARY(32)` | 访问与刷新令牌两行分别取号，按指纹检索、轮换与检测重用 |
| `ac_audit_event`、`ac_audit_retry` | 各自的 `event_id` | 补记队列独立取行主键，补记入主表复用原事件号主键，冲突幂等核对 |

### 1.1 单体发号器实现（`DateTimeIdGenerator`）

在 `auth-center/src/main/java/com/projectai/authcenter/config/id/` 维护独立 3 连接池访问主库 `id_sequence`（总等待预算 2s、取连接 600ms、锁等待 1s），提供 `nextId()`、`nextIdStr()` 与 `nextIds(int count)`。发号事务独立于业务事务提交，业务回滚允许跳号、严禁回拨重发或进程内计数器替代。

**示例写入路径（`Accounts.create`）**：建号时一次取 3 个号（用户、资料、凭据）同事务写入，若有初始系统准入则按目标系统数另取号并按版本 1 授予。

## 2. 接管 17 项逻辑引用校验

移除物理外键后，由各所属模块与跨模块编排服务在事务内按固定锁序（用户 → 系统 → 客户端 → 准入 → 会话 → 授权 → 令牌）校验存在性、状态与归属，并用 [check-references.sql](backend/check-references.sql) 定期巡检（17 项 `missing_count` 均须为 0）。

| 引用方 | 条数 | 写入或清理时必须校验 |
| --- | ---: | --- |
| `ac_user_profile`、`ac_user_credential` | 2 | 对应 `ac_user` 存在，建号同事务原子写入，停用不删除凭据 |
| `ac_user_system_access` | 3 | 用户、系统、变更人存在；禁止为停用账号授予准入；撤销原地更新状态与版本 |
| `ac_client_binding` | 2 | 注册客户端存在；业务客户端归属有效系统，`CENTER_SPA` 系统为空 |
| `ac_sso_session`、`ac_session_cleanup` | 2 | 会话归属有效用户；待办指向会话；待办或授权未清完不得清理会话 |
| `oauth2_authorization` | 2 | 注册客户端存在，`principal_name` 指向同一用户 |
| `ac_authorization_binding` | 5 | 授权、会话、客户端绑定、用户一致；业务 SPA 额外校验 `(user_id, system_id)` 准入与版本 |
| `ac_token_fingerprint` | 1 | 授权绑定存在且满足签发条件；仍有指纹时禁止清理授权绑定 |

## 3. 空库安装与启动只读校验

1. **执行建表脚本**：在认证中心专属空库执行 [schema.sql](backend/schema.sql)，核对 15 张表、全部唯一/检查约束与零物理外键。
2. **执行预置初始化**：按部署环境替换 [init.sql](backend/init.sql) 顶部的初始管理员登录名、展示名、Argon2id 密码哈希及 `CENTER_SPA` 回调地址（或由外部受控运维脚本注入变量）并执行。脚本在空库中通过 `id_sequence` 规范取号，原子预置发号器单例、首位 `ACTIVE` 中心管理员（含资料与凭据）、`center-web` 注册客户端与 `CENTER_SPA` 绑定，以及 `ADMIN_PREPROVISION` 审计事件。重复执行 `init.sql` 不会覆盖已有账号、客户端或重置末号。
3. **启动只读检查**：禁用 `spring.sql.init` 与 Flyway。应用启动时只读核验：15 张表齐全、物理外键数为 0、`id_sequence` 单例存在、至少存在 1 位 `ACTIVE` 中心管理员、存在且启用了 `CENTER_SPA` 客户端绑定；任一项不满足即拒绝启动。
4. **验证引用与业务接入**：执行 [check-references.sql](backend/check-references.sql) 确认 17 项缺失数为 0；登录后在管理后台登记并启用各业务系统（如 `scaffold-app`）、SPA 与资源服务器。
