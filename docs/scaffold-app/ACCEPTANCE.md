# scaffold-app 验收记录

[实例说明](README.md) · [实施任务](../../openspec/changes/add-scaffold/tasks.md) · [独立验收表](../scaffold/RBAC.md#独立验收)

## 工程验证

| 检查项 | 结果与边界 |
| --- | --- |
| OpenSpec | 在仓库根目录执行 `openspec validate add-scaffold --type change --strict`。第 7 组须有真实联调证据才可勾选 |
| API | OpenAPI 3.1.1 解析与规范校验通过。21 个操作逐项对照服务端方法、路径、权限码与 ADMIN 标志 |
| 后端 | Maven Wrapper 3.9.16 聚合 verify 通过（网关 2 项、主服务 24 项，零失败、零跳过），核对 effective-pom、依赖树、网关与主服务 JAR。网关运行测试使用真实 WebFlux、测试 HTTP 服务、本地服务发现和 Redis 替身 |
| 数据库 | 在授权的独立空库执行 DDL 和初始化，验证八表、零物理外键、版本与引导初值、固定权限和菜单数量以及重复执行保留人工变更。验证后已删除本次临时库并复查不存在 |
| 管理 API | 17 项 Spring MVC 与真实 MySQL 隔离集成测试通过，中心身份和目录使用测试替身。覆盖首登与预添加竞争、引导与恢复、互撤、角色复制、越权、按钮引用、菜单保护、事务回滚、审计过滤与过期版本 |
| 认证协议 | 通过临时测试密钥、隔离 HTTP 端点和前端协议替身检查令牌、内省、目录批次、401/503 区分、回调与续期。未验证真实中心授权链 |
| 前端 | Node 22.24.0、npm 10.9.9。安装、依赖树、类型检查、17 项 Vitest 测试和 Vite 构建通过。未配置独立 lint 脚本 |
| 浏览器 | 本地静态构建未登录入口在 1440、1024、768、390、320px 下无横向溢出，HTTP 入口提示使用已登记的 HTTPS 地址。尚未验收登录后的五页操作 |

## 复验方式

后端在 `systems/scaffold-app/backend/` 执行 `.\mvnw.cmd verify`。默认跳过需要 MySQL 的 ManagementIntegrationTest。启用前必须取得隔离库授权，在本地虚拟机新建名称匹配 `scaffold_app_test_[a-f0-9]{16}` 的一次性专用库，执行 [schema.sql](backend/schema.sql) 和 [init.sql](backend/init.sql)。仅在运行验证的进程设置 `SCAFFOLD_TEST_DB` 为该库名，再执行聚合验证。此测试会重置该库的八张表并临时安装审计失败触发器，禁止选择已有业务库。测试结束核对本次创建的库名再清理。前端按[管理端回归步骤](frontend/README.md#回归清单)执行。

## 环境差异

| 组件 | 本次实测 | [固定版本](../standards/tech-stack.md) |
| --- | --- | --- |
| Java | Oracle JDK 21.0.10 | Temurin 21.0.13.1+2 |
| MySQL | 8.0.42 | 8.4.13.1 |
| Redis | 8.10.2 | 8.12.2 |
| Nacos | 2.5.1 | 3.3.1 |

未替换虚拟机组件。Nacos HTTP 和 gRPC 端口可达，Redis 可读取服务端版本，客户端依赖按仓库 BOM 解析。以上检查不能证明服务注册、配置订阅和分布式限流兼容。

## 尚待真实联调

- 7.1 在获准隔离环境中验证两个服务的注册发现、配置、路由、Redis 真实限流、故障和脱敏追踪。
- 7.2 按[认证中心契约与指南](../auth-center/contracts.md)验证实际系统登记、受信任 HTTPS 回调、登录、续期、撤销、退出、跨系统隔离及目录开关。
- 7.3 由实际准入的合成身份完成引导、按钮授权与回收、成员启停、审计追溯与受控恢复。
- 7.4 在已登录状态下验证五页操作、多设备撤权、键盘焦点、缩放和减少动效。

## 18 位主键与空库重建验收（`standardize-scaffold-app-persistence`）

本地 VM（MySQL 8.0.42、Redis 8.10.2、Nacos 2.5.1）及宿主机（Oracle JDK 21.0.10、Node 24.14.1、npm 11.11.0，与[固定版本](../standards/tech-stack.md)的差异见上表）完成以下实测验证：

| 检查项 | 实际结果 | 边界与未验证项 |
| --- | --- | --- |
| 新版建表与初始化（任务 1.2、1.3） | 在一次性隔离空库执行新版 [schema.sql](backend/schema.sql) 与 [init.sql](backend/init.sql)：核对 9 张表（8 张核心业务表 + 1 张 `id_sequence`）、每表单列 `id` 主键、0 物理外键、1 行发号状态 + 36 行种子（偏移 `0`～`35` 共 37 个互异 18 位 ID，空成员/空绑定/空审计）。重跑保留人工修改的版本/引导时间/菜单名与发号状态；删除 `ADMIN` 模拟部分缺失时重跑报错中止；用触发器模拟种子写入中途失败时整批种子回滚归零且已预留号码不回收。测试后清理临时库并复查不存在 | 仅在 MySQL 8.0.42 单节点验证 |
| 后端构建、发号与隔离集成测试（任务 2.1～3.5、4.3） | `systems/scaffold-app/backend/` 在一次性隔离库 `scaffold_app_test_b28061acd2b44110` 上运行 `.\mvnw.cmd clean verify` 与 `dependency:tree`：**网关 2/2、主服务 29/29 全部通过（0 失败、0 错误、0 跳过）**。含 `IdWindowTest` 2、`MySqlDateTimeIdGeneratorTest` 1（双连接池 100 次并发申请 496 个不重复号码耗时 864 ms，覆盖回滚不复用、重启续号、锁超时、回拨、缺行及 `DatabaseGuard` 拒绝启动）、`ArchitectureTest` 1（确认无 `IdWorker`、无业务模块直访 `id_sequence`、跨模块隔离）、`ChangesTest` 2（发号失败不递归写审计）、`ManagementIntegrationTest` 18（非 1 `ADMIN` 主键引导/互撤/恢复版本冲突、未变更绑定不换号、拒绝 JSON 数字与科学计数法 ID、中心数字 `sub` 与本地 ID 分离等）。核查网关与主服务依赖树均无 Flyway，网关无发号代码，测试结束后临时库已删除确认不存在 | 提交结果未知与断网由单元测试覆盖，未做真实主从切换 |
| 契约与前端精度构建（任务 4.1、4.2） | [OpenAPI 3.1.1](contracts/openapi.yaml) 全部 29 处本地 ID 字段与参数收紧为 `^[1-9][0-9]{17}$`（保留版本号、权限码与中心主体原规则）并通过 SnakeYAML 解析核验。`systems/scaffold-app/frontend/` 执行 `npm.cmd run type-check`、`npm.cmd test`（2 套件 20/20，含 `workspace.ts` 拒绝 JSON 数字 ID 及 `Editor`/`MenuForm`/`GrantTree` 相邻 18 位 ID 测试）、`npm.cmd run build` 全部通过 | 宿主机 Node 24.14.1 / npm 11.11.0 高于固定版本 |
| 空库重建、一次性引导与双边真实联调（任务 5.1、5.2） | 重建专属空库 `scaffold_app`（9 表、0 外键、1 发号行 + 36 种子、`ADMIN` ID `202612270624000002`），移除 `app.recovery.*`，通过外部私有配置接入新版认证中心（`https://localhost:8443`）与 Nacos `local`/`SCAFFOLD_APP_GROUP` 依次启动 `scaffold-app-server`（18101）与 `scaffold-app-gateway`（18100）。`emp_v2_a`（中心 `sub=202612270609180003`）经真实 OIDC 引导生成本地成员 `202612270625080000` 与唯一 `ADMIN` 绑定；移除 `app.bootstrap-subject` 重启后再次登录不重复建档、不重复授权。联调跨系统目录（返回两位相邻 ID 用户）、预添加 `emp_v2_b`（本地 ID `202612270626230000`）、创建相邻角色（`202612270626230002` / `202612270626240000`）、授权与动态按钮增删；`emp_v2_b` 真实登录复用同一本地 ID，读受权接口 200、越权写 403 并记 `DENIED` 审计；中心撤销其准入后原未过期令牌调敏感接口实时内省返回 `401`，重授并重新登录恢复 `200` 且不重复建档；脱敏审计精准追溯 `targetId=202612270626240000` 且无凭据泄漏。真实无头 Chrome（SPKI 钉扎本地开发证书）从 `https://localhost:5174/` 经认证中心登录进入全部 5 个管理页，验证 `localStorage` 为空、`sessionStorage` 零凭据、授权树及审计详情展示 18 位 ID 无异常 | 未执行多实例压测与共享生产环境部署；本地开发证书为自签名 |
