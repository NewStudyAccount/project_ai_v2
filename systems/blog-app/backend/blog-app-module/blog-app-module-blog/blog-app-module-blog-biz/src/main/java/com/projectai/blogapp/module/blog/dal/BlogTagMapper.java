package com.projectai.blogapp.module.blog.dal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BlogTagMapper extends BaseMapper<BlogTagEntity> {
    @Select("SELECT * FROM blog_tag ORDER BY created_at DESC, id DESC")
    List<BlogTagEntity> listAllOrdered();

    @Select("SELECT * FROM blog_tag WHERE id = #{id} FOR UPDATE")
    BlogTagEntity selectForUpdate(@Param("id") long id);

    @Select("SELECT COUNT(1) FROM blog_tag WHERE code = #{code}")
    long countByCode(@Param("code") String code);

    @Select("SELECT COUNT(1) FROM blog_tag WHERE code = #{code} AND id <> #{excludeId}")
    long countByCodeExcluding(@Param("code") String code, @Param("excludeId") long excludeId);

    @Select("SELECT COUNT(1) FROM blog_tag WHERE name = #{name}")
    long countByName(@Param("name") String name);

    @Select("SELECT COUNT(1) FROM blog_tag WHERE name = #{name} AND id <> #{excludeId}")
    long countByNameExcluding(@Param("name") String name, @Param("excludeId") long excludeId);

    @Select("SELECT COUNT(1) FROM blog_tag")
    long countAll();
}
