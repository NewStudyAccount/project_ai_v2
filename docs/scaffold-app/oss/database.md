# 对象存储数据库与事务

[功能设计](README.md) · [安装说明](../DATABASE.md) · [建表脚本](../backend/schema.sql) · [种子脚本](../backend/init.sql) · [接口](contracts.md)

三个表由 `module-oss-biz` 独占。本页说明关系和并发约束，字段类型、索引列序以实例建表脚本为准。同库 `id_sequence` 分配 18 位主键，时间使用 UTC `DATETIME(6)`。以下连线只表达逻辑关系。

```mermaid
erDiagram
    oss_storage ||--o{ oss_file : "上传时选定"
    oss_file ||--o{ oss_file_reference : "有效引用"
    oss_storage {
        bigint id PK
        string name UK
        int default_slot UK
        bigint version
    }
    oss_file {
        bigint id PK
        bigint storage_id
        string object_key
        string status
        datetime expire_at
    }
    oss_file_reference {
        bigint id PK
        bigint file_id
        string module_code
        string business_type
        bigint business_id
        string field_code
    }
```

## 表与索引

| 表 | 字段和约束 | 访问方式 |
| --- | --- | --- |
| `oss_storage` | 名称唯一。endpoint、bucket、region、address_style 定位桶，public_url 负责读链接。enabled 决定是否可接收上传 | `default_slot` 仅允许 1 或 NULL，唯一索引限制最多一个 1，默认项必须启用。配置可为空 |
| `oss_file` | storage_id 和 object_key 联合唯一。原名、扩展名、MIME、字节数、摘要、上传人及状态单独存储，不持久化完整 URL | 按存储及状态检查关联，按上传人和 ID 支持 SELF，按状态及 expire_at 或 updated_at 扫描待处理项 |
| `oss_file_reference` | file_id、module_code、business_type、business_id、field_code 联合唯一。每条记录代表一次有效关联 | 反向索引按业务模块、类型、记录、字段找文件。解除时移除引用行，变更历史写入审计 |

`credentials_ciphertext` 存放成对凭据的认证加密封装，包含密钥版本和解密所需参数。使用成熟密钥管理组件，解密主密钥与业务库分离，由受控服务端配置提供。禁止在种子或源码写入固定密钥。未配置密钥时不影响基础页面启动，所需的凭据读写与探测返回 503，禁止明文落库。更换凭据后更新配置版本，后续操作按新版本取得客户端。

`oss_storage.version` 和 `oss_file.version` 从 1 开始。每次状态、配置或文件引用集合变更时递增相应记录版本。展示名、链接、文件数等关联投影以重新查询为准，If-Match 校验的是操作目标的写版本。存储配置删除后，DELETED 历史只保留原 storage_id，不再解引用或拼接地址。

## 安装与登记

安装采用实例同一套 DDL 和种子，在原 59 个业务种子 ID 后连续追加 13 个。发号器单例独立占号。禁止向已安装库重复执行初始化脚本。

| 相对起始 ID 的偏移 | 内容 |
| --- | --- |
| 0–58 | 现有系统管理和字典种子，原分配保持不变 |
| 59–64 | 文件查询、上传、删除、查看引用，存储查询、维护 |
| 65–67 | 对象存储目录、文件管理页、存储配置页 |
| 68–71 | 文件上传、删除、引用及存储维护按钮 |

业务表初始为空。ADMIN 动态获得有效权限，DEFAULT 不追加规则。通过 `SchemaRequirement` 声明三张表和四组唯一键，检查有配置时恰有一个已启用的默认项，并按系统扩展机制登记页面与权限。文档和 SQL 需配套当前 OSS 模块使用。

## 默认配置与写入顺序

1. 新增配置时在事务内核对默认项。空表首条直接写入槽位 1，竞争失败方返回 409，重新读取后再决定是否创建。非首条使用 NULL。禁止用 0 表示非默认项。
2. 切换时按 ID 升序锁定客户端确认的旧默认和目标配置。核对当前槽位、目标启用状态及 If-Match。先将旧槽位置空，再写新槽位 1，两行版本分别递增，与审计一起提交。任一步失败整笔回滚。
3. 上传先锁定指定存储行并核对当前默认、启用及权限，插入 UPLOADING 后提交。切换发生在该提交之后时，本次上传仍归原存储。更新位置或删除配置必须先取得同一行锁，再查询是否存在任意非 DELETED 文件。停用不取消已受理的上传。
4. 上传、下载和远端删除期间不持数据库事务锁。对象写入成功后再次核权，按原状态和版本提交文件信息及审计。业务暂存进入 TEMPORARY，管理端上传进入 ACTIVE。失败情况见下节。管理端列表只展示 ACTIVE 和 TEMPORARY。
5. 业务保存时通过本地门面在同一事务按文件 ID 升序加锁，再处理引用和业务写入。检查操作者、业务对象、文件归属和有效期。新增引用将未过期的 TEMPORARY 转为 ACTIVE 并清空 expire_at。已引用文件可追加合法引用。解除最后一个引用时重新计时。长期独立文件不参与临时清理。
6. 删除文件前锁文件并重查引用，已引用返回 409。无引用则写 DELETING、清空 expire_at、递增版本并提交，后续绑定拒绝。用原配置删除对象，确认删除后写 DELETED 和 deleted_at。存储文件数仅统计可浏览记录，过渡状态不计入数量但仍锁定配置位置。

## 状态与展示

| 内部状态 | 引用数 | 页面 state | 到期时间 |
| --- | --- | --- | --- |
| UPLOADING | 0 | 不展示 | 空 |
| TEMPORARY | 0 | TEMPORARY 临时文件 | 上传完成或最后解绑时的数据库 UTC 时间加 24 小时 |
| ACTIVE | 0 | PERMANENT 长期保存 | 空 |
| ACTIVE | 大于 0 | REFERENCED 已引用 | 空 |
| FAILED、DELETING、DELETED | 0 | 不展示 | 空 |

## 清理与失败恢复

- Spring `@Scheduled` 每 10 分钟按 UTC 触发。按 `status = 'TEMPORARY' AND expire_at <= UTC_TIMESTAMP(6)`，以 expire_at、id 升序每批最多 100 条。到期即不允许绑定，扫描和物理删除可能延后。
- 按文件行锁和状态版本条件认领，锁内重查到期时间、引用数和前态。已绑定或其他实例已认领则跳过。认领后与人工删除复用同一处理过程。按批推进，失败项不阻塞其他文件。
- 上传结果不明时先核对数据库最终状态，不得直接删除已提交的 ACTIVE 或 TEMPORARY 对象。确认失败的上传写 FAILED。对超过上传处理时限且确认已无活跃写入的 UPLOADING，按版本核对后转 FAILED，并回收可能残留的对象。
- 后续扫描处理 FAILED 和超过删除处理时限的 DELETING。处理时限须覆盖实际远端请求上限，使用 updated_at 和 version 条件更新避免多个实例重复认领。只有确认对象已删除或已不存在才写 DELETED。鉴权失败、超时和桶不可用均不得当作对象不存在。记录失败根因、存储 ID 和文件 ID 供排障，手工请求不自动重放。
