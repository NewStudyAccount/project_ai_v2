package com.projectai.blogapp.module.blog.dal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BlogPostTagMapper extends BaseMapper<BlogPostTagEntity> {
    record TagCount(long tagId, long cnt) {}

    @Select("SELECT COUNT(1) FROM blog_post_tag WHERE tag_id = #{tagId}")
    long countByTagId(@Param("tagId") long tagId);

    @Select("SELECT tag_id AS tagId, COUNT(1) AS cnt FROM blog_post_tag GROUP BY tag_id")
    List<TagCount> countGroupByTag();

    @Select("SELECT tag_id FROM blog_post_tag WHERE post_id = #{postId} ORDER BY id ASC")
    List<Long> selectTagIdsByPostId(@Param("postId") long postId);

    @Select("SELECT post_id FROM blog_post_tag WHERE tag_id = #{tagId}")
    List<Long> selectPostIdsByTagId(@Param("tagId") long tagId);

    @Delete("DELETE FROM blog_post_tag WHERE post_id = #{postId}")
    int deleteByPostId(@Param("postId") long postId);

    @Select("SELECT COUNT(1) FROM blog_post_tag")
    long countAllLinks();

    @Select("SELECT COUNT(DISTINCT post_id) FROM blog_post_tag")
    long countTaggedPosts();
}
