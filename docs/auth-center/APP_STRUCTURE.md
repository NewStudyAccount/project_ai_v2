# 认证中心单体应用结构

[认证中心说明](README.md) · [交互原型](prototype/index.html) · [统一技术栈](../../TECH_STACK.md) · [接口契约](contracts.md) · [架构流程](DESIGN.md)

认证中心是一个 Spring Boot 单体应用。Vue 3 页面、OIDC 授权服务、管理 API 和数据访问统一构建并打包为单个可执行 JAR；源码目录按职责划分模块，不代表独立微服务或独立部署单元。

## 代码布局

```text
auth-center/
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/maven-wrapper.properties
├── ui/                         Vue 3 源码与 npm 锁文件
└── src/
    ├── main/
    │   ├── java/com/projectai/authcenter/
    │   │   ├── AuthCenterApplication.java
    │   │   ├── config/         安全过滤链、发号器、启动只读校验、错误与边界
    │   │   ├── application/    跨模块用例与事务编排、HTTP API、受控运维命令
    │   │   └── modules/
    │   │       ├── user/       用户中心（独占用户主数据）
    │   │       │   ├── account/     账号与启停状态（ACTIVE / DISABLED）
    │   │       │   ├── profile/     统一资料与目录视图
    │   │       │   └── credential/  Argon2id 密码凭据与密码策略校验
    │   │       ├── access/     系统登记、用户准入及版本控制
    │   │       ├── client/     OAuth 客户端业务归属、SAS 适配与启停管理
    │   │       ├── session/    中心 SSO 会话建立、失效、退出与 Redis 清理
    │   │       ├── protocol/   OIDC、SAS 授权上下文、令牌指纹与实时内省
    │   │       └── audit/      脱敏审计记录、查询与紧急补记队列
    │   └── resources/
    │       ├── application.yaml
    │       └── mapper/         自定义 MyBatis 映射（按需）
    └── test/java/com/projectai/authcenter/
```

`ui/` 中的 Vue 应用以 `CENTER_SPA` 公共客户端身份执行授权码 + PKCE `S256`，使用内存中的 access token 调用管理与个人 API。先构建 `ui/dist/`，Maven 在打包时将其复制到 `target/classes/static/`，由同一个可执行 JAR 提供静态资源与接口服务。建库与初始化 SQL 统一放在 [backend](backend/)，运行资源不含建库或迁移脚本。

## 单体内模块边界

| 模块 | 负责内容 | 独占维护的数据 | 对其他模块提供的能力 |
| --- | --- | --- | --- |
| `user`（用户中心） | 管理员创建 `ACTIVE` 账号、统一登录名规范化、Argon2id 密码凭据与策略校验、基础资料、本人改密、管理员直接改密、停用（保留凭据）与恢复 | `ac_user`、`ac_user_profile`、`ac_user_credential` | 按稳定 `user_id` 查询认证所需账号状态、搜索与分页；建号、资料维护、凭据验证、本人改密、管理员改密、启停与管理员资格变更用例 |
| `access` | 业务系统目录、用户系统准入的授予与撤销 | `ac_system`、`ac_user_system_access` | 校验用户能否进入指定系统并返回准入版本；按系统分页提供目录候选 ID |
| `client` | 客户端用途、所属系统、启停与密钥轮换 | `ac_client_binding` 与 SAS `oauth2_registered_client` 本地适配器 | 校验客户端是否可用及其系统归属、回调来源提取 |
| `session` | 中心浏览器 SSO 会话记录、会话撤销及 Redis 清理队列 | `ac_sso_session`、`ac_session_cleanup`，Redis 中 Spring Session 上下文 | 创建、核验、查询和撤销中心 SSO 会话 |
| `protocol` | SAS/OIDC 端点、授权码与 PKCE、JWT 签发与 JWKS、公共客户端刷新令牌轮换与重用检测、实时内省与撤销 | `oauth2_authorization`、`ac_authorization_binding`、`ac_token_fingerprint` | 协议端点、进程内实时授权检查与级联撤销，不拥有用户资料 |
| `audit` | 脱敏审计写入、筛选查询与紧急撤销补记队列 | `ac_audit_event`、`ac_audit_retry` | 记录安全和管理操作结果，支持分页检索与详情查看 |

### 依赖方向与隔离约束

- `application` 调用各模块公开接口，编排建号（含可选初始准入）、改密/停用后的跨模块撤销、目录查询及受控运维命令（仅保留 `ops:grant` / `ops:remove` 等资格维护，移除 `ops:bootstrap` / `ops:reissue`）。
- `protocol` 通过 `user`、`access`、`client`、`session` 的只读接口核验身份、准入、注册和会话，仅写入自身授权表；上述四模块不反向依赖 `protocol`。
- `user` 是全部用户主数据表的唯一写入方，不向其他模块暴露密码哈希；其他模块不得直接引用 `user` 的 Mapper 或实体，跨模块传递稳定 18 位字符串 ID 与明确 DTO。
- `audit` 接收脱敏事件，不反向依赖业务模块。

## Spring Authorization Server 扩展

保留标准发现、JWKS、授权码与 PKCE 校验、OIDC 登录和协议错误处理，使用独立安全过滤链区分协议端点、同源表单/退出接口及 Bearer API。

