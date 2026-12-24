# Java 后端目录

[系统说明](../README.md) · [项目结构](../../../PROJECT_STRUCTURE.md) · [固定版本](../../../TECH_STACK.md) · [接口契约](../contracts/README.md)

本系统的后端负责业务规则、身份和权限校验、事务与数据访问，向前端提供 HTTP API。按[认证中心契约](../../../docs/auth-center/contracts.md)接入统一认证，在本系统内判断具体操作权限与数据归属。以下目录相对于本系统根目录，按需创建。

## 目录树

```text
backend/
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/maven-wrapper.properties
└── src/
    ├── main/
    │   ├── java/<根包路径>/
    │   │   ├── Application.java
    │   │   ├── config/
    │   │   ├── shared/
    │   │   └── modules/<module>/
    │   │       ├── api/
    │   │       │   └── dto/
    │   │       ├── application/
    │   │       ├── domain/
    │   │       └── infrastructure/
    │   └── resources/
    │       ├── application.yaml
    │       ├── mapper/<module>/
    │       └── db/migration/
    └── test/
        ├── java/<根包路径>/modules/<module>/
        └── resources/
```

`<根包路径>` 由实际组织及应用包名转换，例如 `com.example.app` 对应 `com/example/app`。`<module>` 是全小写业务包名。启动类放在根包，保证组件扫描覆盖各业务模块。

## 新代码放在哪里

| 位置 | 职责 | 示例 |
| --- | --- | --- |
| `api/` 与 `api/dto/` | HTTP 参数校验、响应映射、请求与响应对象 | `CatalogController`、`CatalogItemResponse` |
| `application/` | 编排用例、权限判断与事务边界 | `CatalogQueryService` |
| `domain/` | 核心业务规则、值对象和仓储接口 | `CatalogItem`、`CatalogRepository` |
| `infrastructure/` | 实现仓储，放置 MyBatis-Plus Mapper、持久化实体和外部服务适配器 | `CatalogMapper`、`CatalogEntity` |
| `config/` | 应用级配置和框架集成 | 安全配置、序列化配置 |
| `shared/` | 多个业务模块实际共用的稳定能力 | 统一异常映射、请求关联标识 |

请求由接口层进入应用服务。领域逻辑独立于 Controller 和数据库实现。跨模块调用使用对方公开的应用服务，避免越过业务规则直接访问对方的表或仓储。简单查询可从接口和应用服务起步。

## 配置与迁移

按[统一技术栈](../../../TECH_STACK.md)第 2.4 节和[接入契约](../../../docs/auth-center/contracts.md)配置 Spring Security Resource Server。业务 API 使用 Bearer JWT，不建立浏览器登录会话。

- 本地验证签名、类型、发行方、受众、客户端、有效期和 scope，按 `(iss, sub)` 检查本地操作权限与资源归属。普通操作无需内省。
- 后端按接口和业务动作判定敏感级别。敏感或未分类的受保护操作还须用服务端凭据向中心内省同一枚 JWT。每次操作独立检查，禁止复用上一次结果。令牌无效返回 401，权限不足返回 403，内省不可用返回 503。
- 显式校验 `now < exp`，禁止默认过期宽限。公钥不可用且刷新失败时返回 503。按[目录契约](../../../docs/auth-center/contracts.md)使用服务端凭据与用户 JWT 限定人员可见范围，不记录敏感请求头。
- 登记普通与敏感操作并覆盖撤销前后及中心故障场景。仅做本地验证的请求可能在中心撤销后继续通过，直至 JWT 到期。

- 使用 Java 21 和 Spring Boot 3。通过 Spring Cloud 与 Spring Cloud Alibaba 接入 Nacos，以系统标识作为默认服务名，登记各环境配置。通过 Spring Security 接入统一认证并实施本系统的业务授权。
- 使用 MyBatis-Plus 操作 MySQL 8。常规读写使用 `BaseMapper`，自定义 XML 放入 `src/main/resources/mapper/<module>/`。按业务范围约束读写条件，分页查询限制每页记录数。
- Redis 缓存键以 `<环境>:<系统标识>:` 开头，说明过期时间、数据更新后的失效方式和缓存不可用时的行为。

- `application.yaml` 存放非敏感默认值，通过环境变量注入凭证。测试使用独立配置与隔离数据。

## 验证

初始化后，在 `backend/` 下通过 PowerShell 执行。其他平台使用 `./mvnw` 替换 `.\mvnw.cmd`。

```powershell
.\mvnw.cmd -v
.\mvnw.cmd verify
```

测试包与生产包对应。领域规则覆盖边界值，接口测试覆盖校验失败与越权，持久化测试覆盖查询条件和事务回滚。新增对外字段时同步检查契约及前端类型。
