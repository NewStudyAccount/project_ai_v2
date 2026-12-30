# scaffold-app 后端

[系统说明](../README.md) · [后端开发规范](../../standards/backend-architecture.md) · [鉴权与并发](../../scaffold/backend/README.md)

[内省凭据热更新与双客户端轮换](introspection-rotation.md)

本地环境使用 `192.168.99.100`。Nacos HTTP 8848、gRPC 9848，命名空间 local，Group 为 SCAFFOLD_APP_GROUP。两服务使用独立 discovery 与 config 登记。

| 服务 | 端口 | Data ID | 配置项 |
| --- | --- | --- | --- |
| scaffold-app-gateway | 18100 | scaffold-app-gateway.yaml | 路由、允许来源、连接与响应超时、限流、日志级别 |
| scaffold-app-server | 18101 | scaffold-app-server.yaml | 发行方、可信 JWKS、受众、客户端、目录开关、日志级别 |

网关保留 `/api/scaffold-app/**` 完整路径并转至 `lb://scaffold-app-server`。Redis 6379 只做网关限流，键前缀 `local:scaffold-app:gw:rate:`。MySQL 3306 使用专属逻辑库 `scaffold_app`，UTC、utf8mb4，无物理外键，无启动迁移。

## 工程与表归属

[对象存储模块设计](../oss/README.md)与[事务和清理规则](../oss/database.md)说明默认存储、历史归属及业务接入。业务方通过 OssFiles 暂存，保存时在同一事务内串行化业务记录，再维护引用。清理每 10 分钟执行，每批 100 条。远端请求上限 90 秒，超时 10 分钟的未完成操作由后续扫描按版本接管。排障按文件 ID、存储 ID 和追踪号检查对象、配置与审计，禁止手动提前标记删除。

