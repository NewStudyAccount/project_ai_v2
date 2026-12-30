# 业务系统清单

[项目结构](../docs/standards/project-structure.md) · [后端开发规范](../docs/standards/backend-architecture.md) · [技术栈](../docs/standards/tech-stack.md) · [统一认证中心](../docs/auth-center/README.md)

本目录每个子目录对应一套独立业务系统源码；统一认证中心位于仓库根目录 `auth-center/`。

## 已登记系统与可选模块设计

- **独立业务系统**：
  - [scaffold-app 脚手架独立实例](../docs/scaffold-app/README.md)（源码：[scaffold-app/](scaffold-app/)）
  - [blog-app 博客业务系统](../docs/blog-app/README.md)（源码：[blog-app/](blog-app/)）

| 设计入口 | 定位 | 接入方式 |
| --- | --- | --- |
| [通用系统脚手架](../docs/scaffold/README.md) | 可独立验收的 RBAC 管理系统骨架 | 在具体业务系统内接入统一认证，提供成员、角色、权限、菜单与审计 |

## 新增业务系统

1. 选择唯一的英文小写连字符标识（如 `order-management`），确认 `systems/<系统标识>/` 尚不存在。
2. 在本页登记新系统，并在 `docs/<系统标识>/` 下维护系统说明、设计、受控 SQL（`backend/`）与接口契约（`contracts/`）。
3. 在 `systems/<系统标识>/` 初始化 `frontend/` 与 `backend/`。后端按[通用目录模板](../docs/standards/backend-architecture.md#通用目录模板)划分网关、主服务、技术组件与业务模块，所有子模块目录保留系统标识前缀。依赖版本严格遵循 [tech-stack.md](../docs/standards/tech-stack.md)。
4. 按 [认证中心接入说明](../docs/auth-center/README.md) 完成客户端、受众与内省配置，记录本地启动顺序与实测验证结果。
