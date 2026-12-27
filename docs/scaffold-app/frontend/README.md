# scaffold-app 管理端

[系统说明](../README.md) · [交互规则](../../scaffold/frontend/README.md) · [视觉规范](../../standards/frontend-ui.md)

在 `systems/scaffold-app/frontend/` 维护单一 Vue 工程。只开放成员、角色、权限目录、菜单与审计五页。授权码回调核验后访问本人上下文，令牌只留内存。前端仅控制展示。按[接口](../contracts/README.md)处理权限失效与编辑冲突。

## 开发与验证

按 `.nvmrc` 和 `packageManager` 选择 Node 与 npm。在 `systems/scaffold-app/frontend/` 运行 `npm ci`、`npm ls --depth=0`、`npm run type-check`、`npm test` 和 `npm run build`。当前基线未配置独立 lint 脚本。主题集中在 src/assets/theme.css 并统一映射 Element Plus。

本地启动前将 SCAFFOLD_TLS_CERT、SCAFFOLD_TLS_KEY 指向浏览器信任的本机 localhost 证书和私钥文件（仓库外）。运行 `npm run dev`，Vite 在 5174 将 /api/scaffold-app 代理至本机网关 18100。无证书时仅可做 HTTP 静态检查，不能进行 HTTPS 授权。生产托管须支持 SPA 路由回退和 API 同源转发。VITE_ISSUER 默认使用本地中心，VITE_DIRECTORY 仅在双方都已开通目录时设为 true。前端配置不含机密客户端凭据。

## 回归清单

- 自动化测试覆盖会话回调、声明核对、续期、权限变化、菜单切换草稿、树选择、筛选、失败重试及写入防重。测试替身只在 spec 文件中使用，不进入应用入口。
- 浏览器以真实准入身份进入五页，核对无角色、只读与 ADMIN 三种视图，按键盘完成焦点切换、取消确认与复位。以另一设备撤回权限，验证聚焦刷新、旧响应丢弃、标签清理和重新请求拒绝。
- 在 1440、1024、768、390、320px、200% 缩放及减少动效下核对筛选、表格、抽屉、二次确认和错误恢复。真实联调结果单独记录。
