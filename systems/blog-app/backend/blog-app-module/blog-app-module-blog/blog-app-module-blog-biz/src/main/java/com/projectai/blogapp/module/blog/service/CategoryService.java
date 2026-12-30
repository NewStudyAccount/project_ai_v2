package com.projectai.blogapp.module.blog.service;

import com.projectai.blogapp.common.core.exception.Problem;
import com.projectai.blogapp.common.core.id.DateTimeIdGenerator;
import com.projectai.blogapp.module.blog.dal.BlogCategoryEntity;
import com.projectai.blogapp.module.blog.dal.BlogCategoryMapper;
import com.projectai.blogapp.module.blog.dal.BlogPostMapper;
import com.projectai.blogapp.module.system.api.Actor;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.projectai.blogapp.common.core.exception.Problem.*;
import static com.projectai.blogapp.module.blog.service.BlogExtension.CATEGORY_READ;
import static com.projectai.blogapp.module.blog.service.BlogExtension.CATEGORY_WRITE;

@Service
public class CategoryService {
    public static final int MAX_DEPTH = 5;

    public record CategoryView(
            String id,
            String parentId,
            String code,
            String name,
            String description,
            int sortNo,
            boolean enabled,
            int depth,
            String path,
            long directPostCount,
            long totalPostCount,
            int childCount,
            String version,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record SaveRequest(
            String parentId,
            String code,
            String name,
            String description,
            Integer sortNo,
            Boolean enabled
    ) {}

    public record UpdateRequest(
            String parentId,
            String code,
            String name,
            String description,
            Integer sortNo,
            Boolean enabled,
            String version
    ) {}

    private final BlogCategoryMapper categories;
    private final BlogPostMapper posts;
    private final DateTimeIdGenerator ids;
    private final BlogSupport support;

    public CategoryService(BlogCategoryMapper categories, BlogPostMapper posts,
                           DateTimeIdGenerator ids, BlogSupport support) {
        this.categories = categories;
        this.posts = posts;
        this.ids = ids;
        this.support = support;
    }

    public List<CategoryView> list(Actor actor, String keyword, Boolean enabled) {
        support.requirePermissions(actor, CATEGORY_READ);
        var all = categories.listAllOrdered();
        var counts = postCountMap();
        var views = buildFlatTree(all, counts);
        String kw = keyword == null ? "" : keyword.strip().toLowerCase();
        if (kw.isEmpty() && enabled == null) {
            return views;
        }
        Map<String, CategoryView> byId = new LinkedHashMap<>();
        for (var v : views) byId.put(v.id(), v);
        Set<String> keep = new HashSet<>();
        for (var v : views) {
            boolean ok = true;
            if (enabled != null && v.enabled() != enabled) ok = false;
            if (!kw.isEmpty() && !(v.name().toLowerCase().contains(kw) || v.code().toLowerCase().contains(kw))) ok = false;
            if (ok) {
                String cur = v.id();
                while (cur != null && keep.add(cur)) {
                    var node = byId.get(cur);
                    cur = node == null ? null : node.parentId();
                }
            }
        }
        return views.stream().filter(v -> keep.contains(v.id())).toList();
    }

    public CategoryView create(Actor actor, SaveRequest req) {
        support.requirePermissions(actor, CATEGORY_WRITE);
        check(req != null, 400);
        Long parentId = req.parentId() == null || req.parentId().isBlank() ? null : localId(req.parentId());
        String code = BlogSupport.normalizeCode(req.code());
        String name = required(req.name(), 40);
        String desc = BlogSupport.optionalText(req.description(), 200);
        int sortNo = req.sortNo() == null ? 0 : req.sortNo();
        boolean enabled = req.enabled() == null || req.enabled();

        long id = ids.nextId();
        var event = support.event(actor, "blog.category.create", "blog_category", Long.toString(id),
                "新建分类 " + name, Map.of("code", code, "name", name));
        return support.observe(event, () -> support.tx(() -> {
            var all = categories.listAllForUpdate();
            Map<Long, BlogCategoryEntity> byId = indexById(all);
            if (parentId != null) {
                check(byId.containsKey(parentId), 400);
                int parentDepth = depthOf(parentId, byId);
                if (parentDepth + 1 > MAX_DEPTH) {
                    throw new Problem(400, "CATEGORY_DEPTH_EXCEEDED");
                }
            }
            if (categories.countByCode(code) > 0) {
                throw new Problem(409, "CATEGORY_CODE_EXISTS");
            }
            var now = BlogSupport.utcNow();
            var entity = new BlogCategoryEntity();
            entity.setId(id);
            entity.setParentId(parentId);
            entity.setCode(code);
            entity.setName(name);
            entity.setDescription(desc);
            entity.setSortNo(sortNo);
            entity.setEnabled(enabled);
            entity.setVersion(1L);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            categories.insert(entity);
            support.auditSuccess(event);
            return singleView(id);
        }));
    }

    public CategoryView update(Actor actor, long id, UpdateRequest req) {
        support.requirePermissions(actor, CATEGORY_WRITE);
        check(req != null, 400);
        Long parentId = req.parentId() == null || req.parentId().isBlank() ? null : localId(req.parentId());
        String code = BlogSupport.normalizeCode(req.code());
        String name = required(req.name(), 40);
        String desc = BlogSupport.optionalText(req.description(), 200);
        int sortNo = req.sortNo() == null ? 0 : req.sortNo();
        boolean enabled = req.enabled() == null || req.enabled();
        long expectedVersion = BlogSupport.parseVersion(req.version());

        var event = support.event(actor, "blog.category.update", "blog_category", Long.toString(id),
                "编辑分类 " + name, Map.of("code", code, "name", name));
        return support.observe(event, () -> support.tx(() -> {
            var all = categories.listAllForUpdate();
            Map<Long, BlogCategoryEntity> byId = indexById(all);
            var existing = byId.get(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);

            if (parentId != null) {
                if (parentId.equals(id)) {
                    throw new Problem(400, "CATEGORY_CYCLE");
                }
                check(byId.containsKey(parentId), 400);
                if (collectSubtreeIds(id, all).contains(parentId)) {
                    throw new Problem(400, "CATEGORY_CYCLE");
                }
                int parentDepth = depthOf(parentId, byId);
                int subHeight = subtreeHeight(id, all);
                if (parentDepth + subHeight > MAX_DEPTH) {
                    throw new Problem(400, "CATEGORY_DEPTH_EXCEEDED");
                }
            }
            if (categories.countByCodeExcluding(code, id) > 0) {
                throw new Problem(409, "CATEGORY_CODE_EXISTS");
            }
            existing.setParentId(parentId);
            existing.setCode(code);
            existing.setName(name);
            existing.setDescription(desc);
            existing.setSortNo(sortNo);
            existing.setEnabled(enabled);
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(BlogSupport.utcNow());
            categories.updateById(existing);
            support.auditSuccess(event);
            return singleView(id);
        }));
    }

    public CategoryView toggleEnabled(Actor actor, long id, boolean enabled, String version) {
        support.requirePermissions(actor, CATEGORY_WRITE);
        long expectedVersion = BlogSupport.parseVersion(version);
        var event = support.event(actor, "blog.category.toggle", "blog_category", Long.toString(id),
                enabled ? "启用分类" : "停用分类", Map.of("enabled", enabled));
        return support.observe(event, () -> support.tx(() -> {
            var existing = categories.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            existing.setEnabled(enabled);
            existing.setVersion(existing.getVersion() + 1);
            existing.setUpdatedAt(BlogSupport.utcNow());
            categories.updateById(existing);
            support.auditSuccess(event);
            return singleView(id);
        }));
    }

    public void delete(Actor actor, long id, String version) {
        support.requirePermissions(actor, CATEGORY_WRITE);
        long expectedVersion = BlogSupport.parseVersion(version);
        var event = support.event(actor, "blog.category.delete", "blog_category", Long.toString(id),
                "删除分类", Map.of());
        support.observe(event, () -> support.tx(() -> {
            var existing = categories.selectForUpdate(id);
            check(existing != null, 404);
            BlogSupport.checkVersion(existing.getVersion(), expectedVersion);
            if (categories.countChildren(id) > 0) {
                throw new Problem(409, "CATEGORY_HAS_CHILDREN");
            }
            if (posts.countByCategoryId(id) > 0) {
                throw new Problem(409, "CATEGORY_IN_USE");
            }
            categories.deleteById(id);
            support.auditSuccess(event);
            return null;
        }));
    }

    // ---------- 供 PostService 复用的树形辅助方法 ----------

    public Set<Long> subtreeIds(long categoryId) {
        return collectSubtreeIds(categoryId, categories.listAllOrdered());
    }

    public Map<Long, CategoryMeta> categoryMetaMap() {
        var all = categories.listAllOrdered();
        Map<Long, BlogCategoryEntity> byId = indexById(all);
        Map<Long, CategoryMeta> result = new HashMap<>();
        for (var c : all) {
            result.put(c.getId(), new CategoryMeta(c.getId(), c.getName(), pathOf(c.getId(), byId), Boolean.TRUE.equals(c.getEnabled())));
        }
        return result;
    }

    public record CategoryMeta(long id, String name, String path, boolean enabled) {}

    private CategoryView singleView(long id) {
        var views = buildFlatTree(categories.listAllOrdered(), postCountMap());
        String target = Long.toString(id);
        return views.stream().filter(v -> v.id().equals(target)).findFirst()
                .orElseThrow(() -> new Problem(404));
    }

    private Map<Long, Long> postCountMap() {
        Map<Long, Long> map = new HashMap<>();
        for (var row : posts.countGroupByCategory()) {
            map.put(row.keyId(), row.cnt());
        }
        return map;
    }

    private static Map<Long, BlogCategoryEntity> indexById(List<BlogCategoryEntity> all) {
        Map<Long, BlogCategoryEntity> map = new LinkedHashMap<>();
        for (var c : all) map.put(c.getId(), c);
        return map;
    }

    private static int depthOf(long id, Map<Long, BlogCategoryEntity> byId) {
        int depth = 0;
        Set<Long> visited = new HashSet<>();
        Long cur = id;
        while (cur != null && visited.add(cur)) {
            depth++;
            var node = byId.get(cur);
            cur = node == null ? null : node.getParentId();
        }
        return depth;
    }

    private static String pathOf(long id, Map<Long, BlogCategoryEntity> byId) {
        LinkedList<String> names = new LinkedList<>();
        Set<Long> visited = new HashSet<>();
        Long cur = id;
        while (cur != null && visited.add(cur)) {
            var node = byId.get(cur);
            if (node == null) break;
            names.addFirst(node.getName());
            cur = node.getParentId();
        }
        return String.join(" / ", names);
    }

    private static Set<Long> collectSubtreeIds(long rootId, List<BlogCategoryEntity> all) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (var c : all) {
            if (c.getParentId() != null) {
                children.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c.getId());
            }
        }
        Set<Long> result = new LinkedHashSet<>();
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            long cur = stack.pop();
            if (result.add(cur)) {
                for (long ch : children.getOrDefault(cur, List.of())) {
                    stack.push(ch);
                }
            }
        }
        return result;
    }

    private static int subtreeHeight(long rootId, List<BlogCategoryEntity> all) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (var c : all) {
            if (c.getParentId() != null) {
                children.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c.getId());
            }
        }
        return heightDfs(rootId, children, new HashSet<>());
    }

    private static int heightDfs(long id, Map<Long, List<Long>> children, Set<Long> visited) {
        if (!visited.add(id)) return 0;
        int maxChild = 0;
        for (long ch : children.getOrDefault(id, List.of())) {
            maxChild = Math.max(maxChild, heightDfs(ch, children, visited));
        }
        return 1 + maxChild;
    }

    private static List<CategoryView> buildFlatTree(List<BlogCategoryEntity> all, Map<Long, Long> directCounts) {
        Map<Long, List<BlogCategoryEntity>> childrenMap = new HashMap<>();
        List<BlogCategoryEntity> roots = new ArrayList<>();
        Map<Long, BlogCategoryEntity> byId = indexById(all);
        for (var c : all) {
            if (c.getParentId() == null || !byId.containsKey(c.getParentId())) {
                roots.add(c);
            } else {
                childrenMap.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c);
            }
        }
        Map<Long, Long> totalCounts = new HashMap<>();
        for (var c : all) {
            calcTotal(c.getId(), childrenMap, directCounts, totalCounts, new HashSet<>());
        }
        List<CategoryView> out = new ArrayList<>();
        for (var r : roots) {
            walkTree(r, 1, r.getName(), childrenMap, directCounts, totalCounts, out, new HashSet<>());
        }
        return out;
    }

    private static long calcTotal(long id, Map<Long, List<BlogCategoryEntity>> childrenMap,
                                  Map<Long, Long> directCounts, Map<Long, Long> memo, Set<Long> visiting) {
        if (memo.containsKey(id)) return memo.get(id);
        if (!visiting.add(id)) return 0;
        long sum = directCounts.getOrDefault(id, 0L);
        for (var ch : childrenMap.getOrDefault(id, List.of())) {
            sum += calcTotal(ch.getId(), childrenMap, directCounts, memo, visiting);
        }
        memo.put(id, sum);
        return sum;
    }

    private static void walkTree(BlogCategoryEntity node, int depth, String path,
                                 Map<Long, List<BlogCategoryEntity>> childrenMap,
                                 Map<Long, Long> directCounts, Map<Long, Long> totalCounts,
                                 List<CategoryView> out, Set<Long> visited) {
        if (!visited.add(node.getId())) return;
        var kids = childrenMap.getOrDefault(node.getId(), List.of());
        out.add(new CategoryView(
                Long.toString(node.getId()),
                node.getParentId() == null ? null : Long.toString(node.getParentId()),
                node.getCode(),
                node.getName(),
                node.getDescription(),
                node.getSortNo() == null ? 0 : node.getSortNo(),
                Boolean.TRUE.equals(node.getEnabled()),
                depth,
                path,
                directCounts.getOrDefault(node.getId(), 0L),
                totalCounts.getOrDefault(node.getId(), 0L),
                kids.size(),
                Long.toString(node.getVersion()),
                BlogSupport.toInstant(node.getCreatedAt()),
                BlogSupport.toInstant(node.getUpdatedAt())
        ));
        for (var ch : kids) {
            walkTree(ch, depth + 1, path + " / " + ch.getName(), childrenMap, directCounts, totalCounts, out, visited);
        }
    }
}
