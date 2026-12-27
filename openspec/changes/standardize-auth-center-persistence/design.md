# Design

## Context

[提案](proposal.md)对应[标识规格](specs/auth-center/record-identifiers/spec.md)和[完整性规格](specs/auth-center/database-integrity/spec.md)。单体同时使用 MyBatis 注解 SQL、JdbcTemplate 与 SAS 注册库。[逐表设计](../../../docs/auth-center/DATABASE_REDESIGN.md)列出 16 张应用表和现有 20 条外键。旧 V1～V3 及 [add-auth-center](../add-auth-center/design.md) 的迁移验收记录仅说明原基线。

## Goals / Non-Goals

**Goals:** 在首次引导、登录、授权、撤销、定时回收及审计补记所有入口上保持可验证的 ID 唯一性和事务一致性。

**Non-Goals:** 不引入发号微服务、Nacos 或新框架，不迁移旧数据，不重新设计 OIDC、账号权限或管理页面，不修改调用方工程。

## Decisions

1. **本库统一发号。** 按[发号算法和测试向量](../../../DATABASE_STANDARD.md#java-发号器实现)在 `config/id/` 提供 `DateTimeIdGenerator` 的 `nextId()`、`nextIdStr()` 和 `nextIds(count)`。四位序列没有机器位，单机计数在多实例或重启时可能冲突。复用 MySQL 单写主库，避免再依赖 Redis 持久化发号状态。专用小连接池与业务池分离，独立事务先锁 `id_sequence` 单例、再读 UTC 时间，以旧末号为条件一次更新到新末号。提交确认后才返回。新秒从 0000 开始，同秒从末号加一开始，单批 1～10000 个，同秒内连续。
2. **控制争用。** 优先在业务加锁前申请。回拨或容量不足时释放发号锁和连接后退避，沿用规范建议的 2 秒初始等待预算。已持有业务锁且无法安全等待时中止业务事务。取锁超时、状态损坏、提交不明均告警并拒绝发号。允许跳号，禁止回收、递归写失败审计和重放业务。按应用已有契约区分管理端 503 和协议错误。
3. **区分行主键和稳定标识。** 所有表使用 `id BIGINT UNSIGNED` 单列主键，原自然键、联合键与单例规则保留唯一及检查约束。账号与资料、客户端与绑定、授权与快照、访问与刷新指纹各用独立行号。主记录需要字符串时只转换已分配的同一个值。用本地 `RegisteredClientRepository` 适配 `registered_client_id` 和 `client_id`，授权存储显式读写 `authorization_id`，避免默认 JDBC 把 SAS 标识和行主键混用。凭据、指纹、请求号、流程号及 jti 继续遵循[协议契约](../../../docs/auth-center/contracts.md)。
4. **保护逻辑引用。** 将 20 条外键的约束按[引用清单](../../../docs/auth-center/DATABASE_REDESIGN.md)落在服务事务中，补足反查索引。按保护行、用户、系统、客户端、准入、会话、授权、令牌顺序锁定，同类按稳定键升序，锁后复核。仅做写前查询无法覆盖删除竞争。回收按依赖逆序重查子项。紧急撤销重新核验后与待补记记录一同提交，补记沿用事件号，队列行单独取号。
5. **接口保真。** 依据 [OpenAPI](../../../docs/auth-center/contracts/openapi.yaml) 对记录 ID 做字符串类型及格式检查，数字型 JSON 在转换前拒绝。避免全局修改版本字段。按[前端规范](../../../FRONTEND_DESIGN.md)沿用当前布局、焦点、键盘操作、响应式和失败提示，验证目录选人、设备和审计详情中的相邻 ID。

## Risks / Trade-offs

- [发号单行竞争] → 记录分配量、耗时、回拨及耗尽次数，压测多实例登录和换码。每秒 10000 是格式容量，实际吞吐由测试确定。
- [审计或发号库不可用] → 常规写入回滚，紧急撤销不能持久化时不得报告成功，阻断相关授权并告警。
- [重建后旧 JWT 仍可通过本地验签] → 停止旧签发与各接入入口，仅隔离本环境的中心会话和流程缓存，等旧访问令牌过期并验证拒绝后再开放。

## Migration Plan

1. 实施阶段先在隔离库演练。移除工程与测试中的 Flyway，旧脚本退出运行资源。核对环境和中心专属库，停旧应用和后台写入，使用新空库或清空指定库。无历史兼容或旧库回退路径。
2. 显式执行 `docs/auth-center/backend/schema.sql` 与 `init.sql`。先提交发号行，预留保护行号码，再写 `NEW` 单例。检查 17 张表、两行初始数据、零外键及重复初始化。失败保持停服，修正后重新准备空库。
3. 验证签名及 Redis 后执行 `ops:center`、`ops:bootstrap`，完成激活、系统与客户端登记及准入，向[实例变更](../standardize-scaffold-app-persistence/proposal.md)提供新接入条件。确认可登录、内省、撤销与补记后开放。开始产生新数据后若发现故障，先停写并修复，禁止重新初始化覆盖新状态。
