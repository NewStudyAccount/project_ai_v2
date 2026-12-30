package com.projectai.blogapp.module.blog.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projectai.blogapp.common.core.exception.Problem;
import com.projectai.blogapp.common.core.id.DateTimeIdGenerator;
import com.projectai.blogapp.module.blog.api.BlogQueries;
import com.projectai.blogapp.module.blog.api.PostStatus;
import com.projectai.blogapp.module.blog.dal.*;
import com.projectai.blogapp.module.oss.api.OssFiles;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.DisplayNames;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.projectai.blogapp.common.core.exception.Problem.*;
import static com.projectai.blogapp.module.blog.service.BlogExtension.*;

@Service
public class PostService implements BlogQueries {
    public static final int MAX_TAGS_PER_POST = 5;

    public record MediaItem(String id, String originalName, String url, long fileSize, String role) {}

    public record PostSummaryView(
            String id,
            String title,
            String summary,
            String categoryId,
            String categoryName,
            String categoryPath,
            boolean categoryEnabled,
            List<TagService.TagView> tags,
            String coverFileId,
            String coverUrl,
            PostStatus status,
            boolean pinned,
            String authorId,
            String authorName,
            Instant publishedAt,
            String version,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record PostDetailView(
            String id,
            String title,
            String summary,
            String contentMd,
            String categoryId,
            String categoryName,
            String categoryPath,
            boolean categoryEnabled,
            List<TagService.TagView> tags,
            String coverFileId,
            String coverUrl,
            List<String> contentFileIds,
            List<MediaItem> media,
            PostStatus status,
            boolean pinned,
            String authorId,
            String authorName,
            Instant publishedAt,
            String version,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record StatusCounts(long ALL, long DRAFT, long PUBLISHED, long OFFLINE) {}

    public record PostPageView(
            List<PostSummaryView> items,
            long total,
            long page,
            long size,
            StatusCounts counts
    ) {}

    public record SaveRequest(
            String title,
            String summary,
            String contentMd,
            String categoryId,
            List<String> tagIds,
            String coverFileId,
            List<String> contentFileIds,
            Boolean pinned,
            Boolean publish
    ) {}

    public record UpdateRequest(
            String title,
            String summary,
            String contentMd,
            String categoryId,
            List<String> tagIds,
            String coverFileId,
            List<String> contentFileIds,
            Boolean pinned,
            Boolean publish,
            String version
    ) {}

    private final BlogPostMapper posts;
    private final BlogCategoryMapper categories;
    private final BlogTagMapper tags;
    private final BlogPostTagMapper postTags;
    private final CategoryService categoryService;
    private final TagService tagService;
    private final DisplayNames displayNames;
    private final OssFiles ossFiles;
    private final DateTimeIdGenerator ids;
    private final BlogSupport support;

    public PostService(BlogPostMapper posts, BlogCategoryMapper categories, BlogTagMapper tags,
                       BlogPostTagMapper postTags, CategoryService categoryService, TagService tagService,
                       DisplayNames displayNames, OssFiles ossFiles, DateTimeIdGenerator ids, BlogSupport support) {
        this.posts = posts;
        this.categories = categories;
        this.tags = tags;
        this.postTags = postTags;
        this.categoryService = categoryService;
        this.tagService = tagService;
        this.displayNames = displayNames;
        this.ossFiles = ossFiles;
        this.ids = ids;
        this.support = support;
    }

    @Override
    public Optional<PostBrief> findPost(long postId) {
        var entity = posts.selectById(postId);
        if (entity == null) return Optional.empty();
        return Optional.of(new PostBrief(
                entity.getId(), entity.getTitle(), PostStatus.valueOf(entity.getStatus()),
                entity.getCategoryId(), entity.getAuthorId(), BlogSupport.toInstant(entity.getUpdatedAt())
        ));
    }

    public PostPageView list(Actor actor, String keyword, PostStatus status, String categoryId,
                             String tagId, boolean pinnedOnly, int page, int size) {
        support.requirePermissions(actor, POST_READ);
        long safePage = Math.max(1, page);
        long safeSize = Math.min(50, Math.max(1, size));
        var counts = loadStatusCounts();

        LambdaQueryWrapper<BlogPostEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null) {
            wrapper.eq(BlogPostEntity::getStatus, status.name());
        }
        if (pinnedOnly) {
            wrapper.eq(BlogPostEntity::getPinned, true);
        }
        if (categoryId != null && !categoryId.isBlank()) {
            long catId = localId(categoryId);
            Set<Long> scope = categoryService.subtreeIds(catId);
            wrapper.in(BlogPostEntity::getCategoryId, scope);
        }
        if (tagId != null && !tagId.isBlank()) {
            long tid = localId(tagId);
            List<Long> postIds = postTags.selectPostIdsByTagId(tid);
            if (postIds.isEmpty()) {
                return new PostPageView(List.of(), 0, safePage, safeSize, counts);
            }
            wrapper.in(BlogPostEntity::getId, postIds);
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.strip();
            wrapper.and(w -> w.like(BlogPostEntity::getTitle, kw).or().like(BlogPostEntity::getSummary, kw));
        }
        wrapper.orderByDesc(BlogPostEntity::getPinned)
                .orderByDesc(BlogPostEntity::getUpdatedAt)
                .orderByDesc(BlogPostEntity::getId);

        Page<BlogPostEntity> paged = posts.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<BlogPostEntity> records = paged.getRecords();
        if (records.isEmpty()) {
            return new PostPageView(List.of(), paged.getTotal(), safePage, safeSize, counts);
        }

        var catMap = categoryService.categoryMetaMap();
        var tagMap = tagService.mapAll();
        var authorIds = records.stream().map(BlogPostEntity::getAuthorId).distinct().toList();
        var authorMap = displayNames.display(actor, authorIds);
        var coverIds = records.stream().map(BlogPostEntity::getCoverFileId).filter(Objects::nonNull).distinct().toList();
        var coverMap = ossFiles.resolvePublic(coverIds);

        List<PostSummaryView> items = records.stream().map(p -> {
            var cat = catMap.get(p.getCategoryId());
            var pTagIds = postTags.selectTagIdsByPostId(p.getId());
            var pTags = pTagIds.stream().map(tagMap::get).filter(Objects::nonNull).toList();
            var cover = p.getCoverFileId() == null ? null : coverMap.get(p.getCoverFileId());
            return new PostSummaryView(
                    Long.toString(p.getId()),
                    p.getTitle(),
                    p.getSummary() == null ? "" : p.getSummary(),
                    Long.toString(p.getCategoryId()),
                    cat == null ? "未知分类" : cat.name(),
                    cat == null ? "未知分类" : cat.path(),
                    cat != null && cat.enabled(),
                    pTags,
                    p.getCoverFileId() == null ? null : Long.toString(p.getCoverFileId()),
                    cover == null ? null : cover.url(),
                    PostStatus.valueOf(p.getStatus()),
                    Boolean.TRUE.equals(p.getPinned()),
                    Long.toString(p.getAuthorId()),
                    authorMap.getOrDefault(p.getAuthorId(), Long.toString(p.getAuthorId())),
                    BlogSupport.toInstant(p.getPublishedAt()),
                    Long.toString(p.getVersion()),
                    BlogSupport.toInstant(p.getCreatedAt()),
                    BlogSupport.toInstant(p.getUpdatedAt())
            );
        }).toList();

        return new PostPageView(items, paged.getTotal(), safePage, safeSize, counts);
    }

    public PostDetailView detail(Actor actor, long id) {
        support.requirePermissions(actor, POST_READ);
        var p = posts.selectById(id);
        check(p != null, 404);
        return buildDetail(actor, p);
    }

    public PostDetailView create(Actor actor, SaveRequest req) {
        var identity = support.requirePermissions(actor, POST_WRITE);
        check(req != null, 400);
        boolean publish = Boolean.TRUE.equals(req.publish());
        if (publish) {
            check(identity.has(POST_PUBLISH), 403);
        }
        String title = required(req.title(), 120);
        String contentMd = req.contentMd() == null ? "" : req.contentMd();
        String summary = resolveSummary(req.summary(), contentMd);
        long categoryId = localId(req.categoryId());
        List<Long> tagIds = parseTagIds(req.tagIds());
        Long coverFileId = parseOptionalId(req.coverFileId());
        Set<Long> requestedContentFiles = parseIdSet(req.contentFileIds());
        boolean pinned = Boolean.TRUE.equals(req.pinned());

        long postId = ids.nextId();
        var event = support.event(actor, publish ? "blog.post.publish" : "blog.post.create",
                "blog_post", Long.toString(postId),
                (publish ? "新建并发布文章 " : "新建草稿 ") + title,
                Map.of("title", title, "status", publish ? "PUBLISHED" : "DRAFT"));

        return support.observe(event, () -> support.tx(() -> {
            // 固定加锁顺序：blog_category -> blog_tag(升序) -> blog_post -> oss_file(升序)
            var cat = categories.selectForUpdate(categoryId);
            check(cat != null, 400);
            if (!Boolean.TRUE.equals(cat.getEnabled())) {
                throw new Problem(409, "CATEGORY_DISABLED");
            }
            lockAndValidateTags(tagIds);

            var now = BlogSupport.utcNow();
            var entity = new BlogPostEntity();
            entity.setId(postId);
            entity.setTitle(title);
            entity.setSummary(summary);
            entity.setContentMd(contentMd);
            entity.setCategoryId(categoryId);
            entity.setCoverFileId(coverFileId);
            entity.setStatus(publish ? PostStatus.PUBLISHED.name() : PostStatus.DRAFT.name());
            entity.setPinned(pinned);
            entity.setAuthorId(actor.id());
            entity.setPublishedAt(publish ? now : null);
            entity.setVersion(1L);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            posts.insert(entity);

            savePostTags(postId, tagIds, now);
            syncMediaReferences(actor, postId, coverFileId, filterReferencedContentFiles(requestedContentFiles, contentMd));
            support.auditSuccess(event);
            return buildDetail(actor, entity);
        }));
    }

    public PostDetailView update(Actor actor, long id, UpdateRequest req) {
        var identity = support.requirePermissions(actor, POST_WRITE);
        check(req != null, 400);
        boolean publish = Boolean.TRUE.equals(req.publish());
        if (publish) {
            check(identity.has(POST_PUBLISH), 403);
        }
        String title = required(req.title(), 120);
        String contentMd = req.contentMd() == null ? "" : req.contentMd();
        String summary = resolveSummary(req.summary(), contentMd);
        long categoryId = localId(req.categoryId());
        List<Long> tagIds = parseTagIds(req.tagIds());
        Long coverFileId = parseOptionalId(req.coverFileId());
        Set<Long> requestedContentFiles = parseIdSet(req.contentFileIds());
        boolean pinned = Boolean.TRUE.equals(req.pinned());
        long expectedVersion = BlogSupport.parseVersion(req.version());

        var event = support.event(actor, publish ? "blog.post.publish" : "blog.post.update",
                "blog_post", Long.toString(id),
                (publish ? "编辑并发布文章 " : "编辑文章 ") + title,
                Map.of("title", title));

        return support.observe(event, () -> support.tx(() -> {
            var cat = categories.selectForUpdate(categoryId);
            check(cat != null, 400);
            lockAndValidateTags(tagIds);

            var existing = posts.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);

            boolean categoryChanged = !existing.getCategoryId().equals(categoryId);
            if (categoryChanged && !Boolean.TRUE.equals(cat.getEnabled())) {
                throw new Problem(409, "CATEGORY_DISABLED");
            }

            var now = BlogSupport.utcNow();
            existing.setTitle(title);
            existing.setSummary(summary);
            existing.setContentMd(contentMd);
            existing.setCategoryId(categoryId);
            existing.setCoverFileId(coverFileId);
            existing.setPinned(pinned);
            if (publish) {
                existing.setStatus(PostStatus.PUBLISHED.name());
                if (existing.getPublishedAt() == null) {
                    existing.setPublishedAt(now);
                }
            }
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(now);
            posts.updateById(existing);

            postTags.deleteByPostId(id);
            savePostTags(id, tagIds, now);
            syncMediaReferences(actor, id, coverFileId, filterReferencedContentFiles(requestedContentFiles, contentMd));
            support.auditSuccess(event);
            return buildDetail(actor, existing);
        }));
    }

