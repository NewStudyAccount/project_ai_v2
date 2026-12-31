package com.projectai.blogapp.module.blog.service;

import com.projectai.blogapp.module.blog.dal.*;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.DisplayNames;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.projectai.blogapp.module.blog.service.BlogExtension.POST_READ;

@Service
public class DashboardService {
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter MD_FMT = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("dd");

    public record Summary(
            long totalPosts,
            long publishedPosts,
            long draftPosts,
            long offlinePosts,
            long pinnedPosts,
            long enabledCategories,
            long totalCategories,
            long totalTags,
            double avgTagsPerPost,
            long newPosts30d,
            long newPosts6m
    ) {}

    public record TrendPoint(String label, long created, long published) {}

    public record TrendSeries(List<TrendPoint> last30d, List<TrendPoint> last6m) {}

    public record CategoryStat(String id, String name, long count, boolean enabled) {}

    public record AuthorStat(String authorId, String authorName, long published, long draft, long offline) {}

    public record HealthStats(
            long withCoverCount,
            long untaggedCount,
            long disabledCategoryPostCount,
            long pinnedCount
    ) {}

    public record DashboardView(
            Summary summary,
            TrendSeries trends,
            List<CategoryStat> topCategories,
            List<AuthorStat> topAuthors,
            HealthStats health
    ) {}

    private final BlogPostMapper posts;
    private final BlogCategoryMapper categories;
    private final BlogTagMapper tags;
    private final BlogPostTagMapper postTags;
    private final DisplayNames displayNames;
    private final BlogSupport support;

    public DashboardService(BlogPostMapper posts, BlogCategoryMapper categories, BlogTagMapper tags,
                            BlogPostTagMapper postTags, DisplayNames displayNames, BlogSupport support) {
        this.posts = posts;
        this.categories = categories;
        this.tags = tags;
        this.postTags = postTags;
        this.displayNames = displayNames;
        this.support = support;
    }

    public DashboardView getDashboard(Actor actor) {
        support.requirePermissions(actor, POST_READ);

        long published = 0, draft = 0, offline = 0;
        for (var row : posts.countGroupByStatus()) {
            if ("PUBLISHED".equals(row.status())) published = row.cnt();
            else if ("DRAFT".equals(row.status())) draft = row.cnt();
            else if ("OFFLINE".equals(row.status())) offline = row.cnt();
        }
        long totalPosts = published + draft + offline;

        var flags = posts.countSummaryFlags();
        long pinnedPosts = flags == null || flags.pinnedPosts() == null ? 0L : flags.pinnedPosts();
        long withCoverCount = flags == null || flags.withCoverCount() == null ? 0L : flags.withCoverCount();

        long totalTags = tags.countAll();
        long totalTagLinks = postTags.countAllLinks();
        long taggedPosts = postTags.countTaggedPosts();
        double avgTagsPerPost = totalPosts == 0 ? 0.0 : Math.round((totalTagLinks * 10.0) / totalPosts) / 10.0;
        long untaggedCount = Math.max(0L, totalPosts - taggedPosts);

        // 分类聚合：启用/总数、停用分类下残留文章数、一级分类（含子级汇总）Top 5
        var allCategories = categories.listAllOrdered();
        long totalCategories = allCategories.size();
        long enabledCategories = allCategories.stream().filter(c -> Boolean.TRUE.equals(c.getEnabled())).count();

        Map<Long, Long> directPostCounts = new HashMap<>();
        for (var row : posts.countGroupByCategory()) {
            directPostCounts.put(row.keyId(), row.cnt());
        }

        long disabledCategoryPostCount = 0;
        for (var c : allCategories) {
            if (!Boolean.TRUE.equals(c.getEnabled())) {
                disabledCategoryPostCount += directPostCounts.getOrDefault(c.getId(), 0L);
            }
        }
        List<CategoryStat> topCategories = buildTopRootCategories(allCategories, directPostCounts);

        // 趋势聚合：近 30 天（6 个 5 天桶）与近 6 个自然月（UTC）
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate start30d = today.minusDays(29);
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth startMonth = currentMonth.minusMonths(5);
        LocalDateTime since6m = startMonth.atDay(1).atStartOfDay();
        LocalDateTime querySince = start30d.atStartOfDay().isBefore(since6m) ? start30d.atStartOfDay() : since6m;

        var activities = posts.selectActivitySince(querySince);
        long[] created30d = new long[6];
        long[] published30d = new long[6];
        long[] created6m = new long[6];
        long[] published6m = new long[6];
        long newPosts30d = 0;
        long newPosts6m = 0;

        for (var act : activities) {
            if (act.createdAt() != null) {
                LocalDate cd = act.createdAt().toLocalDate();
                if (!cd.isBefore(start30d) && !cd.isAfter(today)) {
                    int bucket = (int) Math.min(5, ChronoUnit.DAYS.between(start30d, cd) / 5);
                    created30d[bucket]++;
                    newPosts30d++;
                }
                YearMonth cm = YearMonth.from(cd);
                long mDiff = ChronoUnit.MONTHS.between(startMonth, cm);
                if (mDiff >= 0 && mDiff < 6) {
                    created6m[(int) mDiff]++;
                    newPosts6m++;
                }
            }
            if ("PUBLISHED".equals(act.status()) && act.publishedAt() != null) {
                LocalDate pd = act.publishedAt().toLocalDate();
                if (!pd.isBefore(start30d) && !pd.isAfter(today)) {
                    int bucket = (int) Math.min(5, ChronoUnit.DAYS.between(start30d, pd) / 5);
                    published30d[bucket]++;
                }
                YearMonth pm = YearMonth.from(pd);
                long mDiff = ChronoUnit.MONTHS.between(startMonth, pm);
                if (mDiff >= 0 && mDiff < 6) {
                    published6m[(int) mDiff]++;
                }
            }
        }

        List<TrendPoint> last30dPoints = new ArrayList<>(6);
        for (int i = 0; i < 6; i++) {
            LocalDate from = start30d.plusDays(i * 5L);
            LocalDate to = i == 5 ? today : from.plusDays(4);
            String label = from.getMonthValue() == to.getMonthValue()
                    ? from.format(MD_FMT) + "~" + to.format(DAY_FMT)
                    : from.format(MD_FMT) + "~" + to.format(MD_FMT);
            last30dPoints.add(new TrendPoint(label, created30d[i], published30d[i]));
        }

        List<TrendPoint> last6mPoints = new ArrayList<>(6);
        for (int i = 0; i < 6; i++) {
            YearMonth ym = startMonth.plusMonths(i);
            last6mPoints.add(new TrendPoint(ym.format(MONTH_FMT), created6m[i], published6m[i]));
        }

        // 作者产出 Top 5
        List<AuthorStat> topAuthors = buildTopAuthors(actor);

        return new DashboardView(
                new Summary(
                        totalPosts, published, draft, offline, pinnedPosts,
                        enabledCategories, totalCategories, totalTags, avgTagsPerPost,
                        newPosts30d, newPosts6m
                ),
                new TrendSeries(last30dPoints, last6mPoints),
                topCategories,
                topAuthors,
                new HealthStats(withCoverCount, untaggedCount, disabledCategoryPostCount, pinnedPosts)
        );
    }

