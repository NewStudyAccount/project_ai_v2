package com.projectai.scaffoldapp.module.oss.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.scaffoldapp.module.oss.dal.OssStore;
import com.projectai.scaffoldapp.module.system.api.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@Service
public class FileQueries {
    private final JdbcTemplate db;
    private final OssStore store;
    private final DisplayNames names;
    private final OssAccess access;
    private final ObjectStorage objects;

    public FileQueries(OssStore store,DisplayNames names,OssAccess access,ObjectStorage objects) {
        this.store=store; db=store.jdbc(); this.names=names; this.access=access; this.objects=objects;
    }
    public enum Type { IMAGE, DOCUMENT, ARCHIVE }
    public enum State { TEMPORARY, PERMANENT, REFERENCED }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(String id,String version,String originalName,String storageId,String storageName,String objectKey,
            String url,String extension,String contentType,long fileSize,String fileType,String state,String uploaderId,
            String uploaderName,Instant createdAt,Instant expireAt,int referenceCount) {}
    private record Row(OssStore.FileRow file,String storage,String base,String type,String state,int refs) {}
    private static final RowMapper<Row> ROW=(r,n)->new Row(OssStore.FILE.mapRow(r,n),r.getString("storage_name"),
        r.getString("public_url"),r.getString("kind"),r.getString("view_state"),r.getInt("refs"));
    private static final String SOURCE="""
        FROM (
          SELECT x.*,CASE WHEN x.status='TEMPORARY' THEN 'TEMPORARY'
                   WHEN x.refs>0 THEN 'REFERENCED' ELSE 'PERMANENT' END AS view_state
          FROM (
            SELECT f.*,s.name AS storage_name,s.public_url,
              (SELECT COUNT(*) FROM oss_file_reference r WHERE r.file_id=f.id) AS refs,
              CASE WHEN f.extension IN ('jpg','jpeg','png','webp') THEN 'IMAGE'
                   WHEN f.extension IN ('zip','rar','7z') THEN 'ARCHIVE' ELSE 'DOCUMENT' END AS kind
            FROM oss_file f JOIN oss_storage s ON s.id=f.storage_id
            WHERE f.status IN ('ACTIVE','TEMPORARY')
        """;
    private static final String END=") x) v WHERE 1=1";

    private boolean all(Actor actor) {
        return actor.identity().scopes(FILE).contains(new Access.Scope("ALL",""));
    }

    public Map<String,Object> options(Actor actor) {
        String scope=all(actor)?"":" AND f.uploader_id=?";
        var rows=db.query("""
            SELECT id,name,default_slot FROM oss_storage s WHERE default_slot=1 OR EXISTS(
                SELECT 1 FROM oss_file f WHERE f.storage_id=s.id AND f.status IN ('TEMPORARY','ACTIVE')
            """+scope+") ORDER BY s.id DESC",(r,n)->Map.of("id",r.getString("id"),"name",r.getString("name"),
            "isDefault",r.getBoolean("default_slot")),all(actor)?new Object[0]:new Object[]{actor.id()});
        return Map.of("storages",rows);
    }

    public Map<String,Object> list(Actor actor,String q,String storageId,Type type,State state,String cursor,int limit) {
        long before=OssAccess.cursor(cursor,limit);
        check(q.length()<=255,400);
        String sql=SOURCE;
        List<Object> args=new ArrayList<>();
        if (!all(actor)) { sql+=" AND f.uploader_id=?"; args.add(actor.id()); }
        if (!q.isBlank()) { sql+=" AND LOCATE(?,f.original_name)>0"; args.add(q.strip()); }
        if (storageId!=null) { sql+=" AND f.storage_id=?"; args.add(localId(storageId)); }
        sql+=END;
        if (type!=null) { sql+=" AND kind=?"; args.add(type.name()); }
        var counts=new LinkedHashMap<String,Long>();
        for (State value:State.values()) counts.put(value.name().toLowerCase(Locale.ROOT),0L);
        db.query("SELECT view_state,COUNT(*) "+sql+" GROUP BY view_state",rs->{
            counts.put(rs.getString(1).toLowerCase(Locale.ROOT),rs.getLong(2));
        },args.toArray());
        counts.put("all",counts.values().stream().mapToLong(Long::longValue).sum());
        if (state!=null) { sql+=" AND view_state=?"; args.add(state.name()); }
        args.add(before); args.add(limit+1);
        var rows=db.query("SELECT * "+sql+" AND id<? ORDER BY id DESC LIMIT ?",ROW,args.toArray());
        var out=OssAccess.page(views(actor,rows),limit,View::id);
        out.put("counts",counts);
        out.put("total",counts.get(state==null?"all":state.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    private List<View> views(Actor actor,List<Row> rows) {
        var labels=names.display(actor,rows.stream().map(r->r.file.owner()).distinct().toList());
        return rows.stream().map(r->{
            var f=r.file;
            String owner=Long.toString(f.owner());
            return new View(Long.toString(f.id()),Long.toString(f.version()),f.name(),Long.toString(f.storageId()),
                r.storage,f.key(),objects.address(r.base,false)+"/"+f.key(),f.extension(),f.mime(),f.bytes(),
                r.type,r.state,owner,labels.getOrDefault(f.owner(),owner),f.created(),f.expire(),r.refs);
        }).toList();
    }

    public View detail(Actor actor,long id) {
        var rows=db.query("SELECT * "+SOURCE+" AND f.id=? "+END,ROW,id);
        check(!rows.isEmpty(),404);
        access.file(actor.identity(),rows.getFirst().file.owner(),FILE);
        return views(actor,rows).getFirst();
    }

    private record Reference(String id,String moduleCode,String businessType,String businessId,String fieldCode) {}
    public Map<String,Object> references(Actor actor,long id,String cursor,int limit) {
        var f=store.file(id,false);
        check(f.visible(),404);
        access.file(actor.identity(),f.owner(),FILE,REFERENCES);
        var rows=db.query("""
            SELECT * FROM oss_file_reference WHERE file_id=? AND id<? ORDER BY id DESC LIMIT ?
            """,(r,n)->new Reference(r.getString("id"),r.getString("module_code"),r.getString("business_type"),
            r.getString("business_id"),r.getString("field_code")),id,OssAccess.cursor(cursor,limit),limit+1);
        var out=OssAccess.page(rows,limit,Reference::id);
        out.put("items",rows.stream().limit(limit).map(r->Map.of("moduleCode",r.moduleCode(),
            "businessType",r.businessType(),"businessId",r.businessId(),"fieldCode",r.fieldCode())).toList());
        return out;
    }
}
