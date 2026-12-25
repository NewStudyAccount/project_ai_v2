# 统一认证中心 · 首期设计

[项目结构](../../PROJECT_STRUCTURE.md) · [技术版本](../../TECH_STACK.md) · [业务系统清单](../../systems/README.md)

**目标**　内部员工用一个账号登录获准访问的系统。管理员负责开通账号、分配系统、重置密码和停用账号。业务系统独立管理角色、菜单、操作权限和数据范围。首期不开放自主注册。

**开发状态**　[在途任务](../../openspec/changes/add-auth-center/tasks.md)按阶段实施。Maven 单体、Vue 入口、MySQL 迁移和 Redis 存储已有工程基线。登录、激活页面尚不能完成身份认证。以下协议和接入流程描述首期交付目标。

**令牌校验**　业务 API 在本地验证 JWT 访问令牌并检查本系统权限。敏感操作还要向认证中心实时内省，刷新令牌由认证中心统一管理。撤销准入后，中心拒绝相关续期和敏感操作，已签发的 JWT 仍可能用于普通操作直至过期。

## 本地构建与验证

按[版本表](../../TECH_STACK.md)选择 JDK、Node 和 npm。从 `auth-center/ui/` 顺序执行以下命令。项目设置了严格的 Node 与 npm 版本检查。

```powershell
npm.cmd ci
npm.cmd ls --depth=0
npm.cmd run type-check
npm.cmd test
npm.cmd run build
```

从 `auth-center/` 执行后端检查。先构建前端再打包，避免 JAR 缺少静态文件。普通测试不访问虚拟机，外部存储测试须单独启用。

```powershell
.\mvnw.cmd -v
.\mvnw.cmd clean verify
.\mvnw.cmd help:effective-pom '-Doutput=target/effective-pom.xml'
.\mvnw.cmd dependency:tree '-DoutputFile=target/dependencies.txt'
```

### 环境与启动顺序

1. 确认本机虚拟机 `192.168.99.100` 运行，先检查 MySQL 和 Redis。认证中心无需 Nacos。准备专用空库及有迁移权限的账号。已有库先备份并验证恢复能力，不直接对共享环境试跑。
2. 通过进程环境或部署环境的秘密管理设施注入下表配置。开发机通过上述虚拟机 IP 访问基础组件，端口按实际部署填写。凭据不得写进前端配置、命令历史或仓库。
3. 准备与发行方一致的 HTTPS 入口并转发到应用。执行 `java -jar target/auth-center-0.1.0-SNAPSHOT.jar`。先检查 Flyway 校验与迁移结果，再验证 Redis。进程启动成功不能证明 Redis 可用。发布完整认证功能前还须完成签名、客户端登记及管理员引导等后续任务。

| 环境变量 | 说明 |
| --- | --- |
| `AUTH_ENVIRONMENT` | 1 至 32 位小写字母、数字或短横线，首位为字母或数字。同一环境实例共用，不同环境必须不同 |
| `AUTH_ISSUER` | 固定 HTTPS 发行方地址，不含用户信息、查询或片段 |
| `AUTH_MYSQL_HOST`、`AUTH_MYSQL_PORT`、`AUTH_MYSQL_DATABASE` | 数据库主机、端口和专用库名，连接与时间统一为 UTC |
| `AUTH_MYSQL_USER`、`AUTH_MYSQL_PASSWORD` | 数据库凭据 |
| `AUTH_REDIS_HOST`、`AUTH_REDIS_PORT` | Redis 主机和端口，连接与命令超时各 2 秒 |
| `AUTH_REDIS_USER`、`AUTH_REDIS_PASSWORD` | 按实例鉴权配置提供 |

Redis 前缀为 `<环境>:auth-center:session`、`<环境>:auth-center:flow`、`<环境>:auth-center:limit`。Spring Session 默认空闲期 8 小时，后续登录用例须按 MySQL 绝对截止时间收紧存活期。授权请求最多 5 分钟，按浏览器绑定单次消费。计数从首次写入开始固定窗口。连接失败必须向上报告，不能当作会话已退出或计数为零。具体规则见[数据模型](DATA_MODEL.md)。

### 隔离存储测试与恢复

在 `auth-center/` 按需启用以下测试。只使用隔离实例和合成数据，凭据单独注入。未设置测试地址时 Maven 跳过对应存储测试。

