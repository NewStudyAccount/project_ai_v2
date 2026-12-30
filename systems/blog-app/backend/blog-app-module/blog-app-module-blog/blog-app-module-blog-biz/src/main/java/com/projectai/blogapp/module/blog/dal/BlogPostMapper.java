package com.projectai.blogapp.module.blog.dal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BlogPostMapper extends BaseMapper<BlogPostEntity> {
    record KeyCount(long keyId, long cnt) {}
    record StatusCount(String status, long cnt) {}

    @Select("SELECT * FROM blog_post WHERE id = #{id} FOR UPDATE")
    BlogPostEntity selectForUpdate(@Param("id") long id);

    @Select("SELECT COUNT(1) FROM blog_post WHERE category_id = #{categoryId}")
    long countByCategoryId(@Param("categoryId") long categoryId);

    @Select("SELECT category_id AS keyId, COUNT(1) AS cnt FROM blog_post GROUP BY category_id")
    List<KeyCount> countGroupByCategory();

    @Select("SELECT status AS status, COUNT(1) AS cnt FROM blog_post GROUP BY status")
    List<StatusCount> countGroupByStatus();
}
