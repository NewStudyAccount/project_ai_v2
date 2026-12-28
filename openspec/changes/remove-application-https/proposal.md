# Proposal

## Why

认证中心启动时依赖另一台电脑上的 localhost.p12，导致本机 Tomcat 初始化失败。业务系统的浏览器登录和后端认证调用也依赖 HTTPS，单独关掉中心的 SSL 会导致发行方、回调、会话与成员身份不一致，需要按[项目通信规范](../../../docs/standards/tech-stack.md#6-应用通信协议)一起迁移。

## What Changes

- **BREAKING** 两个系统的应用链路只使用 HTTP。保留本地端口，中心为 `http://localhost:8443`，业务入口为 `http://localhost:5174/`，网关和主服务仍为 18100、18101。移除证书、信任库和强制 HTTPS 的运行条件。
- **BREAKING** 同步中心发现元数据、令牌发行方、两个 SPA 的精确回调和来源、会话 Cookie、系统入口及头像来源规则。旧会话和授权失效，用户须重新登录。
- **BREAKING** 按原发行方和目标发行方精确迁移业务成员，保留成员 ID、状态、角色及管理员资格。发生身份冲突时停止切换。
- 保留签名密钥、JWT 验签、PKCE、CSRF、实时内省和权限边界。同步两端契约、初始化说明、测试和联调验收。

## Capabilities

### New Capabilities

- `auth-center/http-transport`：中心的 HTTP 监听、发行方、浏览器会话与应用地址登记。
- `scaffold-app/http-transport`：业务端的 HTTP 登录、中心调用、网关来源与存量身份连续性。

### Modified Capabilities

当前正式规格为空。与在途 `add-auth-center` 中 `auth-center/browser-sso` 的 HTTPS 和 Cookie 要求冲突，实施时同步修订该在途规格，避免归档后恢复旧要求。沿用 `add-scaffold` 的身份核验语义。

## Impact

涉及[中心架构](../../../docs/auth-center/architecture.md)、[认证契约](../../../docs/auth-center/contracts.md)、[业务接入](../../../docs/scaffold-app/README.md)、[后端配置](../../../docs/scaffold-app/backend/README.md)及双方已登记的调用方。依赖标准 HTTPS 发行方的外部客户端无法直接沿用。HTTP 传输仅适合受控链路，具体限制和恢复顺序见[设计](design.md)。

不升级依赖，不改表结构、不跨库操作、不改写历史 SQL，不变更包仓库、文档链接或中间件协议。缺失的 `jwks.json` 和 `blocklist.txt` 是独立的运行前置条件，须在联调前准备，不能随证书一起删除。