    public PostDetailView changeStatus(Actor actor, long id, PostStatus target, String version) {
        support.requirePermissions(actor, POST_PUBLISH);
        check(target != null, 400);
        long expectedVersion = BlogSupport.parseVersion(version);

        var event = support.event(actor, "blog.post.status", "blog_post", Long.toString(id),
                "变更文章状态为 " + target.name(), Map.of("status", target.name()));
        return support.observe(event, () -> support.tx(() -> {
            var existing = posts.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            var now = BlogSupport.utcNow();
            existing.setStatus(target.name());
            if (target == PostStatus.PUBLISHED && existing.getPublishedAt() == null) {
                existing.setPublishedAt(now);
            }
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(now);
            posts.updateById(existing);
            support.auditSuccess(event);
            return buildDetail(actor, existing);
        }));
    }

    public PostDetailView togglePinned(Actor actor, long id, boolean pinned, String version) {
        support.requirePermissions(actor, POST_WRITE);
        long expectedVersion = BlogSupport.parseVersion(version);

        var event = support.event(actor, "blog.post.pin", "blog_post", Long.toString(id),
                pinned ? "置顶文章" : "取消置顶文章", Map.of("pinned", pinned));
        return support.observe(event, () -> support.tx(() -> {
            var existing = posts.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            existing.setPinned(pinned);
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(BlogSupport.utcNow());
            posts.updateById(existing);
            support.auditSuccess(event);
            return buildDetail(actor, existing);
        }));
    }