[后端父工程](../../../systems/scaffold-app/backend/)按[通用目录模板](../../standards/backend-architecture.md#通用目录模板)组织，Java 根包为 `com.projectai.scaffoldapp`。父工程下共有 18 个子模块，运行时只启动网关和主服务两个进程。

| 聚合目录（相对于 `backend/`） | 直属子模块 |
| --- | --- |
| `scaffold-app-common/` | 核心、Web、安全、MyBatis 和对象存储五个技术组件 |
| `scaffold-app-module/` | 系统管理、审计和对象存储三个业务域 |
| `scaffold-app-module/scaffold-app-module-system/` | `scaffold-app-module-system-api`、`scaffold-app-module-system-biz` |
| `scaffold-app-module/scaffold-app-module-audit/` | `scaffold-app-module-audit-api`、`scaffold-app-module-audit-biz` |
| `scaffold-app-module/scaffold-app-module-oss/` | `scaffold-app-module-oss-api`、`scaffold-app-module-oss-biz` |

其余 13 个模块的职责和表归属如下。

| 路径 | 职责与边界 |
| --- | --- |
| `scaffold-app-gateway/` | 独立 WebFlux 网关，透传 Bearer 和请求追踪号，不连接 MySQL，不加载业务模块 |
| `scaffold-app-server/` | `ScaffoldAppServerApplication` 扫描根包及 `module.*.dal` 的 Mapper，聚合三个业务实现与 Nacos 配置 |
| `scaffold-app-common/scaffold-app-common-oss` | S3 客户端、连接限制、凭据加密 |
| `scaffold-app-module/scaffold-app-module-oss/scaffold-app-module-oss-api` | 本地业务附件门面 OssFiles |
| `scaffold-app-module/scaffold-app-module-oss/scaffold-app-module-oss-biz` | 独占 `oss_storage`、`oss_file` 和 `oss_file_reference` |
| `scaffold-app-common/scaffold-app-common-core` | 纯 Java 的 `Problem`、发号接口与异常、不可变 `TokenClaims` |
| `scaffold-app-common/scaffold-app-common-web` | MVC 错误体、追踪、禁止缓存、分页和严格字符串 ID 反序列化 |
| `scaffold-app-common/scaffold-app-common-security` | JWT 验签、声明转换、认证中心内省与目录访问，认证依赖故障返回 503 |
| `scaffold-app-common/scaffold-app-common-mybatis` | 分页插件、持久化异常映射、发号器和 `id_sequence`、启动守护 `DatabaseGuard` |
| `scaffold-app-module/scaffold-app-module-system/scaffold-app-module-system-api` | 暴露 `Access`、`Actor`、`Guard`、`DisplayNames`、`Extension`、`ResourceAccess` |
| `scaffold-app-module/scaffold-app-module-system/scaffold-app-module-system-biz` | 成员、角色、授权及菜单，独占 `sys_dict_type`、`sys_dict_item`、`sys_dict_binding`、`sys_member`、`sys_role`、`sys_permission`、`sys_menu`、`sys_member_role`、`sys_role_rule`、`sys_policy` |
| `scaffold-app-module/scaffold-app-module-audit/scaffold-app-module-audit-api` | 暴露 `Audit` 与 `Audit.Event` |
| `scaffold-app-module/scaffold-app-module-audit/scaffold-app-module-audit-biz` | 审计存储和查询，独占 `sys_audit` |

各 `-api` 只依赖 `common-core`。各 `-biz` 按 `controller/`、`service/`、`dal/` 分层。系统管理与 OSS 经 `Audit` 写审计，审计经 `DisplayNames` 解析操作人，禁止互相依赖实现模块或跨域查表。新增业务表时在归属模块实现并注册 `SchemaRequirement`，声明表、唯一索引列序与初始化约束。启动守护检查全库零外键、发号状态及各模块声明，校验失败即停止启动。

## 构建与启动

在 `systems/scaffold-app/backend/` 使用[固定工具链](../../standards/tech-stack.md)。以下命令从聚合根目录运行，无需预先安装内部模块。

```powershell
.\mvnw.cmd -v
.\mvnw.cmd help:effective-pom
.\mvnw.cmd verify dependency:tree
.\mvnw.cmd -pl scaffold-app-gateway,scaffold-app-server -am test "-Dtest=ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

未设置 `SCAFFOLD_TEST_DB` 时跳过发号、管理和字典三组真实 MySQL 测试。启用前按[隔离库复验方式](../ACCEPTANCE.md#复验方式)准备一次性数据库，发号测试会重建该库全部十五张表。请串行执行聚合验证。

按[数据库说明](../DATABASE.md)完成专属库初始化，检查 MySQL、Redis、Nacos 并启动认证中心。两服务通过 `application.yaml` 的 `spring.config.import` 加载对应的 `optional:nacos:` 配置。核对上表两份 Nacos 配置，网关 `app.allowed-origin` 为 `http://localhost:5174`，主服务 `app.issuer` 为 `http://localhost:8443`，`app.jwks` 为该地址加 `/oauth2/jwks`，移除旧信任库配置。本机两个进程以 127.0.0.1 监听和注册。私有值不入库。

主服务的内省凭据只在 Nacos 的 `scaffold-app-server.yaml` 中维护。`app.introspection-client` 和 `app.introspection-secret` 必须一起发布。首次切换时先核对远端配置，再移除本地两项并重新部署。启动时无可用凭据会导致受保护请求返回 503。详见[首次部署与日常轮换](introspection-rotation.md#4-首次部署与日常轮换)。

聚合构建成功后，分别在两个终端启动主服务和网关，再按[管理端说明](../frontend/README.md)启动前端。

```powershell
java -jar scaffold-app-server/target/scaffold-app-server-0.1.0.jar
java -jar scaffold-app-gateway/target/scaffold-app-gateway-0.1.0.jar
```

## 网关检查

对象存储使用 AWS SDK for Java v2，按每次操作取得的存储 ID 和配置版本独立创建并关闭客户端。本地默认登记 MinIO API 和公共来源 `http://192.168.99.100:9000`，使用独立公共读桶，禁止匿名列举、上传和删除。服务端仅使用专属凭据。部署时在私有配置中填写 `app.oss.master-key`（32 字节随机密钥的标准 Base64，所有实例一致并安全备份），不要随意替换。未配置时基础应用仍可启动，凭据操作返回 503。配置变更通过服务端受控配置生效，不在源码或种子中保存密钥。

按需在 `app.oss.trusted-endpoints` 和 `app.oss.trusted-public-origins` 分别登记完整服务来源与公共来源，多值用逗号分隔。禁止泛域名，内网端点显式登记 IP 并用路径式寻址。公共前缀需包含必要的桶路径。管理端首次新增配置自动设为默认，切换不会迁移文件。

`app.environment`、`app.allowed-origin`、`app.requests-per-minute` 控制键前缀、单一来源与每分钟额度。路由 system 使用对端 IP 和 60 秒固定窗口，原子递增后到期释放，超过限制返回 429 和 Retry-After。Redis 故障与上游连接异常返回 503。通过 `spring.cloud.gateway.server.webflux.routes`、`httpclient.connect-timeout` 与同级 `httpclient.response-timeout` 配置路由和超时。禁用请求体、凭据和查询串日志。文件上传 POST /api/scaffold-app/v1/oss/files 使用独立路由，响应时限 180 秒，请求上限 51 MiB，单文件不超过 50 MiB。

## 成员启停与恢复

1. 首位管理员在中心首次启用本站时指定。之后由中心按系统调整。不得在本地配置主体或写入内置角色绑定。失管时由中心显式授予另一个可用账号 ADMIN。
2. 操作需成员版本与原因。停用先保留本地启用，待中心排除其管理员资格并确认仍有人可管理后才提交停用。明确拒绝时保留启用。启用先恢复本地，再向中心解除排除。状态协调不修改角色或准入版本。
3. 中断时按成员 ID 与 `memberVersion` 对照两端审计。重新打开成员详情，选择“核对并继续”，经再次确认核验中心状态。相同版本已确认则只收尾，中心未收到时才提交同一意图。存在冲突时保留待办并核查，不覆盖新版本。处理期间冻结附加角色与反向状态修改。

## 主键发号与故障处理

`common-mybatis` 中的 `common.mybatis.id.MySqlDateTimeIdGenerator` 使用独立的三连接上限专用池（`scaffold-id-sequence`，取连接 600ms、锁等待 1s、查询与事务超时 2s）锁定本库 `id_sequence` 单例（`singleton=1`）。总等待预算 2 秒，仅在未持业务行锁且遇到时钟回拨或当秒号段不足时在事务外有限退避（10ms～100ms）；已持业务行锁时立即中止回滚，防止跨秒持锁阻塞。发号失败抛出 `IdGenerationException` 并映射为 `503 DEPENDENCY_UNAVAILABLE`，禁止回退到 `IdWorker` / UUID / Redis、禁止自动重放业务、禁止递归写入依赖发号的失败审计。故障排查时检查主库 UTC 时钟、`id_sequence` 单例行及最后提交末号，禁止手动调低末号。

## 字典模块接入

按[全新安装说明](../DATABASE.md)依次执行 `schema.sql` 与 `init.sql` 安装。系统模块独占三张字典表，其他模块只依赖 `module-system-api` 中的 `api.dictionary`。为每个逻辑字段注册一个 `DictionaryField` Bean，键由模块码、资源码、属性名组成，例 `sys.member.enabled`。声明真实查询权限、页面使用位置，`references()` 在当前事务内从自己 DAL 汇总全部已引用值到记录 ID 集合。为查询设置超时，不分页截断、不吞异常，不反调字典写服务。相同资源的多个字段共用同一资源码才能正确去重。

接入时先在本模块声明字段，使用已授权管理员上下文、字典 ID、原始 ETag 和原因调用 `Dictionaries.bind`。退场先停止消费写入、清理或迁移引用，再调用 `unbind`，最后撤掉声明。暂时停用保留绑定。通过 `options` 以本地身份批量读取已授权字段，用 `View.label` 按值回显。新增或改选在本模块 READ COMMITTED 事务内先调用 `validate`，传入全部变更字段，回调在字典锁后按 ID 顺序锁定业务行并返回库中旧值。禁止用请求体充当旧值。校验通过后同事务写入，不得提前释放锁。

字典管理和业务取值接口见[契约说明](../contracts/README.md)。内容写先锁定操作者与 ADMIN 角色并复核，再按 ID 升序锁字典头、项、绑定与消费方业务行。同一字典的树和默认选择受字典头排他锁保护，改选值持共享锁至业务提交。每次成功写只增加整套字典版本，和审计一起提交，不通知授权版本变化。进程缓存最多 128 套版本快照，读取前按字段核权并从数据库批量核对绑定及版本，写入和引用检查不走缓存。