    private List<CategoryStat> buildTopRootCategories(List<BlogCategoryEntity> all, Map<Long, Long> directCounts) {
        Map<Long, BlogCategoryEntity> byId = new LinkedHashMap<>();
        for (var c : all) byId.put(c.getId(), c);

        Map<Long, List<Long>> childrenMap = new HashMap<>();
        List<BlogCategoryEntity> roots = new ArrayList<>();
        for (var c : all) {
            if (c.getParentId() == null || !byId.containsKey(c.getParentId())) {
                roots.add(c);
            } else {
                childrenMap.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c.getId());
            }
        }

        Map<Long, Long> memo = new HashMap<>();
        List<CategoryStat> stats = new ArrayList<>();
        for (var root : roots) {
            long total = subtreeTotal(root.getId(), childrenMap, directCounts, memo, new HashSet<>());
            if (total > 0) {
                stats.add(new CategoryStat(
                        Long.toString(root.getId()),
                        root.getName(),
                        total,
                        Boolean.TRUE.equals(root.getEnabled())
                ));
            }
        }
        stats.sort(Comparator.comparingLong(CategoryStat::count).reversed().thenComparing(CategoryStat::id));
        return stats.size() > 5 ? stats.subList(0, 5) : stats;
    }

    private static long subtreeTotal(long id, Map<Long, List<Long>> childrenMap, Map<Long, Long> directCounts,
                                     Map<Long, Long> memo, Set<Long> visiting) {
        if (memo.containsKey(id)) return memo.get(id);
        if (!visiting.add(id)) return 0L;
        long sum = directCounts.getOrDefault(id, 0L);
        for (long ch : childrenMap.getOrDefault(id, List.of())) {
            sum += subtreeTotal(ch, childrenMap, directCounts, memo, visiting);
        }
        memo.put(id, sum);
        return sum;
    }

    private List<AuthorStat> buildTopAuthors(Actor actor) {
        Map<Long, long[]> map = new LinkedHashMap<>();
        for (var row : posts.countGroupByAuthorAndStatus()) {
            long[] arr = map.computeIfAbsent(row.authorId(), k -> new long[3]);
            if ("PUBLISHED".equals(row.status())) arr[0] += row.cnt();
            else if ("DRAFT".equals(row.status())) arr[1] += row.cnt();
            else if ("OFFLINE".equals(row.status())) arr[2] += row.cnt();
        }
        if (map.isEmpty()) return List.of();

        var sorted = map.entrySet().stream()
                .sorted(Comparator.<Map.Entry<Long, long[]>>comparingLong(e -> e.getValue()[0] + e.getValue()[1] + e.getValue()[2]).reversed()
                        .thenComparing(Comparator.<Map.Entry<Long, long[]>>comparingLong(e -> e.getValue()[0]).reversed())
                        .thenComparingLong(Map.Entry::getKey))
                .limit(5)
                .toList();

        List<Long> authorIds = sorted.stream().map(Map.Entry::getKey).toList();
        Map<Long, String> names = displayNames.display(actor, authorIds);

        return sorted.stream().map(e -> {
            long[] c = e.getValue();
            return new AuthorStat(
                    Long.toString(e.getKey()),
                    names.getOrDefault(e.getKey(), Long.toString(e.getKey())),
                    c[0], c[1], c[2]
            );
        }).toList();
    }
}
