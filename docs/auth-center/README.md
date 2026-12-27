# 统一认证中心

统一认证中心（`auth-center/`）是内嵌 Vue 3 SPA 的单体 Spring Boot 应用（不接 Nacos、不建网关），负责内部员工统一账号、OIDC/OAuth 2.0 登录、系统准入治理与令牌实时内省；各业务系统按 `(iss, sub)` 独立维护本地业务角色与数据权限。技术版本见 [tech-stack.md](../standards/tech-stack.md)。

## 文档导航

| 内容 | 文档 |
| --- | --- |
| 代码布局、六大模块、SAS 扩展、页面路由、账号生命周期与会话撤销 | [architecture.md](architecture.md) |
| 15 张表数据字典、ER 图、发号器与事务锁序、Redis 约定 | [data-model.md](data-model.md) |
| 后台 5 步接入配置、OIDC 协议、JWT/内省/目录契约、错误码与排查 | [contracts.md](contracts.md) · [openapi.yaml](contracts/openapi.yaml) |
| 受控建表与预置初始化脚本 | [schema.sql](backend/schema.sql) · [init.sql](backend/init.sql) |
| 已确认交互原型 | [prototype/index.html](prototype/index.html) |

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
.\mvnw.cmd clean verify
java -jar target/auth-center-0.1.0-SNAPSHOT.jar
Pop-Location
```

### 空库初始化与启动校验

1. **显式执行 SQL**：在专属空库依次执行 [schema.sql](backend/schema.sql) 与 [init.sql](backend/init.sql)（本地默认预置测试管理员 `admin` / `Admin@123456` 与 `https://localhost:8443/oauth/callback`；非本地部署须在同连接预先 `SET @init_admin_password_hash` 与 `@init_center_redirect_uri` 覆盖）。禁止在非空库重复建表。
2. **连接配置**：本地联调按 [local-env.md](../standards/local-env.md) 在 `application.yaml` 直填虚拟机 MySQL 与 Redis 连接；非本地环境通过外部化配置注入下表参数，运行账号无需 DDL 权限。
3. **启动只读校验**：禁用 Flyway 与自动建表。应用启动只读校验 15 张表、零物理外键、`id_sequence` 单例、至少 1 位 `ACTIVE` 中心管理员及已启用的 `CENTER_SPA`，不满足即拒绝启动。

## 运行时配置项

| 配置项 / 环境变量 | 说明 |
| --- | --- |
| `AUTH_ENVIRONMENT` | 1–32 位小写字母/数字/短横线，隔离不同环境 Redis 前缀 |
| `AUTH_ISSUER` | 固定 HTTPS 发行方地址（不含用户信息、查询或片段） |
| `AUTH_JWKS_FILE`、`AUTH_SIGNING_KID` | 只读挂载的 RSA JWK Set 文件及当前签名 `kid`（禁放静态资源目录） |
| `AUTH_MYSQL_HOST` / `PORT` / `DATABASE` / `USER` / `PASSWORD` | MySQL 专用库连接，连接与会话时区统一 UTC |
| `AUTH_REDIS_HOST` / `PORT` / `USER` / `PASSWORD` | Redis 连接（连接与命令超时各 2 秒），故障必须报 503 |
| `AUTH_HMAC_KEY` | 至少 32 字节标准 Base64 随机密钥，用于限流键与指纹标识 |
| `AUTH_PASSWORD_BLOCKLIST` | 本地 UTF-8 禁用密码清单（每行原密码 SHA-256 十六进制），缺失或为空时禁止设密 |
| `AUTH_TRUSTED_PROXIES` | 可信反向代理 IP/CIDR（逗号分隔），默认仅直连来源 |
| `AUTH_AVATAR_ORIGINS` | 可选，受信任 HTTPS 头像来源（逗号分隔），默认拒绝外部头像 |

## 受控运维与可靠性保障

- **管理员资格维护**：首位管理员与 `CENTER_SPA` 由 `init.sql` 预置，无应用层引导命令。授予/撤销管理员资格仅走双人核验受控运维命令（`ops:grant` / `ops:remove`），强制保留最后一位 `ACTIVE` 中心管理员，变更立即撤销目标全部会话与授权。
- **主键发号**：独立 3 连接池访问本库 `id_sequence`（总等待预算 2s、取连接 600ms、锁等待 1s）生成 18 位变种雪花 ID；失败中止业务事务，禁止手动调低末号或改用随机数/Redis。
- **紧急撤销与清理退避**：常规变更与审计同事务；紧急撤销（含刷新令牌重用撤销）写审计失败时将脱敏补记写入 `ac_audit_retry` 随撤销同事务提交（每分钟最多补记 100 条）。会话撤销写入 `ac_session_cleanup` 后同步清理 Redis，失败按 `10s → 20s → 40s → 80s → 160s → 320s → 600s` 指数退避重试，连续 5 次告警。
- **双存储一致性与定时回收**：授权状态以 MySQL 为权威，严禁回放旧 Redis 快照复活会话；Redis 缺失有效索引时关闭逻辑会话，超时/断连返回 503 且不误撤销。每日 `02:15 UTC` 分批（每批最多 500 条）回收过期数据（详见 [data-model.md](data-model.md)）。
- **隔离存储测试**：在 `auth-center/` 注入独立 `ac_it_` 空库连接与独立 Redis 前缀即可启用集成测试（未注入时自动跳过），禁止复用已写入库或清空共享 Redis。
