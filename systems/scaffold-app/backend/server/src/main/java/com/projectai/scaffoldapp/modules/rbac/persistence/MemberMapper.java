package com.projectai.scaffoldapp.modules.rbac.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.annotation.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface MemberMapper extends BaseMapper<MemberMapper.Member> {
    @TableName("sys_member")
    record Member(@TableId(type = IdType.INPUT) Long id, String issuer, String subject, boolean enabled,
                  @TableField("row_version") long version) {}

    @Select("SELECT id,issuer,subject,enabled,row_version FROM sys_member WHERE issuer=#{issuer} AND subject=#{subject}")
    Member find(@Param("issuer") String issuer,@Param("subject") String subject);

    @Select("SELECT id,issuer,subject,enabled,row_version FROM sys_member WHERE id=#{id}")
    Member byId(long id);
}
