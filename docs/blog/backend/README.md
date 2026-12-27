# Blog 后端与数据架构

[设计导航](../README.md) · [业务后端统一模块结构](../../../BACKEND_STRUCTURE.md) · [统一技术栈](../../../TECH_STACK.md) · [接口说明](../contracts/README.md) · [数据库与 ER 图](../DATABASE.md) · [建表草案](schema.sql)

## 接入位置与表归属

Blog 是所属系统 `server/` 内的业务模块，内部按下列 9 个业务领域隔离，合计 29 张表。共用[脚手架后端](../../scaffold/backend/README.md)提供的认证、授权、网关、主服务与持久化能力。业务内部仍遵守独占表、禁止跨模块 JOIN 与物理外键、经门面传递 ID 和 DTO 的约束。

| 业务领域（`modules/blog/` 下） | 核心职责 | 独占数据表 |
| --- | --- | --- |
| `profile` | 业务公开资料、创作偏好、个人额度、通知序号和离线准入核验结果 | `blog_profile` |
| `taxonomy` | 一级分类、标签申请、拼音定位、停用与删除零引用核查 | `blog_category`、`blog_tag` |
| `asset` | 个人/团队文件夹与不可变素材版本、容量额度核算、私有存储上下文鉴权与删除引用核查 | `blog_folder`、`blog_asset` |
| `article` | 文章生命周期、工作稿/冻结快照/公开版三态指针、文章级即时开关、全文检索清洗、回收归档、模板 | `blog_article`、`blog_revision`、`blog_revision_tag`、`blog_revision_asset`、`blog_template` |
| `series` | 协作专栏草稿与公开信息、协作者邀请与移出、章节分组与当前收录 | `blog_series`、`blog_collaborator`、`blog_chapter`、`blog_series_item` |
| `comment` | 员工/访客两层评论、隐藏与恢复、敏感词库与访客防滥用名单 | `blog_comment`、`blog_sensitive_word`、`blog_abuse_rule` |
| `review` | 统一审核任务分配、公共池、回避校验、超时提醒防重、审核轨迹与段落批注 | `blog_review`、`blog_review_event`、`blog_annotation` |
| `engagement` | 点赞、收藏、关注、访客合并、站内通知落库与 SSE 跨实例广播 | `blog_article_like`、`blog_bookmark`、`blog_follow`、`blog_notice` |
| `operation` | 首页精选与推荐位、按日指标汇总与热点落库、站点设置、命令幂等与统计批次 | `blog_placement`、`blog_daily_metric`、`blog_setting`、`blog_command`、`blog_metric_batch` |

> `article`、`review`、`profile` 包含复杂状态机或范围判定规则，启用 `domain/` 子包；其余模块优先保持 `api/` → `service/` → `persistence/` 简洁三层，避免空转发层。

## 数据归属与无外键事务规范

**数据库严禁建立物理外键（`FOREIGN KEY`）。** 所有引用完整性、归属关系、启用状态、防环与禁删检查由后端应用服务在同一数据库事务中强制执行：

| 数据域 | 业务约束与事务职责 |
| --- | --- |
| 身份与授权 | 从系统门面取成员标识与有效操作范围，在本模块核对作者、分类、专栏和回避条件。成员资料按需创建，禁止读取系统私有表 |
| 文章、专栏与审核 | 严格分离工作稿、冻结投稿快照与公开版。审批通过与上线、下架与取消本文待审单及同文待审评论单、修订改分类与评论审核人复核均在同一事务内原子完成 |
| 分类与标签 | 停用仅阻止新稿、新投稿与新角色规则选用；删除前按反向索引全量扫描工作稿、公开版、历史版本、回收站、内部归档、角色规则和审核记录，存在引用返回 409 |
| 素材与容量 | 个人库计入 `blog_profile.used_bytes`，团队共享库计入站点团队总额度。删除前检查版本素材、专栏正式/草稿/待审封面、成员头像/背景及派生图 `original_id`，零引用方删除并同事务退还额度 |
| 互动与防滥用 | 账号点赞、收藏、关注按成员与目标去重且禁自关。敏感词库与访客限制名单落库并缓存至 Redis，评论写入前执行校验 |

多表写入与删除核查按固定锁序执行（系统授权门面 → `blog_profile` → `blog_category`/`blog_tag` → `blog_series` → `blog_article` → `blog_review` → `blog_comment` → `blog_folder`/`blog_asset`，同类按主键升序），避免并发死锁。写入前复核权限、归属、状态与对应的 `row_version`、`work_version` 或 `draft_version`；重复操作不得重复发布，冲突时不覆盖较新内容。

## 私有对象存储与素材鉴权协议

私有对象存储桶**禁止开启匿名公共读**，严禁将底层 `object_key` 或长期有效直链写入 Markdown 正文或公开响应。

