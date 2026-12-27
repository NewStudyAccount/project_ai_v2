-- Blog 业务模块增量设计，MySQL 8.4 / UTC。先具备通用系统 RBAC，禁止物理外键。
-- 本文件不创建系统成员、角色、权限、菜单或审计表。所有 ID 对外传输为字符串。
-- 成员标识经系统门面校验。业务模块仅持有逻辑引用。
CREATE TABLE blog_profile (
    member_id BIGINT UNSIGNED PRIMARY KEY COMMENT '与 sys_member.id 一对一，按需建立',
    display_name VARCHAR(128) NULL COMMENT '公开署名，可从系统成员展示名初始化',
    homepage_slug VARCHAR(128) NULL UNIQUE COMMENT '自定义主页地址，须经小写规范化与保留字校验',
    avatar_asset_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_asset.id，用于删除前引用核查',
    banner_asset_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_asset.id，用于删除前引用核查',
    profile JSON NULL COMMENT '简介、主页正文、技术标签、外链与团队页展示意愿',
    preferences JSON NULL COMMENT '编辑模式、通知与创作工作台偏好',
    quota_bytes BIGINT UNSIGNED NULL COMMENT '个人素材空间上限，空值使用站点默认额度',
    used_bytes BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '个人素材空间已用字节，不含团队共享库',
    access_active BOOLEAN NOT NULL DEFAULT FALSE COMMENT '所属系统的离线准入核验结果，用于过滤自动分配',
    access_version INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '最近一次从中心同步的准入版本',
    access_check_seq BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '发起核验时递增，旧请求结果不得覆盖新结果',
    notice_seq BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '本成员最后一次分配的通知序号',
    access_checked_at DATETIME(6) NULL COMMENT '最近一次核验中心准入的时间',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_member_access (access_active, member_id),
    KEY ix_member_avatar (avatar_asset_id),
    KEY ix_member_banner (banner_asset_id),
    KEY ix_member_display_name (display_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='业务主页、素材额度和通知水位';

CREATE TABLE blog_category (
    id BIGINT UNSIGNED PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE,
    enabled TINYINT NOT NULL DEFAULT 1 CHECK (enabled IN (0,1)),
    sort_no INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_category_sort (enabled, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一级分类';

CREATE TABLE blog_template (
    id BIGINT UNSIGNED PRIMARY KEY,
    owner_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，空值表示系统模板',
    title VARCHAR(200) NOT NULL,
    body MEDIUMTEXT NOT NULL,
    sort_no INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_template_owner (owner_id, sort_no, updated_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='写作模板';

CREATE TABLE blog_setting (
    config_key VARCHAR(100) PRIMARY KEY,
    config_value JSON NOT NULL,
    updated_by BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站点设置与引导标记';

-- ============================================================================
-- 02 素材库、标签、协作专栏、文章与版本
-- ============================================================================

CREATE TABLE blog_folder (
    id BIGINT UNSIGNED PRIMARY KEY,
    owner_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，空值表示团队共享库',
    parent_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_folder.id，业务校验与父目录 owner_id 一致且无环',
    name VARCHAR(128) NOT NULL,
    owner_key BIGINT UNSIGNED GENERATED ALWAYS AS (COALESCE(owner_id, 0)) STORED,
    parent_key BIGINT UNSIGNED GENERATED ALWAYS AS (COALESCE(parent_id, 0)) STORED,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_folder_name (owner_key, parent_key, name),
    KEY ix_folder_parent (parent_id, id),
    CHECK (parent_id IS NULL OR parent_id <> id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='素材文件夹';

CREATE TABLE blog_asset (
    id BIGINT UNSIGNED PRIMARY KEY,
    folder_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_folder.id',
    space_type ENUM('PERSONAL','TEAM') NOT NULL COMMENT '与所属文件夹一致：个人库计入成员额度，团队库计入团队总额度',
    uploader_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    original_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_asset.id，裁剪或替换派生的原文件',
    object_key VARBINARY(1024) NOT NULL UNIQUE COMMENT '私有对象存储键，不直接对外暴露',
    filename VARCHAR(255) NOT NULL,
    media_type VARCHAR(120) NOT NULL,
    byte_size BIGINT UNSIGNED NOT NULL COMMENT '上传时声明，确认时校验实际大小',
    asset_kind ENUM('ORIGINAL','EDIT','THUMBNAIL','OPTIMIZED') NOT NULL,
    charged_bytes BIGINT UNSIGNED NOT NULL COMMENT '上传预占与最终计费字节，自动变体为零',
    content_hash BINARY(32) NULL COMMENT '确认时由服务端核对 SHA-256 摘要',
    storage_status ENUM('UPLOADING','READY','DELETE_PENDING','FAILED') NOT NULL DEFAULT 'UPLOADING',
    retry_at DATETIME(6) NULL COMMENT '上传过期时间或下次清理时间',
    retry_count INT UNSIGNED NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    KEY ix_asset_list (folder_id, created_at, id),
    KEY ix_asset_uploader (uploader_id, space_type, created_at),
    KEY ix_asset_original (original_id),
    KEY ix_asset_recovery (storage_status, retry_at, id),
    CHECK (byte_size > 0),
    CHECK ((asset_kind = 'ORIGINAL') = (original_id IS NULL)),
    CHECK (charged_bytes = IF(asset_kind IN ('THUMBNAIL','OPTIMIZED'), 0, byte_size)),
    CHECK (storage_status <> 'READY' OR content_hash IS NOT NULL),
    CHECK (original_id IS NULL OR original_id <> id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='不可变文件版本';

CREATE TABLE blog_tag (
    id BIGINT UNSIGNED PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    pinyin VARCHAR(160) NULL COMMENT '规范化拼音与首字母，用于标签拼音定位与联想',
    state ENUM('PENDING','ENABLED','DISABLED','REJECTED') NOT NULL,
    active_name VARCHAR(80) GENERATED ALWAYS AS (IF(state='REJECTED', NULL, name)) STORED,
    applicant_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，后台直接创建可为空',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_tag_active_name (active_name),
    KEY ix_tag_state_pinyin (state, pinyin, id),
    KEY ix_tag_applicant (applicant_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='标签与申请';

CREATE TABLE blog_series (
    id BIGINT UNSIGNED PRIMARY KEY,
    creator_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    slug VARCHAR(160) NOT NULL UNIQUE COMMENT '专栏固定地址标识',
    title VARCHAR(200) NOT NULL COMMENT '当前已通过公开或首次创建标题',
    summary TEXT NULL,
    cover_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_asset.id（已生效封面）',
    draft_title VARCHAR(200) NULL COMMENT '公开后修改待送审/退回重改的草稿标题',
    draft_summary TEXT NULL COMMENT '公开后修改待送审/退回重改的草稿简介',
    draft_cover_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_asset.id（草稿/送审封面，便于删除引用检查）',
    draft_version INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '每次保存专栏草稿递增，结单不重置',
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    visible BOOLEAN NOT NULL DEFAULT FALSE COMMENT '基本信息审核通过且未下架/锁定时为 TRUE',
    locked_at DATETIME(6) NULL COMMENT '管理员锁定时间，锁定期间不可公开或新提交信息审核',
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_series_creator (creator_id, updated_at, id),
    KEY ix_series_visible (visible, updated_at, id),
    KEY ix_series_cover (cover_id),
    KEY ix_series_draft_cover (draft_cover_id),
    KEY ix_series_title (title),
    CHECK (locked_at IS NULL OR visible = FALSE)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='协作专栏';

CREATE TABLE blog_collaborator (
    series_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_series.id',
    member_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    state ENUM('INVITED','ACCEPTED','DECLINED','LEFT','REMOVED') NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (series_id, member_id),
    KEY ix_collaborator_member (member_id, state, series_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专栏邀请与协作成员';

CREATE TABLE blog_chapter (
    id BIGINT UNSIGNED PRIMARY KEY,
    series_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_series.id',
    title VARCHAR(200) NOT NULL,
    sort_no INT NOT NULL,
    KEY ix_chapter_series (series_id, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专栏章节';

CREATE TABLE blog_article (
    id BIGINT UNSIGNED PRIMARY KEY,
    author_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    slug VARCHAR(160) NOT NULL UNIQUE COMMENT '创建时自动生成固定链接标识，全生命周期不变',
    work_rev INT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_revision(article_id, rev_no)，当前工作稿版本号',
    live_rev INT UNSIGNED NULL COMMENT '逻辑引用 blog_revision(article_id, rev_no)，当前公开版本号，必须指向已冻结版',
    live_category_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_category.id，与公开版分类同步维护，加速公开分类列表与评论审核范围校验',
    search_text MEDIUMTEXT NULL COMMENT '仅由当前公开版的纯文本标题、摘要、标签和去语法正文生成',
    work_version INT UNSIGNED NOT NULL DEFAULT 1 COMMENT '工作稿并发控制，与治理和互动计数隔离',
    comments_open BOOLEAN NOT NULL DEFAULT TRUE COMMENT '文章级评论开关，作者可即时调整无需重审正文',
    pinned_on_profile BOOLEAN NOT NULL DEFAULT FALSE COMMENT '是否在作者主页置顶，作者可即时调整无需重审正文',
    profile_pin_sort INT NOT NULL DEFAULT 0 COMMENT '作者主页置顶排序',
    view_count BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '累计阅读量读模型（异步聚合回写）',
    like_count INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '当前有效账号点赞数',
    comment_count INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '当前公开可见评论数（不含待审、拒绝、隐藏）',
    first_published_at DATETIME(6) NULL COMMENT '首次上线时间，仅首次发布写入且不可重置',
    published_at DATETIME(6) NULL COMMENT '最近一次上线或修订上线时间',
    locked_at DATETIME(6) NULL,
    trashed_at DATETIME(6) NULL,
    archived_at DATETIME(6) NULL,
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    FULLTEXT KEY ft_article (search_text) WITH PARSER ngram,
    KEY ix_author_list (author_id, trashed_at, updated_at, id),
    KEY ix_author_profile (author_id, pinned_on_profile, profile_pin_sort, first_published_at, id),
    KEY ix_first_published (first_published_at, id),
    KEY ix_live_category (live_category_id, first_published_at, id),
    KEY ix_hot_feed (live_category_id, view_count, like_count, id),
    KEY ix_expiry (archived_at, trashed_at, id),
    CHECK (live_rev IS NULL OR (first_published_at IS NOT NULL AND published_at IS NOT NULL)),
    CHECK ((live_rev IS NULL) = (search_text IS NULL)),
    CHECK ((live_rev IS NULL) = (live_category_id IS NULL)),
    CHECK (locked_at IS NULL OR (live_rev IS NULL AND trashed_at IS NULL)),
    CHECK (trashed_at IS NULL OR live_rev IS NULL),
    CHECK (archived_at IS NULL OR (trashed_at IS NOT NULL AND archived_at >= trashed_at + INTERVAL 30 DAY))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章主表、版本指针与公开读模型';

CREATE TABLE blog_revision (
    article_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_article.id',
    rev_no INT UNSIGNED NOT NULL,
    save_kind ENUM('DRAFT','MANUAL','AUTO_SNAPSHOT','SUBMISSION','PRE_RESTORE') NOT NULL DEFAULT 'DRAFT',
    frozen BOOLEAN NOT NULL DEFAULT FALSE COMMENT '历史快照、送审版及公开版均冻结，禁止原位修改',
    title VARCHAR(500) NULL,
    body MEDIUMTEXT NULL,
    summary TEXT NULL,
    byline VARCHAR(128) NULL COMMENT '投稿时从作者主页 display_name 冻结写入',
    source_type ENUM('ORIGINAL','REPRINT','TRANSLATION') NULL,
    source_author VARCHAR(200) NULL,
    source_url VARCHAR(2048) NULL,
    rights_note TEXT NULL,
    category_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_category.id',
    series_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_series.id，记录投稿时的目标专栏快照',
    saved_at DATETIME(6) NOT NULL,
    PRIMARY KEY (article_id, rev_no),
    KEY ix_rev_category (category_id, article_id, rev_no),
    KEY ix_rev_series (series_id, article_id, rev_no),
    KEY ix_rev_saved (article_id, saved_at, rev_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章版本与快照';

CREATE TABLE blog_revision_tag (
    article_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_revision.article_id',
    rev_no INT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_revision.rev_no',
    tag_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_tag.id',
    PRIMARY KEY (article_id, rev_no, tag_id),
    KEY ix_rev_tag_lookup (tag_id, article_id, rev_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='版本标签关联';

CREATE TABLE blog_revision_asset (
    article_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_revision.article_id',
    rev_no INT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_revision.rev_no',
    asset_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_asset.id',
    usage_type ENUM('COVER','INLINE','ATTACHMENT') NOT NULL,
    cover_slot TINYINT GENERATED ALWAYS AS (IF(usage_type='COVER', 1, NULL)) STORED,
    PRIMARY KEY (article_id, rev_no, asset_id, usage_type),
    UNIQUE KEY uq_cover (article_id, rev_no, cover_slot),
    KEY ix_rev_asset_lookup (asset_id, article_id, rev_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='版本素材关联';

CREATE TABLE blog_series_item (
    article_id BIGINT UNSIGNED PRIMARY KEY COMMENT '逻辑引用 blog_article.id，一文至多归属一栏',
    series_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_series.id',
    chapter_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_chapter.id，业务校验必须属于 series_id',
    sort_no INT NOT NULL DEFAULT 0,
    KEY ix_sequence (series_id, chapter_id, sort_no, article_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专栏当前收录关系';

-- ============================================================================
-- 03 评论、统一审核与防滥用治理
-- ============================================================================

CREATE TABLE blog_comment (
    id BIGINT UNSIGNED PRIMARY KEY,
    article_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_article.id',
    root_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_comment.id，一级评论为空，二级及更深回复指向顶层根评论',
    reply_to BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_comment.id，实际被回复的同文评论',
    member_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，员工评论非空',
    guest_name VARCHAR(100) NULL,
    guest_email VARCHAR(320) NULL COMMENT '仅后台可见，严禁进入公开响应',
    body TEXT NOT NULL,
    state ENUM('PENDING','VISIBLE','HIDDEN','REJECTED','CANCELLED') NOT NULL,
    hidden_by ENUM('AUTHOR','MODERATOR') NULL COMMENT '后台处置优先于作者处置',
    pinned BOOLEAN NOT NULL DEFAULT FALSE,
    featured BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_thread_root (article_id, root_id, state, created_at, id),
    KEY ix_article_state (article_id, state, created_at, id),
    KEY ix_comment_member (member_id, created_at, id),
    CHECK ((state = 'HIDDEN') = (hidden_by IS NOT NULL)),
    CHECK ((member_id IS NULL AND guest_name IS NOT NULL) OR
           (member_id IS NOT NULL AND guest_name IS NULL AND guest_email IS NULL)),
    CHECK ((reply_to IS NULL) = (root_id IS NULL)),
    CHECK (reply_to IS NULL OR reply_to <> id),
    CHECK (root_id IS NULL OR root_id <> id),
    CHECK (state = 'VISIBLE' OR (pinned = FALSE AND featured = FALSE))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章评论与回复';

CREATE TABLE blog_review (
    id BIGINT UNSIGNED PRIMARY KEY COMMENT '审核单号',
    kind ENUM('ARTICLE','SERIES','TAG','COMMENT') NOT NULL,
    article_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_article.id',
    rev_no INT UNSIGNED NULL COMMENT '逻辑引用 blog_revision(article_id, rev_no)，须为冻结版',
    series_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_series.id',
    tag_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_tag.id',
    comment_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_comment.id',
    series_draft_version INT UNSIGNED NULL COMMENT '专栏送审时草稿版本',
    series_cover_id BIGINT UNSIGNED NULL COMMENT '专栏送审封面，待审期间保护引用',
    snapshot JSON NULL COMMENT '专栏或标签的送审内容快照',
    submitter_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，仅访客评论为空，员工转审必填',
    access_version INT UNSIGNED NULL COMMENT '文章或专栏投稿时的作者中心准入版本',
    submission_note TEXT NULL,
    assignee_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，待审且为空时位于公共池',
    due_at DATETIME(6) NOT NULL,
    unstaffed_at DATETIME(6) NULL COMMENT '本单首次无人可审告警时间',
    reminded_at DATETIME(6) NULL COMMENT '最近一次超时提醒时间，用于防止定时任务重复写入提醒轨迹',
    state ENUM('PENDING','APPROVED','RETURNED','WITHDRAWN','CANCELLED','REJECTED') NOT NULL,
    pending_target_id BIGINT UNSIGNED GENERATED ALWAYS AS
        (CASE WHEN state='PENDING' THEN COALESCE(article_id, series_id, tag_id, comment_id) END) STORED,
    decision_note TEXT NULL,
    created_at DATETIME(6) NOT NULL,
    closed_at DATETIME(6) NULL,
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    UNIQUE KEY uq_pending_target (kind, pending_target_id),
    KEY ix_queue (state, assignee_id, due_at, id),
    KEY ix_queue_kind (kind, state, assignee_id, due_at, id),
    KEY ix_overdue (state, due_at, reminded_at, id),
    KEY ix_submitter (submitter_id, state, created_at),
    KEY ix_review_article (article_id, state, created_at),
    KEY ix_review_series (series_id, state, created_at),
    KEY ix_review_tag (tag_id, state, created_at),
    KEY ix_review_comment (comment_id, state, created_at),
    KEY ix_pending_cover (series_cover_id, state, id),
    CHECK ((article_id IS NOT NULL) = (kind='ARTICLE') AND (rev_no IS NOT NULL) = (kind='ARTICLE')
       AND (series_id IS NOT NULL) = (kind='SERIES') AND (tag_id IS NOT NULL) = (kind='TAG')
       AND (comment_id IS NOT NULL) = (kind='COMMENT')),
    CHECK (kind='COMMENT' OR submitter_id IS NOT NULL),
    CHECK ((kind='SERIES') = (series_draft_version IS NOT NULL)),
    CHECK (kind='SERIES' OR series_cover_id IS NULL),
    CHECK ((kind IN ('ARTICLE','SERIES')) = (access_version IS NOT NULL)),
    CHECK ((kind IN ('SERIES','TAG') AND snapshot IS NOT NULL AND JSON_TYPE(snapshot)='OBJECT' AND JSON_LENGTH(snapshot)>0)
        OR (kind IN ('ARTICLE','COMMENT') AND snapshot IS NULL)),
    CHECK ((kind IN ('ARTICLE','SERIES') AND state IN ('PENDING','APPROVED','RETURNED','WITHDRAWN','CANCELLED'))
        OR (kind IN ('TAG','COMMENT') AND state IN ('PENDING','APPROVED','REJECTED','CANCELLED'))),
    CHECK (assignee_id IS NULL OR submitter_id IS NULL OR assignee_id <> submitter_id),
    CHECK ((state='PENDING') = (closed_at IS NULL)),
    CHECK (state NOT IN ('RETURNED','REJECTED') OR CHAR_LENGTH(TRIM(COALESCE(decision_note, ''))) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='投稿单与统一审核任务';

CREATE TABLE blog_review_event (
    id BIGINT UNSIGNED PRIMARY KEY,
    review_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_review.id',
    actor_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，自动分配或系统提醒可为空',
    action_code VARCHAR(40) NOT NULL,
    assignee_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id',
    note TEXT NULL,
    created_at DATETIME(6) NOT NULL,
    KEY ix_history (review_id, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审核处理轨迹';

CREATE TABLE blog_annotation (
    id BIGINT UNSIGNED PRIMARY KEY,
    review_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_review.id',
    reviewer_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    paragraph_no INT UNSIGNED NOT NULL,
    excerpt TEXT NOT NULL,
    note TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    KEY ix_paragraph (review_id, paragraph_no, id),
    KEY ix_annotation_reviewer (reviewer_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章送审快照段落批注';

CREATE TABLE blog_sensitive_word (
    id BIGINT UNSIGNED PRIMARY KEY,
    word VARCHAR(120) NOT NULL UNIQUE,
    category VARCHAR(48) NOT NULL DEFAULT 'GENERAL',
    action_type ENUM('BLOCK','REVIEW','MASK') NOT NULL DEFAULT 'BLOCK',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    updated_at DATETIME(6) NOT NULL,
    KEY ix_word_enabled (enabled, action_type, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='防滥用敏感词库';

CREATE TABLE blog_abuse_rule (
    id BIGINT UNSIGNED PRIMARY KEY,
    target_type ENUM('IP','CIDR','FINGERPRINT','EMAIL_DOMAIN') NOT NULL,
    target_value VARCHAR(160) NOT NULL,
    action_type ENUM('BLOCK_COMMENT','REQUIRE_CAPTCHA') NOT NULL DEFAULT 'BLOCK_COMMENT',
    reason VARCHAR(255) NOT NULL,
    expires_at DATETIME(6) NULL COMMENT '空值表示手动解除前持续生效',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_abuse_target (target_type, target_value),
    KEY ix_abuse_active (enabled, target_type, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='访客限制与防滥用名单';

-- ============================================================================
-- 04 读者关系、站内通知、推荐运营与统计汇总
-- ============================================================================

CREATE TABLE blog_follow (
    member_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id（关注人）',
    author_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id（被关注作者）',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id, author_id),
    KEY ix_follow_author (author_id, created_at, member_id),
    CHECK (member_id <> author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号关注关系';

CREATE TABLE blog_bookmark (
    id BIGINT UNSIGNED PRIMARY KEY,
    member_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    article_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_article.id',
    series_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_series.id',
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_article_bookmark (member_id, article_id),
    UNIQUE KEY uq_series_bookmark (member_id, series_id),
    KEY ix_bookmark_member (member_id, created_at, id),
    KEY ix_bookmark_article (article_id),
    KEY ix_bookmark_series (series_id),
    CHECK ((article_id IS NULL) <> (series_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号收藏关系';

CREATE TABLE blog_article_like (
    member_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    article_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_article.id',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id, article_id),
    KEY ix_like_article (article_id, created_at, member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号文章点赞';

CREATE TABLE blog_daily_metric (
    metric_date DATE NOT NULL,
    target_type ENUM('ARTICLE','AUTHOR','SERIES','SITE') NOT NULL,
    target_id BIGINT UNSIGNED NOT NULL COMMENT '全站为 0',
    metric_code VARCHAR(32) NOT NULL COMMENT '按正向事件汇总：VIEW/LIKE_ADD/BOOKMARK_ADD/COMMENT_PUB/FOLLOW_ADD',
    audience ENUM('ACCOUNT','ANONYMOUS') NOT NULL,
    source_group VARCHAR(48) NOT NULL,
    total BIGINT UNSIGNED NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (metric_date, target_type, target_id, metric_code, audience, source_group),
    KEY ix_trend (target_type, target_id, metric_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按日指标汇总（Redis 聚合后批量落库）';

CREATE TABLE blog_notice (
    id BIGINT UNSIGNED PRIMARY KEY,
    recipient_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    recipient_seq BIGINT UNSIGNED NOT NULL COMMENT '在收件人行锁内分配，SSE 游标',
    event_key VARCHAR(160) NOT NULL,
    kind VARCHAR(48) NOT NULL,
    content JSON NOT NULL,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6) NULL,
    UNIQUE KEY uq_recipient_seq (recipient_id, recipient_seq),
    UNIQUE KEY uq_delivery (recipient_id, event_key),
    KEY ix_inbox (recipient_id, read_at, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内通知';

CREATE TABLE blog_placement (
    id BIGINT UNSIGNED PRIMARY KEY,
    slot_code VARCHAR(64) NOT NULL,
    article_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_article.id',
    series_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 blog_series.id',
    author_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id',
    sort_no INT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_slot_article (slot_code, article_id),
    UNIQUE KEY uq_slot_series (slot_code, series_id),
    UNIQUE KEY uq_slot_author (slot_code, author_id),
    KEY ix_slot (slot_code, sort_no, id),
    CHECK ((article_id IS NOT NULL) + (series_id IS NOT NULL) + (author_id IS NOT NULL) = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='首页精选与推荐位';

-- 05 写请求去重与统计提交凭据。由 operation 模块独占。
CREATE TABLE blog_command (
    member_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    operation_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    command_key VARBINARY(128) NOT NULL COMMENT 'Idempotency-Key，区分大小写',
    request_hash BINARY(32) NOT NULL COMMENT '规范化业务参数摘要',
    result_ref JSON NULL COMMENT '仅保存资源标识与结果版本，不保存正文或凭据',
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id, operation_code, command_key),
    KEY ix_command_expiry (expires_at),
    CHECK (expires_at > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已提交写命令，随业务事务回滚';

CREATE TABLE blog_metric_batch (
    batch_id BIGINT UNSIGNED PRIMARY KEY COMMENT '冻结缓冲区时分配，不随重试改变',
    metric_date DATE NOT NULL,
    payload_hash BINARY(32) NOT NULL COMMENT '冻结批次内容摘要',
    committed_at DATETIME(6) NOT NULL,
    KEY ix_batch_date (metric_date, batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已入账统计批次，与指标和阅读计数同事务提交';
