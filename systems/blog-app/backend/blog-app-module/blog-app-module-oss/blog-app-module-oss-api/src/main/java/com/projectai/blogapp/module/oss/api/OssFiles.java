package com.projectai.blogapp.module.oss.api;

import java.io.InputStream;
import java.time.Instant;
import java.util.*;

/** 仅供已校验业务对象权限的本地模块调用。成员和内置角色取自受信任的本次请求上下文。 */
public interface OssFiles {
    record Caller(long memberId,String systemRole,String trace) {}
    record Field(String moduleCode,String businessType,long businessId,String fieldCode) {}
    record Info(long id,String originalName,String url,long fileSize,Instant expireAt) {}

    /** 消费并关闭输入流；暂存先于业务保存事务。 */
    Info stage(Caller caller,String name,String contentType,InputStream input);
    List<Info> getAll(Caller caller,List<Long> ids);
    default Info get(Caller caller,long id) { return getAll(caller,List.of(id)).getFirst(); }
    /** 读取指定业务字段当前绑定的有效附件元信息（调用方已完成业务读授权）。 */
    List<Info> listReferenced(Field field);
    /** 按文件 ID 批量解析可见附件元信息（跳过已删除或不存在记录，供业务列表回显封面使用）。 */
    Map<Long,Info> resolvePublic(Collection<Long> ids);

    /** 三种变更均须参与业务方的数据库事务。 */
    void bind(Caller caller,Field field,long id);
    void unbind(Caller caller,Field field,long id);
    void replaceReferences(Caller caller,Field field,Set<Long> ids);
}
