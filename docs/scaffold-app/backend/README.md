# scaffold-app 后端

[系统说明](../README.md) · [业务后端架构](../../standards/backend-architecture.md) · [鉴权与并发](../../scaffold/backend/README.md)

本地环境使用 `192.168.99.100`。Nacos HTTP 8848、gRPC 9848，命名空间 local，Group 为 SCAFFOLD_APP_GROUP。两服务使用独立 discovery 与 config 登记。

| 服务 | 端口 | Data ID | 配置项 |
| --- | --- | --- | --- |
| scaffold-app-gateway | 18100 | scaffold-app-gateway.yaml | 路由、允许来源、连接与响应超时、限流、日志级别 |
| scaffold-app-server | 18101 | scaffold-app-server.yaml | 发行方、可信 JWKS、受众、客户端、目录开关、日志级别 |

网关保留 `/api/scaffold-app/**` 完整路径并转至 `lb://scaffold-app-server`。Redis 6379 只做网关限流，键前缀 `local:scaffold-app:gw:rate:`。MySQL 3306 使用专属逻辑库 `scaffold_app`，UTC、utf8mb4，无物理外键，无启动迁移。

## 工程与表归属

[后端父工程](../../../systems/scaffold-app/backend/) 统一管理依赖版本，Java 根包为 `com.projectai.scaffoldapp`。运行时只启动网关和主服务两个进程。

| 路径 | 职责与边界 |
| --- | --- |
| `gateway/` | 独立 WebFlux 网关，透传 Bearer 和请求追踪号，不连接 MySQL，不加载业务模块 |
| `server/` | `ScaffoldAppServerApplication` 扫描根包及 `module.*.dal` 的 Mapper，聚合两个业务实现与 Nacos 配置 |
| `common/common-core` | 纯 Java 的 `Problem`、发号接口与异常、不可变 `TokenClaims` |
| `common/common-web` | MVC 错误体、追踪、禁止缓存、分页和严格字符串 ID 反序列化 |
| `common/common-security` | JWT 验签、声明转换、认证中心内省与目录访问，认证依赖故障返回 503 |
| `common/common-mybatis` | 分页插件、持久化异常映射、发号器和 `id_sequence`、启动守护 `DatabaseGuard` |
| `module/module-system/module-system-api` | 暴露 `Access`、`Actor`、`Guard`、`DisplayNames`、`Extension`、`ResourceAccess` |
| `module/module-system/module-system-biz` | 成员、角色、授权及菜单，独占 `sys_dict_type`、`sys_dict_item`、`sys_dict_binding`、`sys_member`、`sys_role`、`sys_permission`、`sys_menu`、`sys_member_role`、`sys_role_rule`、`sys_policy` |
| `module/module-audit/module-audit-api` | 暴露 `Audit` 与 `Audit.Event` |
| `module/module-audit/module-audit-biz` | 审计存储和查询，独占 `sys_audit` |

两个 `-api` 都只依赖 `common-core`。两个 `-biz` 按 `controller/`、`service/`、`dal/` 分层。系统管理经 `Audit` 写审计，审计经 `DisplayNames` 解析操作人，禁止互相依赖实现模块或跨域查表。新增业务表时在归属模块实现并注册 `SchemaRequirement`，声明表、唯一索引列序与初始化约束。启动守护检查全库零外键、发号状态及各模块声明，校验失败即停止启动。

## 构建与启动

在 `systems/scaffold-app/backend/` 使用[固定工具链](../../standards/tech-stack.md)。以下命令从聚合根目录运行，无需预先安装内部模块。

