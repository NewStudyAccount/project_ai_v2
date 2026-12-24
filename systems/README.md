# 业务系统清单

[项目结构](../PROJECT_STRUCTURE.md) · [统一认证中心](../auth-center/README.md) · [新系统模板](_template/README.md)

本目录每个正式子目录对应一套业务系统。`_template/` 只提供目录和文档，构建、测试和部署流程应跳过该目录。统一认证中心位于仓库根目录的 `auth-center/`。

## 已登记系统

暂无正式业务系统。首次登记时用实际信息替换本段，每个系统记录名称、目录链接、业务职责、认证接入状态和其他依赖系统。

## 新增业务系统

1. 选择唯一的英文小写标识，多词用连字符分隔。确认 `systems/<系统标识>/` 尚不存在。
2. 在 `systems/` 下复制整个 `_template/` 目录，改为该标识。保留 `frontend/`、`backend/`、`contracts/` 和四份说明文件。
3. 填写新系统的 `README.md`，更新三个子目录的说明，替换示例模块名和占位内容，在本页登记并链接新系统。
4. 根据[认证中心接入说明](../auth-center/README.md)记录接入信息。仅在本系统的 `contracts/` 维护本系统对外提供的接口。
5. 初始化工程时按[固定版本](../TECH_STACK.md)分别创建前后端构建配置，记录实际命令、测试结果和联调依赖。

例如，新系统的标识为 `order-management` 时，系统根目录是 `systems/order-management/`。订单查询页面、服务和契约分别放在该目录的 `frontend/`、`backend/` 和 `contracts/` 下。
