# 统一认证中心 · 设计与运行说明

[项目结构](../../PROJECT_STRUCTURE.md) · [技术版本](../../TECH_STACK.md) · [业务系统清单](../../systems/README.md) · [已确认交互原型](prototype/index.html)

> **架构与数据库说明**：认证中心为单体 Spring Boot 应用（内嵌 Vue 3 SPA），数据库采用[空库全量安装](DATABASE_REDESIGN.md)（15 张表、18 位变种雪花主键、零物理外键、禁用 Flyway）。本版已移除「账号激活」「密码重置码」「应用层引导命令（`ops:bootstrap`/`ops:reissue`）」及旧版 `local-short-passwords`/固定码等临时分叉策略，首位中心管理员与中心 SPA 客户端通过 `init.sql` 或外部受控初始化脚本预置。

## 目标与核心能力

- **统一身份与准入**：内部员工使用单一账号登录所有已获准的业务系统。管理员负责开通账号（直接设定初始密码并立即可用）、维护普通员工资料与密码、分配/撤销系统准入及停用/恢复账号。业务系统独立管理角色、菜单、操作权限和数据范围。首期不开放自主注册。
- **令牌与实时校验**：业务 API 本地验证短期 JWT 访问令牌并检查本系统权限；敏感操作向认证中心实时内省（`POST /oauth2/introspect`）；刷新令牌由认证中心统一轮换与重用检测。撤销准入或修改密码后，中心立即拒绝相关续期和敏感操作，已签发 JWT 仅可能用于普通操作直至过期（最长 10 分钟）。
- **密码策略统一**：所有环境统一采用 **8 至 128 个字符**（允许空格、粘贴与密码管理器，拒绝常见/已泄露密码清单），使用 Argon2id 哈希存储。本人改密需验证当前密码；中心管理员可在后台直接为普通员工设置新密码（支持手动输入或服务端一键生成并一次性展示），改后强制撤销该员工全部设备会话和授权。

## 设计入口

| 需要了解的内容 | 设计入口 |
| --- | --- |
| 业务系统配置与接入实操指南 | [业务系统接入指南](INTEGRATION_GUIDE.md) |
| 已确认的页面布局与交互原型 | [交互原型](prototype/index.html) |
| 登录、退出、账号生命周期、续期、撤销与故障处理 | [架构和交互流程](DESIGN.md) |
| 依赖版本与技术选型 | [统一技术栈与固定版本](../../TECH_STACK.md) |
| 应用源码、模块边界、打包方式和页面路由 | [单体应用结构](APP_STRUCTURE.md) |
| MySQL 15 表、Redis 和事务边界 | [数据模型](DATA_MODEL.md) · [数据库改造设计](DATABASE_REDESIGN.md) |
| 接入参数、协议端点、管理接口和错误处理 | [接入契约](contracts.md) · [OpenAPI](contracts/openapi.yaml) |
| 跨系统联调与交付验收 | [验收清单](ACCEPTANCE.md) |

## 职责边界

| 参与方 | 负责的决定 | 维护的数据 |
| --- | --- | --- |
| 认证中心管理员 | 谁可以登录、可以进入哪些系统、普通员工初始与重置密码维护 | 账号状态、系统登记、用户与系统的准入关系、管理审计 |
| 认证中心用户中心模块 | 身份是否有效、统一账号、密码凭据和基础资料 | 用户账号、密码凭据、统一资料 |
| 认证中心其他模块 | 指定系统是否允许接入、客户端和协议授权如何处理 | 系统准入、客户端绑定、SSO 会话、授权与令牌状态 |
| 业务后端 | 本次请求能执行什么操作、能读写哪些记录 | 按 `(iss, sub)` 关联本地用户、业务角色和数据范围 |
| 业务前端 | 展示本系统允许使用的功能 | 页面状态和菜单展示，最终权限由业务后端校验 |

中心管理权限用于管理中心自身，且**中心管理员默认拥有所有已启用业务系统的准入资格**（可直接进入任意已启用系统，无需逐一授予准入）。角色分为「普通员工」和「中心管理员」两类，但管理员身份仍不自动获得业务系统内部的业务角色或数据权限，未在业务系统本地分配权限的用户默认无业务操作权限。