```powershell
.\mvnw.cmd -v
.\mvnw.cmd help:effective-pom
.\mvnw.cmd verify dependency:tree
.\mvnw.cmd -pl gateway,server -am test "-Dtest=ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

未设置 `SCAFFOLD_TEST_DB` 时跳过发号、管理和字典三组真实 MySQL 测试。启用前按[隔离库复验方式](../ACCEPTANCE.md#复验方式)准备一次性数据库，发号测试会重建该库全部十二张表。请串行执行聚合验证。

按[数据库说明](../DATABASE.md)完成专属库初始化，检查 MySQL、Redis、Nacos 并启动认证中心。两服务通过 `application.yaml` 的 `spring.config.import` 加载对应的 `optional:nacos:` 配置。先在主服务私有配置中填写 `app.introspection-secret`，留空时需要内省的请求返回 503。若 JVM 默认信任库不信任中心证书，另填 `app.trust-store` 和 `app.trust-store-password`。私有值不入库。

聚合构建成功后，分别在两个终端启动主服务和网关，再按[管理端说明](../frontend/README.md)启动前端。

```powershell
java -jar server/target/scaffold-app-server-0.1.0.jar
java -jar gateway/target/scaffold-app-gateway-0.1.0.jar
```

## 网关检查

`app.environment`、`app.allowed-origin`、`app.requests-per-minute` 控制键前缀、单一来源与每分钟额度。路由 system 使用对端 IP 和 60 秒固定窗口，原子递增后到期释放，超过限制返回 429 和 Retry-After。Redis 故障与上游连接异常返回 503。通过 `spring.cloud.gateway.server.webflux.routes`、`httpclient.connect-timeout` 与同级 `httpclient.response-timeout` 配置路由和超时。禁用请求体、凭据和查询串日志。尚无 SSE 或文件端点。

## 引导与失管恢复

1. 在后端私有配置中设置已登记发行方下的 `app.bootstrap-subject`（填写认证中心分配的 18 位主体字符串）。指定人员真实登录，通过实时内省后检查 ADMIN 绑定（按 `code='ADMIN'` 定位，非固定值 1）、引导时间和成功审计。移除配置并重启，确认再次登录不再授予。停用成员不会被自动解禁。
2. 失管时先修复中心准入。确实无法恢复时，暂停管理写入，核对变更记录、原管理员绑定、替代身份准入和工单原因。受控替换只适用于全部原管理员均已失效的情形。
3. 运维核对 `sys_role` 中 `code='ADMIN'` 对应的真实角色主键、`sys_member_role` 中该角色的完整 18 位成员 ID 集合，以及 `sys_policy`（`singleton=1`）当前 `policy_version`。通过后端私有配置填写 `app.recovery.admin-ids`（逗号分隔的 18 位本地成员 ID）、`app.recovery.policy-version`、`app.recovery.subject`（另一个获准主体）、`app.recovery.reason`（脱敏工单原因），重启后由替代人员本人登录。集合冲突、成员停用或内省故障时拒绝替换，版本不匹配时恢复配置无效。
4. 核对 `admin.recover` 成功审计、变更前后绑定和实际访问，再移除全部恢复配置并重启。禁止清空引导标记。操作审计默认永久保留，未开启自动清理。原因不得含凭据或个人资料。

## 主键发号与故障处理

`common-mybatis` 中的 `common.mybatis.id.MySqlDateTimeIdGenerator` 使用独立的三连接上限专用池（`scaffold-id-sequence`，取连接 600ms、锁等待 1s、查询与事务超时 2s）锁定本库 `id_sequence` 单例（`singleton=1`）。总等待预算 2 秒，仅在未持业务行锁且遇到时钟回拨或当秒号段不足时在事务外有限退避（10ms～100ms）；已持业务行锁时立即中止回滚，防止跨秒持锁阻塞。发号失败抛出 `IdGenerationException` 并映射为 `503 DEPENDENCY_UNAVAILABLE`，禁止回退到 `IdWorker` / UUID / Redis、禁止自动重放业务、禁止递归写入依赖发号的失败审计。故障排查时检查主库 UTC 时钟、`id_sequence` 单例行及最后提交末号，禁止手动调低末号。

## 字典模块接入

按[增量说明](../DATABASE.md)安装。系统模块独占三张字典表，其他模块只依赖 `module-system-api` 中的 `api.dictionary`。为每个逻辑字段注册一个 `DictionaryField` Bean，键由模块码、资源码、属性名组成，例 `sys.member.enabled`。声明真实查询权限、页面使用位置，`references()` 在当前事务内从自己 DAL 汇总全部已引用值到记录 ID 集合。为查询设置超时，不分页截断、不吞异常，不反调字典写服务。相同资源的多个字段共用同一资源码才能正确去重。

接入时先在本模块声明字段，使用已授权管理员上下文、字典 ID、原始 ETag 和原因调用 `Dictionaries.bind`。退场先停止消费写入、清理或迁移引用，再调用 `unbind`，最后撤掉声明。暂时停用保留绑定。通过 `options` 以本地身份批量读取已授权字段，用 `View.label` 按值回显。新增或改选在本模块 READ COMMITTED 事务内先调用 `validate`，传入全部变更字段，回调在字典锁后按 ID 顺序锁定业务行并返回库中旧值。禁止用请求体充当旧值。校验通过后同事务写入，不得提前释放锁。

字典管理和业务取值接口见[契约说明](../contracts/README.md)。内容写先锁定操作者与 ADMIN 角色并复核，再按 ID 升序锁字典头、项、绑定与消费方业务行。同一字典的树和默认选择受字典头排他锁保护，改选值持共享锁至业务提交。每次成功写只增加整套字典版本，和审计一起提交，不通知授权版本变化。进程缓存最多 128 套版本快照，读取前按字段核权并从数据库批量核对绑定及版本，写入和引用检查不走缓存。
