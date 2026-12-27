# 项目结构

[AI 开发规范](AGENTS.md) · [技术栈与固定版本](TECH_STACK.md) · [业务后端结构](BACKEND_STRUCTURE.md) · [前端视觉与交互规范](FRONTEND_DESIGN.md) · [统一认证中心](docs/auth-center/README.md) · [业务系统清单](systems/README.md)

仓库按系统划分。`auth-center/` 是单体部署的统一认证中心；其余所有业务系统位于 `systems/` 下独立目录，采用微服务架构——每个业务系统的 `backend/` 均由**本系统专属网关服务（`gateway/`）+ 主业务服务（`server/`）**组成，不设跨系统共用总网关；主业务服务内采用严格模块隔离而不拆分为多个微服务，以适应单机部署并便于日后直接拆分。认证中心在一个 Spring Boot 应用中提供 Vue 页面、认证协议端点和管理 API，不采用微服务架构、不接入 Nacos 或微服务网关。

## 目录总览

```text
project_ai_v2/
├── .gitignore
├── AGENTS.md
├── PROJECT_STRUCTURE.md
├── TECH_STACK.md
├── BACKEND_STRUCTURE.md         除认证中心以外业务系统的微服务架构、网关与模块结构规范
├── FRONTEND_DESIGN.md           跨系统配色、布局、组件状态与动效
├── openspec/                    与代码一同管理的行为规格和变更记录
│   ├── config.yaml              项目上下文、编写和验收规则
│   ├── specs/                   按系统和能力组织的现行行为规格
│   └── changes/                 在途变更，完成后移入 archive/
├── auth-center/                  单体认证中心源码（不接 Nacos 与网关）
│   ├── pom.xml                   唯一 Spring Boot 应用
│   ├── ui/                       Vue 源码，构建后并入同一个 JAR
│   └── src/main/                 Java 源码与 Spring Boot 资源
├── docs/
│   ├── auth-center/              认证中心说明、设计、数据模型、配置与接口契约
│   ├── scaffold/                 通用系统脚手架与 RBAC 设计
│   ├── blog/                     后续内容模块设计，接入所属系统
│   └── system-a/                 示例，按系统保存说明和契约
└── systems/
    ├── README.md                 业务系统清单与新增步骤
    ├── _template/                可复制的业务系统文档模板
    │   ├── README.md
    │   ├── frontend/
    │   ├── backend/
    │   └── contracts/
    └── system-a/                 示例，尚未创建
        ├── frontend/
        └── backend/              聚合父工程：本系统 gateway/ 网关 + server/ 主业务服务
            ├── pom.xml
            ├── gateway/          本系统专属微服务网关
            └── server/           本系统主业务微服务（内部模块隔离）
```

[认证中心工程](auth-center/)已初始化，目标源码布局见上方目录树。[业务系统模板](systems/_template/README.md)用于创建业务系统。系统说明、设计文件和契约定义统一放在 `docs/<系统标识>/`。系统目录只保留代码及构建运行所需文件。模板不参与构建、部署或认证接入。

[通用系统脚手架](docs/scaffold/README.md)描述可独立使用的管理系统骨架。具体系统落地时按实际标识登记。[Blog](docs/blog/README.md)保留独立的模块设计入口，后续接入所属系统的前后端与接口命名空间，不单独登记系统或部署网关。

## 先确定系统，再定位文件

下表的 `<系统根>` 取值为 `auth-center` 或 `systems/<系统标识>`。认证中心作为一个应用构建和部署；每套业务系统独立管理构建、测试、配置、数据迁移和契约版本。仓库根目录只维护跨系统规范及仓库配置。

| 工作内容 | 归属路径 | 维护范围 |
| --- | --- | --- |
| OpenSpec 行为规格与变更 | `openspec/specs/<系统标识>/<能力名>/spec.md`、`openspec/changes/<变更名>/` | 按 [AI 开发规范](AGENTS.md)管理可验收行为、变更差异和任务，使用[仓库内配置](openspec/config.yaml) |
| 系统职责、依赖与启动方式 | `docs/<系统标识>/README.md` | 当前系统的运行与联调说明 |
| Vue 页面、请求与交互 | 业务系统 `<系统根>/frontend/`；认证中心 `<系统根>/ui/` | Vue 源码与 npm 锁文件；认证中心构建结果并入单体 JAR |
| Java 服务、网关、权限与数据 | 业务系统 `<系统根>/backend/`（`gateway/` + `server/`）；认证中心 `<系统根>/src/main/` | 每个业务系统按[微服务与后端结构规范](BACKEND_STRUCTURE.md)包含专属网关服务与主业务服务（系统内模块隔离）；认证中心仅一个单体 Maven 应用 |
| HTTP 接口定义及示例 | `docs/<系统标识>/contracts/` | 当前系统提供的 OpenAPI 定义及引用文件 |

## 跨系统协作

统一技术栈及依赖版本见[版本表](TECH_STACK.md)。业务后端通过 Spring Cloud Alibaba 接入 Nacos；认证中心使用 Spring Boot 单体部署及外部化配置。各应用使用 Spring Security 实施访问控制，MyBatis-Plus 负责 MySQL 数据访问，认证中心必须使用 Redis 保存 Spring Session 和限流计数，业务缓存按需配置。

- **统一认证**　认证中心负责内部账号、统一登录和系统准入。业务系统按[认证中心契约](docs/auth-center/contracts.md)接入，独立维护本系统的角色、菜单、操作权限和数据范围。
- **契约归属**　接口由提供方在系统文档目录维护。若系统 A 调用系统 B 的查询接口，定义放在 `docs/system-b/contracts/`，A 在自己的系统说明中记录依赖及兼容版本，在 A 内实现调用和测试。
- **改动范围**　系统内部可以按业务模块组织。跨系统通过已声明的接口协作，不直接引用其他系统的源码、构建产物或数据表。接口变化时检查所有受影响的调用方。
- **新增系统**　按[新增业务系统步骤](systems/README.md)复制模板，填写真实名称和职责。已有系统的新模块放入该系统内部。

## 仓库边界

本地 IDE 配置、`target/`、`node_modules/`、`dist/`、本地密钥不纳入版本管理。初始化时补齐相应忽略规则。系统设计文件按系统标识放在 `docs/<系统标识>/`，共享规范放在仓库根目录；`.gitignore` 仅开放已纳入版本管理的系统文档目录。首次启用 SQL 迁移时，检查对应系统的迁移文件能否被 Git 跟踪。
