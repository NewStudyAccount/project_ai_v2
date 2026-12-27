# 业务系统清单

[项目结构](../PROJECT_STRUCTURE.md) · [统一认证中心](../docs/auth-center/README.md) · [新系统模板](_template/README.md)

本目录每个正式子目录对应一套业务系统。`_template/` 只提供目录和文档，构建、测试和部署流程应跳过该目录。统一认证中心位于仓库根目录的 `auth-center/`。

## 系统与模块设计

已登记 [scaffold-app 脚手架独立实例](../docs/scaffold-app/README.md)，[工程](scaffold-app/)开发中。认证中心登记与真实联调状态见实例说明。

以下保留通用设计和可选模块的独立入口。

| 设计 | 定位 | 接入方式 |
| --- | --- | --- |
| [通用系统脚手架](../docs/scaffold/README.md) | 可独立验收的 RBAC 管理系统骨架 | 在实际系统内接入统一认证，提供成员、角色、权限、菜单与审计 |
| [Blog](../docs/blog/README.md) | 后续可选内容模块 | 挂载到所属系统，复用其身份、权限、前端、网关和主服务，无独立系统登记 |

## 新增业务系统

1. 选择唯一的英文小写标识，多词用连字符分隔。确认 `systems/<系统标识>/` 尚不存在。
2. 将 `systems/_template/` 复制到 `docs/<系统标识>/`，保留四份说明文件作为文档模板。检查新目录的 Git 忽略规则。
3. 在 `docs/<系统标识>/` 内维护需求、设计、数据模型和验收文件。源码及构建运行所需文件放在 `systems/<系统标识>/`。
4. 填写 `docs/<系统标识>/README.md` 和三个子目录的说明，替换示例模块名和占位内容，在本页登记并链接新系统。
5. 根据[认证中心接入说明](../docs/auth-center/README.md)记录接入信息。仅在 `docs/<系统标识>/contracts/` 维护本系统对外提供的接口。
6. 初始化工程时按[固定版本](../TECH_STACK.md)分别创建前后端构建配置，记录实际命令、测试结果和联调依赖。

例如，订单查询页面和服务分别放在 `systems/order-management/frontend/` 和 `systems/order-management/backend/`，接口契约放在 `docs/order-management/contracts/`。