    public void delete(Actor actor, long id, String version) {
        support.requirePermissions(actor, POST_WRITE);
        long expectedVersion = BlogSupport.parseVersion(version);
        var event = support.event(actor, "blog.post.delete", "blog_post", Long.toString(id),
                "删除文章", Map.of());
        support.observe(event, () -> support.tx(() -> {
            var existing = posts.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            postTags.deleteByPostId(id);
            syncMediaReferences(actor, id, null, Set.of());
            posts.deleteById(id);
            support.auditSuccess(event);
            return null;
        }));
    }

    public MediaItem stageMedia(Actor actor, String fileName, String contentType, InputStream input) {
        support.requirePermissions(actor, POST_WRITE);
        OssFiles.Info staged = ossFiles.stage(support.ossCaller(actor), fileName, contentType, input);
        return new MediaItem(Long.toString(staged.id()), staged.originalName(), staged.url(), staged.fileSize(), "content");
    }

    private void lockAndValidateTags(List<Long> tagIds) {
        List<Long> sorted = new ArrayList<>(tagIds);
        Collections.sort(sorted);
        for (long tid : sorted) {
            var tag = tags.selectForUpdate(tid);
            check(tag != null, 400);
        }
    }

    private void savePostTags(long postId, List<Long> tagIds, java.time.LocalDateTime now) {
        for (long tid : tagIds) {
            var link = new BlogPostTagEntity();
            link.setId(ids.nextId());
            link.setPostId(postId);
            link.setTagId(tid);
            link.setCreatedAt(now);
            postTags.insert(link);
        }
    }

