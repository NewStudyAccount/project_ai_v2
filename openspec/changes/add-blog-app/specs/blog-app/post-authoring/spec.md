## Purpose

定义 `blog-app` 的 Markdown 博客文章全生命周期管理、多维筛选、安全阅读预览及 OSS 图文附件事务协同能力，确保作者可顺畅完成文章撰稿、状态流转、置顶推荐与图文管理，同时保证并发安全、权限隔离与附件引用一致性。

## ADDED Requirements

### Requirement: 文章多维筛选、子树分类查询与置顶排序
The system SHALL 提供文章分页列表查询（校验 `blog.post.read`），支持关键词（标题/摘要）、状态（`ALL` / `DRAFT` / `PUBLISHED` / `OFFLINE`）、分类、标签与仅看置顶组合筛选，默认按 `pinned DESC, updated_at DESC, id DESC` 排序；当按父级分类筛选时，系统 MUST 自动包含该分类及其全部子孙分类下的文章，并返回各状态计数。

#### Scenario: 按父分类筛选命中子孙分类文章
- **WHEN** 成员在文章列表选择一级分类「技术专栏」进行筛选
- **THEN** 系统展开该分类下全部子孙分类 ID 并返回归属于该子树的所有文章，置顶文章排在非置顶文章之前

### Requirement: 文章新建、编辑、摘要生成与并发保护
The system SHALL 支持具备 `blog.post.write` 权限的成员新建与编辑 Markdown 文章，强制校验非空标题（≤ 120 字）、有效所属分类与最多 5 个已存在标签；新建或改选分类时目标分类 MUST 为启用状态，编辑未改分类时 SHALL 允许保留已停用的原分类；摘要留空时服务端 MUST 自动去除 Markdown 语法截取正文前 120 字；更新文章 MUST 校验乐观锁 `version`。

#### Scenario: 保存草稿并自动生成摘要
- **WHEN** 成员填写标题、启用分类与 Markdown 正文但未填写摘要并点击保存草稿
- **THEN** 系统创建状态为 `DRAFT`、版本为 `1` 的文章，自动生成摘要并同步关联标签与操作审计

#### Scenario: 双窗口并发编辑触发乐观锁冲突
- **WHEN** 两个会话同时打开同一篇文章，前一个会话保存成功使版本递增后，后一个会话携带旧 `version` 提交更新
- **THEN** 系统返回 `409` 版本冲突错误，拒绝覆盖已保存内容

### Requirement: 文章发布、下架、置顶与删除生命周期
The system SHALL 支持文章在 `DRAFT`、`PUBLISHED`、`OFFLINE` 之间流转，发布与下架操作 MUST 校验 `blog.post.publish` 权限并核对 `version`（首次发布记录 UTC `published_at`）；置顶切换与文章删除 MUST 校验 `blog.post.write` 权限与 `version`，删除文章时 MUST 同事务清除标签关联与全部 OSS 附件引用并记录审计。

#### Scenario: 草稿发布与已发布文章下架
- **WHEN** 具备 `blog.post.publish` 权限的成员发布草稿文章，随后将其下架
- **THEN** 发布后状态变为 `PUBLISHED` 且记录非空 `published_at`，下架后状态变为 `OFFLINE`，每次流转递增 `version` 并写入 `sys_audit`

#### Scenario: 无发布权限成员尝试直接发布被拒绝
- **WHEN** 仅具备 `blog.post.write` 但无 `blog.post.publish` 权限的成员调用发布或下架接口（或在保存时要求直接发布）
- **THEN** 服务端返回 `403` 拒绝操作，文章状态保持不变

### Requirement: Markdown 编写、阅读预览与目录大纲
The system SHALL 在管理端提供整页 Markdown 编辑器与整页文章阅读预览页，支持分栏实时预览、仅编辑/仅预览切换、代码块高亮、自动提取 `H1–H3` 目录大纲（TOC）点击定位及未保存离开提醒；阅读渲染 MUST 防止脚本注入（XSS），且在桌面与移动端（`1440` / `1024` / `768` / `390` / `320px`）保持可用布局。

#### Scenario: 编辑与阅读页联动展示目录与元信息
- **WHEN** 成员在编辑器输入多级标题并保存，随后打开文章阅读预览页
- **THEN** 阅读页展示封面图、完整分类层级路径、标签集合、作者展示名、版本号、安全渲染后的正文、吸顶目录大纲及该文章关联的 OSS 附件清单

### Requirement: 封面图与 Markdown 文内图片的 OSS 事务协同
The system SHALL 复用 `blog-app-module-oss-api` 的 `OssFiles` 本地门面管理文章封面图（`field_code = 'cover'`）与正文插图（`field_code = 'content'`）；编辑器上传图片先进入 OSS 临时暂存态（`TEMPORARY`），文章保存或更新时 MUST 在同一数据库事务内绑定新引用并解除已移除的旧引用，文章删除时 MUST 同步解除全部引用。

#### Scenario: 保存文章绑定 OSS 图片引用并转正
- **WHEN** 成员在文章编辑页上传封面图及文内插图（处于 `TEMPORARY`）并保存文章
- **THEN** 服务端在同一事务内写入文章并调用 `OssFiles` 绑定 `cover` 与 `content` 引用，对应 OSS 文件转为 `ACTIVE` 并清除临时过期时间

#### Scenario: 替换或移除图片后释放旧引用
- **WHEN** 成员编辑文章移除原封面图或删去某张文内插图后保存，或删除整篇文章
- **THEN** 服务端在同事务解除对应 `oss_file_reference` 记录，不再被其他业务引用的文件按 OSS 既有清理策略重新计入临时回收
