# 项目结构

## 目录总览

```text
project_ai_v2/
├── .gitignore
├── AGENTS.md                        AI 开发规范总入口
├── openspec/                        行为规格与变更管理
│   ├── config.yaml                  OpenSpec 仓库配置
│   ├── specs/                       现行正式规格
│   └── changes/                     在途变更与 archive/ 归档
├── auth-center/                     统一认证中心源码（单体，结构见 docs/auth-center/architecture.md）
│   ├── ui/                          Vue 前端源码（构建后并入 JAR）
│   └── src/                         Java 后端源码与资源
├── docs/
│   ├── standards/                   全局共享规范（索引见 AGENTS.md）
│   ├── auth-center/                 认证中心文档、契约、原型与 SQL
│   ├── scaffold/                    通用系统脚手架与 RBAC 设计
│   └── scaffold-app/                scaffold-app 实例文档、契约与 SQL
└── systems/
    ├── README.md                    业务系统与模块清单
    └── scaffold-app/                脚手架独立业务系统实例
        ├── frontend/                Vue 前端源码（结构见 frontend.md）
        └── backend/                 Java 后端源码（结构见 backend-architecture.md）
```

## 归属与边界

业务系统的工程布局分别见[前端开发规范](frontend.md)和[后端开发规范](backend-architecture.md)。

- **根目录约束**：仅保留 [AGENTS.md](../../AGENTS.md) 与仓库级配置，不建统一的 `frontend/`、`backend/` 或 `contracts/`。
- **源码与文档分离**：`auth-center/` 与 `systems/<系统标识>/` 只存放构建与运行所需代码；各系统说明、设计、原型、受控 SQL（`backend/`）及接口契约（`contracts/`）统一维护在 `docs/<系统标识>/`。
- **OpenSpec 路径**：正式规格按 `openspec/specs/<系统标识>/<能力名>/spec.md` 组织，在途变更位于 `openspec/changes/<变更名>/`。
- **契约归属提供方**：跨系统接口由提供方在 `docs/<提供方>/contracts/` 维护唯一定义；调用方仅记录依赖与兼容版本，不复制契约。
- **新增系统与模块**：新增独立业务系统先在 [systems/README.md](../../systems/README.md) 登记，再建立 `docs/<系统标识>/` 与 `systems/<系统标识>/`；已有系统的新能力直接纳入该系统内部模块。
- **版本管理边界**：IDE 配置、`target/`、`node_modules/`、`dist/`、覆盖率报告及本地密钥不入库（见 [.gitignore](../../.gitignore)）。
