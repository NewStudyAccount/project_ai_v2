# 数据库规范

[AI 开发规范](AGENTS.md) · [认证中心改造](docs/auth-center/DATABASE_REDESIGN.md) · [脚手架实例改造](docs/scaffold-app/DATABASE_REDESIGN.md)

## 主键格式与唯一范围

所有自建持久表，包括关联表、单例、审计、补偿队列和发号状态表，使用 `id BIGINT UNSIGNED NOT NULL PRIMARY KEY`。原有自然键和联合键按原列序保留唯一约束，保留业务所需的 `NOT NULL`、`CHECK` 和查询索引。逻辑引用可指向主键或稳定的唯一键。

| 部分 | 约定 | 示例 |
| --- | --- | --- |
| 前 14 位 | 发号时的 UTC 公历年月日和 24 小时时分秒，Java 使用 `uuuuMMddHHmmss`，严格校验日期 | `20261227090503` |
| 后 4 位 | 同秒从 `0000` 递增到 `9999`，左补零 | `0042` |
| 完整 ID | 时间部分转整数乘 10000 再加序号，Java 用 `long`，JSON、路径、前端和导出按字符串处理 | `"202612270905030042"` |

该变种雪花格式不含机器位。每个系统的独立逻辑库内，所有表、进程、定时任务和导入脚本共用一个序列，每秒最多分配 10000 个 ID。不同系统允许同号，跨系统按来源和契约识别对象。ID 可预测，禁止用作访问凭据或授权依据。保留独立的业务时间、版本号及稳定排序字段，允许跳号，发号顺序不代表提交顺序。

## 18 位 ID 精度验收

按 [AGENTS.md](AGENTS.md) 检查所有主键和引用 ID。用 `"202612270905030042"`、`"202612270905030043"` 作为相邻样例。两者转成 JavaScript `Number` 后相等，事后再转为字符串无法恢复原值。

- 对照数据库原值检查原始 JSON，单值、嵌套对象、批量 ID 数组都必须带双引号。OpenAPI 中的 18 位 ID 声明为 `type: string`，示例也加引号。服务端在转换为整数前先校验 JSON 类型和格式，拒绝无引号的数字及科学计数法。
- 让两个 ID 在同一列表中同时出现，分别选择、提交、按 ID 重查并比对原值。经过路由、缓存或导入导出时也逐位比对。电子表格的 ID 列按文本读写。协议标识、权限码、版本号按各自契约处理。

## 同库多实例发号设计

采用本系统 MySQL 单写主库协调，不共享他库状态。每库增加一张基础设施表 `id_sequence`，由本系统持久化基础设施独占。字段为规范主键 `id`、`singleton TINYINT NOT NULL UNIQUE CHECK (singleton=1)` 和 `last_id BIGINT UNSIGNED NOT NULL`。后者记录已提交分配的最大值。新空库独占初始化时取一次数据库 UTC 秒，序号 `0000` 作为这行的主键，`last_id` 同值。重复初始化不得覆盖。存量升级须先确认初值不会与保留的 ID 重叠。

1. 通过独立短事务按 `singleton=1` 执行 `SELECT ... FOR UPDATE`。拿到锁后再单独查询 `UTC_TIMESTAMP(6)`，截到秒。仅锁发号行，禁止在该事务内读写业务表。优先在业务事务前申请，事务内申请须使用独立且有超时的专用连接资源，避免嵌套取连接耗尽业务连接池。
2. 新秒从 `0000` 开始，同秒从 `last_id % 10000 + 1` 开始。可一次申请本次写入需要的连续区间，整段必须落在同一秒。更新末号并提交成功后才向调用方返回。业务回滚、进程退出、提交结果不明均丢弃未确认或未使用的号码，禁止回收。
3. 时钟早于已发秒，或本秒剩余号码不足时，释放锁后有界等待并重新取时。禁止拼出未来秒、绕回零或切换为本地随机数。超时、状态缺失或异常、主库不可用时停止发号、告警，按现有契约返回依赖不可用，禁止自动重放业务写入。批量任务拆批，单次申请不得超过 10000。
4. 重启沿用已提交状态。切主或恢复备份时先隔离旧写端，核实最后发号上限和时钟。若恢复点落后，先将上限前移至已确认最大值，或等到超过可证明的最后发号秒再开放。无法确定安全上限时保持停写，禁止仅凭现存业务行最大值重置。

### Java 发号器实现

以下为待实施的共同设计。认证中心和业务主服务各自在本工程内实现，分别使用自己的主库和连接资源。每个应用实例只注册一个 `DateTimeIdGenerator`，通过构造器注入。两个工程共用此算法说明和测试向量，禁止互相引用源码、数据源或表。

