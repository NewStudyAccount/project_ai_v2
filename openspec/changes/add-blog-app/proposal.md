# Proposal

## Why

当前仓库已完成统一认证中心（`auth-center`）及完备的业务脚手架实例（`systems/scaffold-app`），但尚未落地首个真实业务系统。为满足团队沉淀技术文章、按多级分类与多维标签组织知识库、并以 Markdown 沉浸式编写与图文管理的需求，需要基于 `scaffold-app` 完整复制并隔离演进第一套独立业务系统 `blog-app`，同时保证原 `scaffold-app` 源码与文档零改动。

## What Changes

- **新建独立业务系统 `blog-app`**：
  - 在 `systems/blog-app/` 复制 `systems/scaffold-app/` 的前后端工程并完成全量重命名与隔离（Maven 坐标 `com.projectai:blog-app*`、Java 根包 `com.projectai.blogapp`、前端端口 `5175`、网关端口 `18200`、主服务端口 `18201`、API 前缀 `/api/blog-app/`、Nacos Group `BLOG_APP_GROUP`、独立库 `blog_app`、独立认证客户端 `blog-app-web` / `blog-app-api` / `blog-app-introspection`），严禁修改 `systems/scaffold-app/` 及 `docs/scaffold-app/`。
  - 在 [systems/README.md](../../../systems/README.md) 登记 `blog-app`，在 `docs/blog-app/` 补全 `backend/schema.sql`、`backend/init.sql`、`backend/README.md`、`frontend/README.md` 与 `contracts/openapi.yaml`。
- **新增博客后端业务域 `blog-app-module-blog`**：
  - 按 `backend-architecture.md` 拆分为 `blog-app-module-blog-api` 与 `blog-app-module-blog-biz`，独占 `blog_category`、`blog_tag`、`blog_post`、`blog_post_tag` 四张表（18 位时间序列主键、零物理外键、UTC `DATETIME(6)`）。
  - 实现多级树形分类 CRUD（防成环、最大深度 5 层、停用保留历史回显、子树文章数汇总、删前子分类与文章引用 409 拦截）。
  - 实现标签词库 CRUD（编码与名称唯一、色标枚举、删前引用 409 拦截）。
  - 实现文章全生命周期管理（草稿/已发布/已下架状态流转、置顶推荐、子树分类/标签/关键词筛选、摘要自动提取、乐观锁 `version` 并发控制），通过 `OssFiles` 本地门面在同事务绑定/替换/释放封面图与 Markdown 文内图片引用，通过 `Extension` 注册 7 项权限与菜单，通过 `DisplayNames` 解析作者名，通过 `Audit` 写入操作审计，通过 `SchemaRequirement` 接入启动守护校验。
- **新增博客前端模块与 Markdown 组件**：
  - 在 `systems/blog-app/frontend/` 保留脚手架既有 10 个基础管理页面，新增文章管理、整页 Markdown 编辑器、文章阅读预览、多级分类管理、标签管理页面与对应路由、接口、类型定义。
  - 引入固定版本 `md-editor-v3`（提供分栏实时预览、目录大纲 `MdCatalog`、只读阅读 `MdPreview` 及 `onUploadImg` 对接 OSS 暂存上传），并在 [docs/standards/tech-stack.md](../../../docs/standards/tech-stack.md) 同步登记该前端依赖版本。
- **非目标（本变更不包含）**：
  - 不搭建免登录公开博客前台站点、评论系统、文章历史版本回滚、自定义 URL `slug` 或文章回收站/软删除。
  - 不改动 `auth-center/` 代码及 `systems/scaffold-app/` 任何文件。
- **不兼容变更**：无（纯增量新建独立业务系统）。

### 参考设计与契约

- 系统概览与原型：[docs/blog-app/README.md](../../../docs/blog-app/README.md)、[docs/blog-app/prototype/index.html](../../../docs/blog-app/prototype/index.html)
- 业务与架构设计：[docs/blog-app/design.md](../../../docs/blog-app/design.md)
- 数据库与 ER 图：[docs/blog-app/database.md](../../../docs/blog-app/database.md)
- 全局规范与认证契约：[docs/standards/backend-architecture.md](../../../docs/standards/backend-architecture.md)、[docs/standards/frontend.md](../../../docs/standards/frontend.md)、[docs/standards/tech-stack.md](../../../docs/standards/tech-stack.md)、[docs/auth-center/contracts.md](../../../docs/auth-center/contracts.md)

## Capabilities

### New Capabilities
- `blog-app/system-foundation`: 独立博客业务系统的工程隔离、统一认证接入、网关转发、脚手架底座复用（RBAC/审计/字典/OSS）及启动数据库守护校验。
- `blog-app/taxonomy-management`: 多级树形分类管理（层级维护、防成环、最大深度约束、启停回显、子树统计与删前 409 拦截）与标签词库管理（唯一性、色标与删前 409 拦截）。
- `blog-app/post-authoring`: Markdown 博客文章全生命周期管理（CRUD、草稿/发布/下架与置顶流转、多维及子树筛选、乐观锁、`md-editor-v3` 编辑预览与目录大纲、通过 `OssFiles` 同事务绑定与释放封面/正文图片引用）。

### Modified Capabilities
<!-- 无既有规格变更 -->

## Impact

- **新增目录与文件**：`systems/blog-app/`（前后端完整独立工程）、`docs/blog-app/backend/`、`docs/blog-app/frontend/`、`docs/blog-app/contracts/`。
- **仓库级索引更新**：[systems/README.md](../../../systems/README.md)（登记 `blog-app`）、[docs/standards/tech-stack.md](../../../docs/standards/tech-stack.md)（登记 `md-editor-v3` 固定版本）。
- **外部依赖与环境**：需在本地 MySQL 创建空库 `blog_app` 并依次执行 `schema.sql` 与 `init.sql`；需在认证中心登记 `blog-app` 系统及对应客户端，在 Nacos `local` 命名空间 `BLOG_APP_GROUP` 维护 `blog-app-gateway.yaml` 与 `blog-app-server.yaml`。
- **受影响调用方**：仅 `blog-app` 自身前端 SPA 调用 `/api/blog-app/**`；`auth-center` 与 `systems/scaffold-app` 均零代码改动。
