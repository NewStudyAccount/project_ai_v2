package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.stereotype.Service;
import com.projectai.scaffoldapp.module.system.api.Extension.Page;
import com.projectai.scaffoldapp.common.web.Pages;

@Service
public class Menus {
    private final JdbcTemplate db;
    private final Catalog catalog;
    private final Changes changes;
    private final DateTimeIdGenerator ids;

    public Menus(JdbcTemplate db,Catalog catalog,Changes changes,DateTimeIdGenerator ids) {
        this.db=db; this.catalog=catalog; this.changes=changes; this.ids=ids;
    }

    public record Node(String id,String parentId,String name,String nodeType,String routeKey,String owner,
                       String permissionCode,String icon,int sortNo,boolean visible) {}
    private List<Node> nodes() {
        return db.query("""
            SELECT id,parent_id,name,node_type,route_key,owner_route_key,permission_code,icon,sort_no,visible
              FROM sys_menu ORDER BY sort_no,permission_code,id
            """,(rs,n) -> new Node(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
            rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getInt(9),rs.getBoolean(10)));
    }
    public long version() {
        return db.queryForObject("SELECT menu_version FROM sys_policy WHERE singleton=1",Long.class);
    }
    public enum View { NAVIGATION, MANAGEMENT, GRANT }
    public List<Map<String,Object>> tree(View view,Access.Identity who,boolean editable,boolean adminRole) {
        return tree(view,who,editable,adminRole,false);
    }
    public List<Map<String,Object>> tree(View view,Access.Identity who,boolean editable,boolean adminRole,boolean initial) {
        var all=new ArrayList<>(nodes());
        Set<String> active=new HashSet<>(db.queryForList("SELECT code FROM sys_permission WHERE lifecycle='ACTIVE'",String.class));
        if (view==View.GRANT) {
            for (Page page:catalog.pages()) if (all.stream().noneMatch(n -> page.key().equals(n.routeKey()))) {
                if (all.stream().noneMatch(n -> "detached".equals(n.id())))
                    all.add(new Node("detached",null,"未挂载菜单的页面","DIRECTORY",null,null,null,null,0,false));
                all.add(new Node("page-"+page.key(),"detached",page.name(),"PAGE",page.key(),null,null,page.icon(),0,false));
            }
            if (adminRole) for (String code:catalog.activePermissions(db)) {
                if (catalog.query(code)) continue;
                var op=catalog.operation(code);
                if (op!=null && op.page()!=null && all.stream().noneMatch(n -> code.equals(n.permissionCode()))) {
                    all.add(new Node("fixed-"+code,null,permissionName(code),"BUTTON",null,op.page(),code,null,0,false));
                }
            }
        }
        Map<String,List<Map<String,Object>>> branches=new LinkedHashMap<>();
        Map<String,String> pageIds=new HashMap<>();
        for (Node n:all) if (n.routeKey()!=null) pageIds.put(n.routeKey(),n.id());
        for (Node n:all) {
            boolean button=n.nodeType().equals("BUTTON");
            var page=n.routeKey()==null ? null : catalog.page(n.routeKey());
            var code=page==null?n.permissionCode():page.query();
            if (view==View.NAVIGATION && (button || !n.visible() || page!=null &&
                (!catalog.enabled(code) || !who.has(code)))) continue;
            String parent=button?pageIds.get(n.owner()):n.parentId();
            if (button && parent==null) continue;
            Map<String,Object> item=new LinkedHashMap<>();
            if (n.id().matches("[1-9][0-9]{17}")) item.put("id",n.id());
            else item.put("treeKey",n.id());
            item.put("name",n.name()); item.put("sortNo",n.sortNo());
            item.put("nodeType",n.nodeType()); item.put("visible",n.visible());
            if (n.icon()!=null) item.put("icon",n.icon());
            if (n.parentId()!=null && !"detached".equals(n.parentId())) item.put("parentId",n.parentId());
            if (page!=null) item.put("routeKey",page.key());
            if (button) item.put(parent.matches("[1-9][0-9]{17}")?"pageId":"pageKey",parent);
            if (code!=null) {
                item.put("permissionCode",code);
                boolean locked=Catalog.ADMIN_ONLY.contains(code);
                item.put("adminOnly",locked);
                if (view==View.GRANT) {
                    String why=initial && Catalog.BASE.contains(code)?"基础功能":locked?"管理员专用":!active.contains(code)||!catalog.enabled(code)?"已停用":!editable?"只读":"";
                    item.put("selectable",why.isEmpty());
                    item.put("lockedReason",why);
                    item.put("scopes",catalog.ranges(code));
                }
            }
            item.put("children",branches.computeIfAbsent(n.id(),k -> new ArrayList<>()));
            branches.computeIfAbsent(parent,k -> new ArrayList<>()).add(item);
        }
        var roots=branches.getOrDefault(null,new ArrayList<>());
        if (view==View.NAVIGATION) prune(roots);
        return roots;
    }

    @SuppressWarnings("unchecked")
    private void prune(List<Map<String,Object>> items) {
        items.removeIf(item -> {
            var children=(List<Map<String,Object>>)item.get("children");
            prune(children);
            return children.isEmpty() && "DIRECTORY".equals(item.get("nodeType"));
        });
    }

