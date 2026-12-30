# blog-app 数据库设计与 ER 图

[系统首页](README.md) · [业务与架构设计](design.md) · [已确认交互原型](prototype/index.html) · [后端开发规范](../standards/backend-architecture.md)

`blog-app` 使用独立 MySQL 8.0+ 逻辑库 `blog_app`（显式指定 `CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`，连接会话强制 UTC 时区）。

- **表总量**：共 **19 张表** = 复用 `scaffold-app` 的 15 张基础表（`id_sequence`、9 张系统/审计表、3 张字典表、3 张对象存储表） + 新增 **4 张博客业务表**。
- **核心约束**：统一 18 位时间序列主键（`BIGINT UNSIGNED`，同库 `id_sequence` 分配，JSON 与前端全程按字符串传递）、全库零物理外键、禁用 Flyway、所有时间列采用 UTC `DATETIME(6)`。
- **归属边界**：4 张 `blog_*` 表由 `blog-app-module-blog-biz` 独占，其他业务域不得直接读写或跨模块 `JOIN`。

## 1. 博客业务数据库 ER 图

以下 ER 图展示 4 张新增博客业务表，以及它们与脚手架既有 `sys_member`、`oss_file`、`oss_file_reference` 之间的**逻辑关联**（均通过应用层事务与契约维护，数据库不建物理外键）：

```mermaid
erDiagram
    blog_category |o--o{ blog_category : "parent_id 多级父子分类"
    blog_category ||--o{ blog_post : "category_id 归属分类"
    blog_post ||--o{ blog_post_tag : "post_id 关联标签"
    blog_tag ||--o{ blog_post_tag : "tag_id 被文章引用"
    sys_member ||--o{ blog_post : "author_id 作者逻辑引用"
    oss_file |o--o{ blog_post : "cover_file_id 封面图逻辑引用"
    oss_file ||--o{ oss_file_reference : "file_id 有效引用"
    blog_post ||--o{ oss_file_reference : "business_id (cover/content)"

    blog_category {
        bigint id PK "18位时间序列主键"
        bigint parent_id "上级分类ID(顶层为NULL)"
        varchar code UK "唯一编码(ascii_bin)"
        varchar name "分类名称(<=40)"
        varchar description "分类说明(<=200)"
        int sort_no "同层排序号(升序)"
        tinyint enabled "启用状态(0/1)"
        bigint version "乐观锁版本号"
        datetime created_at "创建时间(UTC)"
        datetime updated_at "更新时间(UTC)"
    }

    blog_tag {
        bigint id PK "18位时间序列主键"
        varchar code UK "唯一编码(ascii_bin)"
        varchar name UK "唯一标签名(<=32)"
        enum color "色标(primary/info/success/warning/neutral)"
        bigint version "乐观锁版本号"
        datetime created_at "创建时间(UTC)"
        datetime updated_at "更新时间(UTC)"
    }

    blog_post {
        bigint id PK "18位时间序列主键"
        varchar title "文章标题(<=120)"
        varchar summary "文章摘要(<=300)"
        mediumtext content_md "Markdown正文原文"
        bigint category_id "所属分类ID(逻辑关联)"
        bigint cover_file_id "封面OSS文件ID(可空)"
        enum status "状态(DRAFT/PUBLISHED/OFFLINE)"
        tinyint pinned "是否置顶(0/1)"
        bigint author_id "作者成员ID(逻辑关联sys_member)"
        datetime published_at "发布时间(UTC,可空)"
        bigint version "乐观锁版本号"
        datetime created_at "创建时间(UTC)"
        datetime updated_at "更新时间(UTC)"
    }

    blog_post_tag {
        bigint id PK "18位时间序列主键"
        bigint post_id UK "文章ID(与tag_id联合唯一)"
        bigint tag_id UK "标签ID(与post_id联合唯一)"
        datetime created_at "关联创建时间(UTC)"
    }

    sys_member {
        bigint id PK "既有成员表(只读门面DisplayNames)"
        tinyint enabled "成员启用状态"
    }

    oss_file {
        bigint id PK "既有OSS文件表(经OssFiles门面)"
        varchar original_name "原文件名"
        enum status "TEMPORARY/ACTIVE等"
    }

    oss_file_reference {
        bigint id PK "既有OSS引用表(经OssFiles门面)"
        bigint file_id UK "逻辑引用oss_file.id"
        varchar module_code UK "固定为blog"
        varchar business_type UK "固定为post"
        bigint business_id UK "逻辑引用blog_post.id"
        varchar field_code UK "cover或content"
    }
```

