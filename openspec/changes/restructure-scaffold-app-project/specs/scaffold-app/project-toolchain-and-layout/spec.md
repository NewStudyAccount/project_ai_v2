# Spec Delta

## Purpose

定义 `systems/scaffold-app/` 的目录边界、固定版本工具链入口、本地配置文件安全基线及实例文档同步约束，确保该系统工程布局与[项目结构](../../../../../../docs/standards/project-structure.md)、[技术栈与固定版本](../../../../../../docs/standards/tech-stack.md)及[本地虚拟机环境](../../../../../../docs/standards/local-env.md)保持一致。

## ADDED Requirements

### Requirement: 源码与文档分离及固定版本工具链入口
`systems/scaffold-app/` MUST 仅保留可独立构建与运行的前后端工程源码及对应固定版本工具链入口，且不引入仓库级未批准依赖升级或浮动版本。

#### Scenario: 后端固定版本与 Maven Wrapper 就绪
- **WHEN** 在 `systems/scaffold-app/backend/` 检查构建配置与 Wrapper 文件
- **THEN** 存在按[技术栈与固定版本](../../../../../../docs/standards/tech-stack.md)固定 Maven `3.9.16` 与 Wrapper `3.3.4` 的 `mvnw` / `mvnw.cmd` 及 `.mvn/wrapper/maven-wrapper.properties`，父 POM 固定 Spring Boot `3.5.16`、Spring Cloud `2025.0.3`、Spring Cloud Alibaba `2025.0.0.0` 与 MyBatis-Plus `3.5.19` 且不含浮动版本或 Flyway 依赖

#### Scenario: 前端固定版本与包管理约束就绪
- **WHEN** 在 `systems/scaffold-app/frontend/` 检查工具链与锁定文件
- **THEN** 存在声明 Node `22.24.0` 的 `.nvmrc`、启用 `save-exact=true` 的 `.npmrc`、与基线版本一致的 `package.json` 及 `package-lock.json`，且 `type-check`、`test` 与 `build` 脚本可执行

### Requirement: 本地配置直连虚拟机与凭据安全基线
`systems/scaffold-app/backend/` 本地运行配置 MUST 直连[本地虚拟机环境](../../../../../../docs/standards/local-env.md)且禁用 `bootstrap.yaml`，严禁在受版本跟踪的配置文件中保留个人临时绝对路径或生产凭据。

#### Scenario: 后端本地配置合规检查
- **WHEN** 检查 `gateway/src/main/resources/application.yaml` 与 `server/src/main/resources/application.yaml`
- **THEN** 两服务通过 `spring.config.import=optional:nacos:...` 加载 `SCAFFOLD_APP_GROUP` 下的对应配置，直连 `192.168.99.100` 的 MySQL、Redis 与 Nacos，无 `bootstrap.yaml` 文件，且不包含指向个人临时工作目录的证书绝对路径或未脱敏敏感凭据

#### Scenario: 缺失外部机密凭据时的安全失败行为
- **WHEN** 本地运行环境尚未填入认证中心内省密钥 `app.introspection-secret`
- **THEN** 主服务保留明确配置提示位而非虚构密码，受保护的实时内省接口拒绝放行并返回 503，不降级或跳过安全校验

### Requirement: 实例文档与工程结构同步一致
`docs/scaffold-app/` 下的实例文档 MUST 准确反映改造后的多模块结构、包路径、组件归属及实际可执行的验证与启动命令。

#### Scenario: 后端与前端实例说明核对
- **WHEN** 核对 `docs/scaffold-app/backend/README.md` 与 `docs/scaffold-app/frontend/README.md`
- **THEN** 文档完整描述 `gateway/`、`server/`、`common/*`、`module/*` 目录职责、发号器所在 `common-mybatis` 模块、各业务模块独占表归属以及与工程实际一致的构建、测试和本地启动命令，不含过期旧包路径引用