    private Set<Long> filterReferencedContentFiles(Set<Long> requestedIds, String contentMd) {
        if (requestedIds.isEmpty() || contentMd == null || contentMd.isBlank()) {
            return Set.of();
        }
        var resolved = ossFiles.resolvePublic(requestedIds);
        Set<Long> kept = new LinkedHashSet<>();
        for (long fid : requestedIds) {
            var info = resolved.get(fid);
            if (info != null && contentMd.contains(info.url())) {
                kept.add(fid);
            }
        }
        return kept;
    }

    private void syncMediaReferences(Actor actor, long postId, Long coverFileId, Set<Long> contentFileIds) {
        var caller = support.ossCaller(actor);
        ossFiles.replaceReferences(caller, BlogSupport.coverField(postId),
                coverFileId == null ? Set.of() : Set.of(coverFileId));
        ossFiles.replaceReferences(caller, BlogSupport.contentField(postId), contentFileIds);
    }

    private PostDetailView buildDetail(Actor actor, BlogPostEntity p) {
        var catMap = categoryService.categoryMetaMap();
        var cat = catMap.get(p.getCategoryId());
        var tagMap = tagService.mapAll();
        var pTags = postTags.selectTagIdsByPostId(p.getId()).stream()
                .map(tagMap::get).filter(Objects::nonNull).toList();
        var authorMap = displayNames.display(actor, List.of(p.getAuthorId()));

        List<OssFiles.Info> coverInfos = ossFiles.listReferenced(BlogSupport.coverField(p.getId()));
        List<OssFiles.Info> contentInfos = ossFiles.listReferenced(BlogSupport.contentField(p.getId()));

        String coverUrl = null;
        if (p.getCoverFileId() != null) {
            var matched = coverInfos.stream().filter(i -> i.id() == p.getCoverFileId()).findFirst();
            if (matched.isPresent()) {
                coverUrl = matched.get().url();
            } else {
                var fallback = ossFiles.resolvePublic(List.of(p.getCoverFileId())).get(p.getCoverFileId());
                if (fallback != null) coverUrl = fallback.url();
            }
        }

        List<MediaItem> media = new ArrayList<>();
        for (var info : coverInfos) {
            media.add(new MediaItem(Long.toString(info.id()), info.originalName(), info.url(), info.fileSize(), "cover"));
        }
        List<String> contentIds = new ArrayList<>();
        for (var info : contentInfos) {
            contentIds.add(Long.toString(info.id()));
            media.add(new MediaItem(Long.toString(info.id()), info.originalName(), info.url(), info.fileSize(), "content"));
        }

        return new PostDetailView(
                Long.toString(p.getId()),
                p.getTitle(),
                p.getSummary() == null ? "" : p.getSummary(),
                p.getContentMd() == null ? "" : p.getContentMd(),
                Long.toString(p.getCategoryId()),
                cat == null ? "未知分类" : cat.name(),
                cat == null ? "未知分类" : cat.path(),
                cat != null && cat.enabled(),
                pTags,
                p.getCoverFileId() == null ? null : Long.toString(p.getCoverFileId()),
                coverUrl,
                contentIds,
                media,
                PostStatus.valueOf(p.getStatus()),
                Boolean.TRUE.equals(p.getPinned()),
                Long.toString(p.getAuthorId()),
                authorMap.getOrDefault(p.getAuthorId(), Long.toString(p.getAuthorId())),
                BlogSupport.toInstant(p.getPublishedAt()),
                Long.toString(p.getVersion()),
                BlogSupport.toInstant(p.getCreatedAt()),
                BlogSupport.toInstant(p.getUpdatedAt())
        );
    }

