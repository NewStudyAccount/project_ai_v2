package com.projectai.blogapp.module.oss.service;

import com.projectai.blogapp.common.core.id.DateTimeIdGenerator;
import com.projectai.blogapp.module.oss.api.OssFiles;
import com.projectai.blogapp.module.oss.dal.OssStore;
import com.projectai.blogapp.module.system.api.*;
import java.io.InputStream;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.projectai.blogapp.common.core.exception.Problem.*;
import static com.projectai.blogapp.module.oss.service.OssExtension.FILE;

@Service
public class BusinessFiles implements OssFiles {
    private final OssStore store;
    private final Access grants;
    private final OssAccess access;
    private final FileWriter writer;
    private final ObjectStorage objects;
    private final DateTimeIdGenerator ids;

    public BusinessFiles(OssStore store,Access grants,OssAccess access,FileWriter writer,
                         ObjectStorage objects,DateTimeIdGenerator ids) {
        this.store=store; this.grants=grants; this.access=access;
        this.writer=writer; this.objects=objects; this.ids=ids;
    }

    private Actor actor(Caller caller) {
        return new Actor(null,grants.current(caller.memberId(),caller.systemRole()),required(caller.trace(),100));
    }

    public Info stage(Caller caller,String name,String contentType,InputStream input) {
        long id=writer.upload(actor(caller),null,name,contentType,()->input,"业务附件暂存");
        return get(caller,id);
    }

    public List<Info> getAll(Caller caller,List<Long> fileIds) {
        if (fileIds.isEmpty()) return List.of();
        var who=actor(caller).identity();
        var byId=new HashMap<Long,Info>();
        String placeholders=String.join(",",Collections.nCopies(fileIds.size(),"?"));
        store.jdbc().query("""
            SELECT f.*,s.public_url FROM oss_file f JOIN oss_storage s ON f.storage_id=s.id
            WHERE f.status IN ('TEMPORARY','ACTIVE') AND f.id IN (
            """+placeholders+")",rs->{
            var f=OssStore.FILE.mapRow(rs,0);
            access.file(who,f.owner(),FILE);
            byId.put(f.id(),new Info(f.id(),f.name(),objects.address(rs.getString("public_url"),false)+"/"+f.key(),
                f.bytes(),f.expire()));
        },fileIds.toArray());
        check(byId.keySet().containsAll(fileIds),404);
        return fileIds.stream().map(byId::get).toList();
    }

    public List<Info> listReferenced(Field field) {
        List<Long> ids=store.jdbc().queryForList(
            "SELECT file_id FROM oss_file_reference WHERE "+FIELD+" ORDER BY file_id ASC",Long.class,
            field.moduleCode(),field.businessType(),field.businessId(),field.fieldCode());
        if (ids.isEmpty()) return List.of();
        var map=resolvePublic(ids);
        return ids.stream().map(map::get).filter(Objects::nonNull).toList();
    }

    public Map<Long,Info> resolvePublic(Collection<Long> ids) {
        if (ids==null || ids.isEmpty()) return Map.of();
        var unique=new ArrayList<>(new LinkedHashSet<>(ids));
        var byId=new LinkedHashMap<Long,Info>();
        String placeholders=String.join(",",Collections.nCopies(unique.size(),"?"));
        store.jdbc().query("""
            SELECT f.*,s.public_url FROM oss_file f JOIN oss_storage s ON f.storage_id=s.id
            WHERE f.status IN ('TEMPORARY','ACTIVE') AND f.id IN (
            """+placeholders+")",rs->{
            var f=OssStore.FILE.mapRow(rs,0);
            byId.put(f.id(),new Info(f.id(),f.name(),objects.address(rs.getString("public_url"),false)+"/"+f.key(),
                f.bytes(),f.expire()));
        },unique.toArray());
        return byId;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void bind(Caller caller,Field field,long id) { change(caller,field,Set.of(id),Set.of()); }

    @Transactional(propagation=Propagation.MANDATORY)
    public void unbind(Caller caller,Field field,long id) { change(caller,field,Set.of(),Set.of(id)); }

    private static final String FIELD="module_code=? AND business_type=? AND business_id=? AND field_code=?";

    @Transactional(propagation=Propagation.MANDATORY)
    public void replaceReferences(Caller caller,Field field,Set<Long> ids) {
        // 调用方在同一事务内串行化对应业务记录的编辑。
        Set<Long> removed=new HashSet<>(store.jdbc().queryForList(
            "SELECT file_id FROM oss_file_reference WHERE "+FIELD,Long.class,
            field.moduleCode(),field.businessType(),field.businessId(),field.fieldCode()));
        removed.removeAll(ids);
        change(caller,field,ids,removed);
    }

    private void change(Caller caller,Field field,Set<Long> add,Set<Long> remove) {
        Actor actor=actor(caller);
        localId(Long.toString(field.businessId()));
        for (String part:List.of(field.moduleCode(),field.businessType(),field.fieldCode()))
            check(part.matches("[a-zA-Z0-9_]{1,64}"),400);
        var targets=new TreeSet<>(add);
        targets.addAll(remove);
        for (long id:targets) {
            boolean attach=add.contains(id);
            var event=access.event(actor,attach?"oss.file.bind":"oss.file.unbind",Long.toString(id),
                    field.moduleCode()+"."+field.businessType()+"."+field.fieldCode());
            access.observe(event,()->{
                var f=store.file(id,true);
                check(f.visible(),409);
                access.file(actor.identity(),f.owner(),FILE);
                var key=new Object[]{id,field.moduleCode(),field.businessType(),field.businessId(),field.fieldCode()};
                boolean exists=!store.jdbc().queryForList("SELECT id FROM oss_file_reference WHERE file_id=? AND "+FIELD+
                    " FOR UPDATE",key).isEmpty();
                if (attach==exists) return null;
                if (attach) {
                    if ("TEMPORARY".equals(f.status())) {
                        check(f.owner()==caller.memberId(),403);
                        check(store.jdbc().queryForObject("SELECT expire_at>UTC_TIMESTAMP(6) FROM oss_file WHERE id=? FOR UPDATE",
                            Boolean.class,id),409);
                    }
                    store.jdbc().update("""
                        INSERT INTO oss_file_reference(id,file_id,module_code,business_type,business_id,field_code,created_at)
                        VALUES(?,?,?,?,?,?,UTC_TIMESTAMP(6))
                        """,ids.nextId(),id,field.moduleCode(),field.businessType(),field.businessId(),field.fieldCode());
                } else {
                    store.jdbc().update("DELETE FROM oss_file_reference WHERE file_id=? AND "+FIELD,key);
                }
                boolean last=!attach && store.jdbc().queryForList(
                    "SELECT id FROM oss_file_reference WHERE file_id=? LIMIT 1 FOR UPDATE",id).isEmpty();
                store.jdbc().update("""
                    UPDATE oss_file SET status=?,expire_at=CASE WHEN ? THEN DATE_ADD(UTC_TIMESTAMP(6),INTERVAL 24 HOUR)
                        ELSE NULL END,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                    """,last?"TEMPORARY":"ACTIVE",last,id);
                access.success(event);
                return null;
            });
        }
    }
}
