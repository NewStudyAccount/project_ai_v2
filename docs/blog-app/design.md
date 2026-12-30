# blog-app 业务与架构设计

[系统首页](README.md) · [已确认交互原型](prototype/index.html) · [数据库设计与 ER 图](database.md) · [后端开发规范](../standards/backend-architecture.md) · [前端开发规范](../standards/frontend.md)

本文以已确认的[交互原型](prototype/index.html)为交互基线，定义 `blog-app` 博客业务域的模块边界、前端页面组织、核心业务规则、Markdown 编辑与 OSS 协同机制以及权限审计设计。

## 1. 模块架构与依赖边界

`blog-app` 复制 `scaffold-app` 既有工程骨架，保留 `system`、`audit`、`oss` 三个基础业务域及五个 `common-*` 技术组件，并在 `blog-app-module/` 下新增独立业务域 `blog-app-module-blog`：

```mermaid
flowchart LR
    Web["blog-app 前端 (Vue 3 + md-editor-v3)"] -->|"HTTP Bearer /api/blog-app/**"| GW["blog-app-gateway (WebFlux 18200)"]
    GW -->|"lb://blog-app-server"| SRV["blog-app-server (18201)"]
    SRV --> BlogBiz["blog-app-module-blog-biz"]
    BlogBiz --> BlogApi["blog-app-module-blog-api"]
    BlogBiz --> SysApi["blog-app-module-system-api"]
    BlogBiz --> AuditApi["blog-app-module-audit-api"]
    BlogBiz --> OssApi["blog-app-module-oss-api"]
    BlogBiz --> DB[("MySQL blog_app")]
    OssApi -.->|"OssFiles 门面"| OssBiz["blog-app-module-oss-biz"]
    OssBiz --> DB
    OssBiz --> MinIO[("MinIO / S3")]
    Web -.->|"预览/展示公共链接"| MinIO
```

### 后端新增模块职责

| 模块目录（位于 `systems/blog-app/backend/blog-app-module/`） | 职责与依赖边界 |
| --- | --- |
| `blog-app-module-blog/` | 博客业务域聚合 POM |
| `blog-app-module-blog/blog-app-module-blog-api/` | 仅依赖 `blog-app-common-core`；提供文章状态枚举、只读查询契约与领域 DTO |
| `blog-app-module-blog/blog-app-module-blog-biz/` | 独占 `blog_category`、`blog_tag`、`blog_post`、`blog_post_tag` 四张表；通过 `controller/`、`service/`、`dal/` 分层实现业务；通过 `Extension` 注册菜单与权限、通过 `SchemaRequirement` 参与启动校验、通过 `DisplayNames` 解析作者名、通过 `Audit` 写审计、通过 `OssFiles` 维护图片引用 |

> 严禁 `blog-app-module-blog-biz` 直接跨表访问 `sys_*` 或 `oss_*` 表，也禁止反向被 `common-*` 或其他 `-biz` 模块依赖。

## 2. 前端页面、路由与组件选型

在保留脚手架原有 10 个系统与对象存储页面的基础上，按[前端开发规范](../standards/frontend.md)新增 `blog` 一级业务模块（路由文件 `src/router/modules/blog.ts`，接口 `src/api/blog/`，类型 `src/types/blog/`）：

| 功能 | 页面键（`routeKey`） | 路由地址 | 页面组件（相对于 `src/views/`） | 说明 |
| --- | --- | --- | --- | --- |
| 文章管理 | `blogPost` | `/blog/posts` | `blog/post/PostPage.vue` | 文章列表、多维筛选、状态流转、置顶与删除 |
| 文章编写 / 编辑 | `blogPostEditor` | `/blog/posts/new`<br>`/blog/posts/:id/edit` | `blog/post/PostEditor.vue` | 整页 Markdown 编辑器（新建与编辑复用，支持未保存离开确认） |
| 文章阅读预览 | `blogPostReader` | `/blog/posts/:id` | `blog/post/PostReaderPage.vue` | 整页文档阅读、吸顶目录大纲与 OSS 附件关联清单 |
| 分类管理 | `blogCategory` | `/blog/categories` | `blog/category/CategoryPage.vue` | 多级树形分类列表、展开/折叠、父级调整与删除拦截 |
| 标签管理 | `blogTag` | `/blog/tags` | `blog/tag/TagPage.vue` | 标签词库、色标预览、关联文章跳转与删除拦截 |

