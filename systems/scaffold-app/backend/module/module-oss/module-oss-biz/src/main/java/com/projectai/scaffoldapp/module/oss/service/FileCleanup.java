package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.module.oss.dal.OssStore;
import com.projectai.scaffoldapp.module.system.api.Actor;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@Service
public class FileCleanup {
    private final OssStore store;
    private final ObjectStorage objects;
    private final OssAccess access;

    public FileCleanup(OssStore store,ObjectStorage objects,OssAccess access) {
        this.store=store; this.objects=objects; this.access=access;
    }

    // 远端单次请求最多 90 秒。任务接管时同时检查状态、更新时间和版本。
    private static final String DUE="""
        ((status='TEMPORARY' AND expire_at<=UTC_TIMESTAMP(6)) OR status='FAILED'
        OR (status IN ('UPLOADING','DELETING') AND updated_at<=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 10 MINUTE)))
        """;
    private record Candidate(long id,long version,java.sql.Timestamp expires) {}

    @Scheduled(cron="0 */10 * * * *",zone="UTC")
    public void scan() {
        scan(true);
        scan(false);
    }

    private void scan(boolean temporary) {
        long after=0;
        java.sql.Timestamp lastExpiry=java.sql.Timestamp.from(java.time.Instant.EPOCH);
        while (true) {
            var batch=store.jdbc().query(temporary?"""
                    SELECT id,version,expire_at FROM oss_file
                    WHERE status='TEMPORARY' AND expire_at<=UTC_TIMESTAMP(6)
                      AND (expire_at>? OR (expire_at=? AND id>?))
                    ORDER BY expire_at,id LIMIT 100
                    """:"SELECT id,version,expire_at FROM oss_file WHERE id>? AND status<>'TEMPORARY' AND "+DUE+" ORDER BY id LIMIT 100",
                (r,n)->new Candidate(r.getLong(1),r.getLong(2),r.getTimestamp(3)),
                temporary?new Object[]{lastExpiry,lastExpiry,after}:new Object[]{after});
            for (var item:batch) {
                after=item.id();
                lastExpiry=item.expires();
                try { remove(null,item.id(),null,item.version(),"到期或未完成对象清理"); }
                catch (RuntimeException ex) {
                    LoggerFactory.getLogger(FileCleanup.class).error("文件清理未完成 fileId={}",item.id(),ex);
                }
            }
            if (batch.size()<100) return;
        }
    }

    public void delete(Actor actor,long id,String tag,String reason) {
        remove(actor,id,tag,0,reason);
    }

    private void remove(Actor actor,long id,String tag,long version,String reason) {
        var event=access.event(actor,actor==null?"oss.file.cleanup":DELETE,Long.toString(id),reason);
        access.observe(event,()->{
            var claimed=access.tx(()->{
                var f=store.file(id,true);
                if (actor!=null) {
                    check(f.visible(),404);
                    access.file(access.current(actor,FILE,DELETE),f.owner(),FILE,DELETE);
                    match(tag,f.version());
                } else if (version!=f.version() || !store.jdbc().queryForObject(
                        "SELECT "+DUE+" FROM oss_file WHERE id=?",Boolean.class,id)) return null;
                check(store.references(id)==0,409);
                long claimVersion=f.version();
                if ("UPLOADING".equals(f.status())) {
                    check(store.jdbc().update("""
                        UPDATE oss_file SET status='FAILED',updated_at=UTC_TIMESTAMP(6),version=version+1
                        WHERE id=? AND version=? AND status='UPLOADING'
                        """,id,claimVersion)==1,409);
                    claimVersion++;
                }
                check(store.jdbc().update("""
                    UPDATE oss_file SET status='DELETING',version=version+1,expire_at=NULL,updated_at=UTC_TIMESTAMP(6)
                    WHERE id=? AND version=?
                    """,id,claimVersion)==1,409);
                return store.file(id,false);
            });
            if (claimed==null) return null;
            objects.execute(store.storage(claimed.storageId(),false),c->c.delete(claimed.key()));
            return access.tx(()->{
                check(store.jdbc().update("""
                    UPDATE oss_file SET status='DELETED',deleted_at=UTC_TIMESTAMP(6),updated_at=UTC_TIMESTAMP(6),
                        version=version+1 WHERE id=? AND status='DELETING' AND version=?
                    """,id,claimed.version())==1,409);
                access.success(event);
                return null;
            });
        });
    }
}
