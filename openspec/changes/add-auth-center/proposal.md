# Proposal

## Why

员工需要用同一账号进入获准的内部系统，管理员需要在人员变动时准确收回访问权。当前仓库已有[首期设计](../../../docs/auth-center/README.md)，尚无可运行的认证中心。首个系统接入前，需要统一登录、授权隔离和撤销生效时间的验收标准，避免各系统分别维护密码与登录状态。

## What Changes

- 在 `auth-center/` 建设统一认证中心。员工可激活账号、登录、进入获准系统、维护资料和管理设备。管理员可开通普通账号、登记接入方、分配准入、撤销访问和查询审计。
- 向第一方 Web 应用提供 OIDC 授权码与 PKCE、令牌轮换、实时内省和可选的人员目录。各系统独立授权，按场景区分退出本站、当前浏览器和全部设备。
- 明确撤销边界。撤销提交后，相关续期和下一次敏感操作被拒绝。普通请求按现有设计可使用尚未过期的访问令牌，首期窗口最长 10 分钟。
- 首期不建设业务系统 A、B，不集中管理业务角色、菜单或数据范围。不开放自主注册、第三方动态接入、机器身份、移动端、多因素认证或企业目录同步。

## Capabilities

### New Capabilities

- `auth-center/account-lifecycle`: 管理员引导与恢复、员工开通、资料、密码和账号状态。
- `auth-center/system-access`: 系统与客户端登记、启停、密钥交付和员工准入。
- `auth-center/browser-sso`: 统一登录、多标签页回调和跨系统单点登录。
- `auth-center/token-authorization`: 令牌签发与续期、内省、UserInfo、业务校验和撤权时效。
- `auth-center/session-revocation`: 设备会话、分范围退出、故障恢复与撤销一致性。
- `auth-center/user-directory`: 面向授权业务后端的最小用户目录。
- `auth-center/portal`: 员工工作台、个人设置、管理界面和交互反馈。
- `auth-center/operational-assurance`: 限流、审计、密钥轮换、数据保留与运行保障。

### Modified Capabilities

无。当前仓库尚无已归档能力。

## Impact

- 中心按[应用结构](../../../docs/auth-center/APP_STRUCTURE.md)交付含 Vue 资源的单个 Spring Boot JAR，依赖 MySQL、Redis、稳定的 HTTPS 发行方和受控签名密钥。上线顺序与恢复措施见[实施设计](design.md)。
- 本次落实[接入契约 v1](../../../docs/auth-center/contracts.md)与 [OpenAPI 草案](../../../docs/auth-center/contracts/openapi.yaml)，未提出不兼容变更。接入方自行登记客户端、明确敏感操作并验证本地权限。
- [业务系统清单](../../../systems/README.md)尚无已登记调用方。按[验收清单](../../../docs/auth-center/ACCEPTANCE.md)预留两套独立接入方的真实联调，未满足条件的项目保留待验收。