## 本地构建与验证

按[版本表](../../TECH_STACK.md)选择 JDK、Node 和 npm。先构建前端再打包后端，避免 JAR 缺少静态资源。

```powershell
# 1. 前端检查与构建（auth-center/ui）
Push-Location auth-center/ui
npm.cmd ci
npm.cmd run type-check
npm.cmd test
npm.cmd run build
Pop-Location

# 2. 后端检查与打包（auth-center）
Push-Location auth-center
.\mvnw.cmd clean verify
java -jar target/auth-center-0.1.0-SNAPSHOT.jar
Pop-Location
```

### 环境初始化与启动顺序

1. **空库建表与预置初始化**：核对环境、专属库与停写状态，在认证中心空库依次显式执行 [schema.sql](backend/schema.sql) 和 [init.sql](backend/init.sql)（本地默认自带测试管理员 `admin` / `Admin@123456` 与 `https://localhost:8443/oauth/callback`；非本地部署须在同一连接预先 `SET @init_admin_password_hash` 与 `@init_center_redirect_uri` 覆盖，传入非法格式哈希将显式报错中止）。核对 **15 张表**、**零物理外键**、`id_sequence` 单例、预置的 `ACTIVE` 中心管理员与 `CENTER_SPA` 客户端登记，使用 [check-references.sql](backend/check-references.sql) 确认 17 项引用缺失数均为 0。禁止在非空库重复执行建表脚本。
2. **连接与运行时配置**：本地联调按 [LOCAL_VM_ENV.md](../LOCAL_VM_ENV.md) 在 `application.yaml` 直填虚拟机 MySQL 与 Redis 连接信息；生产/部署环境通过外部化配置注入下表参数。运行账号无需 DDL 权限。
3. **启动校验**：执行 `java -jar target/auth-center-0.1.0-SNAPSHOT.jar`。应用启动阶段只读校验 15 张表、唯一约束、零外键、`id_sequence`、至少 1 位 `ACTIVE` 中心管理员及已启用的 `CENTER_SPA` 客户端，不满足即拒绝启动，禁止自动建表或自动迁移。

| 配置项 / 环境变量 | 说明 |
| --- | --- |
| `AUTH_ENVIRONMENT` | 1 至 32 位小写字母、数字或短横线，首位为字母或数字。同环境实例共用，不同环境必须隔离 |
| `AUTH_ISSUER` | 固定 HTTPS 发行方地址，不含用户信息、查询或片段 |
| `AUTH_JWKS_FILE`、`AUTH_SIGNING_KID` | 只读挂载的 RSA JWK Set 文件及当前签名密钥标识。仅当前键含私钥参数，其余为轮换公钥，严禁置于静态资源目录 |
| `AUTH_MYSQL_HOST`、`AUTH_MYSQL_PORT`、`AUTH_MYSQL_DATABASE` | 数据库主机、端口和专用库名，连接与会话时区统一 UTC |
| `AUTH_MYSQL_USER`、`AUTH_MYSQL_PASSWORD` | 数据库凭据 |
| `AUTH_REDIS_HOST`、`AUTH_REDIS_PORT` | Redis 主机和端口，连接与命令超时各 2 秒 |
| `AUTH_REDIS_USER`、`AUTH_REDIS_PASSWORD` | 按实例鉴权配置提供 |
| `AUTH_HMAC_KEY` | 环境独立、实例共享的至少 32 字节随机密钥（标准 Base64），用于限流键和指纹标识 |
| `AUTH_PASSWORD_BLOCKLIST` | 受保护的本地 UTF-8 禁用密码清单，每行一条原始密码 UTF-8 字节的 SHA-256 十六进制指纹。缺失或为空时禁止设置密码 |
| `AUTH_TRUSTED_PROXIES` | 可信反向代理 IP 或 CIDR，逗号分隔。默认仅使用直连来源 |
| `AUTH_AVATAR_ORIGINS` | 可选，逗号分隔的受信任 HTTPS 头像来源，默认不接受外部头像地址 |

