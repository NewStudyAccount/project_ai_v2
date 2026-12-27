# AI 开发规范

适用于本仓库所有 AI 开发任务。默认使用简体中文沟通和编写文档，代码标识符使用英文并沿用既有业务术语。

## 1. 必读文档索引

| 任务 | 必读文档 |
| --- | --- |
| 项目边界、目录定位、新增系统 | [PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md)、[systems/README.md](systems/README.md)、[systems/_template/README.md](systems/_template/README.md) |
| 技术选型、依赖与固定版本 | [TECH_STACK.md](TECH_STACK.md) |
| 数据库设计、主键生成、建库与升级 | [数据库规范](DATABASE_STANDARD.md)及对应系统的数据模型、改造设计 |
| 本地虚拟机地址、端口与凭据 | [docs/LOCAL_VM_ENV.md](docs/LOCAL_VM_ENV.md) |
| 统一登录、身份认证、系统接入 | [docs/auth-center/README.md](docs/auth-center/README.md)、[docs/auth-center/APP_STRUCTURE.md](docs/auth-center/APP_STRUCTURE.md)、[docs/auth-center/contracts.md](docs/auth-center/contracts.md) |
| 业务系统 Java 后端开发 | [BACKEND_STRUCTURE.md](BACKEND_STRUCTURE.md) 及 `docs/<系统标识>/backend/README.md` |
| 前端设计、工程初始化与 Vue 开发 | [FRONTEND_DESIGN.md](FRONTEND_DESIGN.md) 及对应系统前端文档/代码 |
| 接口变更、跨系统联调 | 提供方在 `docs/<系统标识>/` 的契约文档 |

## 2. 架构与技术约束

- **目录边界**：统一认证中心在 `auth-center/`，业务系统在 `systems/<系统标识>/`，各系统文档统一放在 `docs/<系统标识>/`。仓库根目录不建统一的 `frontend/`、`backend/` 或 `contracts/`。新建业务系统时复制 `systems/_template/` 到 `docs/<系统标识>/`，在 `systems/<系统标识>/` 初始化源码并更新 [systems/README.md](systems/README.md)。
- **认证中心（单体）**：Java 21 + Spring Boot 3 + Spring Security + Spring Authorization Server + MyBatis-Plus + Redis（必须用于 Spring Session 和限流计数）；使用 Spring Boot 外部化配置，**不拆微服务、不接入 Nacos、不建业务网关**。
- **业务系统后端（微服务）**：在 `systems/<系统标识>/backend/` 下标配专属网关 `gateway/`（路由、限流、追踪，原样透传 JWT，不替代验签）和主业务服务 `server/`（Spring Security 独立验签与本地授权），均注册 Nacos，并在 `docs/<系统标识>/backend/README.md` 登记服务名、命名空间、Group、Data ID、路由及配置项。单机部署下 `server/` 内部保持严格模块隔离（独占表、禁建物理外键、跨模块走服务接口）。
- **跨系统与依赖**：只改任务涉及的系统，禁止访问其他系统的私有表、缓存键或配置；跨系统调用遵循提供方契约且不复制多份定义。依赖与 BOM 以 [TECH_STACK.md](TECH_STACK.md) 为准，发现偏差先说明，不隐式升级。
- **前端强制规范**：认证中心及所有业务系统必须遵循 [FRONTEND_DESIGN.md](FRONTEND_DESIGN.md)（统一视觉风格、`src/assets/` 集中声明 `--ui-*` 变量、Element Plus 主题层统一映射、遵循 `prefers-reduced-motion`）。Vue 3 使用 `<script setup lang="ts">`，沿用项目既有包管理器并提交锁文件；前端权限仅控展示，后端独立鉴权；超出 JS 安全整数范围的 ID 统一用字符串。

### 数据库强制规范

以下规则适用于认证中心、全部业务系统、可选模块和模板，包含初始化、升级和测试。按各系统改造设计选择空库重建或升级，不改写已执行的脚本。

- **统一主键**　每张自建表使用单列 `id BIGINT UNSIGNED` 主键，按 UTC 年月日时分秒加四位序列号生成 18 位十进制变种雪花 ID（`yyyyMMddHHmmss` + `0000`～`9999`）。同一系统同一逻辑库跨表、跨实例统一分配，禁止回拨重发、溢出循环、自增、UUID 或默认雪花主键。原自然键、联合键、一对一及单例约束保留为唯一约束。协议标识与安全凭据遵循原契约。
- **18 位 ID 防精度丢失**　18 位 ID 超出 JavaScript 安全整数上限（`Number.MAX_SAFE_INTEGER = 9007199254740991`）。数据库和 Java 内部使用精确整数（`BIGINT UNSIGNED`、`long/Long`），禁止经浮点数转换。主键及引用 ID（含嵌套对象和数组元素）在 OpenAPI、JSON 请求与响应中一律为字符串，后端序列化时直接输出带引号的十进制串，拒绝数字类型的 JSON ID。前端使用 TypeScript `string`，路由、表单、列表键、选择器、缓存及导入导出全程保留文本，禁止 `Number()`、`parseInt()`、一元 `+`、`v-model.number` 或先转数字再转回字符串。验收须用两个相邻的 18 位 ID 验证查询、展示、选择、回传及落库逐位一致。
- **全仓禁用 Flyway**　禁止引入运行、构建或测试依赖、插件和配置。建表、初始化及增量 SQL 统一放在 `docs/<系统标识>/backend/`，按版本审查并显式执行，应用启动只校验、不迁移。
- **全库禁止物理外键**　同模块、跨模块和自引用均不得建 `FOREIGN KEY` 或数据库级联。保留逻辑引用、唯一约束及反向索引，由服务端在同一事务内按固定锁序校验存在性、归属、状态、防环和删前引用，验证并发与回滚，定期排查孤儿数据。

