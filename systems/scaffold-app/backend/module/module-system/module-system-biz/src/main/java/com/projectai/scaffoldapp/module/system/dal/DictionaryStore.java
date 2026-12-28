package com.projectai.scaffoldapp.module.system.dal;

import com.projectai.scaffoldapp.module.system.api.dictionary.Dictionaries.Option;
import java.util.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.localId;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 字典头与项按批读取，所有逻辑引用由系统模块在事务内核对。 */
@Repository
public class DictionaryStore {
    public record Head(String id, String code, String name, String origin, String structure, String description,
                       boolean enabled, String defaultItemId, String version) {
        public boolean builtin() { return "SYSTEM".equals(origin); }
    }
    public record Entry(String id, Option option) {}
    public record Binding(String field, String dictId) {}
    private final JdbcTemplate db;

    public DictionaryStore(JdbcTemplate db) { this.db = db; }

    private Head head(ResultSet rs, int index) throws SQLException {
        return new Head(rs.getString("id"), rs.getString("dict_code"), rs.getString("name"),
                rs.getString("origin"), rs.getString("structure_type"), rs.getString("description"),
                rs.getBoolean("enabled"), rs.getString("default_item_id"), rs.getString("row_version"));
    }

    public List<Head> list(String origin, String q, long cursor, int size) {
        return db.query("""
                SELECT * FROM sys_dict_type WHERE retired_at IS NULL AND id>?
                    AND (? IS NULL OR origin=?) AND (LOCATE(?,name)>0 OR LOCATE(?,dict_code)>0)
                ORDER BY id LIMIT ?
                """, this::head, cursor, origin, origin, q, q, size);
    }

    public List<Head> all() {
        return db.query("SELECT * FROM sys_dict_type WHERE retired_at IS NULL ORDER BY id", this::head);
    }

    private String marks(Collection<?> values) { return String.join(",", Collections.nCopies(values.size(), "?")); }

    public List<Head> heads(Collection<String> ids, boolean shared) {
        if (ids.isEmpty()) return List.of();
        return db.query("SELECT * FROM sys_dict_type WHERE retired_at IS NULL AND id IN (" + marks(ids)
                + ") ORDER BY id" + (shared ? " FOR SHARE" : ""), this::head, ids.stream().mapToLong(id -> localId(id)).boxed().toArray());
    }

    public Head lock(long id) {
        return db.query("SELECT * FROM sys_dict_type WHERE id=? AND retired_at IS NULL FOR UPDATE", this::head, id)
                .stream().findFirst().orElseThrow(() -> new com.projectai.scaffoldapp.common.core.exception.Problem(404));
    }

    public List<Binding> bindings() {
        return db.query("""
                SELECT CONCAT(module_code,'.',resource_code,'.',field_code),dict_id FROM sys_dict_binding ORDER BY id
                """, (rs,n) -> new Binding(rs.getString(1),rs.getString(2)));
    }

    public Map<String,String> resolve(Collection<String> fields,boolean shared) {
        var terms=new ArrayList<String>();
        var args=new ArrayList<String>();
        for (String field:fields) {
            String[] parts=field.split("[.]",-1);
            if (parts.length!=3) throw new com.projectai.scaffoldapp.common.core.exception.Problem(403);
            terms.add("(?,?,?)");
            Collections.addAll(args,parts);
        }
        var map=new HashMap<String,String>();
        db.query("""
                SELECT CONCAT(module_code,'.',resource_code,'.',field_code),dict_id FROM sys_dict_binding
                WHERE (module_code,resource_code,field_code) IN (
                """ + String.join(",",terms) + ") ORDER BY id" + (shared?" FOR SHARE":""),
                rs -> {map.put(rs.getString(1),rs.getString(2));},args.toArray());
        return map;
    }

    public void bind(String id, String dictId, String key) {
        String[] parts=key.split("[.]");
        db.update("""
                INSERT INTO sys_dict_binding(id,dict_id,module_code,resource_code,field_code,created_at)
                VALUES(?,?,?,?,?,UTC_TIMESTAMP(6))
                """,localId(id),localId(dictId),parts[0],parts[1],parts[2]);
    }

