# 统一认证中心后端

[认证中心](../README.md) · [认证契约](../contracts/README.md) · [技术版本](../../TECH_STACK.md)

这里维护统一身份认证服务。认证中心管理身份、会话和接入系统信息。订单、商品等业务资源的访问判断由所属系统后端完成。

## 规划目录

```text
auth-center/backend/
├── README.md
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/maven-wrapper.properties
└── src/
    ├── main/
    │   ├── java/<根包路径>/
    │   │   ├── Application.java
    │   │   ├── config/
    │   │   └── modules/
    │   │       ├── identity/      身份与认证流程
    │   │       ├── session/       会话建立、失效与退出
    │   │       ├── access/        系统准入及版本控制
    │   │       ├── protocol/      OIDC、授权上下文与令牌检查
    │   │       ├── audit/         登录与管理事件
    │   │       └── client/        接入系统标识与接入配置
    │   └── resources/
    │       ├── application.yaml
    │       └── mapper/            自定义 MyBatis 映射文件（按需）
    └── test/java/<根包路径>/
```

各模块按需划分 `api/`、`application/`、`domain/` 和 `infrastructure/`。账号、系统、授权及存储约束见[数据模型](DATA_MODEL.md)。首期设计尚未实现。

## 请求处理

1. 协议端点使用独立的高优先级 `SecurityFilterChain`。启用 OIDC、精确回调匹配、强制 PKCE S256 和引用令牌。通过 `RegisteredClientRepository` 与 `OAuth2AuthorizationService` 落实[协议契约](../contracts/README.md)，不手写协议解析与令牌签名。
2. 中心页面和管理接口使用另一条过滤器链。登录、激活及 CSRF 初始化允许匿名访问，写操作保留 CSRF 防护。管理 API 在服务端校验当前账号和中心管理员资格。普通管理接口禁止变更管理员账号的状态、凭据和管理标志。
3. 授权、换码、续期、内省共享同一准入判定逻辑。中心登录成功不能直接推断拥有目标系统准入。撤销、账号停用与审计写入同一事务。
4. 在 Nacos 中按环境隔离，建议 Group 使用 `AUTH_CENTER`，Data ID 为 `auth-center.yaml`。运行时注入发行方地址、数据源、Redis 命名空间及外部密钥引用。日志和诊断输出须脱敏。

## 技术选型与接入

按[全项目固定版本](../../TECH_STACK.md)第 2.4 节选用认证中心和两类后端的公共依赖。按[认证中心配置示例](../TECH_STACK.md)设置发行方与 Spring Session 命名空间，核对客户端登记、OIDC 和令牌内省扩展。

- **应用与认证**　使用 Java 21、Spring Boot 3 和 Spring Security。安全配置放在 `config/`，认证流程在 `modules/identity/` 实现，独立维护接入系统配置。
- **服务与配置**　通过 Spring Cloud 和 Spring Cloud Alibaba 接入 Nacos。认证中心使用独立服务名 `auth-center`，在各环境分别记录命名空间、Group 和 Data ID。
- **数据与缓存**　使用 MyBatis-Plus 访问 MySQL 8，Mapper 和持久化实体放在对应模块的 `infrastructure/`。Redis 键采用 `<环境>:auth-center:<用途>:<业务键>`。业务系统通过认证契约获取身份信息，不读取认证中心的数据表或缓存。

初始化后在本目录运行 `.\mvnw.cmd verify`，验证身份校验失败、会话失效、未登记系统和不同系统的接入配置隔离。修改外部行为时同步更新认证契约及接入系统联调用例。