    public Map<String,Object> management(Actor actor) {
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("items",tree(View.MANAGEMENT,actor.identity(),false,false));
        result.put("version",""+version());
        if (actor.admin()) {
            var all=nodes();
            result.put("pages",catalog.pages().stream().filter(p -> catalog.enabled(p.query())
                && all.stream().noneMatch(n -> p.key().equals(n.routeKey()))).toList());
        }
        return result;
    }

    private String permissionName(String code) {
        return db.queryForObject("SELECT name FROM sys_permission WHERE code=?",String.class,code);
    }

    private List<Map<String,Object>> references(String code) {
        return db.query("""
            SELECT DISTINCT r.id,r.code,r.name,r.role_type,r.enabled
              FROM sys_role r JOIN sys_role_rule g ON r.id=g.role_id WHERE g.permission_code=? ORDER BY r.id
            """,(rs,n) -> Map.of("id",rs.getString(1),"code",rs.getString(2),"name",rs.getString(3),
                "roleType",rs.getString(4),"enabled",rs.getBoolean(5)),code);
    }

    private List<Map<String,Object>> permissionRoles(String code,String lifecycle) {
        var list = new ArrayList<>(references(code));
        if ("ACTIVE".equals(lifecycle) && catalog.enabled(code)) {
            var admins = db.query("""
                SELECT id,code,name,role_type,enabled FROM sys_role
                WHERE code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
                """, (rs,n) -> Map.<String,Object>of("id",rs.getString(1),"code",rs.getString(2),"name",rs.getString(3),
                    "roleType",rs.getString(4),"enabled",rs.getBoolean(5)));
            for (var admin : admins) {
                if (list.stream().noneMatch(r -> admin.get("id").equals(r.get("id")))) list.add(0, admin);
            }
        }
        return list;
    }

    public Object permissions(String name,String code,String routeKey,Boolean adminOnly,String cursor,int limit) {
        var nodes=nodes();
        var rows=db.query("SELECT code,name,origin,lifecycle,sensitivity FROM sys_permission WHERE code>? ORDER BY code",
            (rs,n) -> {
                Map<String,Object> p=new LinkedHashMap<>();
                String c=rs.getString(1);
                p.put("code",c); p.put("name",rs.getString(2)); p.put("origin",rs.getString(3));
                p.put("lifecycle",rs.getString(4)); p.put("sensitivity",rs.getString(5));
                p.put("adminOnly",Catalog.ADMIN_ONLY.contains(c));
                var op=catalog.operation(c);
                if (op!=null && op.page()!=null) p.put("routeKey",op.page());
                for (Node node:nodes) {
                    var page=node.routeKey()==null?null:catalog.page(node.routeKey());
                    if (c.equals(node.permissionCode()) || page!=null && c.equals(page.query())) {
                        p.put("menuId",node.id());
                        p.put("routeKey",node.owner()==null?node.routeKey():node.owner());
                    }
                }
                return p;
            },cursor==null?"":cursor).stream().filter(p -> (name==null||p.get("name").toString().contains(name))
              && (code==null||p.get("code").toString().contains(code)) && (routeKey==null||routeKey.equals(p.get("routeKey")))
              && (adminOnly==null||adminOnly.equals(p.get("adminOnly")))).limit(size(limit)+1).toList();
        var page=Pages.page(rows,limit,p -> p.get("code").toString());
        for (var p:page.items()) {
            String c=p.get("code").toString();
            p.put("roles",permissionRoles(c,p.get("lifecycle").toString())); p.put("interfaces",catalog.endpoints(c)); p.put("scopes",catalog.ranges(c));
        }
        return page;
    }

    public record Input(String nodeType,String name,String parentId,String routeKey,String icon,Boolean visible,
                        Integer sortNo,String pageId,String permissionCode,String reason) {}

    private Node find(List<Node> all,String id) {
        return all.stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow(() -> new Problem(404));
    }

    private void validate() {
        var all=nodes();
        Set<String> visible=new HashSet<>();
        for (var n:all) {
            if (n.owner()!=null) continue;
            var seen=new HashSet<String>();
            var current=n;
            boolean show=n.visible();
            while (current.parentId()!=null) {
                check(seen.add(current.id()),409);
                current=find(all,current.parentId());
                check("DIRECTORY".equals(current.nodeType()),400);
                show &= current.visible();
            }
            if (show && n.routeKey()!=null) visible.add(n.routeKey());
        }
        check(visible.containsAll(Catalog.ESSENTIAL),409);
    }

