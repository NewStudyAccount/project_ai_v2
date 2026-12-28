# 统一认证中心

统一认证中心（`auth-center/`）是内嵌 Vue 3 SPA 的单体 Spring Boot 应用（不接 Nacos、不建网关），负责内部员工统一账号、OIDC/OAuth 2.0 登录、系统准入治理与令牌实时内省；各业务系统按 `(iss, sub)` 独立维护本地业务角色与数据权限。技术版本见 [tech-stack.md](../standards/tech-stack.md)。

## 文档导航

| 内容 | 文档 |
| --- | --- |
| 代码布局、六大模块、SAS 扩展、页面路由、账号生命周期与会话撤销 | [architecture.md](architecture.md) |
| 15 张表数据字典、ER 图、发号器与事务锁序、Redis 约定 | [data-model.md](data-model.md) |
| 后台 5 步接入配置、OIDC 协议、JWT/内省/目录契约、错误码与排查 | [contracts.md](contracts.md) · [openapi.yaml](contracts/openapi.yaml) |
| 全新安装 | [schema-v3.sql](backend/schema-v3.sql)（建表）· [init-v3.sql](backend/init-v3.sql)（初始化种子） |
| 已确认交互原型 | [prototype/index.html](prototype/index.html) · [prototype/system-roles.html](prototype/system-roles.html) |

## 本地构建与启动

先构建前端再打包后端，使 `ui/dist/` 并入可执行 JAR 的 `static/` 目录：

```powershell
# 1. 前端检查与构建
Push-Location auth-center/ui
npm.cmd ci
npm.cmd run type-check
npm.cmd test
npm.cmd run build
Pop-Location

# 2. 后端检查与运行
Push-Location auth-center
mvn.cmd clean verify
java -jar target/auth-center-0.1.0-SNAPSHOT.jar
Pop-Location
```

### 空库初始化与启动校验

1. MySQL 8.4 选择认证中心专属空库，停写，依次执行 [schema-v3.sql](backend/schema-v3.sql)（建表）与 [init-v3.sql](backend/init-v3.sql)（同一连接写入种子），遇错即停。禁止忽略错误、在半成品库续跑或混用旧脚本。默认回调为 `http://localhost:8443/oauth/callback`，非本地部署须在执行 `init-v3.sql` 前先设置 `@init_admin_password_hash` 和实际回调。仅初始化中心管理员与中心 SPA 等 6 条种子，不创建业务系统。
2. **连接配置**：本地联调按 [local-env.md](../standards/local-env.md) 在 `application.yaml` 直填虚拟机 MySQL 与 Redis 连接；非本地环境通过外部化配置注入下表参数，运行账号无需 DDL 权限。
3. **启动只读校验**：禁用 Flyway 与自动建表。应用启动只读校验 15 张表、零物理外键、`id_sequence` 单例、至少 1 位 `ACTIVE` 中心管理员及已启用的 `CENTER_SPA`，不满足即拒绝启动。

## 本机 HTTP

使用 `http://localhost:8443`。本地开发无需手动准备外部 `jwks.json` 或 `blocklist.txt`：未配置 `AUTH_JWKS_FILE` 时自动在内存生成当前 `AUTH_SIGNING_KID` 对应的 2048 位 RSA 签名密钥（重启后重新登录即可），未配置 `AUTH_PASSWORD_BLOCKLIST` 时使用内置默认弱口令清单；非本地/生产部署仍可通过对应配置挂载外部只读文件（支持 `~/` 展开）。私钥不得入库。

本版从空库开始，不读取或迁移旧账号、准入、会话或客户端。业务系统须重新登记，首次启用时选定一位有效账号为该系统管理员。详见[接入步骤](contracts.md)。

## 运行时配置项

| 配置项 / 环境变量 | 说明 |
| --- | --- |
| `AUTH_ENVIRONMENT` | 1–32 位小写字母/数字/短横线，隔离不同环境 Redis 前缀 |
| `auth-center.issuer` | 固定 HTTP 发行方地址（不含用户信息、查询或片段） |
| `AUTH_JWKS_FILE`、`AUTH_SIGNING_KID` | 可选，只读挂载的外部 RSA JWK Set 文件及当前签名 `kid`（禁放静态资源目录）；未指定 `AUTH_JWKS_FILE` 时按 `AUTH_SIGNING_KID` 在内存自动生成 2048 位 RSA 密钥 |
| `AUTH_MYSQL_HOST` / `PORT` / `DATABASE` / `USER` / `PASSWORD` | MySQL 专用库连接，连接与会话时区统一 UTC |
| `AUTH_REDIS_HOST` / `PORT` / `USER` / `PASSWORD` | Redis 连接（连接与命令超时各 2 秒），故障必须报 503 |
| `AUTH_HMAC_KEY` | 至少 32 字节标准 Base64 随机密钥，用于限流键与指纹标识 |
| `AUTH_PASSWORD_BLOCKLIST` | 可选，外部 UTF-8 禁用密码清单（每行原密码 SHA-256 十六进制），未指定时使用内置默认弱口令清单 |
| `AUTH_TRUSTED_PROXIES` | 可信反向代理 IP/CIDR（逗号分隔），默认仅直连来源 |
| `AUTH_AVATAR_ORIGINS` | 可选，受信任 HTTP 头像来源（逗号分隔），默认拒绝外部头像 |

## 受控运维与可靠性保障

- **管理员资格与系统角色维护**：首位中心管理员与 `CENTER_SPA` 由 [init-v3.sql](backend/init-v3.sql) 预置，无应用层引导命令。授予/撤销中心管理员资格仅走双人核验受控运维命令（`ops:grant` / `ops:remove`），保留既有显式系统授权、强制保留最后一位 `ACTIVE` 中心管理员，并撤销目标全设备会话与授权。中心管理员默认以隐式 `DEFAULT` 进入已启用系统，需按系统显式授予才成为该系统 `ADMIN`；新建账号与系统授权抽屉均按系统分配 `DEFAULT`/`ADMIN` 并受最后一名可用系统管理员保护。
- **主键发号**：独立 3 连接池访问本库 `id_sequence`（总等待预算 2s、取连接 600ms、锁等待 1s）生成 18 位变种雪花 ID；失败中止业务事务，禁止手动调低末号或改用随机数/Redis。
- **紧急撤销与清理退避**：常规变更与审计同事务；紧急撤销（含刷新令牌重用撤销）写审计失败时将脱敏补记写入 `ac_audit_retry` 随撤销同事务提交（每分钟最多补记 100 条）。会话撤销写入 `ac_session_cleanup` 后同步清理 Redis，失败按 `10s → 20s → 40s → 80s → 160s → 320s → 600s` 指数退避重试，连续 5 次告警。
- **双存储一致性与定时回收**：授权状态以 MySQL 为权威，严禁回放旧 Redis 快照复活会话；Redis 缺失有效索引时关闭逻辑会话，超时/断连返回 503 且不误撤销。每日 `02:15 UTC` 分批（每批最多 500 条）回收过期数据（详见 [data-model.md](data-model.md)）。
- **隔离存储测试**：在 `auth-center/` 注入独立 `ac_it_` 空库连接与独立 Redis 前缀即可启用集成测试（未注入时自动跳过），禁止复用已写入库或清空共享 Redis。
