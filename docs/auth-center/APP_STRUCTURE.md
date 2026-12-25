# 认证中心单体应用结构

[认证中心说明](README.md) · [统一技术栈](../../TECH_STACK.md) · [接口契约](contracts.md) · [架构流程](DESIGN.md)

认证中心是一个 Spring Boot 应用。Vue 页面、OIDC 授权服务、管理 API 和数据访问一起构建并部署；源码目录用于组织职责，不代表独立服务或独立部署单元。

## 代码布局

```text
auth-center/
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/maven-wrapper.properties
├── ui/                         Vue 源码与 npm 锁文件
└── src/
    ├── main/
    │   ├── java/com/projectai/authcenter/
    │   │   ├── AuthCenterApplication.java
    │   │   ├── config/
    │   │   ├── application/    跨模块用例与事务编排
    │   │   └── modules/
    │   │       ├── user/       用户中心
    │   │       │   ├── account/     账号及状态
    │   │       │   ├── profile/     资料与目录查询
    │   │       │   ├── credential/  密码凭据
    │   │       │   └── activation/  激活与重置
    │   │       ├── access/     系统登记、用户准入及版本控制
    │   │       ├── client/     OAuth 客户端业务归属与启停管理
    │   │       ├── session/    中心 SSO 会话建立、失效与退出
    │   │       ├── protocol/   OIDC、SAS 授权上下文与令牌管理
    │   │       └── audit/      登录与管理事件
    │   └── resources/
    │       ├── application.yaml
    │       ├── mapper/         自定义 MyBatis 映射（按需）
    │       └── db/migration/   Flyway 版本化迁移
    └── test/java/com/projectai/authcenter/
```

上图是目标布局，各模块按任务逐步建立。`ui/` 中的 Vue 应用以 SPA 公共客户端身份执行授权码 + PKCE，使用 access token 调用管理 API。先构建 `ui/dist/`，Maven 在资源处理阶段将其复制到 `target/classes/static/`，由同一个 Spring Boot 可执行 JAR 提供。生成文件留在构建目录，源码目录不保存副本。认证中心只发布和运行这一个应用。

## 单体内模块边界

上述目录是同一 Spring Boot 进程中的业务模块，不是独立服务。首期不引入模块间 HTTP/RPC，也不为每个模块单独部署。

| 模块 | 负责内容 | 独占维护的数据 | 对其他模块提供的能力 |
| --- | --- | --- | --- |
| `user`（用户中心） | 管理员创建与开通账号、登录名、密码凭据、统一基础资料、账号状态、激活与重置流程 | `ac_user`、`ac_user_profile`、`ac_user_credential`、`ac_activation_code` | 按稳定 `user_id` 查询认证所需账号状态；账号创建、资料维护、密码变更、停用及激活用例 |
| `access` | 系统目录、用户进入系统的准入与撤销 | `ac_system`、`ac_user_system_access` | 判断用户能否进入指定系统，并返回用于授权快照的版本 |
| `client` | 客户端用途、所属系统和启停控制 | `ac_client_binding`；SAS 客户端协议配置仍由 SAS 注册库维护 | 校验客户端是否可用及其系统归属 |
| `session` | 中心浏览器登录会话记录、会话撤销及 Redis 清理 | `ac_sso_session`、`ac_session_cleanup`，Redis 中 Spring Session 登录上下文 | 创建、检查和撤销中心 SSO 会话 |
| `protocol` | SAS/OIDC 端点、授权码与 PKCE 流程、JWT 签发与公钥发布、刷新令牌轮换、授权内省与撤销 | SAS 授权数据及 `ac_authorization_binding`、`ac_token_fingerprint` | 协议端点和内部授权流程，不拥有用户资料 |
| `audit` | 统一审计记录与查询 | `ac_audit_event` | 记录安全和管理操作结果 |

模块通过各自的应用服务接口协作。其他模块不得直接引用 `user` 的 Mapper、持久化实体或表结构；身份访问通过 `user` 提供的只读查询/应用服务，用户变更通过 `user` 的用例接口完成。模块间传递稳定 ID 和明确 DTO，不共享可变实体。跨模块编排由应用用例负责，事务边界要显式标注。

