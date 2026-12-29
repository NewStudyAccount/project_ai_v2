package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import org.springframework.stereotype.Component;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.api.Access.*;
import com.projectai.scaffoldapp.module.system.api.Extension.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Component
public class Catalog implements ResourceAccess {
    public static final Set<String> ADMIN_ONLY=Set.of("sys.member.add","sys.member.status","sys.member.grant",
        "sys.role.write","sys.role.grant","sys.menu.write","sys.dictionary.write",
        "oss.storage.read","oss.storage.write");
    public static final Set<String> BASE=Set.of("sys.home.read","sys.profile.read");
    public static final Set<String> ESSENTIAL=Set.of("member","role","menu","home","profile");
    public static boolean builtin(String code) {
        return "ADMIN".equalsIgnoreCase(code) || "DEFAULT".equalsIgnoreCase(code);
    }
    public List<String> activePermissions(org.springframework.jdbc.core.JdbcTemplate db) {
        return db.queryForList("SELECT code FROM sys_permission WHERE lifecycle='ACTIVE' ORDER BY code",String.class)
            .stream().filter(this::enabled).toList();
    }
    public static final String FORMAT="[a-z][a-z0-9_]{0,63}(\\.[a-z][a-z0-9_]{0,63}){2}";
    private final Map<String,Extension> modules=new HashMap<>();
    private final Map<String,Page> pages=new LinkedHashMap<>();
    private final Map<String,Operation> operations=new HashMap<>();
    private final Map<String,Resolver> resolvers=new HashMap<>();
    private final Map<String,List<String>> interfaces=new HashMap<>();

    public Catalog(List<Extension> extensions) {
        system("home","首页");
        system("profile","个人信息");
        system("member","成员管理");
        system("role","角色管理");
        system("permission","权限目录");
        system("menu","菜单管理");
        system("dictionary","数据字典");
        system("audit","操作审计");
        ADMIN_ONLY.stream().filter(code -> code.startsWith("sys."))
            .forEach(code -> operations.put(code,new Operation(code,code.split("\\.")[1],Set.of())));
        for (var ext:extensions) {
            String m=ext.module();
            check(m.matches("[a-z][a-z0-9_]{0,63}") && !m.equals("sys") && modules.putIfAbsent(m,ext)==null,409);
            ext.resolvers().forEach((name,r) -> check(name.startsWith(m+".") && r!=null && resolvers.putIfAbsent(name,r)==null,409));
            for (var p:ext.pages()) check(p.query().startsWith(m+".") && pages.putIfAbsent(p.key(),p)==null,409);
            for (var o:ext.operations()) {
                check(o.code().matches(FORMAT) && o.code().length()<=100 && o.code().startsWith(m+".")
                    && (o.page()==null || pages.containsKey(o.page())) && operations.putIfAbsent(o.code(),o)==null,409);
                for (String type:o.ranges()) check(Set.of("SELF","ALL").contains(type) || resolvers.containsKey(type),409);
            }
            for (var p:ext.pages()) check(operations.containsKey(p.query()) && p.key().equals(operations.get(p.query()).page()),409);
            for (var r:ext.roles()) check(!builtin(r.code()) && Collections.disjoint(ADMIN_ONLY,r.permissions())
                && operations.keySet().containsAll(r.permissions()),409);
        }
    }
    public void validateRoles(java.util.function.Function<String,Set<String>> fixed) {
        for (var ext:modules.values()) if (ext.enabled()) {
            for (var role:ext.roles()) check(role.permissions().equals(fixed.apply(role.code())),409);
        }
    }

    private void system(String key,String title) {
        String code="sys."+key+".read";
        pages.put(key,new Page(key,title,code,""));
        operations.put(code,new Operation(code,key,Set.of()));
    }
    public Collection<Page> pages() { return List.copyOf(pages.values()); }
    public Page page(String key) { return pages.get(key); }
    public Operation operation(String code) { return operations.get(code); }
    public boolean enabled(String code) {
        var module=modules.get(code.split("\\.")[0]);
        return module==null || module.enabled();
    }
    public boolean query(String code) { return pages.values().stream().anyMatch(p -> p.query().equals(code)); }
    public Set<String> ranges(String code) {
        var op=operations.get(code);
        return op==null ? Set.of() : op.ranges();
    }
    public boolean valid(String code,Scope s) {
        var allowed=ranges(code);
        if (allowed.isEmpty()) return "ALL".equals(s.scopeType()) && "".equals(s.scopeTarget());
        if (!allowed.contains(s.scopeType())) return false;
        var resolver=resolvers.get(s.scopeType());
        return resolver==null ? "".equals(s.scopeTarget()) : resolver.valid(s.scopeTarget());
    }
    public void lock(Scope s) {
        var resolver=resolvers.get(s.scopeType());
        if (resolver!=null) resolver.lock(s.scopeTarget());
    }
    public boolean covers(Identity who,String code,long owner,Object resource) {
        if (resource==null || operation(code)==null || !enabled(code)) return false;
        if (who.admin() && who.has(code)) return true;
        for (var s:who.scopes(code)) {
            if (!valid(code,s)) continue;
            if (switch(s.scopeType()) {
                case "ALL" -> true;
                case "SELF" -> owner==who.memberId();
                default -> resolvers.get(s.scopeType()).covers(s.scopeTarget(),resource);
            }) return true;
        }
        return false;
    }
    public void bind(String code,String endpoint) {
        var entries=interfaces.computeIfAbsent(code,k -> new ArrayList<>());
        check(!entries.contains(endpoint),409);
        entries.add(endpoint);
    }
    public List<String> endpoints(String code) { return List.copyOf(interfaces.getOrDefault(code,List.of())); }
}
