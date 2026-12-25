# 业务系统清单

[项目结构](../PROJECT_STRUCTURE.md) · [统一认证中心](../docs/auth-center/README.md) · [新系统模板](_template/README.md)

本目录每个正式子目录对应一套业务系统。`_template/` 只提供目录和文档，构建、测试和部署流程应跳过该目录。统一认证中心位于仓库根目录的 `auth-center/`。

## 已登记系统

| 系统 | 职责 | 接入与依赖 | 状态 |
| --- | --- | --- | --- |
| [Blog 博客系统](../docs/blog/README.md) · `blog` | 公开阅读、检索、员工投稿、编辑审核与内容管理 | 计划接入统一认证中心，使用 Nacos 和独立 MySQL 逻辑库 | [设计评审中](../openspec/changes/add-blog/proposal.md)，尚未建工程或登记客户端 |

## 新增业务系统

1. 选择唯一的英文小写标识，多词用连字符分隔。确认 `systems/<系统标识>/` 尚不存在。
2. 将 `systems/_template/` 复制到 `docs/<系统标识>/`，保留四份说明文件作为文档模板。检查新目录的 Git 忽略规则。
3. 在 `docs/<系统标识>/` 内维护需求、设计、数据模型和验收文件。源码及构建运行所需文件放在 `systems/<系统标识>/`。
4. 填写 `docs/<系统标识>/README.md` 和三个子目录的说明，替换示例模块名和占位内容，在本页登记并链接新系统。
5. 根据[认证中心接入说明](../docs/auth-center/README.md)记录接入信息。仅在 `docs/<系统标识>/contracts/` 维护本系统对外提供的接口。
6. 初始化工程时按[固定版本](../TECH_STACK.md)分别创建前后端构建配置，记录实际命令、测试结果和联调依赖。

例如，订单查询页面和服务分别放在 `systems/order-management/frontend/` 和 `systems/order-management/backend/`，接口契约放在 `docs/order-management/contracts/`。