### 本地开发与联调环境

- **共用本机虚拟机（`192.168.99.100`）**：MySQL、Redis、Nacos、MinIO 均在虚拟机运行（Elasticsearch 已暂停），宿主机访问直接使用 `192.168.99.100`，不使用 `localhost` 或 `127.0.0.1`。端口、版本与鉴权详情见 [docs/LOCAL_VM_ENV.md](docs/LOCAL_VM_ENV.md)。
- **本地配置直填（不走环境变量占位符）**：本地开发与联调时，后端连接地址、端口、库名及凭据按 [docs/LOCAL_VM_ENV.md](docs/LOCAL_VM_ENV.md) 直接填入 `application.yaml` 等配置文件。文档暂缺的凭据留明确提示位待用户补填，禁止虚构密码。
- **组件偏差处理**：若部分组件未启动或与版本表有偏差，先执行不依赖该组件的检查，交付时如实标注未执行的集成测试、版本偏差及联调项。

## 3. 原型优先设计规范

新建或大幅调整用户界面、业务交互或管理功能时，按以下顺序推进。

1. **制作交互原型**。先提供可独立打开的 HTML 原型，使用虚构的 Mock 数据，支持核心操作和关键状态切换。
2. **用户体验**。提供原型入口和建议体验路径，请用户实际操作并反馈功能、布局和交互问题。
3. **调整并确认**。按反馈修改原型并再次交由用户体验，直至用户明确确认。未确认前只迭代原型，暂不编写或更新正式设计文档。
4. **编写正式设计**。以确认后的原型为依据，按需编写或更新功能设计、数据库设计和接口契约。
5. **工程实施**。按仓库规范和下节 OpenSpec 要求实施并验证。原型阶段允许的 Mock 数据仅用于设计验证，禁止用于替代正式实现或真实联调。

未经用户明确要求，不生成 OpenSpec 提案。若正式实施必须使用 OpenSpec 且无可复用的变更，先向用户说明并等待明确授权。

## 4. OpenSpec 规范

所有系统共用根目录 [openspec/config.yaml](openspec/config.yaml)。在仓库根目录运行 OpenSpec 命令，不指定 `--store`，不在子系统重复初始化。各产物详细编写要求见 `openspec/config.yaml`。

- **必须使用**：新建系统或业务模块、复杂业务功能、业务规则/表结构/数据迁移/接口契约/认证权限变更、跨系统功能、复杂重构（纯重构不改行为时在 `.openspec.yaml` 设 `skip_specs: true`）。
- **可选**：简单缺陷修复、无行为变化的小范围重构。
- **直接执行**：局部样式、文案、注释、格式或纯文档调整（不改变业务行为、契约或安全边界）。
- **关键闸门**：先执行 `openspec list --json` 和 `openspec list --specs` 核对现状；复用或新建动词开头 kebab-case 变更；实施前须通过 `openspec validate <变更名> --type change --strict`；全部任务完成且工程验证通过后再归档（不含 Git 提交），归档后执行 `openspec validate --all --strict` 和 `openspec validate --archived --strict`。

## 5. 红线与交付验证

- **不做 Demo**：禁止用占位逻辑、演示原型、假接口或硬编码 mock 替代正式实现与真实联调；禁止虚构接口、字段、依赖或执行结果。
- **安全与数据**：除本地虚拟机连接直填外，禁止将线上生产密钥、令牌、真实用户数据写入源码、日志、测试或前端产物；不修改已在共享环境执行过的数据库迁移。
- **改动纪律**：动手前先用 `git status --short` 确认现场并保留用户未提交改动；文档与代码不一致时先说明差异；不做无关重构；未经用户授权，不执行 commit、push、强制 reset、批量清理、发布部署或共享环境数据变更。
- **验证与交付**：在目标系统子目录运行对应工程检查（后端编译/单元及必要的集成测试，前端类型检查/lint/测试/构建及必要时的浏览器 UI 验证）。交付前执行 `git status --short` 与 `git diff --check`，如实说明改动结果、实际验证情况（区分通过/失败/未执行，严禁声称未跑的测试通过）及剩余风险。
