package com.projectai.blogapp.module.blog.dal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BlogPostMapper extends BaseMapper<BlogPostEntity> {
    record KeyCount(long keyId, long cnt) {}
    record StatusCount(String status, long cnt) {}
    record SummaryFlags(long totalPosts, Long pinnedPosts, Long withCoverCount) {}
    record AuthorStatusCount(long authorId, String status, long cnt) {}
    record PostActivity(String status, LocalDateTime createdAt, LocalDateTime publishedAt) {}

    @Select("SELECT * FROM blog_post WHERE id = #{id} FOR UPDATE")
    BlogPostEntity selectForUpdate(@Param("id") long id);

    @Select("SELECT COUNT(1) FROM blog_post WHERE category_id = #{categoryId}")
    long countByCategoryId(@Param("categoryId") long categoryId);

    @Select("SELECT category_id AS keyId, COUNT(1) AS cnt FROM blog_post GROUP BY category_id")
    List<KeyCount> countGroupByCategory();

    @Select("SELECT status AS status, COUNT(1) AS cnt FROM blog_post GROUP BY status")
    List<StatusCount> countGroupByStatus();

    @Select("""
            SELECT COUNT(1) AS totalPosts,
                   SUM(CASE WHEN pinned = 1 THEN 1 ELSE 0 END) AS pinnedPosts,
                   SUM(CASE WHEN cover_file_id IS NOT NULL THEN 1 ELSE 0 END) AS withCoverCount
            FROM blog_post
            """)
    SummaryFlags countSummaryFlags();

    @Select("""
            SELECT author_id AS authorId, status AS status, COUNT(1) AS cnt
            FROM blog_post
            GROUP BY author_id, status
            """)
    List<AuthorStatusCount> countGroupByAuthorAndStatus();

    @Select("""
            SELECT status AS status, created_at AS createdAt, published_at AS publishedAt
            FROM blog_post
            WHERE created_at >= #{since} OR published_at >= #{since}
            """)
    List<PostActivity> selectActivitySince(@Param("since") LocalDateTime since);
}
