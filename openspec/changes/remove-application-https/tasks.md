# Tasks

## 1. 协议与变更协调

- [x] 1.1 在根目录复核已有规格、在途变更和工作区。按设计协调 add-auth-center 的 browser-sso 及关联材料，确认登录、Cookie 和来源要求无冲突，对涉及的变更逐个执行 `openspec validate <变更名> --type change --strict` 并通过后实施。
- [ ] 1.2 列出双方本地、构建、Nacos 覆盖项和存量地址映射。核对目标来源、客户端与回调，验证原发行方归属、JWKS 活动 kid 和密码清单可读性，记录未满足项但不记录凭据。

## 2. auth-center

- [x] 2.1 移除 SSL 与证书路径，配置回环 HTTP 监听和固定发行方。增加启动及发现测试，验证无证书访问、错误发行方拒绝、发现端点和令牌 iss、aud 一致。
- [x] 2.2 统一会话 Cookie 创建、轮换与清除，覆盖退出、改密和撤销。测试 Cookie 属性、旧会话失效、CSRF 拒绝及仅凭 Cookie 不得访问管理 API。
- [x] 2.3 调整入口、回调、头像与来源校验，补充服务端测试，验证精确 HTTP 来源通过、HTTPS 和伪造来源拒绝、跨域不携带 Cookie 及管理接口隔离。
- [ ] 2.4 更新中心 SPA 会话请求、接入和头像表单。测试 HTTP 发现、换码、验签与刷新，检查错误提示、键盘操作及窄屏显示。在 auth-center/ui 执行 `npm.cmd run type-check`、`npm.cmd test`、`npm.cmd run build`。
- [x] 2.5 在 docs/auth-center/backend 提供空库参数说明、存量迁移和恢复脚本。用隔离库验证精确登记、旧授权码及刷新链失效、版本冲突、重复执行和回退，确认历史 SQL 无改动。
- [x] 2.6 更新中心 README、架构、契约和 OpenAPI，核对服务器地址、Cookie 名及 URL 约束。在 auth-center 用项目指定 Maven 执行 `mvn.cmd verify`，验证内嵌前端制品和后端测试，单列跳过的集成项。

## 3. scaffold-app

- [x] 3.1 去掉 Vite 的 TLS 输入与登录、重试按钮的 HTTPS 限制，按固定中心更新所有授权请求。覆盖 PKCE、签名、UserInfo、刷新、撤销、错误端点与 Web Crypto 不可用场景。在 frontend 执行 `npm.cmd run type-check`、`npm.cmd test`、`npm.cmd run build`。
- [x] 3.2 更新 gateway 来源和 server 的 issuer、jwks，移除专用信任库配置及加载逻辑。增加网关、Center、AccessTokens 测试，验证 Cookie 剥离、禁止重定向、旧来源和旧令牌拒绝、内省故障 503 与目录权限。
- [x] 3.3 在 docs/scaffold-app/backend 提供成员迁移预检、执行与恢复脚本。隔离库覆盖空库、原管理员、停用成员、其他发行方、身份冲突、并发版本变化、重跑与回退，核对 ID 和角色关系保持不变。
- [x] 3.4 更新业务接入、前后端启动和配置说明，核对接口契约与两个 Nacos Data ID，移除证书准备步骤。在 backend 执行 `.\mvnw.cmd verify`，记录模块结果与跳过项。

2.4 的类型检查、单测和构建通过。独立浏览器验证停在登录页，未确认登录后的键盘和窄屏效果。1.2 已核对仓库配置和本机文件，实际 Nacos 覆盖、存量身份归属由用户联调时核验。

## 4. 跨系统联调与交付检查

4.1、4.2 由用户自行执行，实施阶段仅执行 4.3。

- [ ] 4.1 在无证书、无应用信任库环境按顺序启动中心、主服务、网关与前端。检查实际生效地址，记录两端浏览器登录、跨系统单点登录、回调、API、刷新、撤销和退出结果，核对应用流量无 HTTPS 请求或协议升级。
- [ ] 4.2 演练存量切换和中途失败恢复。验证成员权限不变、旧凭据不可用、错误回调和未登记来源被拒绝。追加脱敏验收记录，保留历史记录。
- [x] 4.3 检索两端运行配置、源码、当前接入说明和正向测试中的 HTTPS 依赖，逐项解释历史记录、负例与外部引用。复跑严格校验、`git diff --check` 和 `git status --short`，列出通过、失败与未执行项。