1. **正文逻辑引用格式**　Markdown 正文与附件清单统一使用站内受控资源引用（如 `asset://<assetId>`，渲染时改写为受控读取路径 `/api/<system>/v1/blog/assets/{assetId}` 并按场景附加来源上下文，如 `?context=ARTICLE&sourceId=<id>` 或 `?context=REVIEW&sourceId=<id>`）。
2. **上下文访问鉴权（防 IDOR）**　请求 `/api/<system>/v1/blog/assets/{assetId}` 时服务端按上下文校验读取权限，禁止访客或无权成员凭 `assetId` 遍历私有文件：
   - **公开阅读上下文**　允许匿名访问，仅当该素材被当前已公开文章（`live_rev`）、已公开未锁定专栏的正式封面，或公开作者主页的头像/背景实际引用时放行；文章下架/锁定后若无其他公开引用，立即返回 404。
   - **创作预览上下文**　校验有效登录态及所属本人工作稿、个人素材库或已授权团队共享库权限。
   - **审核快照上下文**　校验审核人有效权限及当前审核单快照（文章冻结版或专栏待审封面）的关联关系。
3. **传输与缓存控制**　图片、附件、视频均由服务端流式代理，禁止预签名直链。每次读取（含 HEAD、条件及 Range 请求）先复核素材为 `READY`、来源关联与当前可见性，再处理范围。匿名不可见统一 404，不返回 304、文件元数据或重定向。成功和错误均设置 `Cache-Control: private, no-store`，网关不得覆盖。下架提交后发起的新请求立即生效，已传输字节和已开始的响应无法追回。

## Redis 键规范与失效策略

所有 Redis 键名遵循 [统一技术栈](../../../TECH_STACK.md) 规范，统一使用 `<env>:<system>:blog:<purpose>:<key>` 格式：

| 键模式 | 用途 | 过期时间（TTL） | 失效与故障降级策略 |
| --- | --- | --- | --- |
| `<env>:<system>:blog:pub:article:<slug>:<rowVersion>` | 公开文章渲染详情缓存 | 5–10 分钟（加随机抖动） | 修订上线、下架、锁定、评论开关变更时事务提交后立即删除旧缓存，下架时优先清理防止回现；Redis 不可用时直查 MySQL |
| `<env>:<system>:blog:pub:feed:<scope>` | 首页精选、分类文章流、热门榜 | 1–5 分钟 | 运营位调整、上线或下架主动失效相关前缀；不可用时降级查库并限流 |
| `<env>:<system>:blog:abuse:words` | 启用中的敏感词自动机快照 | 10 分钟 + 变更广播刷新 | 敏感词增删改后发布刷新事件；不可用时回退查 `blog_sensitive_word` 并本地短时缓存 |
| `<env>:<system>:blog:abuse:rate:<action>:<key>` | 评论、搜索、投稿等频率限制 | 按窗口（1 分钟 / 1 小时） | 滑动/固定窗口计数；不可用时对高风险访客写入（评论）采取保守限流或强制验证码 |
| `<env>:<system>:blog:abuse:captcha:<id>` | 访客图形验证码一次性校验 | 3 分钟（验证即删） | 不可用时拒绝需要验证码的访客提交并返回 503 |
| `<env>:<system>:blog:metric:uv:<date>:<articleId>` | 热点文章阅读防刷去重（Set） | 25 小时 | 同访客指纹/成员在防刷窗口内重复刷新不重复计阅读量；不可用时跳过匿名计数上报，不影响阅读 |
| `<env>:<system>:blog:metric:buf:<date>` | 当日按指标聚合计数缓冲 Hash | 48 小时 | 定时任务（如每 1–5 分钟）批量合并写入 `blog_daily_metric` 并累加 `blog_article.view_count`，避免高并发阅读打爆 MySQL 行锁 |
| `<env>:<system>:blog:sse:ticket:<ticket>` | SSE 建连一次性短时票据（可选） | 30 秒（消费即删） | 仅在采用原生 `EventSource` 时使用；若前端统一采用 `fetch` 流式读取则无需该键 |
| `<env>:<system>:blog:sse:channel` | Redis Pub/Sub 跨实例通知频道 | 实时广播，不持久化 | `blog_notice` 先落库再发广播；订阅断开或重连后客户端按 `Last-Event-ID` 查库补齐，不丢消息 |

## SSE 实时通知与跨实例广播

1. **合规鉴权（严禁 URL 传递 JWT）**　浏览器原生 `EventSource` 不支持自定义 `Authorization` 请求头，且[认证中心契约](../../auth-center/contracts.md)严禁在 URL 查询参数中传递访问令牌。Blog 采用以下两种合规模式之一（推荐方案一）：
   - **方案一（推荐）**：前端使用 `fetch` + `ReadableStream` 建立 SSE 长连接，在请求头正常携带 `Authorization: Bearer <access_token>`，并由前端统一处理令牌续期重连。
   - **方案二（备选）**：先用 `POST /api/<system>/v1/blog/notices/sse-ticket`（带 Bearer 头鉴权）换取 30 秒一次性、绑定当前成员 ID 的随机短票据，再以该短票据建连并立即失效销毁。
