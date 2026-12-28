# Design

## Context

[提案](proposal.md)覆盖两个独立系统。当前[中心契约](../../../docs/auth-center/contracts.md)要求 HTTPS，中心既是发行方又托管自身 SPA。[业务系统](../../../docs/scaffold-app/README.md)的 SPA 跨端口直连中心，业务 API 由 Vite 代理至网关，主服务独立验证 JWT。[成员表](../../../docs/scaffold-app/backend/schema.sql)按 `(issuer, subject)` 唯一定位身份。切换协议会同时改变浏览器来源和身份键。

## Goals / Non-Goals

- 两个系统在没有证书、信任库和 HTTPS 代理的环境中完成登录、授权及业务访问。验收依据为[中心规格](specs/auth-center/http-transport/spec.md)和[业务规格](specs/scaffold-app/http-transport/spec.md)。
- 保留协议路径、客户端 ID、业务受众、数据库结构、现有权限及前端布局。只调整协议相关校验、提示和按钮状态，沿用[界面规范](../../../docs/standards/frontend-ui.md)的错误可读性、键盘操作与响应式布局。
- 不引入双协议兼容、证书生成器、跳过验签的客户端或新依赖。该方案不提供公网明文认证部署。

## Decisions

### 1. 保留端口，统一地址

| 用途 | 本机目标 |
| --- | --- |
| 中心发行方、登录及管理 | `http://localhost:8443` |
| 中心 SPA 回调 | `http://localhost:8443/oauth/callback` |
| 业务入口、网关允许来源 | `http://localhost:5174/`、`http://localhost:5174` |
| 业务 SPA 回调 | `http://localhost:5174/oauth/callback` |
| 业务后端可信 JWKS | `http://localhost:8443/oauth2/jwks` |
| 业务 API | 同源 `/api/scaffold-app/**` → HTTP 网关 18100 → `lb://scaffold-app-server`（18101） |

保留 8443 可以减少端口和启动配置变动。开发入口绑定回环，统一使用 localhost，避免与 127.0.0.1 混作同一来源。中心移除 `server.ssl` 证书设置，禁用自动升级协议。以经过校验的固定发行方生成发现、令牌 iss、UserInfo 受众及同源判定，不从请求头拼接地址。校验最终生效配置，防止旧配置覆盖。

### 2. 同时处理来源、会话和授权

- 中心统一调整 CenterProperties、BrowserBoundary、SpaOrigins、Clients、Access 和 Accounts 的协议检查。入口、回调、头像来源都按用途解析 URI，保留原有路径和字符限制。头像仅允许已核验的 HTTP 来源，未配置时继续拒绝外部地址。同步接入管理、个人设置与用户管理表单。禁止简单放宽为任意协议。
- 采用 `ac-session`，设置 HttpOnly、SameSite=Lax、Path=/，不设置 Domain、Secure，也不使用[要求 Secure 的 __Host- 前缀](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie#cookie_prefixes)。同步 Spring Session 和 AccountApi 的清除逻辑，覆盖退出、改密与撤销。Cookie 不按端口隔离，业务代理及网关不得向主服务转发 Cookie，跨域协议调用不带 Cookie。
- 两个 SPA 都使用现有 oauth4webapi。在各自的请求选项中仅为固定、已核验的 HTTP 中心启用 `allowInsecureRequests`，覆盖发现、换码、取公钥验签、UserInfo、刷新及撤销中实际使用的请求。严格比对返回端点，禁止跟随意外跳转。保留超时、state、nonce、PKCE S256、令牌验签和回调清理。业务 App.vue 和 session.ts 移除按 HTTPS 禁用操作的逻辑，能力不足时提供可读错误。

### 3. 业务服务按固定地址访问中心

删除 Vite 的证书文件读取与 SCAFFOLD_TLS_CERT、SCAFFOLD_TLS_KEY 配置。更新业务端发行方、网关 allowed-origin 及 server 的 issuer、jwks。检查[两个 Nacos Data ID](../../../docs/scaffold-app/backend/README.md)和前端构建覆盖值。Center、AccessTokens 移除专用信任库参数和 SSLContext 加载，保留超时与禁止重定向，校验公钥地址属于配置的中心。继续按原规则做验签、内省及目录授权，依赖故障时拒绝相应请求。

### 4. 在维护窗口一次切换

双发行方并行会使同一主体同时对应两条成员记录。采用停写、预检、分别迁移、验证后开放的顺序。各系统仅操作本库，分别提供可重入的显式 SQL 和核验、恢复说明，放在各自的 `docs/<id>/backend/`。不使用跨库事务，不在启动时改数据。

## Risks / Trade-offs

- **明文传输** → 口令、令牌和内省凭据可能泄露，发现文档及公钥可能被篡改。JWT 验签本身无法保护公钥获取链路。限定为受控链路，跨主机须另有传输保护。此方案偏离 [OIDC Discovery §3](https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderMetadata) 和 [Bearer Token §5.2](https://datatracker.ietf.org/doc/html/rfc6750#section-5.2)，第三方严格客户端可能拒绝接入。
- **浏览器限制** → 按[浏览器安全上下文规则](https://developer.mozilla.org/en-US/docs/Web/Security/Defenses/Secure_Contexts)优先以 localhost 实测。普通局域网 HTTP 地址不能假定可用 Web Crypto。不得以弱随机数、关闭验签或浏览器放宽安全策略替代。
- **启动依赖仍缺失** → 本机现有 JWKS 与禁用密码清单路径同样失效。联调前直填有效的仓库外路径，检查活动 kid 与清单格式。不得提交私钥、伪造密码或以空文件代替。
- **规格冲突** → 实施时核对 `add-auth-center` 的 browser-sso、设计及相关任务，统一修订仍在途的 HTTPS 要求。若届时已归档，按正式规格补充 MODIFIED 差异后再实施。旧验收结果保留日期和原语境。

## Migration Plan

1. **预检**。盘点旧发行方、客户端、业务入口、头像来源、回调和所有配置覆盖。确认新旧中心是同一身份源。备份配置与受影响记录，生成按主键限定的迁移清单。在两个系统停写后复核版本与行数。任何无法确认归属的地址或同一 subject 在新旧发行方下均存在时，停止切换。
2. **中心库**。空库先在同一连接设置 `@init_center_redirect_uri` 为 HTTP 回调后执行既有初始化脚本。存量库只对核准记录更新 ac_system 入口、oauth2_registered_client 精确回调及适用的退出回调，保持客户端与绑定关系，衔接版本、审计和撤销规则。头像只替换核验可用的地址。通过中心既有撤销及清理机制失效旧会话、授权码与刷新链，不清空共享 Redis。
3. **业务库**。空库无需修改成员。存量库在事务内按清单、旧 issuer 与版本匹配更新 sys_member.issuer，保留 ID、subject、状态、角色引用并推进版本。冲突或受影响行数不符则回滚。复查唯一性、管理员和成员角色数量，重跑时已迁移记录无变化。
4. **验证**。先启中心，核对发现及回调，再启动业务 server、gateway、前端。验证两端重新登录、原成员权限、刷新与撤销、旧凭据拒绝及浏览器网络记录，完成后才恢复流量。
5. **恢复**。任一阶段失败保持停写，按清单和版本仅逆转本次变更，恢复两端原配置、制品和登记，检查旧环境证书与依赖可用后再开放。禁止复活已撤销凭据或覆盖后续写入，要求重新登录。
