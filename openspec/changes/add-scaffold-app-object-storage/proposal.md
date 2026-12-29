# Proposal

## Why

scaffold-app 已有独立的成员授权和操作审计，但管理端尚无法统一保存公开文件，也无法在切换存储服务时保留历史文件的访问路径。已确认的[交互原型](../../../docs/scaffold-app/oss/oss.html)和[对象存储设计](../../../docs/scaffold-app/oss/README.md)明确了多存储管理、业务引用及临时文件清理规则，需要将这些行为落实到本站前后端。

## What Changes

- 新增「对象存储」导航下的「存储配置」和「文件管理」。管理员维护多套 S3 兼容配置，测试连接、启停并指定默认项。切换只影响后续上传。
- 实现授权上传、范围内查询、公共链接直读、引用保护和删除。管理端独立上传长期保存，业务模块通过本地门面暂存和绑定，未绑定文件满 24 小时后由定时任务清理。
- 按已编写的[数据库设计](../../../docs/scaffold-app/oss/database.md)和[接口契约](../../../docs/scaffold-app/oss/contracts.md)接入发号、版本控制、逐次内省、RBAC 和审计，防止旧表单误投、并发误删及凭据泄露。
- **BREAKING** 新程序的安装基线由含字典的 12 张表扩至 15 张，需配套 OSS 权限和菜单种子。不得在旧库重放全量初始化脚本。已有系统管理 HTTP 路径和字段保持兼容。
- 范围限于本站公开文件。排除私密附件、自动迁移历史对象、代管远端桶策略、分片续传、跨系统存储中心和原型模拟工具。

## Capabilities

### New Capabilities

- `scaffold-app/storage-configuration` 管理 S3 兼容存储、凭据和连接测试，约束默认切换与配置退场。
- `scaffold-app/file-management` 管理上传、文件可见范围、公共访问、业务引用和文件生命周期。

### Modified Capabilities

## Impact

- 仅涉及 `systems/scaffold-app/`、[实例文档](../../../docs/scaffold-app/README.md)和新增依赖的[选型登记](../../../docs/standards/tech-stack.md)。调用方为本站 SPA 和本地业务模块。认证中心、其他系统及原有登录链路保持不变。
- 新增 `common-oss`、`module-oss-api`、`module-oss-biz`，由原 server 装配，复用现有网关。引入 AWS SDK for Java v2 S3，先以本地 MinIO 作为接入目标。按[统一 OpenAPI](../../../docs/scaffold-app/contracts/openapi.yaml)落实 15 个管理操作。
- 当前正式规格库为空。沿用在途的多模块重构、主键与持久化、数据字典、内置角色和 HTTP 通信变更。早期表数、种子和模块清单仅代表对应阶段，实施及后续同步时保留既有能力，按实例当前基线核对。