2. **多实例广播与断线补读**　同一事务先锁收件人业务资料，按 `event_key` 查重，新消息递增 `blog_profile.notice_seq` 并写入 `blog_notice.recipient_seq`。提交后 Redis 仅广播收件人及序号。SSE 事件 ID 为该收件人的连续序号字符串。连接先订阅，再从上次连续确认序号升序补读。客户端按账号隔离游标，去重后只推进连续前缀。乱序、重连和每 60 秒对账时均以数据库为准。游标越界或缺失时重取收件箱快照与同一读视图中的水位。
3. **连接失效**　票据绑定原令牌截止时间。令牌到期、退出、切号或收到撤权事件时断开，重新验签后再补读。消息只提示事件，敏感详情另行鉴权。

## 热点阅读与统计汇总

- **阅读计数**　公开文章阅读请求先在 Redis 防刷窗口去重，命中有效阅读后写入 Redis 缓冲计数，由后台定时任务按批次刷入 `blog_daily_metric` 并更新 `blog_article.view_count`，消除单篇热点文章的数据库热行锁。
- **点赞与评论计数**　账号点赞/取消点赞同事务更新 `blog_article_like` 与 `blog_article.like_count`；评论变为 `VISIBLE`、隐藏或恢复隐藏时同事务更新 `blog_comment` 与 `blog_article.comment_count`。
- **正向事件口径**　`blog_daily_metric` 统一记录按日的正向新增事件（`VIEW`、`LIKE_ADD`、`BOOKMARK_ADD`、`COMMENT_PUB`、`FOLLOW_ADD`），避免取消互动时无法反查历史来源渠道（`source_group`）；当前存量总数以主表/关系表读模型为准。

## 模块配置

所属系统网关透传 `/api/<system>/v1/blog/**`。素材及 SSE 流关闭代理缓冲，保留本模块缓存控制头。Redis 键使用环境与所属系统双重隔离。仅在启用模块时配置素材私有桶、容量、审核时限、计数任务和离线核验依赖。通用系统的服务注册、客户端、数据库和首位管理员由[系统级配置](../../scaffold/backend/README.md)统一管理。

## 写入与故障恢复

### 命令与读缓存

- 敏感操作先按[HTTP 约定](../contracts/README.md#http-约定)鉴权，再在本地事务中占用 `blog_command` 唯一键。并发同键等待前一事务结束，超时返回 409 并提示查询状态。业务失败连同占键回滚，成功时填入结果标识后提交。结果保留 24 小时，到期清理，过期不得假设可重放。前端一次用户意图只生成一个键。
- 读文章先从 MySQL 取当前公开指针及治理版本，已下架直接 404。只复用同版本的公开正文，实时拼装作者、计数、互动状态和分类标签，旧请求只能回填旧版本键。列表缓存仅保存候选 ID，批量复核可见性并补足分页。搜索、推荐、RSS、站点地图及附件同样复核，数据库故障返回 503，不能用旧缓存绕过。公开内容响应要求重新验证，个人态不入共享缓存。

### 素材上传、回收与额度

1. 使用唯一且永不复用的对象键。按空间锁定额度，先以声明大小预占并写 `UPLOADING`，记录过期时间。个人库按文件夹所有者记账，团队库按站点额度记账。原文件与用户编辑结果全额计费，系统自动生成的缩略图和优化变体计零。派生必须同空间，禁止环。
2. 上传确认验证实际长度、格式、内容摘要与归属，成功才置 `READY`。未完成、大小不符或超时进入清理。对象写入不得在清理后复活，使用限时上传会话，先终止未完成上传再确认对象消失。只有可用素材允许新增引用。
3. 删除时由各模块门面检查文章各版本、专栏正式/草稿/待审封面、头像背景和派生关系。所有新增引用必须在锁定素材后复核，删除检查使用当前读。发现引用返回 409，受限引用仅给总数。无引用则置 `DELETE_PENDING` 并提交，立即拒绝读取和新引用，后台再删对象。对象确认不存在后，锁定额度与待删行，在同一事务删行并扣减 `charged_bytes`。行已删除时不再退还额度。
4. 超时按 `retry_at` 退避重试，超过配置次数转 `FAILED` 并告警，允许受审计地重试。每天按存量计费字节对账，扫描无记录的对象先隔离复核，不直接删除。历史、回收站及归档仅按实际文件计费，永久引用不自动释放。审计首期长期保留，定期核对容量并告警，不自动清理审核轨迹。

### 阅读批次

按 Asia/Shanghai 自然日统计，时间戳仍存 UTC。以访客或成员的当日去标识键在每篇文章的 Set 内去重，新增与缓冲累加原子执行。定时原子切换活动缓冲到独立的 `metric:pending:<batchId>`，同时登记待处理批次。冻结区在确认前不得过期，后续流量进入新缓冲。按固定顺序计算批次摘要，同一事务写 `blog_metric_batch`、文章阅读量和日指标。提交后才清理冻结区。重试命中同批次同摘要只确认，不再计数，摘要冲突隔离告警。定期扫描未确认批次。Redis 整体数据丢失仍可能损失未入账的估算值，统计界面标注缺失时段。
