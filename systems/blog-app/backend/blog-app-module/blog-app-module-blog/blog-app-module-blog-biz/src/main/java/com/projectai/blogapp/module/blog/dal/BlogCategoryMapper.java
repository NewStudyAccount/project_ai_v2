package com.projectai.blogapp.module.blog.dal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BlogCategoryMapper extends BaseMapper<BlogCategoryEntity> {
    @Select("SELECT * FROM blog_category ORDER BY sort_no ASC, id ASC")
    List<BlogCategoryEntity> listAllOrdered();

    @Select("SELECT * FROM blog_category ORDER BY id ASC FOR UPDATE")
    List<BlogCategoryEntity> listAllForUpdate();

    @Select("SELECT * FROM blog_category WHERE id = #{id} FOR UPDATE")
    BlogCategoryEntity selectForUpdate(@Param("id") long id);

    @Select("SELECT COUNT(1) FROM blog_category WHERE parent_id = #{parentId}")
    long countChildren(@Param("parentId") long parentId);

    @Select("SELECT COUNT(1) FROM blog_category WHERE code = #{code} AND id <> #{excludeId}")
    long countByCodeExcluding(@Param("code") String code, @Param("excludeId") long excludeId);

    @Select("SELECT COUNT(1) FROM blog_category WHERE code = #{code}")
    long countByCode(@Param("code") String code);
}
