package com.projectai.scaffoldapp.module.system.api.dictionary;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 每个已绑定字段由所属模块提供，引用查询使用当前事务，仅查询自己的表。 */
public interface DictionaryField {
    String field();
    String permission();
    List<String> positions();

    /** 按字典值返回该资源下所有引用记录的主键（包括停用记录）。失败必须抛出异常。 */
    Map<String, Set<Long>> references();
}