### Markdown 组件选型

- 引入 **`md-editor-v3`**（按仓库 `.npmrc` `save-exact=true` 锁定具体版本，并在正式实施时同步登记到技术栈清单）。
- 核心使用其内置组件：
  - `MdEditor`：分栏实时预览、纯编辑/纯预览切换、工具栏快捷语法、代码块高亮、`onUploadImg` 钩子对接 OSS 上传。
  - `MdPreview`：文章阅读页纯只读安全渲染（遵循 XSS 过滤，不执行脚本）。
  - `MdCatalog`：编辑器与阅读页右侧自动提取 `H1–H3` 目录大纲（TOC）并支持平滑定位。
- 主题适配：通过 CSS 变量映射复用 `src/assets/theme.css` 中的 `--ui-*` 色板，禁止在页面硬编码色值。

## 3. 核心业务规则

### 3.1 文章管理与状态流转

```mermaid
stateDiagram-v2
    [*] --> DRAFT: 新建存为草稿
    [*] --> PUBLISHED: 新建并直接发布
    DRAFT --> PUBLISHED: 发布 (记录 published_at)
    PUBLISHED --> OFFLINE: 下架
    OFFLINE --> PUBLISHED: 重新发布
    OFFLINE --> DRAFT: 退回草稿 (可选修订)
    DRAFT --> [*]: 删除 (同步清理标签与 OSS 引用)
    PUBLISHED --> [*]: 删除 (二次确认，同步清理关联)
    OFFLINE --> [*]: 删除 (二次确认，同步清理关联)
```

- **基础字段**：标题（必填，≤ 120 字）、所属分类（必填，18 位字符串 ID）、标签（0–5 个，支持编辑页内快速新建标签）、置顶标记（`pinned`）、摘要（可选，≤ 300 字；留空时服务端自动去除 Markdown 标记并截取正文前 120 字）、封面图（可选，OSS 文件 ID）、Markdown 正文（`content_md`）。
- **排序与筛选**：
  - 默认按 `pinned DESC, updated_at DESC, id DESC` 排序，确保置顶文章固定在前部。
  - 支持关键词（标题/摘要）、状态页签（`ALL` / `PUBLISHED` / `DRAFT` / `OFFLINE`）、分类（**选中父分类自动匹配该分类及其全部子孙分类**）、标签、仅看置顶组合筛选。
- **并发控制**：所有写操作（编辑、发布、下架、置顶、删除）均校验乐观锁 `version`；版本不一致时返回 `409 CONFLICT`，防止双窗口覆盖。
- **统计与目录**：字数、预计阅读时长与目录大纲由正文实时计算，不落冗余字段。

### 3.2 多级树形分类管理

- **层级模型**：采用邻接表 `parent_id`（顶级分类 `parent_id IS NULL`），支持多级嵌套；服务层约束**最大深度为 5 层**，避免异常深树影响渲染与查询。
- **防成环保护**：新建或编辑修改 `parent_id` 时，服务端事务内校验目标父节点存在，且不得为自身或自身任意后代节点；校验失败返回 `400` / `409`。
- **编码与排序**：`code` 全表唯一（小写英文、数字及连字符，用于稳定标识与 URL/检索）；同父级下按 `sort_no ASC, id ASC` 排序。
- **启停策略**：
  - 停用分类仅阻止新建文章选用，不破坏已有历史文章关联。
  - 编辑已关联停用分类的文章时，允许保留原分类提交，并在界面给出明确提示；若改选其他分类则只能选择启用态分类。
- **文章数汇总**：分类树接口返回每个节点的 `directPostCount`（本级文章数）与 `totalPostCount`（含所有子孙分类文章总数），点击后可直接带该分类 ID 跳往文章列表查看子树下全部文章。
- **删除前双重拦截（`409`）**：
  1. 若存在任意直接子分类，拒绝删除并提示先删除或移出子分类；
  2. 若存在任意关联文章，拒绝删除并提示先迁移或删除关联文章；
  3. 仅空闲叶子分类允许二次确认后永久删除。