Redis 键前缀为 `<环境>:auth-center:session`、`<环境>:auth-center:flow`、`<环境>:auth-center:limit`。Spring Session 空闲期 8 小时并受 MySQL 绝对截止时间约束；授权流最多 5 分钟且按浏览器绑定单次消费；限流计数从首次写入起固定窗口。Redis 连接故障必须向上报错（返回 503），不可视为已退出或计数为零。

### 账号安全与受控运维

- 凭据统一使用带版本的 Argon2id（64 MiB、3 次迭代、并行度 1）。密码明文及哈希禁止写入日志、URL 或审计详情。
- 首位管理员与 `CENTER_SPA` 完全通过 `init.sql` 或外部受控初始化脚本预置，应用层不提供 `ops:bootstrap`、`ops:reissue` 等引导命令。
- 管理员资格变更（授予/撤销中心管理员）仅允许通过受控双人核验运维命令（`ops:grant` / `ops:remove`）或受控运维流程完成，且强制保留最后一位 `ACTIVE` 中心管理员；资格变更立即撤销目标账号全部会话和授权。
- 业务系统接入顺序：管理员登录管理后台登记业务系统（默认停用）→ 登记并启用唯一业务 SPA 与至少一个资源服务器（安全交付一次性机密密钥）→ 启用系统 → 开通员工账号并授予系统准入 → 业务系统独立配置本地业务权限。

### 主键发号与故障处理

单体用独立三连接池锁定专属库 `id_sequence` 分配 18 位变种雪花主键（总等待预算 2 秒，取连接 600ms，锁等待 1 秒）。发号失败中止业务事务，禁止手动调低末号、用 Redis/随机数替代或自动重放业务。详见 [DATABASE_STANDARD.md](../../DATABASE_STANDARD.md) 与 [DATABASE_REDESIGN.md](DATABASE_REDESIGN.md)。

### 紧急撤销、会话清理与过期回收

1. **紧急撤销与审计补记**：请求生成独立 `X-Request-Id` 对应 `traceId`。审计写失败时常规变更回滚、拒绝事件独立提交；紧急撤销（含刷新令牌重用撤销）先回滚，另开事务重新核验并将撤销与脱敏补记写入 `ac_audit_retry` 一同提交。每分钟最多补记 100 项，写入主表与出队同事务。
2. **会话缓存清理与退避告警**：退出、改密、管理员改密、停用或强制退出在同一 MySQL 事务内撤销 `ac_sso_session` 与关联授权，并写入 `ac_session_cleanup`。提交后立即按索引删 Redis 登录上下文；失败按 `10s -> 20s -> 40s -> 80s -> 160s -> 320s -> 600s` 指数退避重试，连续 5 次输出错误告警。
3. **旧缓存回放与存储故障恢复**：授权复核以 MySQL 为权威事实，严禁通过还原旧 Redis 快照恢复已撤销会话。Redis 明确缺失有效索引时关闭逻辑会话与关联授权；Redis 超时/断连返回 503 且不误撤销。
4. **过期数据分批回收**：每日 `02:15 UTC` 分批（每批最多 500 条）按依赖顺序清理：访问令牌与授权码指纹（到期后 24 小时）、刷新令牌重用证据（整链到期后 24 小时）、已结束授权绑定与 SAS 授权（整链到期后 30 天且无残留指纹）、已结束会话（到期后 30 天且无待办清理与关联授权）、审计事件（180 天后）。`ac_audit_retry` 豁免常规清理。

### 隔离存储测试

在 `auth-center/` 通过注入独立 `ac_it_` 空库 JDBC URL、凭据与独立 Redis 前缀显式启用隔离存储测试（未设置环境变量时自动跳过），测试禁止复用已写入的库，亦不得清空共享 Redis。

系统接入信息写在各自的 `docs/<系统标识>/README.md`。变更协议时须核对[已登记业务系统](../../systems/README.md)，记录兼容版本与升级顺序。
