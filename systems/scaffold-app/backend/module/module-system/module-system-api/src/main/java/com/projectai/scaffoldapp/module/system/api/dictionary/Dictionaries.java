package com.projectai.scaffoldapp.module.system.api.dictionary;

import com.projectai.scaffoldapp.module.system.api.Actor;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** 字段键由模块、资源、字段三段组成。调用方先完成自己的资源鉴权。 */
public interface Dictionaries {
    record Option(String value, String label, String parent, String color, Integer sort, Boolean enabled, String remark) {}
    record View(String field, String code, String structure, String version, String defaultValue, List<Option> items) {
        public View { items = List.copyOf(items); }

        public String label(String value) {
            return items.stream().filter(i -> i.value().equals(value)).findFirst().map(Option::label).orElse(value);
        }
    }

    List<View> options(Actor actor, List<String> fields);

    /**
     * 在消费模块的写事务中、锁业务行前调用。oldValues 在锁定字典后读取数据库旧值并锁定业务行。
     * 只允许保留真实存在的停用值。多字段写必须一次提交全部改选字段。
     */
    void validate(Map<String, List<String>> requested, Supplier<Map<String, Set<String>>> oldValues);

    /** 仅由受信任模块在接入或退场时调用，要求管理员和版本核验。 */
    void bind(Actor actor, String dictId, String version, String field, String reason);
    void unbind(Actor actor, String dictId, String version, String field, String reason);
}
