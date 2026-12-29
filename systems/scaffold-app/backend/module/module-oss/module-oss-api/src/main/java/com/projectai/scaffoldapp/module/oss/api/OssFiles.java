package com.projectai.scaffoldapp.module.oss.api;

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

    /** 三种变更均须参与业务方的数据库事务。 */
    void bind(Caller caller,Field field,long id);
    void unbind(Caller caller,Field field,long id);
    void replaceReferences(Caller caller,Field field,Set<Long> ids);
}
