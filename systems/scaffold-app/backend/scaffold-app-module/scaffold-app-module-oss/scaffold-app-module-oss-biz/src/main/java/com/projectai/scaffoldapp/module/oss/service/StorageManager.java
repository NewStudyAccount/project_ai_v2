package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.oss.CredentialVault.Keys;
import com.projectai.scaffoldapp.module.oss.dal.OssStore;
import com.projectai.scaffoldapp.module.oss.dal.OssStore.Storage;
import com.projectai.scaffoldapp.module.system.api.Actor;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Service
public class StorageManager {
    private final JdbcTemplate db;
    private final OssStore store;
    private final OssAccess access;
    private final DateTimeIdGenerator ids;
    private final ObjectStorage objects;

    public StorageManager(OssStore store,OssAccess access,DateTimeIdGenerator ids,ObjectStorage objects) {
        this.store=store; this.access=access; this.ids=ids; this.objects=objects; db=store.jdbc();
    }

    public record Input(String name,String endpoint,String bucket,String region,String addressStyle,
                        String publicUrl,Keys credentials,String reason) {
        boolean reasonOnly() {
            return name==null && endpoint==null && bucket==null && region==null && addressStyle==null
                    && publicUrl==null && credentials==null;
        }
    }
    public record View(String id,String name,String endpoint,String bucket,String region,String addressStyle,
                       String publicUrl,boolean enabled,boolean isDefault,String version,int fileCount,boolean locationLocked) {}
    private static final String SELECT="""
        SELECT s.*,
          (SELECT COUNT(*) FROM oss_file f WHERE f.storage_id=s.id AND f.status IN ('TEMPORARY','ACTIVE')) AS file_count,
          EXISTS(SELECT 1 FROM oss_file f WHERE f.storage_id=s.id AND f.status<>'DELETED') AS locked_location
        FROM oss_storage s
        """;
    private static final RowMapper<View> VIEW=(r,n)->new View(r.getString("id"),r.getString("name"),
        r.getString("endpoint"),r.getString("bucket"),r.getString("region"),r.getString("address_style"),
        r.getString("public_url"),r.getBoolean("enabled"),r.getBoolean("default_slot"),r.getString("version"),
        r.getInt("file_count"),r.getBoolean("locked_location"));

    public Map<String,Object> list(String q,Boolean enabled,String cursor,int limit) {
        long before=OssAccess.cursor(cursor,limit);
        check(q.length()<=255,400);
        String filter=" WHERE (LOCATE(?,s.name)>0 OR LOCATE(?,CONVERT(s.bucket USING utf8mb4))>0)";
        List<Object> args=new ArrayList<>(List.of(q.strip(),q.strip()));
        if (enabled!=null) { filter+=" AND s.enabled=?"; args.add(enabled); }
        int total=db.queryForObject("SELECT COUNT(*) FROM oss_storage s"+filter,Integer.class,args.toArray());
        args.add(before); args.add(limit+1);
        var rows=db.query(SELECT+filter+" AND s.id<? ORDER BY s.id DESC LIMIT ?",VIEW,args.toArray());
        var out=OssAccess.page(rows,limit,View::id);
        out.put("total",total);
        return out;
    }

    public View detail(long id) {
        var rows=db.query(SELECT+" WHERE s.id=?",VIEW,id);
        check(!rows.isEmpty(),404);
        return rows.getFirst();
    }