    public int unbind(String id, String field) {
        return db.update("DELETE FROM sys_dict_binding WHERE dict_id=? AND CONCAT(module_code,'.',resource_code,'.',field_code)=?",localId(id),field);
    }

    public Map<String,List<Entry>> entries(Collection<String> ids) {
        return entries(ids,false);
    }

    public Map<String,List<Entry>> entries(Collection<String> ids,boolean shared) {
        Map<String,List<Entry>> result=new LinkedHashMap<>();
        if (ids.isEmpty()) return result;
        db.query("""
                SELECT i.*,p.item_value AS parent_value FROM sys_dict_item i
                LEFT JOIN sys_dict_item p ON p.id=i.parent_id AND p.dict_id=i.dict_id AND p.retired_at IS NULL
                WHERE i.retired_at IS NULL AND i.dict_id IN (
                """ + marks(ids) + ") ORDER BY i.sort_no,i.item_value" + (shared?" FOR SHARE":""), rs -> {
            String parent=rs.getString("parent_value");
            if (parent==null && rs.getString("parent_id")!=null) throw new IllegalStateException("孤立字典项");
            var option=new Option(rs.getString("item_value"),rs.getString("label"),parent,
                    rs.getString("color"),rs.getInt("sort_no"),rs.getBoolean("enabled"),rs.getString("remark"));
            result.computeIfAbsent(rs.getString("dict_id"),k -> new ArrayList<>()).add(new Entry(rs.getString("id"),option));
        },ids.stream().mapToLong(id -> localId(id)).boxed().toArray());
        return result;
    }

    public boolean orphaned() {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM sys_dict_item i LEFT JOIN sys_dict_type t ON i.dict_id=t.id
                  WHERE t.id IS NULL OR (t.retired_at IS NOT NULL AND i.retired_at IS NULL))
                """,Boolean.class));
    }

    private static Long nullableId(String value) {
        return value==null ? null : localId(value);
    }

    public void create(Head h) {
        db.update("""
                INSERT INTO sys_dict_type(id,dict_code,name,origin,structure_type,description,enabled,default_item_id,created_at,updated_at)
                VALUES(?,?,?,'BUSINESS',?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,localId(h.id()),h.code(),h.name(),h.structure(),h.description(),h.enabled(),nullableId(h.defaultItemId()));
    }

    public void update(Head h, boolean retire) {
        db.update("""
                UPDATE sys_dict_type SET name=?,description=?,enabled=?,default_item_id=?,row_version=row_version+1,
                    retired_at=IF(?,UTC_TIMESTAMP(6),NULL),updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """,h.name(),h.description(),!retire && h.enabled(),nullableId(h.defaultItemId()),retire,localId(h.id()));
    }

    public void save(String id, List<Entry> before, List<Entry> after) {
        var next=new HashMap<String,String>();
        after.forEach(e -> next.put(e.option().value(),e.id()));
        var old=new HashMap<String,Entry>();
        for (var e:before) {
            old.put(e.id(),e);
            if (!next.containsKey(e.option().value())) {
                db.update("UPDATE sys_dict_item SET enabled=0,retired_at=UTC_TIMESTAMP(6),updated_at=UTC_TIMESTAMP(6) WHERE id=?",localId(e.id()));
            }
        }
        var inserts=new ArrayList<Object[]>();
        for (var e:after) {
            var o=e.option();
            String parent=next.get(o.parent());
            if (!old.containsKey(e.id())) {
                inserts.add(new Object[]{localId(e.id()),localId(id),nullableId(parent),o.value(),o.label(),o.color(),o.sort(),o.enabled(),o.remark()});
            } else if (!old.get(e.id()).equals(e)) {
                db.update("""
                        UPDATE sys_dict_item SET parent_id=?,label=?,color=?,sort_no=?,enabled=?,remark=?,updated_at=UTC_TIMESTAMP(6)
                        WHERE id=? AND dict_id=?
                        """,nullableId(parent),o.label(),o.color(),o.sort(),o.enabled(),o.remark(),localId(e.id()),localId(id));
            }
        }
        if (!inserts.isEmpty()) db.batchUpdate("""
                INSERT INTO sys_dict_item(id,dict_id,parent_id,item_value,label,color,sort_no,enabled,remark,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,inserts);
    }
}