## 2. 新增表结构明细

正式建表 DDL 将在实施阶段统一并入 `docs/blog-app/backend/schema.sql`，初始权限与菜单种子写入 `docs/blog-app/backend/init.sql`（严格 DDL 与种子分文件）。

### 2.1 `blog_category`（层级分类表）

| 列名 | 类型与字符集 | 约束 | 说明 |
| --- | --- | --- | --- |
| `id` | `BIGINT UNSIGNED` | `NOT NULL PRIMARY KEY` | 18 位主键（`CHECK` 范围 `10^17 .. 10^18-1`） |
| `parent_id` | `BIGINT UNSIGNED` | `NULL` | 上级分类 ID，顶级为 `NULL`；`CHECK (parent_id IS NULL OR (parent_id <> id AND parent_id BETWEEN 100000000000000000 AND 999999999999999999))` |
| `code` | `VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin` | `NOT NULL UNIQUE` | 全局唯一分类编码，小写字母/数字/连字符 |
| `name` | `VARCHAR(40)` | `NOT NULL` | 分类名称，去空白非空 |
| `description` | `VARCHAR(200)` | `NULL` | 分类说明 |
| `sort_no` | `INT` | `NOT NULL DEFAULT 0` | 同父级下排序号，升序排列 |
| `enabled` | `TINYINT UNSIGNED` | `NOT NULL DEFAULT 1` | `1` 启用、`0` 停用（`CHECK (enabled IN (0,1))`） |
| `version` | `BIGINT UNSIGNED` | `NOT NULL DEFAULT 1` | 乐观锁版本（`CHECK (version >= 1)`） |
| `created_at` | `DATETIME(6)` | `NOT NULL` | UTC 创建时间 |
| `updated_at` | `DATETIME(6)` | `NOT NULL` | UTC 更新时间 |

**索引**：
- `UNIQUE KEY uq_blog_category_code (code)`
- `KEY ix_blog_category_parent (parent_id, sort_no, id)`（树形装配、子分类查询与删前检查）

### 2.2 `blog_tag`（标签词库表）

| 列名 | 类型与字符集 | 约束 | 说明 |
| --- | --- | --- | --- |
| `id` | `BIGINT UNSIGNED` | `NOT NULL PRIMARY KEY` | 18 位主键 |
| `code` | `VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin` | `NOT NULL UNIQUE` | 全局唯一标签编码 |
| `name` | `VARCHAR(32)` | `NOT NULL UNIQUE` | 全局唯一标签名称，去空白非空 |
| `color` | `ENUM('primary','info','success','warning','neutral')` | `NOT NULL DEFAULT 'primary'` | 规范色板枚举 |
| `version` | `BIGINT UNSIGNED` | `NOT NULL DEFAULT 1` | 乐观锁版本 |
| `created_at` | `DATETIME(6)` | `NOT NULL` | UTC 创建时间 |
| `updated_at` | `DATETIME(6)` | `NOT NULL` | UTC 更新时间 |

**索引**：
- `UNIQUE KEY uq_blog_tag_code (code)`
- `UNIQUE KEY uq_blog_tag_name (name)`

### 2.3 `blog_post`（博客文章主表）

| 列名 | 类型与字符集 | 约束 | 说明 |
| --- | --- | --- | --- |
| `id` | `BIGINT UNSIGNED` | `NOT NULL PRIMARY KEY` | 18 位主键 |
| `title` | `VARCHAR(120)` | `NOT NULL` | 文章标题，去空白非空 |
| `summary` | `VARCHAR(300)` | `NOT NULL DEFAULT ''` | 文章摘要，留空时服务端自动截取正文纯文本前 120 字 |
| `content_md` | `MEDIUMTEXT` | `NOT NULL` | Markdown 原文 |
| `category_id` | `BIGINT UNSIGNED` | `NOT NULL` | 逻辑关联 `blog_category.id` |
| `cover_file_id` | `BIGINT UNSIGNED` | `NULL` | 逻辑关联 `oss_file.id`（封面图） |
| `status` | `ENUM('DRAFT','PUBLISHED','OFFLINE')` | `NOT NULL DEFAULT 'DRAFT'` | 文章状态 |
| `pinned` | `TINYINT UNSIGNED` | `NOT NULL DEFAULT 0` | `1` 置顶、`0` 普通（`CHECK (pinned IN (0,1))`） |
| `author_id` | `BIGINT UNSIGNED` | `NOT NULL` | 逻辑关联 `sys_member.id`，前端展示名通过 `DisplayNames` 解析 |
| `published_at` | `DATETIME(6)` | `NULL` | 首次/最新发布 UTC 时间；`CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL)` |
| `version` | `BIGINT UNSIGNED` | `NOT NULL DEFAULT 1` | 乐观锁版本 |
| `created_at` | `DATETIME(6)` | `NOT NULL` | UTC 创建时间 |
| `updated_at` | `DATETIME(6)` | `NOT NULL` | UTC 更新时间 |