    private StatusCounts loadStatusCounts() {
        long draft = 0, published = 0, offline = 0;
        for (var row : posts.countGroupByStatus()) {
            if ("DRAFT".equals(row.status())) draft = row.cnt();
            else if ("PUBLISHED".equals(row.status())) published = row.cnt();
            else if ("OFFLINE".equals(row.status())) offline = row.cnt();
        }
        return new StatusCounts(draft + published + offline, draft, published, offline);
    }

    private static List<Long> parseTagIds(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        LinkedHashSet<Long> set = new LinkedHashSet<>();
        for (String id : raw) {
            set.add(localId(id));
        }
        check(set.size() <= MAX_TAGS_PER_POST, 400);
        return new ArrayList<>(set);
    }

    private static Long parseOptionalId(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return localId(raw);
    }

    private static Set<Long> parseIdSet(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Set.of();
        Set<Long> set = new LinkedHashSet<>();
        for (String id : raw) {
            set.add(localId(id));
        }
        return set;
    }

    private static String resolveSummary(String rawSummary, String contentMd) {
        String custom = BlogSupport.optionalText(rawSummary, 300);
        if (custom != null) return custom;
        if (contentMd == null || contentMd.isBlank()) return "";
        String plain = contentMd
                .replaceAll("(?s)```.*?```", " ")
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", " ")
                .replaceAll("[#>*`~\\-\\[\\]()|]", " ")
                .replaceAll("\\s+", " ")
                .strip();
        return plain.length() <= 120 ? plain : plain.substring(0, 120);
    }
}
