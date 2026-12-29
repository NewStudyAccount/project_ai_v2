# scaffold-app 数据库安装

[系统说明](README.md) · [后端配置](backend/README.md) · [数据字典](backend/dictionary-design.md)

本安装基线包含[对象存储三张表和权限菜单](oss/database.md)，需配套支持 OSS 扩展的程序。对象存储安装基线尚未实库验证。

## 全新安装

1. 使用与认证中心隔离的 MySQL 8.4 专属空库。选择目标库，停写，先执行 [schema.sql](backend/schema.sql) 创建 15 张表，再在同一连接完整执行一次 [init.sql](backend/init.sql) 写入初始数据。不使用历史脚本、不迁移旧数据、不自动清库。认证中心使用其独立的 [schema.sql](../auth-center/backend/schema.sql) 与 [init.sql](../auth-center/backend/init.sql)。
2. 客户端必须遇错即停。`schema.sql` 遇已有同名表即中止，DDL 自动提交；`init.sql` 失败时回滚未提交事务并核查现场，重新安装使用另一个空库，不在部分完成的库中续跑。
3. 启动时只读检查结构和种子。共 15 表，无物理外键，主键为 `BIGINT UNSIGNED`，UTC 秒级时间加四位序列。由本站 `id_sequence` 一次预留 72 个种子 ID，发号行独立。所有业务标识在接口使用 18 位字符串。

## 初始数据

- 1 条策略、2 个 SYSTEM 角色、21 项权限、2 条 DEFAULT 基础规则、23 个菜单节点。ADMIN 动态获得全部有效权限，无固定规则。首页与个人信息受保护。
- 不预置存储地址、桶、访问凭据、文件或引用。首次保存的存储配置成为默认项。
- 5 套内置字典、13 项、5 个逻辑字段绑定。字段消费按所属业务查询权限，维护需 ADMIN。
- 无预置业务成员或管理员绑定。按 `(iss, sub)` 首登或预添加建档。`sys_member_role` 只存附加角色。`pending_enabled` 为空表示没有启停待办，否则按[恢复说明](backend/README.md#成员启停与恢复)核对。禁止直接改表恢复管理员资格。
