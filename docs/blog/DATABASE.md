# Blog 数据库与 ER 图

[设计导航](README.md) · [MySQL 建表草案](backend/schema.sql) · [原型图](prototype/README.md) · [打开图册](prototype/index.html#article-er)

在所属系统的 MySQL 8.4 逻辑库中增加 29 张业务表。下文说明各表职责、业务约束与写入规则。完整字段、类型、可空性、索引和校验约束见建表草案。草案用于首次接入模块，未部署。

> **严禁数据库物理外键**　所有表均不创建 `FOREIGN KEY` 约束。表间引用完整性、归属校验、启用状态校验、树形防环及删除前零引用核查全部作为**业务规则**在服务端同一事务与固定锁顺序内强制执行，避免跨表锁竞争、迁移受阻及历史记录锁死运营停用。

## 读图

[01 文章与版本](#文章与版本) · [02 审核、评论与防滥用](#审核评论与防滥用) · [03 业务资料与系统成员](#业务资料与系统成员) · [04 专栏与素材](#专栏与素材) · [05 互动与运营](#互动与运营) · [06 并发与恢复](#并发与恢复约束)

图中箭头表示**逻辑引用**方向（由引用方指向被引用表），不代表数据库物理外键。`N : 1` 表示多条记录逻辑关联同一条目标记录，`0..1` 表示引用可空。跨图同名实体为同一张表。主键用 `PK`，逻辑引用字段用 `REF`，唯一键用 `UQ`。

- InnoDB、utf8mb4，时间使用 UTC `DATETIME(6)`。应用分配有序正整数 `BIGINT UNSIGNED` 标识，对外按字符串传输。身份由系统解析，业务表不重复保存发行方和主体。
- 文件内容保存在私有对象存储。访客收藏与关注清单、离线草稿副本留在浏览器。登录令牌不入业务表。
- 数据库只保留单表主键、业务防重唯一键、单行状态 `CHECK` 与必要查询索引；跨表归属、状态联动、版本冻结保护、防自审和删除前引用检查由服务端事务统一保障。

## 业务层统一事务与锁顺序

无物理外键前提下，涉及多表写入或删除前引用核查的操作必须在同一数据库事务中执行，并遵循固定加锁顺序防死锁：

1. **固定加锁次序**　系统授权门面 → `blog_profile` → `blog_category` / `blog_tag` → `blog_series` → `blog_article` → `blog_review` → `blog_comment` → `blog_folder` / `blog_asset`。同类多行按主键升序锁定。
2. **禁止孤儿与越权引用**　写入任何逻辑引用字段前，先校验目标行存在且归属合法（例如 `blog_article.work_rev` 与 `live_rev` 必须指向本文版本且 `live_rev` 必须为 `frozen = TRUE`；`blog_series_item.chapter_id` 必须属于同 `series_id`；`blog_comment.reply_to` 与 `root_id` 必须属于同 `article_id` 且目标评论为 `VISIBLE`）。
3. **删除前零引用检查**　分类、标签、素材、章节等执行删除前，服务端按对应反向索引在事务内完成全量引用扫描，存在引用时返回 409，仅披露有权查看的位置及其余引用总数。

## 文章与版本

![文章、工作版本、公开版本与素材和分类标签的关系](er/article.svg)

| 表 | 关键业务规则 |
| --- | --- |
| `blog_article` | 一文一行，创建时自动生成固定 `slug`。`work_rev` 指向当前工作稿，`live_rev` 指向当前公开的已冻结版。同步维护公开分类 `live_category_id`、文章级开关（`comments_open`、`pinned_on_profile`、`profile_pin_sort`）及读模型计数（`view_count`、`like_count`、`comment_count`） |
| `blog_revision` | `(article_id, rev_no)` 唯一。`save_kind` 区分草稿、手动存档、自动快照、投稿快照和恢复前备份。工作稿允许不完整；正文、署名、来源、分类、专栏、标签和文件引用只允许原作者在未冻结工作稿中修改 |
| `blog_category`、`blog_tag` | 分类按名称去重；标签通过生成列 `active_name` 对非 `REJECTED` 状态去重，允许被驳回标签保留审核档案的同时不永久占用名称，并维护 `pinyin` 支持拼音定位。**停用**仅阻止新稿、新投稿和新角色规则选用，不影响已有公开/历史/归档文章展示；**删除**须零引用（工作稿、公开版、历史版本、回收站、内部归档、角色规则和审核记录） |
| `blog_revision_tag`、`blog_revision_asset` | 以版本关联多个标签和文件。封面最多一张（`uq_cover`），正文插图和附件引用具体不可变文件版本。均建反向索引支撑引用检查 |

**例子**　[文章列表](prototype/studio.png)中，作者已保存 V3，编辑正在审核 V2，读者看到 V1。下列操作分别从这一状态开始。

| 操作 | 工作稿 `work_rev` | 送审单 `rev_no = 2` | 公开版 `live_rev` |
| --- | --- | --- | --- |
| 当前 | 3 | PENDING | 1 |
| 通过 | 3 | APPROVED | 2 |
| 退回或作者撤稿 | 3 | RETURNED 或 WITHDRAWN | 1 |
| 下架或管理员锁定 | 3 | CANCELLED | NULL |
| 收回作者资格或撤销准入 | 3 | CANCELLED | 1 |

1. **保存与投稿**　建文与写入首版 V1 同事务完成，同时生成唯一 `slug`。保存时锁定文章行，核对作者资格、归属、`work_version`、工作稿指针及 `frozen = FALSE`，一并更新版本关联表。自动保存复用未冻结工作稿。投稿时从 `blog_profile.display_name` 读取并冻结公开署名 `byline`，核对分类/标签启用状态、素材可用性与专栏资格；冻结送审版本，后续修改另建新版本。恢复历史前将未冻结工作稿冻结为 `PRE_RESTORE`，若当前版已冻结则沿用原版作备份且不改其类型，再复制目标版为新工作稿。
2. **上线与下架**　投稿、审批、下架、锁定和回收串行锁定同一文章行。审批通过时核对负责人、待审单和目标版本 `frozen = TRUE`，同事务写决定、切换 `live_rev`、同步 `live_category_id` 与 `search_text`、更新 `blog_series_item`（若获批版无专栏则移除原收录）并记录 `published_at`（`first_published_at` 仅首发写一次）。若修订变更了分类，同事务复核该文下待审评论的负责人权限，超范围的退回公共池。下架或锁定同步清空 `live_rev`、`live_category_id` 及 `search_text`，取消本文待审单和同文待审评论单。解锁只清空 `locked_at`。
3. **文章级即时配置**　`comments_open`、`pinned_on_profile`、`profile_pin_sort` 属于文章级非正文展示配置，由原作者或管理员在文章/主页设置页直接修改并即时生效，不触发正文重审，不修改冻结版本。
4. **回收与归档**　仅未锁定、无公开版、无待审单时写入 `trashed_at`。仅原作者可在 `当前时间 < trashed_at + 30 天` 且未归档时恢复（即使此后被收回作者资格，在系统成员仍有效且保有本人恢复权限的前提下也允许恢复本人回收站草稿，但无作者资格不可重新投稿）。满 30 天后即使归档任务延迟也拒绝恢复。调度任务按 `ix_expiry (archived_at, trashed_at, id)` 扫描到期记录，复核后写入 `archived_at`，不自动物理删除。

**线上状态**　回收站和内部归档单列。`locked_at` 有值显示已锁定。其余文章有 `live_rev` 即为已发布；无公开版时，`first_published_at` 为空表示未发布，有值表示已下架。

**稿件状态**　有待审单时显示待审核，工作稿更新后同时标出两个版本号。否则按工作稿对应的最近投稿显示已通过或已退回。未投稿、已撤回或已取消的工作稿显示草稿。

**公开搜索与排序**　首页“最新”文章流、归档时间线与 RSS 统一按 `first_published_at DESC, id DESC` 排序（修订不改变首发顺序与归档月份）。发布或修订上线时，先剥离 Markdown 语法标记、代码块围栏与链接 URL，再将纯文本标题、摘要、标签名和正文写入 `blog_article.search_text`（MySQL `ngram` 全文索引，配置 `ngram_token_size = 2`，对单字技术词如 `C`/`R` 结合标签精确匹配和标题前缀检索补齐）。标签改名时异步批量刷新关联公开文章的 `search_text`；下架时同事务清空。

## 审核、评论与防滥用

![审核单的四种目标、处理轨迹、段落批注、评论与防滥用规则](er/review.svg)

| 表 | 关键业务规则 |
| --- | --- |
| `blog_review` | 每单一个目标对象。文章与专栏记录作者准入版本，评论提交人仅在访客留言时为空。`ARTICLE` 与 `SERIES` 允许终态 `APPROVED/RETURNED/WITHDRAWN/CANCELLED`，`TAG` 与 `COMMENT` 允许终态 `APPROVED/REJECTED/CANCELLED`；`RETURNED` 和 `REJECTED` 均须填写非空 `decision_note`。`pending_target_id` 待审时取目标 ID，结单后自动置空，唯一键 `uq_pending_target` 防同对象重复待审。`reminded_at` 防超时提醒任务重复写轨迹 |
| `blog_review_event` | 追加记录自动分配、领取、转交、提醒、退回公共池、决定和取消。按单号、时间和 ID 查询时间线 |
| `blog_annotation` | 关联文章投稿快照，记录段落序号与原文摘录。作者继续编辑工作稿不移动历史批注 |
| `blog_comment` | 账号或访客二选一。维护 `root_id`（一级评论为空，所有子孙回复指向顶层根评论）与 `reply_to`（实际被回复评论），高效支持两层聚合与分页。仅 `VISIBLE` 评论可被置顶或精选，隐藏时同事务自动清除 `pinned` 与 `featured` 标记 |
| `blog_sensitive_word` | 防滥用敏感词库，区分拦截（`BLOCK`）、转审（`REVIEW`）与脱敏替换（`MASK`）动作，启动与变更后同步刷新 Redis 词库缓存 |
| `blog_abuse_rule` | 访客限制与封禁名单，支持按 `IP`、`CIDR`、浏览器指纹或邮箱域名配置阻断评论或强制验证码，带可选过期时间 |

- [审核分配](ADMIN.md#统一审核中心)中，仅待审且 `assignee_id` 为空的单据在公共池。自动分配与指派均须校验候选人 `blog_profile.access_active = TRUE`、拥有对应审核类型与分类范围且非提交人。审核人失权或认证中心准入失效时，清空受影响待审单的 `assignee_id`、保留原 `due_at`、递增 `row_version` 并记轨迹。
- 收回作者资格时同步取消该作者的全部待审文章单及专栏信息单，保留工作稿和已发布文章。认证中心撤权按[准入核验方案](contracts/README.md#成员准入核验)处理。
- 待审评论通过后变为 `VISIBLE` 并递增 `blog_article.comment_count`。员工未命中转审时直接公开并计数；隐藏已公开评论时递减计数，原位输出“评论已隐藏”占位，保留其余可见回复；按 `hidden_by` 判断恢复权限，恢复为 `VISIBLE` 时只加回存量，不重复计新增事件。公开查询禁止返回 `guest_email`、隐藏原文或内部审核意见。

## 业务资料与系统成员

![系统成员与业务扩展关系](er/access.svg)

| 数据 | 归属与规则 |
| --- | --- |
| 系统成员、角色、权限、菜单与审计 | 由[通用系统](../scaffold/DATABASE.md)独占。文章作者、审核人等字段均使用系统成员 ID。通过权限门面校验身份、范围和引用，不直接联查系统表 |
| `blog_profile` | 以 `member_id` 为主键，每名系统成员最多一份。首次使用业务能力或参与派单时按需建立。`display_name` 从内部展示名初始化后独立维护，投稿时冻结为 `byline`。头像与背景参与素材引用保护。个人空间额度和通知序号由本模块维护 |
| 离线核验 | `access_active`、`access_version`、`access_check_seq` 仅用于离线审批和派单，不能授予系统准入，也不能代替当前用户鉴权 |
| `blog_template` | 个人或公共写作模板。`owner_id` 为空表示模块公共模板，按副本创建文章 |
| `blog_setting` | 只保存站点配置、素材额度和上传限制。角色授权和内容治理操作经系统门面记审计，审核轨迹写 `blog_review_event` |

## 专栏与素材

![协作成员、章节、当前收录与文件版本](er/series.svg)

| 表 | 关键业务规则 |
| --- | --- |
| `blog_series`、`blog_collaborator` | 专栏拥有固定 `slug` 与乐观锁 `row_version`。已公开专栏修改基本信息时，草稿与待审内容写入 `draft_title`/`draft_summary`/`draft_cover_id` 及审核单快照，审核通过后按快照覆盖正式字段，仅当 `draft_version` 等于 `series_draft_version` 时清空草稿列；封面外显字段保证素材删除前可检查引用。协作者支持 `INVITED`/`ACCEPTED`/`DECLINED`/`LEFT`/`REMOVED`，允许创建者移出协作者或重新邀请 |
| `blog_chapter`、`blog_series_item` | `blog_revision.series_id` 为送审快照，当前收录以 `blog_series_item` 为准。一文至多归属一栏，章节须属于同专栏。文章下架或移入回收站时，专栏公开展示和篇数统计按 `blog_article.live_rev IS NOT NULL` 实时过滤；作者主动移出专栏时同步提示清理未冻结工作稿的 `series_id` |
| `blog_folder`、`blog_asset` | 文件夹通过 `owner_id` 区分个人库与团队共享库（为空），业务校验父子目录 `owner_id` 一致且无环，同目录下防重名。`blog_asset.space_type` 明确区分额度口径：个人库文件计入 `blog_profile.used_bytes`，团队共享库文件计入站点团队总额度（不占用个人额度）。替换与裁剪生成新文件记录，删除前全面检查 `blog_revision_asset`、`blog_series`（正式及草稿封面）、待审 `blog_review.series_cover_id`、`blog_profile`（头像及背景）及派生子文件 `original_id`，确认无引用后进入待删除，确认对象清除后同事务删行并退还计费额度 |

## 互动与运营

![成员收藏、点赞、关注、通知、推荐与统计](er/engagement.svg)

| 表 | 关键业务规则 |
| --- | --- |
| `blog_follow`、`blog_bookmark`、`blog_article_like` | 按成员与目标去重，禁止自关注（`member_id <> author_id`）。仅登录成员可点赞，点赞/取消点赞同事务维护 `blog_article.like_count`。收藏指向文章或专栏；当已收藏或点赞的文章后续下架/锁定时，个人列表脱敏展示“内容已下架”并允许用户随时取消收藏或点赞 |
| `blog_notice` | `(recipient_id, event_key)` 幂等去重。先落库，再通过 Redis Pub/Sub 广播至各实例推送 SSE，按 `(recipient_id, recipient_seq)` 增量补读 |
| `blog_placement` | 每个条目仅指向文章、专栏或作者之一，通过唯一键防止同一推荐位重复加入同一对象。查询时过滤未公开、已锁定或不可见对象 |
| `blog_daily_metric` | 按日、对象、指标、来源及账号/匿名口径汇总。统一按**正向事件**增量统计（阅读、新增点赞、新增收藏、公开评论、新增关注），避免取消互动时无法反查原始来源；热点阅读先经 Redis 防刷窗口去重与计数聚合，再定时批量落库并同步更新 `blog_article.view_count` |

## 并发与恢复约束

| 写入 | 加锁后必须复核 | 成功结果 |
| --- | --- | --- |
| 保存、投稿、恢复历史 | 本人、作者资格、`work_rev` 与 `work_version`、未回收 | 首次编辑冻结版先复制为新稿，冻结版永不原位改写。更新工作稿或冻结时递增 `work_version` |
| 审批、下架、锁定、即时配置 | 文章 `row_version`、公开指针和当前业务状态。审批另核对审核单版本与冻结目标 | 只递增文章治理版本和实际变更的审核单版本，审批不依赖作者最新工作稿 |
| 计数与评论 | 文章可见性、关系或评论前态 | 原子增减计数，两个文章版本号均不变。评论单提交人必须与评论 `member_id` 一致，只有访客为空 |
| 专栏送审 | 创建者权限、专栏版本与草稿版本 | 冻结送审内容、作者准入版本与封面引用。后续保存只递增草稿版本，审批只读取快照，结单后历史封面仅留标识，无可读性承诺 |

文章下架或锁定时，仍待审的评论和评论单同时置 `CANCELLED`，不改变计数。审批先提交时，正常保留已通过的评论，文章不可读期间不对外展示。关评论只阻止新增与回复，已有待审单可继续处理。恢复显示不重建置顶或精选标记。

`blog_command` 由成员、操作、请求键唯一定位。`blog_metric_batch` 以冻结批次号为主键。两表由 operation 维护，分别在业务写入、统计入账的同一事务中写入。先经系统门面复核权限，再按成员 ID 升序锁定所需业务资料，再占用命令键，然后执行既定锁序。统计先占批次号，再按文章 ID 升序更新，最后写日指标。团队额度使用固定的 `blog_setting` 行串行化，在素材行之前锁定。通知收件人纳入业务资料锁集合，写前确认收件人集合未变化，否则回滚重试。详见[后端恢复协议](backend/README.md#写入与故障恢复)。

[并发与恢复数据关系](er/recovery.svg)补充展示工作稿、审核、素材、命令及统计批次。
