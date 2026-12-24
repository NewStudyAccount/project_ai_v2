# 认证中心数据模型

[后端目录](README.md) · [会话规则](../DESIGN.md) · [管理接口](../contracts/openapi/openapi.yaml)

以下为逻辑模型，供生成迁移与 Mapper 时使用。除协议框架专用字段外，标识使用不透明字符串，时间为 UTC，关系字段建立索引。可变记录带 `version` 和更新时间，授权状态变更与审计在同一事务提交。

## MySQL 8

| 表 | 关键字段与约束 | 职责 |
| --- | --- | --- |
| `ac_user` | `id` 主键，`login_normalized` 唯一，`display_name, password_hash, status, is_admin, security_version` | 账号。`id` 即不可重用的 OIDC `sub`，账号名变更不影响关联 |
| `ac_activation` | `id, user_id, code_hash, purpose, expires_at, used_at, invalidated_at` | 激活和重置。每个用户最多一条可用记录 |
| `ac_system` | `id` 主键，`system_key` 唯一，`name, entry_url, status, security_version` | 业务系统。状态为 `ENABLED` 或 `DISABLED` |
| `ac_client` | `id, system_id, client_id, secret_hash, status`，`client_id` 唯一 | 机密客户端，首期每环境每系统一个，映射 RegisteredClient |
| `ac_redirect_uri` | `client_id, uri` 联合唯一，按完整字符串精确匹配 | 登录回调白名单，禁用通配符 |
| `ac_access` | `user_id, system_id` 联合主键，`granted, version, operator_id, updated_at` | 用户准入。缺失即拒绝，撤销保留行并递增版本 |
| `ac_session` | `id, user_id, security_version, created_at, expires_at, revoked_at`，索引 `(user_id, revoked_at)` | 一次浏览器登录的逻辑会话。ID 仅作关联，不能直接作为 Cookie 凭据 |
| `ac_grant` | `id, session_id, client_id, access_version, system_version, expires_at, revoked_at` | 每次客户端授权关联中心会话、客户端和准入快照 |
| `ac_token` | `id, grant_id, kind, token_digest, expires_at, consumed_at, ciphertext`，摘要唯一 | 授权码、访问令牌和刷新链，保留消费记录用于识别旧令牌重用 |
| `ac_audit` | `id, occurred_at, actor_id, action, target_id, result, trace_id`，按时间和对象索引 | 登录、失败、发码、准入、停用、退出、撤销事件。禁止记录明文输入和凭据 |

```mermaid
erDiagram
    AC_USER ||--o{ AC_ACCESS : receives
    AC_SYSTEM ||--o{ AC_ACCESS : grants
    AC_SYSTEM ||--o{ AC_CLIENT : registers
    AC_CLIENT ||--o{ AC_REDIRECT_URI : allows
    AC_USER ||--o{ AC_ACTIVATION : activates
    AC_USER ||--o{ AC_SESSION : starts
    AC_SESSION ||--o{ AC_GRANT : links
    AC_CLIENT ||--o{ AC_GRANT : requests
    AC_GRANT ||--o{ AC_TOKEN : issues
```

接入系统与回调地址首期通过受审计的部署流程登记。管理员界面允许查看系统、分配用户准入，不能任意修改回调地址。中心管理员是内部管理标志，业务角色、菜单、组织数据范围保存在各业务系统。

## 一致性与失效

- 账号名首期采用小写英文、数字、点、短横线和下划线，长度 3 至 64。创建时去除首尾空白并统一小写后检查唯一性，密码不作这种处理。
- 激活和重发时锁定用户行。仅在账号待激活、激活码未过期且未使用时原子消费，写入密码哈希并启用账号。停用、重置和发码相互串行。创建、更新和发码均维护账号记录的并发版本，区别于仅在凭据失效时递增的安全版本。
- 撤销准入递增 `ac_access.version`，停用系统递增系统安全版本，重置或停用账号递增用户安全版本。停用账号同时撤销其准入。重新授予或启用不能回退版本。
- 在授权、换码、续期和令牌检查中校验实时状态及相关版本。即使 Redis 清理延迟，旧版本仍失效。中心网页和管理接口每次也要检查当前账号与中心会话，不能仅依赖缓存中的管理员标志。
- 使用 Spring Authorization Server 存储扩展适配上述逻辑模型。关联记录需同时保留框架要求的授权属性、PKCE 信息、授权范围与令牌元数据。检索用摘要，需恢复的敏感内容按受控密钥加密。旧刷新令牌摘要保留至对应授权到期。
- 授权码消费、刷新令牌轮换采用条件更新和事务。一个授权内的多次刷新须串行。授权撤销后，即使刷新请求并发完成，新令牌也必须被检查为无效。

## Redis

| 逻辑命名空间 | 内容 | 到期与恢复 |
| --- | --- | --- |
| `<环境>:auth-center:session` | Spring Session 的中心登录上下文 | 按中心会话剩余时间限制，缺失时重新登录 |
| `<环境>:auth-center:request` | 短期授权请求与恢复上下文 | 5 分钟，按浏览器和请求区分 |
| `<环境>:auth-center:limit` | 登录、激活失败计数 | 按窗口过期，账号和来源分别统计 |

Redis 中只放中心拥有的状态。每个业务后端独立维护自己的 Spring Session、授权请求和服务端令牌存储，使用各自命名空间和访问凭据。令牌检查以 MySQL 中的授权链和状态为准。中心 Cookie 丢失时不能仅凭逻辑会话 ID 恢复登录。
