# Tasks

## 1. 系统登记、受控 SQL 与接口契约

- [x] 1.1 在 `systems/README.md` 登记 `blog-app`，创建 `docs/blog-app/backend/schema.sql`（15 张脚手架基础表 + 4 张 `blog_*` 表，18 位主键、零外键、UTC `DATETIME(6)`）与 `docs/blog-app/backend/init.sql`（脚手架种子 + 博客 7 项权限、目录、3 页面及按钮种子，更新 `id_sequence.last_id`），静态核对 DDL 与种子分文件及无 `ascii_bin`/`utf8mb4` 混用。
- [x] 1.2 编写 `docs/blog-app/contracts/openapi.yaml`（OpenAPI 3.1.1，覆盖 `/api/blog-app/v1/blog/**` 的分类树、标签、文章 CRUD/发布/下架/置顶与媒体暂存接口，18 位 ID 与 `version` 全程按字符串定义），静态核对路径、错误体及字段与设计一致。

## 2. 复制脚手架并完成 `blog-app` 隔离初始化

- [x] 2.1 从 `systems/scaffold-app/` 排除 `target/`、`node_modules/`、`dist/` 后完整复制到 `systems/blog-app/`，完成全部目录、Maven `artifactId`、Java 包名（`com.projectai.blogapp`）、启动类（`BlogAppServerApplication`）、端口（`5175` / `18200` / `18201`）、API 前缀（`/api/blog-app/`）、Nacos Group（`BLOG_APP_GROUP`）、数据库（`blog_app`）、Redis 键前缀及认证客户端重命名；静态检索确认无残留旧标识且 `git status` 中 `systems/scaffold-app/` 零改动。
- [x] 2.2 更新 `systems/blog-app/backend/blog-app-gateway/src/main/resources/application.yaml` 增加博客媒体上传路由（`/api/blog-app/v1/blog/media/stage`，匹配大文件超时）并执行 `.\mvnw.cmd -q -pl :blog-app-gateway,:blog-app-server -am test-compile` 验证基础骨架编译通过。

## 3. 后端 `blog-app-module-blog` 业务域实现

- [x] 3.1 在 `systems/blog-app/backend/` 新增 `blog-app-module-blog` 聚合模块及 `blog-app-module-blog-api`、`blog-app-module-blog-biz` 子模块，在根 POM、`blog-app-module/pom.xml` 和 `blog-app-server/pom.xml` 完成版本与依赖登记；在 `-api` 定义文章状态、标签色标枚举及对外只读契约，在 `-biz` 实现 4 张表的 MyBatis-Plus Entity 与 Mapper。
- [x] 3.2 在 `blog-app-module-blog-biz` 实现 `Extension`（注册博客页面与 7 项权限）与 `SchemaRequirement`（声明 4 张 `blog_*` 表及核心唯一索引供 `DatabaseGuard` 启动校验），并执行 `.\mvnw.cmd -q -pl :blog-app-module-blog-biz -am test-compile` 验证模块边界无环。
- [x] 3.3 实现层级分类服务与控制器（树形装配、新建/编辑、防成环与最大深度 5 层校验、同层排序、启停状态、本级与含子级文章数汇总、乐观锁 `version`、删前子分类与文章引用 409 拦截及 `Audit` 记录）和标签词库服务与控制器（名称/编码查重、色标校验、删前引用 409 拦截及 `Audit` 记录）。
- [x] 3.4 实现文章服务、媒体暂存接口与控制器（分页及多维/子树分类筛选、置顶优先排序、草稿/发布/下架权限分离校验、自动摘要提取、乐观锁 `version`、通过 `OssFiles.stage` 暂存图片并在保存/更新/删除同事务调用 `OssFiles.replaceReferences` 维护 `cover`/`content` 引用、通过 `DisplayNames` 解析作者展示名与 `Audit` 写入审计），在 `systems/blog-app/backend/` 执行 `.\mvnw.cmd -q -pl :blog-app-server,:blog-app-gateway -am test-compile` 确认编译通过。
- [x] 3.5 编写 `docs/blog-app/backend/README.md`，记录模块与表归属、端口与 Nacos 配置、认证中心登记步骤、建库与本地启动顺序，静态核对路径与配置一致性。

## 4. 前端博客模块与 `md-editor-v3` 集成

- [x] 4.1 在 `systems/blog-app/frontend/` 安装固定版本 `md-editor-v3`（更新 `package.json` 与 `package-lock.json`），同步登记版本至 `docs/standards/tech-stack.md`，并按 `docs/standards/frontend.md` 创建 `src/types/blog/`、`src/api/blog/`（`category.ts`、`tag.ts`、`post.ts`）与 `src/router/modules/blog.ts` 并在 `router/pages.ts` 注册。
- [x] 4.2 实现 `src/views/blog/category/CategoryPage.vue`（多级树形展开/折叠列表、全部展开/折叠、过滤保留祖先路径、`+ 子分类`、编辑排除自身及后代防成环、409 删除拦截提示与点击文章数跳转筛选）与 `src/views/blog/tag/TagPage.vue`（色标预览、CRUD、409 删除拦截提示）。
- [x] 4.3 实现 `src/views/blog/post/PostPage.vue`（状态页签、多级分类子树筛选、标签/关键词/置顶筛选、发布/下架/置顶/删除二次确认）、`src/views/blog/post/PostEditor.vue`（集成 `md-editor-v3` `MdEditor` + `MdCatalog`、封面图与 `onUploadImg` 对接 OSS 暂存上传与选图弹窗、快速新建标签、停用分类回显提示、未保存离开提醒、主题变量映射）与 `src/views/blog/post/PostReaderPage.vue`（集成 `MdPreview` + `MdCatalog`、完整分类路径与 OSS 附件清单），执行 `npm run type-check` 与 `npm run build` 验证类型与打包通过。
- [x] 4.4 编写 `docs/blog-app/frontend/README.md`，记录 `blog-app` 页面路由、新增 `blog` 模块文件职责、Markdown 组件约定与本地运行说明，静态核对文档链接。

## 5. 最终静态核对与按需实测项

- [x] 5.1 核对 `git status --short` 与 `git diff --check`，确认 `systems/scaffold-app/`、`docs/scaffold-app/` 与 `auth-center/` 均零修改，且所有受影响前后端模块定向编译与类型检查通过。
- [ ] 5.2 （仅在用户明确要求时执行）初始化本地 `blog_app` 空库并按序执行 `schema.sql` / `init.sql`，在认证中心登记 `blog-app` 客户端，启动 `blog-app-server`、`blog-app-gateway` 与前端执行端到端联调或运行指定测试套件。

## Workflow follow-up

- 实施完成并经用户验收确认后，再执行 `openspec archive add-blog-app` 归档变更（不含 git 提交），随后执行 `openspec validate --all --strict` 与 `openspec validate --archived --strict`。
