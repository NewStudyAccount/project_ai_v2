# AI 开发规范

默认使用简体中文沟通与编写文档，代码标识符使用英文并沿用既有术语。

## 1. 权威规范索引

按任务先读对应文档，不凭记忆假设细节：

| 领域 | 文档 |
| --- | --- |
| 目录与系统边界 | [project-structure.md](docs/standards/project-structure.md)、[systems/README.md](systems/README.md) |
| 技术栈与版本 | [tech-stack.md](docs/standards/tech-stack.md) |
| 业务后端架构 | [backend-architecture.md](docs/standards/backend-architecture.md) |
| 前端视觉与交互 | [frontend-ui.md](docs/standards/frontend-ui.md) |
| 本地虚拟机环境 | [local-env.md](docs/standards/local-env.md) |
| 认证中心与契约 | [docs/auth-center/README.md](docs/auth-center/README.md)、[docs/auth-center/contracts.md](docs/auth-center/contracts.md) |
| OpenSpec 细则 | [openspec/config.yaml](openspec/config.yaml) |

## 2. 全局红线

- **系统隔离**：`auth-center/` 为单体（不接 Nacos、不建网关）；业务系统在 `systems/<id>/`（后端按 `gateway/` + `server/` + `common/` + `module/` 多模块隔离）。只改目标系统，禁跨系统访问私有表/缓存/配置，不隐式升级依赖。
- **应用统一使用 HTTP**：认证中心与各业务系统的页面、接口、登录回调和服务间 Web 调用只走 HTTP，禁止依赖 HTTPS 证书、信任库或强制跳转。保留签名验签、鉴权及精确来源校验，适用范围见 [应用通信协议](docs/standards/tech-stack.md#6-应用通信协议)。
- **数据库四铁律**：自建表统一 18 位时间序列主键（`BIGINT UNSIGNED`，UTC `yyyyMMddHHmmss` + 4 位序列，同库 `id_sequence` 分配，禁自增/UUID）；18 位 ID 在 OpenAPI、JSON 与前端全程按字符串处理；全仓禁 Flyway（SQL 放 `docs/<id>/backend/` 显式执行）；全库禁物理外键。
- **前端基线**：遵循 [frontend-ui.md](docs/standards/frontend-ui.md)，Vue 3 用 `<script setup lang="ts">`，前端权限仅控展示、后端独立鉴权。
- **本地配置直填**：直连虚拟机（见 [local-env.md](docs/standards/local-env.md)），地址与凭据直接写入本地配置文件，不走环境变量占位符；缺项留提示位，禁虚构密码。
- **真实实现与安全**：禁 Demo/假接口/Mock 替代正式实现；禁虚构接口、字段或测试结果；禁提交生产密钥与真实用户数据；禁改写已执行的历史 SQL。

## 3. 原型优先流程

新建或大幅调整页面、业务交互或管理功能时，必须遵守：**先出可独立打开的 HTML 交互原型（Mock 数据）→ 经用户体验迭代并明确确认 → 再编写或更新正式设计/数据库/契约并实施**。原型确认前不改正式设计文档；Mock 数据严禁带入正式实现。

## 4. OpenSpec 工作流

仅在仓库根目录执行命令（共用 [openspec/config.yaml](openspec/config.yaml)，不指定 `--store`）。**未经用户明确要求或授权，不生成提案**。

- **范围**：新系统/模块、复杂功能、规则/表结构/契约/权限变更、跨系统或复杂重构必须使用；小修复可选；样式/文案/纯文档直接执行。
- **闸门**：先查 `openspec list --json` 与 `--specs`；实施前通过 `openspec validate <变更名> --type change --strict`；任务与验证全通过后再归档（不含 git 提交），归档后执行 `--all --strict` 与 `--archived --strict`。

## 5. 改动与交付纪律

- **改动前**：先 `git status --short` 确认现场并保留未提交改动；不做无关重构；未经授权不执行 `commit`、`push`、强制 `reset`、批量清理或发布。
- **测试克制**：默认**不主动新增测试**，除非用户明确要求，或涉及核心业务规则、安全/鉴权、契约变更及复杂状态流转；禁止为文案、样式、配置、简单透传或局部小修复编写低价值单测。
- **分级验证**：按改动影响面选择最小充分验证，避免无关的全量测试、构建与环境实测消耗：
  - **纯文档 / 样式 / 文案**：不跑测试与构建，仅核对内容正确性或必要时执行单次类型检查。
  - **SQL / 配置 / 脚本**：默认仅做静态核对（语法、幂等性及规范一致性）；**未经用户明确要求，禁止主动连接数据库、创建隔离库/临时库或执行脚本做多场景实测**，改完文件直接交付。
  - **局部小修复 / 单文件调整**：仅做定向验证（编译受影响模块、运行直接相关的单个测试类/文件或定向类型检查，尽量使用精简日志参数），默认不跑全量测试套件与全量构建。
  - **新功能 / 核心逻辑 / 契约或公共模块变更**：在目标系统运行对应编译、测试、类型检查与构建。
  - 遇到与本次改动明显无关的既有测试失败或环境报错时，立即停止扩散排查并如实汇报。
- **交付前**：检查 `git status --short` 与 `git diff --check`，如实汇报通过、失败及按分级策略未执行的验证项。