为保留未来拆分边界，`user` 是全部用户主数据表的唯一写入方，其他模块仅通过其公开能力读取必要身份信息。用户 ID 永不复用，并作为 OIDC `sub`；跨服务调用和业务系统关联使用 `issuer + sub`。密码、登录名规范化规则和用户表不被其他模块复制维护。未来若独立部署用户中心，需要把这些应用服务接口演进为版本化 API，并为账号停用、密码重置等安全变更设计可靠事件/撤销传播；当前不提前引入消息基础设施或跨服务数据库事务。

### 依赖方向

`application` 调用各模块公开接口，负责开通、停用、跨模块撤销和目录查询。`protocol` 通过 `user`、`access`、`client`、`session` 的只读接口核验身份、准入、注册和会话，写入自身授权记录。上述四个模块相互独立，不回调 `protocol`。由编排层在同一事务中调用各自的写接口完成撤销。`audit` 接收脱敏事件，不反向依赖其他模块。登录通过 `user` 的凭据校验接口取得身份，不向其他模块返回密码哈希。目录先由 `access` 分页确定当前系统已获准的候选 ID，再由 `user` 过滤非活动用户并批量返回允许的字段。

## Spring Authorization Server 扩展

保留标准发现、JWKS、授权码与 PKCE 校验、OIDC 登录和协议错误处理。使用独立的安全过滤链区分协议、同源会话页面及 Bearer API。以下均为项目待实现的扩展，不能仅靠启用 grant 或关闭刷新令牌复用完成。

| 扩展点 | 职责与限制 |
| --- | --- |
| 注册与登录 | `client` 封装 `RegisteredClientRepository`，与业务绑定原子更新。`user` 提供安全主体，主体名和 `sub` 均使用不变的用户 ID。认证前按客户端校验回调，授权前、换码时再次核对准入 |
| 令牌生成 | `OAuth2TokenCustomizer<JwtEncodingContext>` 只定制访问令牌。`OAuth2TokenGenerator` 为已登记且通过 S256 的公共 SPA 签发不透明刷新令牌，设置 `reuseRefreshTokens(false)`，限制到期时间并持久化每代指纹 |
| 客户端识别 | 保留标准 PKCE 换码处理。为刷新和撤销分别增加限定端点及参数的 `AuthenticationConverter` 和 `AuthenticationProvider`。仅对登记为 `none` 的 SPA 解析无密钥请求，校验刷新令牌归属。公开的 `client_id` 单独不能证明客户端身份。内省和目录仍要求机密客户端认证 |
| 刷新与撤销 | 定制刷新及撤销处理器，执行[事务规则](DATA_MODEL.md)，复核客户端、版本、作用域和截止时间。已消费的令牌进入重用分支，不交给只识别当前令牌的默认处理器。撤销按会话和客户端限定，跨客户端请求不得撤销其他授权 |
| 存储与内省 | 自定义 `OAuth2AuthorizationService` 及内省处理器，按本次原始值指纹恢复对应授权与该枚令牌。只允许本系统资源服务器内省访问令牌。中心 API 直接复用同一状态检查服务 |
| UserInfo | 校验本次 JWT、实时授权、受众和范围。通过 `user` 查询当前资料并映射声明，不以最近签发的令牌或旧 ID Token 中的资料替代 |

