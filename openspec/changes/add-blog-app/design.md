# Design

## Context

`blog-app` 是仓库中基于 `systems/scaffold-app` 复制并隔离演进的首套独立业务系统，已通过[交互原型](../../../docs/blog-app/prototype/index.html)确认交互细节，并在[业务与架构设计](../../../docs/blog-app/design.md)与[数据库设计与 ER 图](../../../docs/blog-app/database.md)中沉淀了完整领域模型。变更动机与范围见 [proposal.md](proposal.md)。

现行关键工程约束：
- `systems/scaffold-app/` 已具备 18 模块 Maven 聚合结构（`common-*`、`module-{system,audit,oss}`、`gateway`、`server`）和 Vue 3 + TypeScript + Element Plus + Pinia + Vue Router 管理端。
- `scaffold-app-module-oss-api` 的 `OssFiles` 已原生提供 `stage`、`getAll`、`bind`、`unbind`、`replaceReferences` 门面方法，支持 `Field(moduleCode, businessType, businessId, fieldCode)` 在业务事务内绑定与替换文件引用。
- `scaffold-app-module-system-api` 已提供 `Extension`、`Access`、`Guard`、`DisplayNames`，`scaffold-app-module-audit-api` 提供 `Audit`，`scaffold-app-common-mybatis` 提供 `SchemaRequirement` 与 `MySqlDateTimeIdGenerator`。

## Goals / Non-Goals

**Goals:**
- 以零侵扰方式将 `systems/scaffold-app/` 复制为 `systems/blog-app/`，完成全量坐标、包名、端口、Nacos 分组、数据库、API 前缀和认证客户端重命名与隔离。
- 新增内聚、无循环依赖的 `blog-app-module-blog`（`-api` / `-biz`）业务域，严格遵守 18 位主键、零物理外键、UTC `DATETIME(6)`、`SchemaRequirement` 与固定事务加锁顺序。
- 前端集成固定版本 `md-editor-v3`，无缝融入 `docs/standards/frontend.md` 的深蓝导航 + 蓝紫渐变视觉体系与响应式交互规范。
- 严格遵循 DDL 与种子分文件原则，维护独立的 `docs/blog-app/backend/schema.sql`、`init.sql` 与 `docs/blog-app/contracts/openapi.yaml`，保证本地开箱即用。

**Non-Goals:**
- 不改动 `systems/scaffold-app/`、`docs/scaffold-app/` 或 `auth-center/` 的任何代码。
- 不引入全文搜索引擎（Elasticsearch）、缓存层改造（Redis 仍仅用于网关限流）或公开免登录读者站点。
- 不自建独立文件表或图片上传接口替代 `OssFiles` 门面。

## Decisions

### 1. 复制隔离策略与标识映射
- **决策**：从 `systems/scaffold-app/` 排除构建产物（`target/`、`node_modules/`、`dist/`）后完整复制到 `systems/blog-app/`，系统级标识统一映射：
  - 系统标识：`scaffold-app` → `blog-app`
  - Java 根包：`com.projectai.scaffoldapp` → `com.projectai.blogapp`
  - 主服务启动类：`ScaffoldAppServerApplication` → `BlogAppServerApplication`
  - 数据库：`scaffold_app` → `blog_app`
  - Nacos Group：`SCAFFOLD_APP_GROUP` → `BLOG_APP_GROUP`
  - 端口：前端 `5174` → `5175`、网关 `18100` → `18200`、主服务 `18101` → `18201`
  - Redis 限流前缀：`local:scaffold-app:gw:rate:` → `local:blog-app:gw:rate:`
  - 认证配置：`blog-app-web`、`blog-app-api`、`blog-app-introspection`、`blog-app.api`
- **理由**：保证两套系统可在同一本机并行启动与联调，同时满足 `AGENTS.md` 对原脚手架零修改的硬性要求。
- **替代方案**：将脚手架抽成共享 Maven 父库跨系统复用。放弃原因：违反 `docs/standards/project-structure.md` 的系统独立隔离红线，易造成跨系统耦合与隐式升级风险。

### 2. 多级分类树存储与查询方案
- **决策**：`blog_category` 采用朴素邻接表（`parent_id BIGINT UNSIGNED NULL` + 索引 `ix_blog_category_parent (parent_id, sort_no, id)`），在服务端 Java 层内存装配树、校验成环与最大深度（≤ 5 层）、计算子树文章数及展开筛选子树 ID 集合。
- **理由**：博客分类规模通常在数十至数百条级别，邻接表结构朴素清晰、无需维护复杂的左右值（Nested Set）或闭包表冗余数据，移动节点与排序仅修改单行且无 SQL 方言/字符集混用风险。
- **替代方案**：闭包表或物化路径（`path` 字符串）。放弃原因：移动子树需批量更新多行路径，增加事务锁范围与一致性复杂度，属于过度设计。