```java
public interface DateTimeIdGenerator {
    long[] nextIds(int count);

    default long nextId() {
        return nextIds(1)[0];
    }

    default String nextIdStr() {
        return Long.toString(nextId());
    }
}
```

三个方法每次调用都分配新号。一行同时需要数值主键和字符串标识时，只调用一次 `nextId()`，再用 `Long.toString(id)`。批量调用只返回本次已提交的号码，禁止把未用区间缓存到下一秒继续分发。

#### 状态表与首次安装

```sql
CREATE TABLE id_sequence (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    singleton TINYINT NOT NULL UNIQUE CHECK (singleton = 1),
    last_id BIGINT UNSIGNED NOT NULL,
    CHECK (last_id >= id AND last_id BETWEEN 100000000000000000 AND 999999999999999999)
) ENGINE=InnoDB;
```

首次独占初始化由 `init.sql` 计算 `CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000`，同一值写入 `id` 和 `last_id`，`singleton` 写 1。序号 0000 已被该行使用。以独立事务提交后，种子也按下述算法预留号码。禁止使用 `REPLACE` 或重跑时重置状态。应用账号只需对该表查询和更新 `last_id` 的权限。

#### 纯计算与边界

`IdWindow` 只计算本次区间的首号。传入锁后从数据库读到的 UTC 日期时间。空结果表示释放锁后再试，参数非法或状态损坏直接报错。下面的 Java 21 代码使用 `java.time`、`java.time.format` 和 `java.util` 下的类型。

```java
final class IdWindow {
    private static final DateTimeFormatter FORMAT =
        DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    static OptionalLong first(long lastId, LocalDateTime utc, int count) {
        if (count < 1 || count > 10_000) throw new IllegalArgumentException("count");
        if (lastId < 100_000_000_000_000_000L || lastId > 999_999_999_999_999_999L
                || utc.getYear() < 1000 || utc.getYear() > 9999) {
            throw new IllegalStateException("Invalid ID state");
        }
        long previous = lastId / 10_000L;
        LocalDateTime.parse(Long.toString(previous), FORMAT);
        long current = Long.parseLong(FORMAT.format(utc));
        if (current < previous) return OptionalLong.empty();
        long start = current == previous ? lastId % 10_000L + 1 : 0;
        if (start + count > 10_000) return OptionalLong.empty();
        return OptionalLong.of(current * 10_000L + start);
    }
}
```

#### JDBC 与事务

`MySqlDateTimeIdGenerator` 实现上述接口，`IdSequenceStore` 封装一次分配尝试。专用小连接池指向业务主库，池内连接只处理发号，使用独立的 `JdbcTemplate` 和绑定同一数据源的 `TransactionTemplate`（`REQUIRES_NEW`）。将这些对象封装在发号组件内部并随应用关闭，避免覆盖业务默认数据源、事务管理器和 MyBatis 配置。只有发号事务可以访问发号行。不要通过同类方法自调用依赖事务代理。

| 顺序 | 操作 | 约束 |
| --- | --- | --- |
| 1 | 在取连接前检查 `1 <= count <= 10000`，用 `System.nanoTime()` 计算本次等待截止点 | 单调时钟只控制超时，ID 时间一律来自主库 |
| 2 | 在一次独立事务内执行 `SELECT last_id FROM id_sequence WHERE singleton = 1 FOR UPDATE` | 必须恰有一行，不存在时拒绝发号，不能自动补建 |
| 3 | 在同一连接另发 `SELECT UTC_TIMESTAMP(6)`，以 `LocalDateTime` 接收，调用 `IdWindow.first(lastId, utc, count)` | 获锁后再读时间。无可用区间时不更新，结束事务并释放连接 |
| 4 | 有首号时计算 `end = first + count - 1`，执行 `UPDATE id_sequence SET last_id = ? WHERE singleton = 1 AND last_id = ?`，绑定 `end` 和原 `lastId` | 影响行数必须为 1，否则抛异常回滚。回调仅返回首号，不在事务内执行业务写入 |
| 5 | 等 `TransactionTemplate.execute` 正常返回后按升序生成 `first + i`，其中 `0 <= i < count` | 提交失败或结果不明时不返回任何 ID，不重试业务操作 |

下面是 `IdSequenceStore` 的单次尝试。构造器提供绑定同一专用数据源的 `tx` 和 `jdbc`。调用方在 `tryReserve` 返回后再决定是否等待，不能在事务回调中休眠。

