# blog-app 后端

[系统说明](../README.md) · [业务与架构设计](../design.md) · [数据库与 ER 图](../database.md) · [接口契约](../contracts/openapi.yaml) · [后端开发规范](../../standards/backend-architecture.md)

本地开发环境直连虚拟机 `192.168.99.100`（见 [local-env.md](../../standards/local-env.md)）。Nacos HTTP `8848`、gRPC `9848`，命名空间 `local`，Group 为 `BLOG_APP_GROUP`。

| 服务 | 端口 | Data ID | 说明 |
| --- | --- | --- | --- |
| `blog-app-gateway` | `18200` | `blog-app-gateway.yaml` | 转发 `/api/blog-app/**` 至 `lb://blog-app-server`，单独为 `/v1/oss/files` 与 `/v1/blog/media/stage` 配置 180 秒上传超时 |
| `blog-app-server` | `18201` | `blog-app-server.yaml` | 聚合 `system`、`audit`、`oss` 与 `blog` 四个业务域及 Nacos 配置 |

Redis `6379` 仅做网关限流，键前缀 `local:blog-app:gw:rate:`（无 ACL 用户名时不配置 `username`）。MySQL `3306` 使用独立逻辑库 `blog_app`（`utf8mb4` / `utf8mb4_0900_ai_ci`、UTC 时区、零物理外键、禁 Flyway）。

## 1. 模块与表归属

后端父工程位于 [systems/blog-app/backend/](../../../systems/blog-app/backend/)，Java 根包为 `com.projectai.blogapp`，共 21 个子模块（在脚手架 18 模块基础上新增 `blog-app-module-blog` 及其 `-api` / `-biz`）：

| 模块路径（相对于 `backend/`） | 职责与独占数据表 |
| --- | --- |
| `blog-app-gateway/` | WebFlux 网关、限流、请求追踪与 Bearer 透传 |
| `blog-app-server/` | `BlogAppServerApplication`，扫描根包及 `module.*.dal` Mapper |
| `blog-app-common/blog-app-common-{core,web,security,mybatis,oss}` | 复用脚手架核心、Web、安全、持久化与 S3 客户端技术组件 |
| `blog-app-module/blog-app-module-system/` | 成员、角色、权限、菜单与数据字典（独占 `sys_*` 10 张表） |
| `blog-app-module/blog-app-module-audit/` | 操作审计（独占 `sys_audit`） |
| `blog-app-module/blog-app-module-oss/` | 对象存储与 `OssFiles` 本地门面（独占 `oss_storage`、`oss_file`、`oss_file_reference`） |
| `blog-app-module/blog-app-module-blog/blog-app-module-blog-api` | 暴露 `PostStatus`、`TagColor` 与只读查询接口 `BlogQueries`（仅依赖 `blog-app-common-core`） |
| `blog-app-module/blog-app-module-blog/blog-app-module-blog-biz` | 独占 `blog_category`、`blog_tag`、`blog_post`、`blog_post_tag`；实现 `Extension`、`SchemaRequirement`、多级分类/标签/文章与媒体暂存接口 |

> 权限提示：`ADMIN` 自动覆盖所有有效权限；非管理员角色如需在博客编辑器中上传新图片（暂存至 OSS），除 `blog.post.write` 外还须同时授予 `oss.file.read` 与 `oss.file.upload`。

## 2. 数据库初始化与启动顺序

1. 在本地 MySQL 创建独立空库：
   ```sql
   CREATE DATABASE blog_app CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
   ```
2. 选择 `USE blog_app;` 后，依次执行 [schema.sql](schema.sql)（19 张表）与 [init.sql](init.sql)（87 条基础与博客种子）。
3. 在统一认证中心（`http://localhost:8443`）登记系统 `blog-app`、公共客户端 `blog-app-web`（回调 `http://localhost:5175/oauth/callback`）、受众 `blog-app-api` 与机密客户端 `blog-app-introspection`，并将内省凭据配置到 Nacos `BLOG_APP_GROUP` / `blog-app-server.yaml`（或在本地 `application.yaml` 填写测试密钥）。
4. 依次启动：基础组件（MySQL / Redis / Nacos）→ `auth-center` → `blog-app-server` → `blog-app-gateway` → 前端（`5175`）。

## 3. 定向编译命令

在 `systems/blog-app/backend/` 目录执行：

```powershell
.\mvnw.cmd -q -pl :blog-app-server,:blog-app-gateway -am test-compile
```
