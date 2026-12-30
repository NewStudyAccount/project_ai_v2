# scaffold-app 内省凭据热更新与双客户端轮换

首次部署需要更新 `scaffold-app-server`。此后，管理员在认证中心准备新凭据并发布到 Nacos，运行中的各实例就能切换凭据，无需重启。认证中心不会自动把新密钥同步到 Nacos。

计划轮换时，先让同一系统的两个资源服务器客户端同时有效，确认全部实例切换成功、使用旧凭据的请求结束后，再停用旧客户端。直接重置当前密钥会立即使旧密钥失效，热更新只能缩短这段中断时间。

## 1. 改造边界

原实现将 Basic 认证头固定在 `RestClient` 上，配置刷新后仍会发送旧凭据。现在由[主服务启动类](../../../systems/scaffold-app/backend/scaffold-app-server/src/main/java/com/projectai/scaffoldapp/ScaffoldAppServerApplication.java)装配 [Center](../../../systems/scaffold-app/backend/scaffold-app-common/scaffold-app-common-security/src/main/java/com/projectai/scaffoldapp/common/security/Center.java)，运行中只更新凭据快照。

| 模块 | 设计变更 |
| --- | --- |
| `server` | 复用现有 Nacos 配置导入和刷新机制，负责识别配置来源、读取完整凭据并通知 `Center` 更新。 |
| `common-security` | `Center` 持有一份当前凭据快照。复用原有 HTTP 客户端，发送请求时设置 Basic 头。该模块不引入 Nacos 依赖。 |

认证中心沿用[现有资源服务器契约](../../auth-center/contracts.md)，不接入 Nacos。网关、前端、数据库、外部接口、依赖版本均不变。保留固定 HTTP 发行方、禁止重定向、超时、JWT 验签、逐次实时内省与原有权限校验。此次只刷新凭据，不联动修改发行方、JWKS、受众、SPA 或目录开关。

## 2. 配置与生效规则