### 3. 文章 Markdown 与 OSS 图文引用协同
- **决策**：
  - `blog_post` 存储 `content_md`（`MEDIUMTEXT`）与 `cover_file_id`（逻辑关联 `oss_file.id`），正文插图集合通过前端随表单提交 `contentFileIds`（仅接受有效 18 位字符串 ID），服务端在保存事务内统一调用 `OssFiles.replaceReferences(...)` 分别同步 `field_code = "cover"` 与 `field_code = "content"`。
  - 前端编辑器上传图片复用 `POST /api/blog-app/v1/blog/media/stage`（由 `blog-app-module-blog-biz` 校验 `blog.post.write` 权限后委托 `OssFiles.stage(...)` 写入 `TEMPORARY` 态并返回 18 位 `fileId` 与公共 URL），同时支持从已有 OSS 文件列表中选用图片。
- **理由**：复用 `OssFiles.stage` 可让仅拥有 `blog.post.write` 权限的作者直接上传文章配图而无需额外授予 OSS 全局管理权限，同时完整享受 OSS 的类型校验、SHA-256 去重、事务转正与 24 小时未绑定自动清理能力。
- **替代方案**：文章直接调用管理端 `/v1/oss/files` 长期上传。放弃原因：放弃草稿时会产生大量孤立永久文件无法自动回收，且权限边界耦合。

### 4. 前端 Markdown 组件选型与视觉接入
- **决策**：在 `systems/blog-app/frontend/` 引入固定版本 `md-editor-v3`（在实施阶段按 `npm` 当前稳定版本固定并同步写入 `package.json`、`package-lock.json` 与 `docs/standards/tech-stack.md`）。
- **理由**：原生 Vue 3 + TypeScript 支持，提供 `MdEditor`、`MdPreview`、`MdCatalog` 三个独立组件，满足分栏预览、只读阅读、目录大纲与 `onUploadImg` 钩子需求，维护成本低且社区活跃。
- **UI 与可访问性**：
  - 严格复用 `src/assets/theme.css` 的 `--ui-*` 变量映射 `md-editor-v3` 主题色，禁用额外动效库并遵守 `prefers-reduced-motion: reduce`。
  - 文章管理、分类管理、标签管理复用系统管理列表范式（深蓝顶栏/侧栏、单表连续行、筛选区、状态页签、二次确认危险操作默认焦点在取消）。
  - 编辑器与阅读页采用整页布局，窄屏（`< 960px` / `< 768px`）自动将分栏编辑器与右侧目录折叠为上下流式排布，确保 `1440 / 1024 / 768 / 390 / 320px` 无异常横向滚动。

### 5. 数据库 DDL、种子与并发锁序
- **决策**：
  - 在 `docs/blog-app/backend/schema.sql` 中完整包含 15 张脚手架基础表 + 4 张 `blog_*` 表（共 19 张表，全库零外键、UTC `DATETIME(6)`、`CHECK` 约束）。
  - 在 `docs/blog-app/backend/init.sql` 中保持原脚手架种子连续偏移并追加博客 7 项权限、1 个目录、3 个页面及对应按钮节点，最后更新 `id_sequence.last_id`。
  - 事务加锁顺序固定为：`blog_category`（按 `id` 升序）→ `blog_tag`（按 `id` 升序）→ `blog_post` → `oss_file`（由 `OssFiles` 按 `file_id` 升序锁定），防止跨表死锁。
  - `code` 等 `ascii_bin` 列的条件回退与格式化统一在 Java 层完成，禁止在 SQL 中与 `utf8mb4` 字面量混用 `COALESCE`/`IF`。

## Risks / Trade-offs

- **[批量复制重命名遗漏旧标识] → 缓解**：复制完成后全局检索 `scaffold-app`、`scaffoldapp`、`SCAFFOLD_APP`、`18100`、`18101`、`5174`、`scaffold_app`，逐项核对 POM、YAML、Java 包名、Vite 代理、前端常量及测试配置，并核实 `git status` 中 `systems/scaffold-app/` 零变更。
- **[`md-editor-v3` 样式或打包体积与 Element Plus 冲突] → 缓解**：在 `blog/post/` 页面级按需懒加载 `md-editor-v3` 及样式，仅在独立主题样式文件中覆盖变量，避免污染其他管理页面首屏与样式。
- **[正文手工删除 Markdown 图片链接但未从 `contentFileIds` 移除] → 缓解**：服务端保存文章时对比 `content_md` 中实际引用的图片 URL（结合 `OssFiles.getAll` 返回的公共 URL）对前端传入的 `contentFileIds` 做交集过滤，确保仅绑定正文实际仍在引用的文件。
- **[本地开箱即用与内省凭据] → 缓解**：沿用 `scaffold-app` 的 Nacos `optional:nacos:` 与本地虚拟机直连配置（`192.168.99.100`），不在源码硬编码生产密钥；在 `docs/blog-app/backend/README.md` 明确认证中心登记、建库顺序与本地启动步骤。
