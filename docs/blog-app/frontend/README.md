# blog-app 管理端

[系统说明](../README.md) · [业务与架构设计](../design.md) · [接口契约](../contracts/openapi.yaml) · [前端开发规范](../../standards/frontend.md)

前端工程位于 [systems/blog-app/frontend/](../../../systems/blog-app/frontend/)，在完整保留脚手架 10 个系统与对象存储页面的基础上，新增 `blog` 一级业务模块，引入 `md-editor-v3` 实现 Markdown 撰稿、分栏实时预览、目录大纲与安全阅读。

## 1. 新增博客页面与路由

路由定义位于 [src/router/modules/blog.ts](../../../systems/blog-app/frontend/src/router/modules/blog.ts)，并在 [src/router/pages.ts](../../../systems/blog-app/frontend/src/router/pages.ts) 汇总。

| 功能 | 页面键 | 路由地址 | 页面组件（相对于 `src/views/`） | 权限要求 |
| --- | --- | --- | --- | --- |
| 文章管理 | `blogPost` | `/blog/posts` | `blog/post/PostPage.vue` | `blog.post.read` |
| 新建文章 | `blogPostNew` | `/blog/posts/new` | `blog/post/PostEditor.vue` | `blog.post.write` |
| 编辑文章 | `blogPostEdit` | `/blog/posts/:id/edit` | `blog/post/PostEditor.vue` | `blog.post.write` |
| 文章阅读 | `blogPostReader` | `/blog/posts/:id` | `blog/post/PostReaderPage.vue` | `blog.post.read` |
| 分类管理 | `blogCategory` | `/blog/categories` | `blog/category/CategoryPage.vue` | `blog.category.read` |
| 标签管理 | `blogTag` | `/blog/tags` | `blog/tag/TagPage.vue` | `blog.tag.read` |

## 2. 源码目录职责（博客模块）

- `src/types/blog/index.ts`：对齐 [openapi.yaml](../contracts/openapi.yaml) 定义分类、标签、文章、状态计数、媒体项与统计看板聚合类型，18 位 ID 与 `version` 全程按 `string` 处理。
- `src/api/blog/{category,tag,post,dashboard}.ts`：复用 `src/api/client.ts`（`domain = 'blog'`）发起 `/api/blog-app/v1/blog/**` 请求，校验 18 位字符串 ID 与统一错误响应。
- `src/views/home/HomePage.vue`：管理端博客统计看板首页（4 张核心 KPI 指标卡、近 30 天 / 近 6 个月原生 SVG 趋势图、文章状态环形图、顶级分类占比、作者产出贡献与内容完整度巡检；无 `blog.post.read` 权限时自动降级为规范功能入口卡）。
- `src/assets/blog.css`：博客列表、多级树缩进、整页编辑器/阅读器布局及 `md-editor-v3` 的 `--ui-*` 主题变量映射。
- `src/views/blog/category/CategoryPage.vue`：多级树形分类展开/折叠列表、全部展开/折叠、过滤保留上级路径、`+ 子分类`、编辑防成环与删前 409 拦截提示。
- `src/views/blog/tag/TagPage.vue`：标签色标预览、CRUD 与引用 409 拦截提示。
- `src/views/blog/post/{PostPage,PostEditor,PostReaderPage}.vue`：文章多维/子树筛选、置顶与发布/下架流转、`MdEditor`/`MdPreview`/`MdCatalog` 集成、封面与文内图片对接 OSS 暂存上传及图库选图、未保存离开确认。

## 3. 本地开发与检查

前端开发入口为 `http://localhost:5175/`，Vite 将 `/api/blog-app` 代理至本机网关 `http://127.0.0.1:18200` 并移除 Cookie。

```powershell
Set-Location systems/blog-app/frontend
npm run type-check
npm run build
```
