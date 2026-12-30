package com.projectai.blogapp.module.blog.service;

import com.projectai.blogapp.common.core.exception.Problem;
import com.projectai.blogapp.common.core.id.DateTimeIdGenerator;
import com.projectai.blogapp.module.blog.api.TagColor;
import com.projectai.blogapp.module.blog.dal.BlogPostTagMapper;
import com.projectai.blogapp.module.blog.dal.BlogTagEntity;
import com.projectai.blogapp.module.blog.dal.BlogTagMapper;
import com.projectai.blogapp.module.system.api.Actor;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.projectai.blogapp.common.core.exception.Problem.check;
import static com.projectai.blogapp.common.core.exception.Problem.required;
import static com.projectai.blogapp.module.blog.service.BlogExtension.TAG_READ;
import static com.projectai.blogapp.module.blog.service.BlogExtension.TAG_WRITE;

@Service
public class TagService {
    public record TagView(
            String id,
            String code,
            String name,
            TagColor color,
            long postCount,
            String version,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record SaveRequest(String code, String name, TagColor color) {}
    public record UpdateRequest(String code, String name, TagColor color, String version) {}

    private final BlogTagMapper tags;
    private final BlogPostTagMapper postTags;
    private final DateTimeIdGenerator ids;
    private final BlogSupport support;

    public TagService(BlogTagMapper tags, BlogPostTagMapper postTags,
                      DateTimeIdGenerator ids, BlogSupport support) {
        this.tags = tags;
        this.postTags = postTags;
        this.ids = ids;
        this.support = support;
    }

    public List<TagView> list(Actor actor, String keyword) {
        support.requirePermissions(actor, TAG_READ);
        String kw = keyword == null ? "" : keyword.strip().toLowerCase();
        Map<Long, Long> counts = countMap();
        return tags.listAllOrdered().stream()
                .filter(t -> kw.isEmpty()
                        || t.getName().toLowerCase().contains(kw)
                        || t.getCode().toLowerCase().contains(kw))
                .map(t -> toView(t, counts.getOrDefault(t.getId(), 0L)))
                .toList();
    }

    public TagView create(Actor actor, SaveRequest req) {
        support.requirePermissions(actor, TAG_WRITE);
        check(req != null, 400);
        String code = BlogSupport.normalizeCode(req.code());
        String name = required(req.name(), 32);
        TagColor color = req.color() == null ? TagColor.primary : req.color();

        long id = ids.nextId();
        var event = support.event(actor, "blog.tag.create", "blog_tag", Long.toString(id),
                "新建标签 " + name, Map.of("code", code, "name", name));
        return support.observe(event, () -> support.tx(() -> {
            if (tags.countByCode(code) > 0) throw new Problem(409, "TAG_CODE_EXISTS");
            if (tags.countByName(name) > 0) throw new Problem(409, "TAG_NAME_EXISTS");
            var now = BlogSupport.utcNow();
            var entity = new BlogTagEntity();
            entity.setId(id);
            entity.setCode(code);
            entity.setName(name);
            entity.setColor(color.name());
            entity.setVersion(1L);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            tags.insert(entity);
            support.auditSuccess(event);
            return toView(entity, 0L);
        }));
    }

    public TagView update(Actor actor, long id, UpdateRequest req) {
        support.requirePermissions(actor, TAG_WRITE);
        check(req != null, 400);
        String code = BlogSupport.normalizeCode(req.code());
        String name = required(req.name(), 32);
        TagColor color = req.color() == null ? TagColor.primary : req.color();
        long expectedVersion = BlogSupport.parseVersion(req.version());

        var event = support.event(actor, "blog.tag.update", "blog_tag", Long.toString(id),
                "编辑标签 " + name, Map.of("code", code, "name", name));
        return support.observe(event, () -> support.tx(() -> {
            var existing = tags.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            if (tags.countByCodeExcluding(code, id) > 0) throw new Problem(409, "TAG_CODE_EXISTS");
            if (tags.countByNameExcluding(name, id) > 0) throw new Problem(409, "TAG_NAME_EXISTS");
            existing.setCode(code);
            existing.setName(name);
            existing.setColor(color.name());
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(BlogSupport.utcNow());
            tags.updateById(existing);
            support.auditSuccess(event);
            return toView(existing, postTags.countByTagId(id));
        }));
    }

    public void delete(Actor actor, long id, String version) {
        support.requirePermissions(actor, TAG_WRITE);
        long expectedVersion = BlogSupport.parseVersion(version);
        var event = support.event(actor, "blog.tag.delete", "blog_tag", Long.toString(id),
                "删除标签", Map.of());
        support.observe(event, () -> support.tx(() -> {
            var existing = tags.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            if (postTags.countByTagId(id) > 0) {
                throw new Problem(409, "TAG_IN_USE");
            }
            tags.deleteById(id);
            support.auditSuccess(event);
            return null;
        }));
    }

    public Map<Long, TagView> mapAll() {
        Map<Long, Long> counts = countMap();
        Map<Long, TagView> map = new LinkedHashMap<>();
        for (var t : tags.listAllOrdered()) {
            map.put(t.getId(), toView(t, counts.getOrDefault(t.getId(), 0L)));
        }
        return map;
    }

    private Map<Long, Long> countMap() {
        Map<Long, Long> map = new HashMap<>();
        for (var row : postTags.countGroupByTag()) {
            map.put(row.tagId(), row.cnt());
        }
        return map;
    }

    private static TagView toView(BlogTagEntity t, long count) {
        TagColor color;
        try {
            color = TagColor.valueOf(t.getColor());
        } catch (Exception e) {
            color = TagColor.primary;
        }
        return new TagView(
                Long.toString(t.getId()),
                t.getCode(),
                t.getName(),
                color,
                count,
                Long.toString(t.getVersion()),
                BlogSupport.toInstant(t.getCreatedAt()),
                BlogSupport.toInstant(t.getUpdatedAt())
        );
    }
}
