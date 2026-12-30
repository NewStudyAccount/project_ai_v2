# AI 开发规范

默认使用简体中文沟通与编写文档，代码标识符使用英文并沿用既有术语。

## 1. 权威规范索引

按任务先读对应文档，不凭记忆假设细节：

| 领域 | 文档 |
| --- | --- |
| 目录与系统边界 | [project-structure.md](docs/standards/project-structure.md)、[systems/README.md](systems/README.md) |
| 技术栈与版本 | [tech-stack.md](docs/standards/tech-stack.md) |
| 后端工程、架构与开发 | [backend-architecture.md](docs/standards/backend-architecture.md) |
| 前端工程、视觉与交互 | [frontend.md](docs/standards/frontend.md) |
| 本地虚拟机环境 | [local-env.md](docs/standards/local-env.md) |
| 认证中心与全链路流程 | [docs/authentication-flow.md](docs/authentication-flow.md)、[docs/auth-center/README.md](docs/auth-center/README.md)、[docs/auth-center/contracts.md](docs/auth-center/contracts.md) |
| OpenSpec 细则 | [openspec/config.yaml](openspec/config.yaml) |

## 2. 全局红线

- **系统隔离**。 `auth-center/` 为单体，不接 Nacos、不建网关。业务系统位于 `systems/<id>/`，后端按 `<id>-gateway/`、`<id>-server/`、`<id>-common/`、`<id>-module/` 拆分，各级子模块目录与完整 `artifactId` 同名。只改目标系统，禁跨系统访问私有表/缓存/配置，不隐式升级依赖。
- **应用统一使用 HTTP**：认证中心与各业务系统的页面、接口、登录回调和服务间 Web 调用只走 HTTP，禁止依赖 HTTPS 证书、信任库或强制跳转。保留签名验签、鉴权及精确来源校验，适用范围见 [应用通信协议](docs/standards/tech-stack.md#6-应用通信协议)。
- **数据库四铁律与 SQL 朴素原则**：
  - 自建表统一 18 位时间序列主键（`BIGINT UNSIGNED`，UTC `yyyyMMddHHmmss` + 4 位序列，同库 `id_sequence` 分配，禁自增/UUID）；18 位 ID 在 OpenAPI、JSON 与前端全程按字符串处理；全仓禁 Flyway；全库禁物理外键。
  - **DDL 与种子严格分文件**：固定维护 `docs/<id>/backend/schema.sql`（纯建表）与 `init.sql`（纯初始数据），未上线前原地更新，不叠 `v2/v3` 历史副本；正式上线后再冻结已执行历史 SQL。
  - **禁止 SQL 炫技**：禁止为“防误跑”写缺 `FROM DUAL` 的标量子查询等非常规语句；禁止在 SQL 中把 `ascii_bin` 列与 `utf8mb4` 字面量混做 `COALESCE`/`IF`（条件回退放 Java 层处理）。
- **本地开箱即用与异常可观测**：
  - 直连虚拟机（见 [local-env.md](docs/standards/local-env.md)），地址与凭据直填本地配置文件，不走环境变量占位符；Redis 无 ACL 用户名时省略 `username`（禁填 `""`）。
  - 本地 IDE 运行 `main()` 必须开箱即用，**禁止强依赖仓库外手动创建的本地文件**（如密钥或字典文件，未配置外部路径时提供本地安全默认实现）。
  - 服务端捕获底层存储或协议异常时，**日志必须保留异常堆栈/根因**，仅对 HTTP 响应体脱敏，禁止吞掉异常导致无法排障。
- **前端基线与产物同步**：遵循 [frontend.md](docs/standards/frontend.md)，Vue 3 用 `<script setup lang="ts">`，前端权限仅控展示、后端独立鉴权。改动嵌在后端静态目录中的前端源码（如 `auth-center/ui/src`）时，必须同步执行前端 `build` 与后端 `process-resources`。
- **真实实现与安全**：禁 Demo/假接口/Mock 替代正式实现；禁虚构接口、字段或测试结果；禁提交生产密钥与真实用户数据。

## 3. 原型优先流程

新建或大幅调整页面、业务交互或管理功能时，必须遵守：**先出可独立打开的 HTML 交互原型（Mock 数据）→ 经用户体验迭代并明确确认 → 再编写或更新正式设计/数据库/契约并实施**。原型确认前不改正式设计文档；Mock 数据严禁带入正式实现。

## 4. OpenSpec 工作流（严格收紧）

仅在仓库根目录执行命令（共用 [openspec/config.yaml](openspec/config.yaml)，不指定 `--store`）。**未经用户明确要求或授权，禁止生成提案。**

- **仅限以下场景使用**：**新建业务系统** 或 **跨系统架构大改**。
- **日常开发与 Bug 修复**：单系统功能迭代、页面/字段调整、配置优化与日常 Bug 修复**一律先与用户沟通确认改造方案后直接实施**，禁止套用 OpenSpec 流程。
- **闸门**（仅触发 OpenSpec 时）：先查 `openspec list --json` 与 `--specs`；实施前通过 `openspec validate <变更名> --type change --strict`；确认完成后再归档（不含 git 提交），归档后执行 `--all --strict` 与 `--archived --strict`。

## 5. 改动、测试与验证红线

- **改动前**：先 `git status --short` 确认现场并保留未提交改动；不做无关重构；未经授权不执行 `commit`、`push`、强制 `reset`、批量清理或发布。
- **默认零新增测试**：**默认禁止新增任何测试文件或测试用例**；仅当用户明确要求时才编写或补充测试。严禁编写把被测核心依赖全部 Mock 掉的低价值空壳测试。
- **最小验证铁律（杜绝无效跑测与 Token 浪费）**：
  - **代码改动**：默认**仅执行受影响模块的定向编译 / 类型检查与静态核对**（如 `mvn -q test-compile`、`.\mvnw.cmd -q -pl <模块> -am test-compile`、`npm run type-check`）；改动嵌在后端的前端时补一次 `npm run build` + `process-resources`。
  - **测试套件默认不跑**：**未经用户明确要求，默认不执行单元测试套件、集成测试套件或全量 `mvn clean verify` / `mvn test`**，仅在用户明确要求时运行指定测试。
  - **纯文档 / 样式 / 文案 / SQL / 配置 / 脚本**：仅做静态核对（语法、引用、规范一致性）；**未经用户明确要求，禁止连接数据库、创建临时库或执行脚本实测**。
  - 遇到与本次改动明显无关的既有失败或环境报错时，立即停止扩散排查并如实汇报。
- **交付前**：检查 `git status --short` 与 `git diff --check`，如实汇报已执行与按规范未执行的检查项。

## 6. 任务边界与 Token 节约红线

**总原则**：以用户需求为边界，只做必要的关联改动。完成需求和规定检查后立即交付，禁止以完善功能、提高健壮性、统一风格或方便未来扩展为由扩大范围。

- **咨询不实施**：用户仅询问原因、可行性或建议时，只回答，不改文件。
- **禁止扩项**：不擅自新增功能、字段、配置或接口。仅按第 3～5 节的触发条件执行相应流程，不额外生成提案或设计文档。
- **禁止过度设计**：沿用现有实现，不为假想场景增加抽象、兜底、兼容、重试或降级逻辑。
- **禁止顺手修复**：无关 Bug、警告和风格问题只简要报告，不追查、不修改。
- **禁止盲目扫描**：按第 1 节查阅相关规范，按路径或符号定位片段，信息不足时再扩大范围。禁止无依据的全仓扫描。合并查询、复用结果，只取关键差异和必要日志。
- **禁止机械重试**：相同操作连续失败两次后，必须先重新判断原因。输入未变且结果明确时，不重复验证。
- **禁止擅自实测**：按第 5 节做最小验证。未经用户明确要求，不启动前后端服务、Docker 容器或浏览器进行实测。
- **禁止擅用子代理**：简单任务禁止多代理并行分析，其他任务未经明确授权不得派生子代理。

**简洁沟通**：简单任务直接给结论，仅在取舍影响结果时比较方案。已确认事项不重复询问，进度只报新信息，交付只述结果、验证情况及遗留问题。