**索引**：
- `KEY ix_blog_post_list (pinned, updated_at, id)`（默认列表置顶优先排序）
- `KEY ix_blog_post_status (status, pinned, updated_at, id)`（状态页签分页查询）
- `KEY ix_blog_post_category (category_id, status, id)`（按分类/子树筛选与删除分类前引用检查）
- `KEY ix_blog_post_author (author_id, id)`（按作者筛选）

### 2.4 `blog_post_tag`（文章-标签关联表）

| 列名 | 类型与字符集 | 约束 | 说明 |
| --- | --- | --- | --- |
| `id` | `BIGINT UNSIGNED` | `NOT NULL PRIMARY KEY` | 18 位主键 |
| `post_id` | `BIGINT UNSIGNED` | `NOT NULL` | 逻辑关联 `blog_post.id` |
| `tag_id` | `BIGINT UNSIGNED` | `NOT NULL` | 逻辑关联 `blog_tag.id` |
| `created_at` | `DATETIME(6)` | `NOT NULL` | UTC 关联创建时间 |

**索引**：
- `UNIQUE KEY uq_blog_post_tag (post_id, tag_id)`（防止重复打标，支持按文章查标签）
- `KEY ix_blog_tag_post (tag_id, post_id)`（按标签筛选文章、统计引用数及删前引用检查）

## 3. 事务、锁顺序与数据一致性规则

遵循[后端开发规范](../standards/backend-architecture.md#数据与事务)的并发与加锁约定（固定加锁顺序、同类记录按 `id` 升序加锁，避免死锁）：

1. **保存 / 更新文章事务**：
   - 先校验目标分类（新分类须存在且 `enabled = 1`；编辑未改分类时允许保留已停用的原分类）并锁定涉及的分类行；
   - 按 `tag_id` 升序锁定待关联标签行并校验全部存在（最多 5 个）；
   - 编辑场景锁定 `blog_post` 行并核对乐观锁 `version`（不一致返回 `409`）；
   - 写入/更新 `blog_post` 与 `blog_post_tag` 差量；
   - 在同一事务内通过 `OssFiles` 门面按 `file_id` 升序同步 `field_code='cover'` 与 `field_code='content'` 引用集合；
   - 写入 `sys_audit` 操作审计后统一提交。
2. **调整分类父级 / 删除分类事务**：
   - 调整 `parent_id` 时，读取整棵分类树或按 `id` 升序锁定相关节点，核验无环且移动后整棵子树深度 ≤ 5 层；
   - 删除分类时先锁目标 `blog_category` 行并核对 `version`，依次检查 `EXISTS (SELECT 1 FROM blog_category WHERE parent_id = ?)` 与 `EXISTS (SELECT 1 FROM blog_post WHERE category_id = ?)`，任一命中返回 `409`；
   - 均无引用时删除分类并写审计提交。
3. **删除标签事务**：
   - 锁目标 `blog_tag` 行并核对 `version`，检查 `EXISTS (SELECT 1 FROM blog_post_tag WHERE tag_id = ?)`，存在引用返回 `409`，否则删除并写审计。
4. **删除文章事务**：
   - 锁目标 `blog_post` 行并核对 `version`，删除 `blog_post_tag` 关联行，调用 `OssFiles` 释放该文章的 `cover` 与 `content` 全部引用，删除 `blog_post` 并写审计。
5. **启动守护声明（`SchemaRequirement`）**：
   - `blog-app-module-blog-biz` 实现并注册 `SchemaRequirement`，声明上述 4 张表及其核心唯一索引列序（`uq_blog_category_code`、`uq_blog_tag_code`、`uq_blog_tag_name`、`uq_blog_post_tag`），接入 `DatabaseGuard` 启动自检。
6. **SQL 编写红线提醒**：
   - `code` 列为 `ascii_bin`，任何条件回退、默认值拼接统一在 Java 层处理，禁止在 SQL 中与 `utf8mb4` 字面量混做 `COALESCE`/`IF`。
   - 建表完成后通过 `init.sql` 追加博客 7 项权限与菜单种子，保持 `id_sequence.last_id` 单调递进且大于全部种子 ID。
