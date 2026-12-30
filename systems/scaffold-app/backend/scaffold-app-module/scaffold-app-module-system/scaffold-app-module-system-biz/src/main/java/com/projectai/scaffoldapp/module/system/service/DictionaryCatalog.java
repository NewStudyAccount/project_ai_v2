package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.module.system.api.dictionary.DictionaryField;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Component
public class DictionaryCatalog {
    private record Builtin(String code, String name, String field, List<String> expected) implements DictionaryField {
        public String permission() { return field.substring(0,field.lastIndexOf('.'))+".read"; }
        public List<String> positions() {
            return switch(code) {
                case "system.member_status" -> List.of("成员管理 / 状态筛选","成员管理 / 成员状态");
                case "system.role_type" -> List.of("角色管理 / 角色类型");
                case "system.sensitivity" -> List.of("权限目录 / 风险等级");
                case "system.node_type" -> List.of("菜单管理 / 类型","菜单管理 / 菜单表单");
                case "system.audit_outcome" -> List.of("操作审计 / 结果筛选","操作审计 / 操作结果");
                default -> throw new IllegalStateException(code);
            };
        }
        public Map<String,Set<Long>> references() { throw new UnsupportedOperationException("内置字段不统计"); }
    }
    private static final List<Builtin> BUILTINS=List.of(
            new Builtin("system.member_status","成员状态","sys.member.enabled",List.of("true 启用 green", "false 停用 gray")),
            new Builtin("system.role_type","角色类型","sys.role.roleType",List.of("SYSTEM 系统角色 violet", "CUSTOM 自定义角色 blue", "MODULE 模块角色 green")),
            new Builtin("system.sensitivity","权限风险等级","sys.permission.sensitivity",List.of("NORMAL 普通 blue", "SENSITIVE 敏感 amber")),
            new Builtin("system.node_type","菜单节点类型","sys.menu.nodeType",List.of("DIRECTORY 目录 gray", "PAGE 页面 blue", "BUTTON 按钮 violet")),
            new Builtin("system.audit_outcome","审计结果","sys.audit.outcome",List.of("SUCCESS 成功 green", "DENIED 已拒绝 amber", "FAILED 失败 red")));

    private final Map<String,DictionaryField> fields=new HashMap<>();

    public DictionaryCatalog(List<DictionaryField> consumers) {
        BUILTINS.forEach(b -> fields.put(b.field(),b));
        for (var c:consumers) {
            check(c.field().matches("[a-z][a-z0-9_]{0,63}[.][a-z][a-z0-9_]{0,63}[.][a-zA-Z][a-zA-Z0-9_]{0,63}"),409);
            check(c.permission().matches(Catalog.FORMAT) && fields.putIfAbsent(c.field(),c)==null,409);
        }
    }

    DictionaryField field(String key) { return fields.get(key); }
    boolean builtin(String field) { return fields.get(field) instanceof Builtin; }

    static void verify(DictionaryStore store) {
        var heads=store.all();
        var bindings=store.bindings();
        check(!store.orphaned() && heads.stream().filter(Head::builtin).count()==BUILTINS.size(),409);
        var ids=new HashSet<String>();
        var byId=store.entries(heads.stream().map(Head::id).toList());
        for (var h:heads) {
            ids.add(h.id());
            var entries=byId.getOrDefault(h.id(),List.of());
            new DictionaryRules(h.structure(),entries).defaultValue(h.defaultItemId());
            if (!h.builtin()) {
                DictionaryRules.code(h.code());
                continue;
            }
            var b=BUILTINS.stream().filter(d -> d.code().equals(h.code())).findFirst().orElseThrow();
            check(h.name().equals(b.name()) && h.enabled() && h.defaultItemId()==null && h.structure().equals("FLAT")
                    && entries.size()==b.expected().size() && bindings.contains(new Binding(b.field(),h.id()))
                    && bindings.stream().filter(x -> x.dictId().equals(h.id())).count()==1,409);
            for (int i=0;i<entries.size();i++) {
                var o=entries.get(i).option();
                check(o.enabled() && o.sort()==10*(i+1)
                        && b.expected().get(i).equals(o.value()+" "+o.label()+" "+o.color()),409);
            }
        }
        check(bindings.stream().allMatch(b -> ids.contains(b.dictId())),409);
    }
}