- **MySQL**　设置 `AC_TEST_MYSQL_URL` 为指向全新 `ac_it_` 前缀空库的 JDBC URL，库名后缀只用小写字母、数字和下划线，连接参数包含 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。设置 `AC_TEST_MYSQL_USER` 和 `AC_TEST_MYSQL_PASSWORD`。运行 `.\mvnw.cmd '-Dtest=MigrationTest' test`。测试在库中保留合成数据供恢复核对，再次运行需换空库。
- **审计事务**　`AC_TEST_AUDIT_URL` 使用与迁移测试相同的 URL 格式和测试凭据，指向另一个隔离空库。运行 `.\mvnw.cmd '-Dtest=AuditTransactionTest' test`。通过重复事件标识触发审计冲突，检查常规写入回滚和拒绝事件独立提交。
- **Redis**　设置 `AC_TEST_REDIS_HOST`、`AC_TEST_REDIS_PORT` 和所需的 `AC_TEST_REDIS_USER`、`AC_TEST_REDIS_PASSWORD`。运行 `.\mvnw.cmd '-Dtest=RedisStorageTest,RedisUnavailableTest' test`。每次生成独立测试前缀，不清空整个实例。
- **迁移**　[版本化 SQL](../../auth-center/src/main/resources/db/migration/) 由 Flyway 按序执行，禁止 clean。当前受 Spring Boot 管理的 Flyway 在 MySQL 8.4 上提示未覆盖该版本，升级时复验。MySQL DDL 可隐式提交，失败时停止接流，保留原库和日志，检查历史表及已执行语句。将迁移前备份恢复到另一空库，核对历史校验和、表、索引、外键、行数与关键记录，再切回相匹配的应用版本和库。首次初始化失败用新空库重试。已执行的迁移不改写，后续修复另增版本。

## 一个用户访问两个系统

假设小林获准进入系统 A 和 B，在 A 中可以审核订单，在 B 中只能查看自己的报表。小林首次进入 A 时在认证中心输入密码。随后在同一浏览器打开 B，中心复用登录状态并重新核对 B 的准入。B 只按自己的授权展示报表。管理员撤销 B 的准入后，小林仍可使用 A。

| 需要了解的内容 | 设计入口 |
| --- | --- |
| 登录、退出、续期、撤销与故障处理 | [架构和交互流程](DESIGN.md) |
| 依赖版本与技术选型 | [统一技术栈与固定版本](../../TECH_STACK.md) |
| 应用源码、打包方式和页面 | [单体应用结构](APP_STRUCTURE.md) |
| MySQL 表、Redis 和事务边界 | [数据模型](DATA_MODEL.md) |
| 接入参数、协议端点和错误处理 | [接入契约](contracts.md) · [OpenAPI](contracts/openapi.yaml) |
| 两套业务系统的联调与交付 | [验收清单](ACCEPTANCE.md) |

## 职责边界

| 参与方 | 负责的决定 | 维护的数据 |
| --- | --- | --- |
| 认证中心管理员 | 谁可以登录、可以进入哪些系统 | 账号状态、系统登记、用户与系统的准入关系、管理审计 |
| 认证中心用户中心模块 | 身份是否有效、统一账号和基础资料 | 用户账号、密码凭据、账号状态、激活/重置凭据 |
| 认证中心其他模块 | 指定系统是否允许接入、客户端和协议授权如何处理 | 系统准入、客户端绑定、SSO 会话、授权与令牌状态 |
| 业务后端 | 本次请求能执行什么操作、能读写哪些记录 | 按 `(iss, sub)` 关联本地用户、业务角色和数据范围 |
| 业务前端 | 展示本系统允许使用的功能 | 页面状态和菜单展示，最终权限由业务后端校验 |

中心管理权限仅用于管理中心自身。首期分为普通员工和中心管理员两类，管理员身份不自动获得任何业务系统权限。未在本地分配权限的用户默认无业务操作权限。

## 设计分工与接入顺序

账号转换、撤销范围、时限及异常处理以[架构流程](DESIGN.md)为准。模块依赖和 SAS 扩展见[应用结构](APP_STRUCTURE.md)。字段、索引及事务见[数据模型](DATA_MODEL.md)。OAuth/OIDC 与目录访问规则见[接入契约](contracts.md)，页面和业务 HTTP 接口的字段以 [OpenAPI](contracts/openapi.yaml) 为准。所有配置初值在联调前按部署环境复核。

1. 运维准备 MySQL、Redis、HTTPS 发行方、签名密钥及中心 SPA，按引导流程激活首位管理员。
2. 管理员登记业务系统和客户端，向后端安全交付内省凭据。业务系统按[接入契约](contracts.md)配置验签、敏感操作和可选目录查询。
3. 管理员开通员工并分配准入。业务系统独立分配业务权限。按[验收清单](ACCEPTANCE.md)验证后开放入口。

上线前明确管理员身份核验渠道、密钥运维责任与[框架维护方案](../../TECH_STACK.md)。

系统接入信息写在各自的 `docs/<系统标识>/README.md`。变更协议时检查[已登记调用方](../../systems/README.md)，记录兼容版本和升级顺序。