**部署约定：内省凭据只在 Nacos 中维护。** 本地使用 [Nacos 控制台](http://192.168.99.100:8848/nacos)，命名空间为 `local`，Group 为 `SCAFFOLD_APP_GROUP`，Data ID 为 `scaffold-app-server.yaml`，配置格式为 YAML。其他环境使用各自的命名空间。

以下仅为合并到原配置的片段。发布时保留其他配置，替换示意值，两个字段必须在同一份 YAML 中一次发布。

```yaml
app:
  introspection-client: scaffold-app-introspection
  introspection-secret: "<当前资源服务器客户端的一次性密钥>"
```

| 时机 | 取值与处理 |
| --- | --- |
| 启动时远端提供完整凭据 | 以该 Data ID 的整组凭据初始化。即使本地配置也有值，仍使用远端这一组。 |
| 启动时远端两项都未提供 | 代码仍会查找本地配置。按本部署方式已移除本地两项，进程可启动，但在加载有效凭据前，需内省的请求返回 `503`。 |
| 启动时远端仅提供一项或值非法 | 记录配置错误，凭据不可用，禁止从本地补另一项。修正后可通过完整发布恢复。 |
| 运行中收到完整合法的新配置 | 一次替换整组凭据。仅密钥值发生变化也要生效。重复发布同一组无需切换。 |
| 运行中配置缺项、清空、删除、解析失败或 Nacos 暂时不可达 | 不覆盖内存中的可用快照，不自动切回本地。未持有可用凭据时继续返回 `503`。删除 Nacos 配置不能代替在认证中心撤销凭据。 |

进程重启后会重新加载配置，不能依赖上一次运行的内存快照。

## 3. 刷新和请求处理

1. **读取同一份配置。** `server` 在初始化和 Spring Cloud 完成环境刷新后使用同一套读取规则。监听 `EnvironmentChangeEvent`，在回调内从当前环境中定位目标 Group 和 Data ID 对应的配置源，从同一份源数据读取两项。不能分别从合并后的 `Environment` 取默认值，否则远端漏填密钥时可能拼上本地旧密钥。刷新处理串行执行，每次读取最新配置，业务请求不访问 Nacos。
2. **校验并一次替换。** 客户端 ID 非空、长度不超过 100 且不含冒号，密钥非空，两项不得包含换行并须能按原 Basic 认证方式编码。校验和编码成功后，使用单个 `volatile` 引用替换不可变快照，快照包含客户端 ID 和编码后的 Basic 凭据。禁止在对象的字符串表示中输出凭据。格式校验无法确认密钥与客户端匹配，必须通过真实内省确认。
3. **每次出站请求只读一次快照。** 去掉构造阶段的默认 Basic 头和固定密钥字段。`active()` 与 `delegated()` 在发起调用时从同一个快照完成可用性检查与请求头设置，覆盖内省、用户目录、批量姓名、角色查询和成员可用性变更。保留原有用户令牌与追踪头。切换前已取到 A 的调用可继续完成，后续调用使用 B。
4. **保持鉴权语义。** 任一时刻每个实例只使用一组凭据。中心拒绝服务凭据或不可达时按原契约返回 `503`，不换另一组重试、不重放写操作、不使用历史内省结果放行。用户令牌失活仍返回 `401`，权限不足仍返回 `403`。内省响应的 `client_id` 继续与用户 JWT 中的 SPA 客户端核对，不能改成资源服务器的 ID。

## 4. 首次部署与日常轮换

### 首次切换到仅由 Nacos 提供凭据

1. 保留已启用的客户端 A（`scaffold-app-introspection`）。按第 2 节发布 A 的两项凭据并回读核对。已发布且一致时无需重新生成密钥。
2. 从主服务 [application.yaml](../../../systems/scaffold-app/backend/scaffold-app-server/src/main/resources/application.yaml) 中删除 `app.introspection-client`、`app.introspection-secret` 和注释中的旧密钥。保留 Nacos 连接配置及 `spring.config.import` 的值 `optional:nacos:scaffold-app-server.yaml?group=SCAFFOLD_APP_GROUP&refreshEnabled=true`。
3. 重新构建并部署主服务，逐实例重启一次。检查启动日志中的 `内省凭据已加载`、`source=SCAFFOLD_APP_GROUP@scaffold-app-server.yaml@` 前缀和客户端 A 的 ID。若来源为 `local`，检查部署包是否仍包含本地凭据。
4. 用有效的本站用户令牌逐实例请求 `GET /api/scaffold-app/v1/system/me`，确认返回 `200`。全部实例验证通过后，后续换密只需按下表操作，无需重新打包或重启。

### 日常双客户端轮换

| 步骤 | 管理员操作 | 继续条件 |
| --- | --- | --- |
| 1. 准备 B | 在认证中心 `/admin/clients` 为同一个 `scaffold-app` 新建 `RESOURCE_SERVER` 客户端 B。复制一次性密钥，核对目录权限与 A 一致，显式启用 B。保留 A 和可供回滚的完整 A 凭据。 | A、B 均启用，原有 `scaffold-app-web` 和用户授权不变。 |
| 2. 发布前验证 | 在受信任的服务端环境用 B 的 Basic 凭据和本站有效访问令牌调用 `POST /oauth2/introspect`。使用目录功能时一并核对目录访问。 | 内省返回 `active=true` 且声明匹配，所需目录权限正常。失败时停止发布。 |
| 3. 发布 B | 将 B 的 ID 和密钥一起写入原 Data ID，一次发布。 | 各实例接收变更。传播期间允许部分实例使用 A、部分使用 B。 |
| 4. 逐实例验证 | 对照当前实例清单检查切换日志，并在每个实例上用仍有效的原用户令牌访问 `GET /api/scaffold-app/v1/system/me`。启用目录时再用具备相应权限的管理员请求 `GET /api/scaffold-app/v1/system/directory?limit=1`。 | 每个实例均已使用 B，相关请求成功，旧凭据在途调用已结束。只通过网关随机访问一次不能证明所有实例都已切换。 |
| 5. 停用 A | 在认证中心停用 A，保留 B，复核受保护请求。 | 正常轮换不要求用户重新登录。下次可先为停用的 A 轮换密钥，再启用 A，按相反方向操作。 |

**回滚。** 有实例未刷新时保留 A、B，先核对实例配置来源和刷新日志。若 B 配错或验证失败，在 A 仍可信且有效的前提下，将两项一起改回 A 并重新发布，保留同一 Data ID 中其他配置。逐实例验证恢复并等待 B 的在途请求结束后，才可停用 B。若 A 已停用，先确认允许重新启用且凭据仍有效，否则修正 B 或签发新凭据。

**疑似泄露或已直接重置。** 优先在认证中心使泄露凭据失效，不复用已泄露的 A。若当前客户端已被重置，发布其原 ID 和新密钥即可热更新。旧密钥失效到各实例更新完成之间可能出现 `503`，不能承诺无中断。

## 5. 安全与验收

主服务配置及其历史版本仅授权必要的服务账号和运维人员访问。若现有 Data ID 对其他人员开放，发布密钥前先收紧权限。保护 Nacos 本地快照和 HTTP 内网链路，非本地密钥不得进入仓库。避免开启会打印配置正文或请求头的调试日志。

实例启动、切换成功或拒绝变更时，记录实例标识、时间、来源、客户端 ID 与结果。底层配置和协议异常保留脱敏后的堆栈及根因。严禁记录密钥、Basic 编码值、用户令牌或整份配置。配置已加载只代表本地替换成功，不能替代中心鉴权验证。

实施后的验收标准如下，当前尚未执行。

- 本地无远端凭据时仍可按现有方式启动。远端只发布一项时不会与本地值拼接。
- A 切换到 B 期间实例进程不重启，持续使用有效令牌访问受保护接口，无轮换导致的失败。停用 A 后各实例仍能正常访问，重启后的实例也能读取 B。
- 缺项或清空不覆盖运行中的有效快照。格式正确但密钥错误时，相关请求返回 `503`，修正或回滚后无需重启即可恢复。
- 同一客户端只更换密钥也能生效。用户令牌失活仍被拒绝，日志中无敏感值。

设计依据见[认证中心接入契约](../../auth-center/contracts.md)、[业务后端配置规范](../../standards/backend-architecture.md)与 [Spring Cloud Alibaba 2025.x 配置导入说明](https://sca.aliyun.com/docs/2025.x/user-guide/nacos/quick-start/)。