### 3.3 标签管理

- **唯一性**：`code`（小写英文、数字、连字符）与 `name` 均全表唯一，避免同义重复标签。
- **色标枚举**：限定为 `primary`（靛蓝）、`info`（信息蓝）、`success`（青绿）、`warning`（琥珀）、`neutral`（中性灰），与前端规范色板一一对应。
- **快速新建**：文章编辑页允许具备 `blog.tag.write` 权限的用户通过弹窗快速创建标签并自动选中到当前文章。
- **删除保护（`409`）**：事务内检查 `blog_post_tag` 关联计数，存在关联文章时返回 `409` 拦截，需先在文章中移除标签后再删。

### 3.4 Markdown 图文与 OSS 协同流程

1. **上传暂存**：用户在编辑器选择封面图或通过 `md-editor-v3` 插入/粘贴图片时，前端调用 OSS 暂存上传接口（或复用已有 OSS 文件），拿到 18 位 `fileId` 与公共访问链接（封面展示缩略图，正文插入 `![name](publicUrl)` 并记录 `contentFileIds`）。
2. **事务绑定**：保存/更新文章时，后端在 `READ COMMITTED` 事务内写入文章后，通过 `OssFiles` 本地门面同步两组引用：
   - 封面引用：`module_code='blog'`, `business_type='post'`, `business_id=post.id`, `field_code='cover'`
   - 正文引用：`module_code='blog'`, `business_type='post'`, `business_id=post.id`, `field_code='content'`
   - 新绑定的 `TEMPORARY` 文件转为 `ACTIVE` 并清除过期时间；本次移除的旧文件解除引用，若不再被其他业务引用则恢复 24 小时临时过期计时，交由 OSS 定时清理任务回收。
3. **放弃编辑与删除清理**：未保存即关闭编辑器时，已上传的临时图片无需手工处理，按 OSS 24 小时策略自动清理；删除文章时同事务解除全部 `cover` 与 `content` 引用。

## 4. 权限、菜单与审计规划

### 4.1 权限目录（新增 7 项）

| 权限码 | 名称 | 资源 / 动作 | 敏感级 | 说明 |
| --- | --- | --- | --- | --- |
| `blog.post.read` | 查看文章 | `blog_post` / `read` | `NORMAL` | 列表、详情阅读、附件引用查看 |
| `blog.post.write` | 编辑文章 | `blog_post` / `write` | `SENSITIVE` | 新建、编辑、保存草稿、置顶、删除 |
| `blog.post.publish` | 发布与下架文章 | `blog_post` / `publish` | `SENSITIVE` | 文章发布与下架状态流转 |
| `blog.category.read` | 查看分类 | `blog_category` / `read` | `NORMAL` | 查看分类树与统计 |
| `blog.category.write` | 维护分类 | `blog_category` / `write` | `SENSITIVE` | 新建、编辑、移动父级、启停、删除 |
| `blog.tag.read` | 查看标签 | `blog_tag` / `read` | `NORMAL` | 查看标签列表与文章计数 |
| `blog.tag.write` | 维护标签 | `blog_tag` / `write` | `SENSITIVE` | 新建、编辑、删除标签 |

> `ADMIN` 系统角色自动覆盖所有新增有效权限；普通角色按需在角色管理页勾选授权。

### 4.2 菜单与按钮规划

- 新增一级目录：`博客内容管理`（`DIRECTORY`，`module_code='blog'`）
- 目录内页面（`PAGE`）：`文章管理`（`blogPost`）、`分类管理`（`blogCategory`）、`标签管理`（`blogTag`）
- 按钮权限节点（`BUTTON`）：分别挂载在对应 `owner_route_key` 下，控制新建/编辑/发布/删除等操作按钮展示；后端接口逐次独立内省并鉴权。

### 4.3 操作审计

文章创建、更新、发布、下架、置顶、删除，以及分类与标签的新建、更新、启停、删除，均在业务事务内调用 `Audit` 接口写入 `sys_audit`（`module_code='blog'`）。审计详情仅记录目标 ID、标题/名称、状态前后变更、分类/标签变更摘要与版本号，**不记录完整 Markdown 正文与任何敏感凭据**。