| 扩展点 | 职责与限制 |
| --- | --- |
| 注册与登录 | `client` 实现本地 `RegisteredClientRepository` 适配器，与 `ac_client_binding` 原子更新。`user` 提供安全主体，主体名与 `sub` 均使用不变的 18 位用户 ID 字符串。认证前校验回调，授权前与换码时复核准入 |
| 令牌生成 | `OAuth2TokenCustomizer<JwtEncodingContext>` 只定制访问令牌。`OAuth2TokenGenerator` 为已登记且通过 S256 的公共 SPA 签发高熵不透明刷新令牌，设置 `reuseRefreshTokens(false)` 并持久化每代 SHA-256 指纹 |
| 客户端识别 | 为公共 SPA 刷新与撤销增加限定端点及参数的 `AuthenticationConverter` 与 `AuthenticationProvider`，仅对 `none` 公共客户端解析无密钥请求并绑定校验刷新令牌归属。内省与目录仍强制机密客户端 Basic 认证 |
| 刷新与撤销 | 定制刷新与撤销处理器，复核客户端、安全版本、作用域和绝对截止时间；已消费令牌进入重用撤销分支，提交撤销后再返回 `invalid_grant` |
| 存储与内省 | 自定义 `OAuth2AuthorizationService` 与内省处理器，不存储明文授权码或令牌，按原值 SHA-256 指纹恢复授权与令牌状态；中心 API 进程内复用同一实时检查 |
| UserInfo | 校验本次 JWT、实时授权、受众与范围，实时查询 `user` 资料并映射 `sub`、`name`、`preferred_username` |

## 页面路由与交互架构

页面严格遵循[前端视觉与交互规范](../../FRONTEND_DESIGN.md)与已确认的[交互原型](prototype/index.html)。移除 `/activate` 路由及所有激活码、重置码交互。登录与全局退出确认采用独立居中单栏（416px）；员工工作台和个人区采用 56px 深夜蓝顶栏；管理区增加 224px 深夜蓝左侧导航栏，普通员工不可见管理入口。

| 路由 | 可见范围 | 主要职责与交互形态 |
| --- | --- | --- |
| `/login` | 未登录用户 | 独立单栏登录页，仅含账号、密码和通栏「登录」按钮及联系管理员辅助提示；无激活入口、无自助找回密码入口；失败保留账号、清空密码并显示统一错误 |
| `/oauth/callback` | 中心 SPA | 精确登记的 OIDC 回调，立即清理地址栏查询参数并用 PKCE 换码，仅显示「正在验证身份…」与必要错误 |
| `/sign-out` | 已登录用户 | 独立单栏退出确认页，说明将关闭当前浏览器统一登录态并撤销此浏览器下全部业务系统授权（不影响其他设备） |
| `/home` | 已登录员工 | 居中工作台（最大宽 1200px），按 1–4 列网格展示已获准且启用的业务系统入口，悬停微抬与箭头位移；提供「个人资料与密码」「登录设备」入口；无可用系统时显示空态提示 |
| `/me` | 已登录用户 | 居中单列表单（最大宽 640px），分「基础资料」与「修改密码」两区块；本人改密校验当前密码、新密码与确认密码，二次确认后全设备下线并跳回 `/login` |
| `/me/sessions` | 已登录用户 | 展示本人全部有效中心会话（设备名、18 位会话 ID、登录时间、最近活动、是否当前设备），支持「退出此设备」与「退出全部设备」（危险确认框默认聚焦取消） |
| `/admin/users` | 中心管理员 | 员工账号治理主视图：顶部指标条（总账号/正常/已停用/在线会话与启用系统）+ 状态分段筛选（全部/正常/已停用）+ 搜索框（展示名/登录名/18 位 ID）+ 类型筛选。所有编辑与管理操作通过 **440px 右侧抽屉**就地完成：新建员工账号（手填或一键生成初始密码 + 可选初始系统准入，创建即 `ACTIVE`）、编辑资料、**直接修改普通员工密码**（手填或一键生成并强制下线）、系统准入开关、查看与强制踢出员工设备；停用/恢复使用 **420px 确认弹窗**并明确说明“停用保留凭据、撤销准入与会话；恢复不自动恢复准入”。顶部专用安全区用于一次性展示生成的初始密码或新密码 |
| `/admin/systems` | 中心管理员 | 接入系统管理：状态分段筛选 + 搜索；表格展示系统名、`systemKey`、18 位 ID、入口 URL、关联 SPA 与资源服务器启用计数、状态；通过右侧抽屉登记/编辑系统；启用前明确校验至少存在 1 个启用 SPA 与 1 个启用资源服务器 |
| `/admin/clients` | 中心管理员 | 客户端管理：用途分段（全部/浏览器应用/资源服务器）+ 所属系统筛选 + 搜索；`CENTER_SPA` 展示为预置受保护项；业务客户端通过右侧抽屉登记/编辑，资源服务器支持「轮换密钥」并在顶部专用安全区一次性展示明文密钥 |
| `/admin/audit` | 中心管理员 | 审计记录：支持按时间区间（默认最近 24 小时、最长 31 天）、动作、结果及关键词（操作人/目标 ID/`traceId`）筛选；点击行通过右侧抽屉查看完整脱敏字段与 `safe_details` |

中心管理接口要求 `center.api` + `center.admin` + 当前管理员资格。前端权限仅控展示，所有权限、版本与业务规则均由服务端独立校验。