```java
OptionalLong tryReserve(int count) {
    return Objects.requireNonNull(tx.execute(status -> {
        long last = Objects.requireNonNull(jdbc.queryForObject(
            "SELECT last_id FROM id_sequence WHERE singleton = 1 FOR UPDATE",
            Long.class));
        LocalDateTime now = Objects.requireNonNull(jdbc.queryForObject(
            "SELECT UTC_TIMESTAMP(6)", LocalDateTime.class));
        OptionalLong first = IdWindow.first(last, now, count);
        if (first.isEmpty()) return OptionalLong.empty();
        long end = first.getAsLong() + count - 1L;
        int changed = jdbc.update(
            "UPDATE id_sequence SET last_id = ? WHERE singleton = 1 AND last_id = ?",
            end, last);
        if (changed != 1) throw new IllegalStateException("Invalid sequence update");
        return first;
    }));
}
```

**等待与故障**　建议初始总等待预算 2 秒，取号尝试前检查剩余预算。仅时钟回拨和本秒余量不足时，结束发号事务，在事务外短暂退避（初值 10 毫秒，最大 100 毫秒，不超过剩余预算）再取新连接。若调用方已持有业务行锁且不能安全等待，立即失败回滚。连接获取、SQL、行锁及网络均设置有限超时，超时或中断立即结束，恢复线程中断标志。禁止无界自旋。提交已成功但超出预算的号码作废。

**可观测性**　分别记录申请数量、实际分配量、等待时长、回拨、当秒耗尽、状态异常、锁超时和提交失败。非法批量参数视为调用错误。状态异常和数据库故障转换为 `IdGenerationException`，由应用按已有错误契约处理。禁止回退到 JVM 计数器、UUID、`IdWorker` 或 Redis。记录故障使用日志和指标，禁止递归调用依赖发号的审计写入。

#### 两套工程共用的测试向量

| 上次末号 | 本次数据库 UTC | 数量 | 预期 |
| --- | --- | ---: | --- |
| `202612270905030000` | 2026-12-27 09:05:03 | 1 | 首号为 `202612270905030001` |
| `202612270905039997` | 2026-12-27 09:05:03 | 2 | 连续取得尾号 9998、9999 |
| `202612270905039998` | 2026-12-27 09:05:03 | 2 | 不拆分，不改末号，下一秒从 0000 开始 |
| `202612270905039999` | 2026-12-27 09:05:03 | 1 | 本秒耗尽，释放锁 |
| `202612312359599999` | 2027-01-01 00:00:00 | 10000 | `202701010000000000` 至 `202701010000009999` |
| `202612270905030042` | 2026-12-27 09:05:02 | 1 | 回拨，不改末号，超过等待预算则失败 |

两套工程分别编写 `IdWindowTest` 和 `MySqlDateTimeIdGeneratorTest`。单测另覆盖无效日期、0 和 10001 的批量参数。集成测试显式启用隔离 MySQL，用两个独立连接池并行向同一库申请单号与批号，检查返回总数、唯一数、每批连续性和持久化末号。覆盖锁等待跨秒、业务回滚后不复用、进程重启续号、缺行与提交异常。不能只用单进程内存模拟来判定多实例安全。

## SQL 管理与引用完整性

- 在 `docs/<系统标识>/backend/` 维护新库结构、初始化和按版本追加的升级 SQL。登记适用版本、顺序、校验和、执行前提、预期行数、复核与恢复步骤。初始化、回填和运行期遵守相同发号规则。执行记录由运维留存。禁用 Flyway，禁用应用启动自动 DDL，运行账号只授予所需数据权限。
- 全部表禁用物理外键与数据库级联。写入和删除走同一服务端校验流程，在同一事务按固定顺序锁定引用目标，锁后复核状态与归属，删除前通过反向索引检查引用。树形关系额外防环。历史快照与可空引用明确列出允许缺失的条件。跨模块经门面，跨系统仅走契约。
- 需保留数据的升级先备份并在隔离库验证恢复。已明确允许清空的系统按改造设计从空库执行全量脚本。对照结构和数据清单检查每张表的主键、唯一键、索引和逻辑引用。对目标库查询 `information_schema.REFERENTIAL_CONSTRAINTS` 应为零条，依赖树、测试类路径和交付包均不得包含 Flyway。已有迁移文件原样保留作历史凭据，退出运行和测试路径。

## 验收

覆盖同秒首尾号、第 10001 次请求、跨日跨年、非法日期、回拨、锁超时、多实例并发、事务回滚、重启和恢复。对全库主键做跨表去重与格式检查，验证浏览器及导出往返不丢精度。压测分别记录每秒实际发号量、等待时间和业务每次写入耗号数，不能把格式容量视为已测吞吐量。
