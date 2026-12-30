package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.module.system.dal.DictionaryStore.*;
import com.projectai.scaffoldapp.module.system.api.dictionary.Dictionaries.Option;
import java.util.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

final class DictionaryRules {
    private static final Set<String> COLORS=Set.of("red","amber","green","blue","violet","gray");
    private final Map<String,Entry> index=new HashMap<>();
    private final Set<String> parents=new HashSet<>();

    static String code(String value) {
        String code=required(value,64);
        check(code.matches("[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)*") && !code.equals("system") && !code.startsWith("system."),400);
        return code;
    }

    static String optional(String value) {
        check(value==null || value.length()<=160,400);
        return value==null ? null : value.strip();
    }

    static Option normalize(Option input) {
        check(input!=null && input.value()!=null && input.value().matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,63}"),400);
        String color=input.color()==null?"blue":input.color();
        int sort=input.sort()==null?0:input.sort();
        check(COLORS.contains(color) && sort>=0 && sort<=9999,400);
        return new Option(input.value(),required(input.label(),32),input.parent(),color,sort,
                input.enabled()==null || input.enabled(),optional(input.remark()));
    }

    DictionaryRules(String structure,List<Entry> entries) {
        check(entries.size()<=500 && ("FLAT".equals(structure) || "TREE".equals(structure)),400);
        Set<List<String>> names=new HashSet<>();
        for (var entry:entries) {
            var item=entry.option();
            check(normalize(item).equals(item),400);
            check(index.putIfAbsent(item.value(),entry)==null,409);
            check(names.add(List.of(Objects.toString(item.parent(),""),item.label())),409);
            if (item.parent()!=null) {
                check("TREE".equals(structure),400);
                parents.add(item.parent());
            }
        }
        for (var item:index.values()) active(item.option().value());
    }

    boolean active(String value) {
        boolean enabled=true;
        int depth=0;
        for (String key=value;key!=null;) {
            var entry=index.get(key);
            check(entry!=null && ++depth<=3,409);
            enabled &= entry.option().enabled();
            key=entry.option().parent();
        }
        return enabled;
    }

    boolean leaf(String value) { return index.containsKey(value) && !parents.contains(value); }

    String defaultValue(String id) {
        if (id==null) return null;
        var entry=index.values().stream().filter(e -> e.id().equals(id)).findFirst()
                .orElseThrow(() -> new com.projectai.scaffoldapp.common.core.exception.Problem(409));
        String value=entry.option().value();
        check(leaf(value) && active(value),409);
        return value;
    }
}