实现参考 [SAS 核心组件](https://docs.spring.io/spring-authorization-server/reference/core-model-components.html)、[协议端点配置](https://docs.spring.io/spring-authorization-server/reference/protocol-endpoints.html) 和[公共客户端指南](https://docs.spring.io/spring-authorization-server/reference/guides/how-to-pkce.html)。框架升级后按[验收清单](ACCEPTANCE.md)复核扩展行为。

## 页面与权限

页面沿用[前端视觉与交互规范](../../FRONTEND_DESIGN.md)。登录、激活、回调和退出确认使用独立单栏，员工工作台和个人设置使用顶部导航，管理区增加侧栏。普通员工不显示管理入口。

| 路由 | 可见范围 | 主要职责 |
| --- | --- | --- |
| `/login` | 未登录用户 | 中心登录；登录失败保留账号并展示统一错误 |
| `/activate` | 持有一次性激活码的用户 | 激活账号或设置重置后的密码 |
| `/oauth/callback` | 中心 SPA | 精确登记的 OIDC 回调，清理查询参数并换码 |
| `/me` | 登录用户 | 更新资料、修改密码 |
| `/me/sessions` | 登录用户 | 查看本人会话，退出指定会话或全部设备 |
| `/admin/systems` | 中心管理员 | 系统登记、编辑和启停 |
| `/admin/clients` | 中心管理员 | SPA 与资源服务器登记、配置、启停和凭据轮换 |
| `/admin/users/:id/sessions` | 中心管理员 | 查看普通账号会话，撤销指定会话或全部设备 |
| `/admin/audit` | 中心管理员 | 分页查询脱敏审计 |
| `/home` | 员工 | 展示已获准且启用的系统入口 |
| `/admin/users` | 中心管理员 | 创建普通账号、发码、重置和停用 |
| `/admin/users/:id/access` | 中心管理员 | 查看并调整用户的系统准入 |
| `/sign-out` | 已登录用户 | 确认退出当前浏览器关联的中心登录和授权 |

中心受 Bearer 保护的 API 先校验 JWT 和中心 API 受众，再通过 `protocol` 模块在进程内复用内省状态检查，无需向自身发送 HTTP 请求。中心页面 API 要求 `center.api`，管理接口还要核对 `center.admin` 和当前管理员资格。业务角色、菜单和数据范围仍归各业务系统管理。

### 关键页面的视觉与反馈

| 场景 | 页面内容与交互 |
| --- | --- |
| 登录、激活 | 标题下依次为账号、密码和通栏“登录”按钮，次入口为“激活账号或重置密码”。不提供注册。凭据错误统一提示“登录失败，请检查账号和密码”，保留账号、清空密码。激活页收集账号、一次性码和新密码，成功后引导重新登录 |
| 回调、工作台 | 回调只显示“正在验证身份…”和必要的失败提示。工作台从 `/api/v1/me` 的 `systems` 生成入口，以系统名和方向箭头组成整块链接，目标取已登记的 `entryUrl`。列表为空时显示“暂无可进入的系统，请联系管理员开通”，请求失败时单独提供重试 |
| 账号管理 | 标题右侧放“新建账号”。列表列出展示名、登录名、账号类型、状态和操作。根据 `isAdmin` 显示“中心管理员”或“普通员工”。按接口顺序展示，只有返回 `nextCursor` 才提供下一页。当前接口没有总数和搜索条件。新建仅填写登录名和展示名，不代设密码 |
| 账号状态 | `ACTIVE` 用绿色“正常”，`DISABLED` 用中性灰“已停用”。`PENDING` 根据 `pendingPurpose` 用琥珀色区分 `ACTIVATE`“待激活”和 `RESET`“待重置密码”。每个状态都有图标和文字。停用确认说明将清除密码、撤销全部准入、会话和授权，恢复后需重新分配准入 |
| 系统准入、客户端 | 准入页展示目标账号和逐系统的变更，明确准入不授予业务权限。发码、轮换密钥的单次明文使用专门结果区，提示关闭后无法再次查看，禁止进入通知、列表和审计详情。响应丢失时先重读版本，再由操作者确认新操作 |
| 会话与退出 | 会话页区分“退出此设备”和“退出全部设备”。业务系统区分“退出当前系统”和“退出当前浏览器所有系统”，前者说明影响本站全部标签页，后者跳转中心确认。中心未确认撤销时明确提示，不显示退出成功 |

交互分支以[接入契约](contracts.md)、[账号生命周期](DESIGN.md)和 [OpenAPI](contracts/openapi.yaml) 为准。中心管理员在账号管理页只能修改普通员工账号。服务端重新校验账号状态与权限。

## 构建与运行

Vue 源码在 `ui/` 安装依赖、执行类型检查和构建；Spring Boot 在认证中心根目录编译并打包。构建过程将 Vue 输出放入应用静态资源，产物是一个可执行 JAR。认证中心没有单独的前端部署、后端服务拆分或微服务注册流程。