    public Map<String,Object> save(Actor actor,String etag,String id,Input input,boolean delete) {
        if (id!=null) localId(id);
        String action=delete?"menu.delete":id==null?"menu.add":"menu.edit";
        return changes.write(actor,"sys.menu.write",action,"menu",id==null?"new":id,input.reason(),() -> {
            // 锁定菜单集合，保证目录删除、移动防环与版本更新串行一致
            db.queryForList("SELECT id FROM sys_menu ORDER BY id FOR UPDATE",Long.class);
            var all=nodes();
            var old=id==null?null:find(all,id);
            long version=version();
            match(etag,version);
            long key=id==null?ids.nextId():localId(id);
            Map<String,Object> detail=new LinkedHashMap<>(), reply=new LinkedHashMap<>(result(key,version+1));
            if (old!=null) detail.put("before",old);
            if (delete) {
                if (old.permissionCode()!=null) removeButton(old.permissionCode(),detail);
                else check(all.stream().noneMatch(n -> id.equals(n.parentId())),409);
                db.update("DELETE FROM sys_menu WHERE id=?",key);
            } else {
                var name=required(input.name(),80);
                check(input.sortNo()!=null,400);
                String type=old==null?required(input.nodeType(),16):old.nodeType();
                if (old!=null) check(input.nodeType()==null && input.routeKey()==null && !"BUTTON".equals(type),400);
                if ("BUTTON".equals(type)) {
                    button(key,input,name,all,detail);
                    reply.put("permissionCode",input.permissionCode()); reply.put("pageId",input.pageId());
                } else {
                    check(input.permissionCode()==null && input.pageId()==null && input.visible()!=null,400);
                    var parent=input.parentId()==null?null:localId(input.parentId());
                    check(input.icon()==null||input.icon().length()<=64,400);
                    if (parent!=null) check(parent!=key && find(all,input.parentId()).nodeType().equals("DIRECTORY"),400);
                    if (old==null) {
                        boolean page="PAGE".equals(type);
                        check(page || "DIRECTORY".equals(type),400);
                        var route=page?catalog.page(input.routeKey()):null;
                        check(page?route!=null && catalog.enabled(route.query()):input.routeKey()==null,400);
                        db.update("""
                            INSERT INTO sys_menu(id,parent_id,module_code,name,node_type,route_key,icon,sort_no,visible)
                            VALUES(?,?,?,?,?,?,?,?,?)
                            """,key,parent,page?route.query().split("\\.")[0]:"sys",name,type,input.routeKey(),
                            input.icon(),input.sortNo(),input.visible());
                    } else db.update("UPDATE sys_menu SET name=?,parent_id=?,icon=?,sort_no=?,visible=? WHERE id=?",
                        name,parent,input.icon(),input.sortNo(),input.visible(),key);
                }
                detail.put("after",find(nodes(),""+key));
                reply.put("nodeType",type); reply.put("name",name); reply.put("sortNo",input.sortNo());
            }
            validate();
            check(db.update("UPDATE sys_policy SET menu_version=menu_version+1 WHERE singleton=1 AND menu_version=?",version)==1,412);
            return new Changes.Changed<>(reply,""+key,detail);
        });
    }

    private void button(long id,Input input,String name,List<Node> all,Map<String,Object> detail) {
        check(input.parentId()==null && input.icon()==null && input.visible()==null && input.routeKey()==null,400);
        String code=required(input.permissionCode(),100);
        check(code.matches(Catalog.FORMAT) && code.equals(input.permissionCode()),400);
        localId(input.pageId());
        var page=find(all,input.pageId());
        check("PAGE".equals(page.nodeType()),400);
        String[] parts=code.split("\\.");
        var existing=db.queryForList("SELECT origin,lifecycle FROM sys_permission WHERE code=? FOR UPDATE",code);
        check(all.stream().noneMatch(n -> code.equals(n.permissionCode())),409);
        if (existing.isEmpty()) {
            long permissionId=ids.nextId();
            db.update("""
                INSERT INTO sys_permission(id,code,origin,module_code,name,resource_code,action_code)
                VALUES(?,?,'MENU',?,?,?,?)
                """,permissionId,code,parts[0],name,parts[1],parts[2]);
            detail.put("origin","MENU");
        } else {
            var op=catalog.operation(code);
            check("CODE".equals(existing.getFirst().get("origin")) && "ACTIVE".equals(existing.getFirst().get("lifecycle"))
                && op!=null && !catalog.query(code) && page.routeKey().equals(op.page()) && catalog.enabled(code),400);
            if (Catalog.ADMIN_ONLY.contains(code)) check(name.equals(permissionName(code)),400);
            detail.put("origin","CODE");
        }
        db.update("""
            INSERT INTO sys_menu(id,module_code,name,node_type,owner_route_key,permission_code,sort_no,visible)
            VALUES(?,?,?,'BUTTON',?,?,?,0)
            """,id,parts[0],name,page.routeKey(),code,input.sortNo());
    }

    private void removeButton(String code,Map<String,Object> detail) {
        String origin=db.queryForObject("SELECT origin FROM sys_permission WHERE code=? FOR UPDATE",String.class,code);
        detail.put("origin",origin);
        var conflicts=references(code).stream().filter(r ->
            !Catalog.ADMIN_ONLY.contains(code) || !"ADMIN".equals(r.get("code"))).toList();
        if (!conflicts.isEmpty()) throw new Problem(409,conflicts);
        if ("MENU".equals(origin)) {
            check(catalog.operation(code)==null && catalog.endpoints(code).isEmpty(),409);
            db.update("DELETE FROM sys_permission WHERE code=?",code);
        }
    }
}
