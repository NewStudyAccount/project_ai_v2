# scaffold-app 后端

[系统说明](../README.md) · [业务后端架构](../../standards/backend-architecture.md) · [鉴权与并发](../../scaffold/backend/README.md)

本地环境使用 `192.168.99.100`。Nacos HTTP 8848、gRPC 9848，命名空间 local，Group 为 SCAFFOLD_APP_GROUP。两服务使用独立 discovery 与 config 登记。

| 服务 | 端口 | Data ID | 配置项 |
| --- | --- | --- | --- |
| scaffold-app-gateway | 18100 | scaffold-app-gateway.yaml | 路由、允许来源、连接与响应超时、限流、日志级别 |
| scaffold-app-server | 18101 | scaffold-app-server.yaml | 发行方、可信 JWKS、受众、客户端、目录开关、日志级别 |

网关保留 `/api/scaffold-app/**` 完整路径并转至 `lb://scaffold-app-server`。Redis 6379 只做网关限流，键前缀 `local:scaffold-app:gw:rate:`。MySQL 3306 使用专属逻辑库 `scaffold_app`，UTC、utf8mb4，无物理外键，无启动迁移。包名 `com.projectai.scaffoldapp`，rbac 独占七张权限相关表，audit 独占 sys_audit。遵循[表归属](../../scaffold/DATABASE.md)。

## 本地检查

按[固定版本](../../standards/tech-stack.md)锁定依赖。宿主机默认 Oracle JDK 21.0.10、Maven 3.9.14、Node 24.14.1、npm 11.11.0 与基线不同，优先使用工程 Wrapper 和独立工具链。虚拟机记录为 MySQL 8.0.42、Redis 8.10.2、Nacos 2.5.1，低于基线。TCP 可达不能证明版本兼容，需实测注册、发现、配置、事务和限流。

## 网关检查

`app.environment`、`app.allowed-origin`、`app.requests-per-minute` 控制键前缀、单一来源与每分钟额度。路由 system 使用对端 IP 和 60 秒固定窗口，原子递增后到期释放，超过限制返回 429 和 Retry-After。Redis 故障与上游连接异常返回 503。通过 `spring.cloud.gateway.server.webflux.routes`、`httpclient.connect-timeout` 与同级 `httpclient.response-timeout` 配置路由和超时。禁用请求体、凭据和查询串日志。尚无 SSE 或文件端点。

在 `systems/scaffold-app/backend` 运行 `.\mvnw.cmd -v`、`.\mvnw.cmd help:effective-pom`、`.\mvnw.cmd dependency:tree`、`.\mvnw.cmd verify`。准备[数据库](../DATABASE.md)并完成中心登记后分别运行 `.\mvnw.cmd -pl server spring-boot:run` 与 `.\mvnw.cmd -pl gateway spring-boot:run`。

## 引导与失管恢复

1. 在后端私有配置中设置已登记发行方下的 `app.bootstrap-subject`（填写认证中心分配的 18 位主体字符串）。指定人员真实登录，通过实时内省后检查 ADMIN 绑定（按 `code='ADMIN'` 定位，非固定值 1）、引导时间和成功审计。移除配置并重启，确认再次登录不再授予。停用成员不会被自动解禁。
2. 失管时先修复中心准入。确实无法恢复时，暂停管理写入，核对变更记录、原管理员绑定、替代身份准入和工单原因。受控替换只适用于全部原管理员均已失效的情形。
3. 运维核对 `sys_role` 中 `code='ADMIN'` 对应的真实角色主键、`sys_member_role` 中该角色的完整 18 位成员 ID 集合，以及 `sys_policy`（`singleton=1`）当前 `policy_version`。通过后端私有配置填写 `app.recovery.admin-ids`（逗号分隔的 18 位本地成员 ID）、`app.recovery.policy-version`、`app.recovery.subject`（另一个获准主体）、`app.recovery.reason`（脱敏工单原因），重启后由替代人员本人登录。集合冲突、成员停用或内省故障时拒绝替换，版本不匹配时恢复配置无效。
4. 核对 `admin.recover` 成功审计、变更前后绑定和实际访问，再移除全部恢复配置并重启。禁止清空引导标记。操作审计默认永久保留，未开启自动清理。原因不得含凭据或个人资料。

## 主键发号与故障处理

主服务 `platform/persistence/id/` 使用独立的三连接上限专用池（`scaffold-id-sequence`，取连接 600ms、锁等待 1s、查询与事务超时 2s）锁定本库 `id_sequence` 单例（`singleton=1`）。总等待预算 2 秒，仅在未持业务行锁且遇到时钟回拨或当秒号段不足时在事务外有限退避（10ms～100ms）；已持业务行锁时立即中止回滚，防止跨秒持锁阻塞。发号失败抛出 `IdGenerationException` 并映射为 `503 DEPENDENCY_UNAVAILABLE`，禁止回退到 `IdWorker` / UUID / Redis、禁止自动重放业务、禁止递归写入依赖发号的失败审计。故障排查时检查主库 UTC 时钟、`id_sequence` 单例行及最后提交末号，禁止手动调低末号。
