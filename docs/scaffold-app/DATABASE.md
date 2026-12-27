# 数据库与变更

[核心表与引用](../scaffold/DATABASE.md) · [数据库改造设计](DATABASE_REDESIGN.md) · [数据库规范](../../DATABASE_STANDARD.md) · [并发设计](../scaffold/backend/README.md#编辑并发与权限失效)

> 本实例采用 18 位统一主键方案（UTC `yyyyMMddHHmmss` + `0000`～`9999`），共 **8 张核心业务表 + 1 张基础设施发号表 `id_sequence`**（合计 9 张表），全库零物理外键，全仓禁用 Flyway，禁止启动时自动建表或迁移。请仅执行本目录受控脚本，禁止混用旧版八表脚本或通用目录草案。

由运维选择专属空库 `scaffold_app`（显式指定 `utf8mb4` / `utf8mb4_0900_ai_ci`）后依次执行 [schema.sql](backend/schema.sql) 和 [init.sql](backend/init.sql)。DDL 仅执行一次。初始化先独立提交 1 行 `id_sequence` 状态，再按统一发号算法预留 36 个连续号码（偏移 `0` 策略单例、`1` ADMIN 角色、`2`～`12` 11 个 CODE 权限、`13`～`23` 11 条固定规则、`24`～`35` 1 目录 + 5 页面 + 6 按钮），在单个业务事务内提交 36 行种子；任一业务行失败时整批种子回滚且不回收已预留号码。重跑先检查单例与核心种子完整性：完整库保持现有授权、菜单、版本、引导时间与发号状态；部分缺失时中止报错，禁止重置授权。

主服务 `platform/persistence/id/` 独占 `id_sequence` 发号连接池，与业务事务隔离；RBAC 与审计模块均通过构造器注入 `DateTimeIdGenerator`，应用启动只读校验 9 张表结构、零外键、单例、约束与内置 `ADMIN` 定义，不自动建表。运行期统一按 `sys_policy.singleton = 1` 定位策略行、按 `sys_role.code = 'ADMIN'` 定位管理员角色，禁止硬编码固定数字主键。

RBAC 按 `sys_member` → `sys_role` → `sys_permission` → `sys_menu` → `sys_member_role` → `sys_role_rule` → `sys_policy` 锁定相关行，同类按主键升序（含 `ADMIN` 角色与其他角色一起按主键升序加锁）。`audit` 独占 `sys_audit`，成功审计与业务同事务，拒绝和失败审计独立提交。引导、恢复与管理员减员共用 `ADMIN` 角色锁，按钮删除及授权复核使用同一权限定义锁。版本冲突重读，禁止自动重放。

异常时先关闭入口并停止写入，保留审计、引导标记和库快照，按已有版本追加修复 SQL 或回退兼容应用。复核管理员、角色引用和版本后恢复访问，禁止用初始化脚本重置授权。