    private Storage draft(long id,Storage old,Input in) {
        String name=required(in.name(),36),bucket=required(in.bucket(),63),region=required(in.region(),64);
        check(bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]") && !bucket.contains("..")
            && region.matches("[a-zA-Z0-9-]+")
            && ("PATH".equals(in.addressStyle()) || "VIRTUAL_HOST".equals(in.addressStyle())),400);
        check(!db.queryForObject("SELECT EXISTS(SELECT 1 FROM oss_storage WHERE name=? AND id<>?)",
                Boolean.class,name,id),409);
        String endpoint=objects.address(in.endpoint(),true);
        String base=objects.address(in.publicUrl(),false);
        var next=new Storage(id,name,endpoint,bucket,region,in.addressStyle(),base,
                in.credentials()==null && old!=null?old.secret():objects.seal(id,in.credentials()),
                old==null || old.enabled(),old!=null && old.isDefault(),old==null?1:old.version()+1);
        if (old!=null && !old.sameLocation(next)) {
            check(!store.locked(id),409);
            check(in.credentials()!=null,400);
        }
        return next;
    }

    private Storage target(long id,String tag,boolean lock) {
        var s=store.storage(id,lock);
        match(tag,s.version());
        return s;
    }

    private <T> T write(Actor actor,String op,long id,String reason,Supplier<T> work) {
        var event=access.event(actor,"oss.storage."+op,String.valueOf(id),reason);
        return access.observe(event,()->access.tx(()->{
            access.storage(actor);
            T result=work.get();
            access.success(event);
            return result;
        }));
    }

    public View save(Actor actor,Long existing,String tag,Input in) {
        long id=existing==null?ids.nextId():existing;
        return write(actor,existing==null?"create":"edit",id,in.reason(),()->{
            var s=draft(id,existing==null?null:target(id,tag,true),in);
            if (existing==null) {
                boolean first=db.queryForList("SELECT id FROM oss_storage WHERE default_slot=1").isEmpty();
                db.update("""
                    INSERT INTO oss_storage(id,name,endpoint,bucket,region,address_style,public_url,
                        credentials_ciphertext,default_slot,created_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """,id,s.name(),s.endpoint(),s.bucket(),s.region(),s.addressStyle(),s.publicUrl(),s.secret(),first?1:null);
            } else {
                db.update("""
                    UPDATE oss_storage SET name=?,endpoint=?,bucket=?,region=?,address_style=?,public_url=?,
                        credentials_ciphertext=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                    """,s.name(),s.endpoint(),s.bucket(),s.region(),s.addressStyle(),s.publicUrl(),s.secret(),id);
            }
            return detail(id);
        });
    }

    public View status(Actor actor,long id,String tag,Boolean enabled,String reason) {
        return write(actor,"status",id,reason,()->{
            check(enabled!=null,400);
            Storage s=target(id,tag,true);
            check(!s.isDefault() && s.enabled()!=enabled,409);
            db.update("UPDATE oss_storage SET enabled=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",enabled,id);
            return detail(id);
        });
    }

    public View changeDefault(Actor actor,long id,String tag,long previous,String reason) {
        return write(actor,"default",id,reason,()->{
            check(id!=previous,409);
            var first=store.storage(Math.min(id,previous),true);
            var second=store.storage(Math.max(id,previous),true);
            var old=previous<id?first:second;
            var next=previous<id?second:first;
            check(old.isDefault() && next.enabled() && !next.isDefault(),409);
            match(tag,next.version());
            String sql="UPDATE oss_storage SET default_slot=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?";
            db.update(sql,null,previous);
            db.update(sql,1,id);
            return detail(id);
        });
    }

    public void delete(Actor actor,long id,String tag,String reason) {
        write(actor,"delete",id,reason,()->{
            check(!target(id,tag,true).isDefault() && !store.locked(id),409);
            return db.update("DELETE FROM oss_storage WHERE id=?",id);
        });
    }

    public Map<String,Boolean> test(Actor actor,Long id,String tag,Input input) {
        var event=access.event(actor,"oss.storage.test",id==null?"draft":id.toString(),input.reason());
        return access.observe(event,()->{
            access.storage(actor);
            var old=id==null?null:target(id,tag,false);
            var s=old!=null && input.reasonOnly()?old:draft(id==null?0:id,old,input);
            objects.execute(s,c->c.probe("probe/"+ObjectStorage.randomName()));
            access.tx(()->{
                access.storage(actor);
                if (id!=null) target(id,tag,true);
                access.success(event);
                return null;
            });
            return Map.of("success",true);
        });
    }
}
