package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.module.oss.dal.OssStore;
import com.projectai.scaffoldapp.module.system.api.Actor;
import java.io.*;
import java.nio.file.Files;
import java.time.*;
import java.time.format.DateTimeFormatter;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@Service
public class FileWriter {
    private final OssStore store;
    private final DateTimeIdGenerator ids;
    private final ObjectStorage objects;
    private final OssAccess access;

    public FileWriter(OssStore store,DateTimeIdGenerator ids,ObjectStorage objects,OssAccess access) {
        this.store=store; this.ids=ids; this.objects=objects; this.access=access;
    }

    @FunctionalInterface public interface Source { InputStream open() throws IOException; }

    @Transactional(propagation=Propagation.NEVER)
    public long upload(Actor actor,Long confirmed,String name,String type,Source source,String reason) {
        boolean temporary=confirmed==null;
        long id=ids.nextId();
        var event=access.event(actor,temporary?"oss.file.stage":UPLOAD,Long.toString(id),reason);
        return access.observe(event,()->{
            try (var stream=source.open(); var content=UploadContent.read(name,type,stream)) {
                String key=LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy/MM/dd/"))
                        +ObjectStorage.randomName()+"."+content.extension();
                var storage=access.tx(()->{
                    access.current(actor,FILE,UPLOAD);
                    var defaults=store.jdbc().query("SELECT * FROM oss_storage WHERE default_slot=1 FOR UPDATE",OssStore.STORAGE);
                    check(!defaults.isEmpty(),409);
                    var s=defaults.getFirst();
                    check(s.enabled() && (temporary || confirmed==s.id()),409);
                    objects.address(s.publicUrl(),false);
                    store.jdbc().update("""
                        INSERT INTO oss_file(id,storage_id,object_key,original_name,extension,content_type,
                            file_size,uploader_id,status,created_at,updated_at)
                        VALUES(?,?,?,?,?,?,?,?,'UPLOADING',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                        """,id,s.id(),key,content.name(),content.extension(),content.mime(),content.size(),actor.id());
                    return s;
                });
                try {
                    objects.execute(storage,client->{
                        try (var in=Files.newInputStream(content.path())) {
                            client.put(key,content.mime(),content.size(),in);
                        }
                    });
                    access.tx(()->{
                        access.current(actor,FILE,UPLOAD);
                        check(store.jdbc().update("""
                            UPDATE oss_file SET status=?,sha256=?,
                                expire_at=CASE WHEN ? THEN DATE_ADD(UTC_TIMESTAMP(6),INTERVAL 24 HOUR) ELSE NULL END,
                                updated_at=UTC_TIMESTAMP(6),version=version+1
                            WHERE id=? AND status='UPLOADING' AND version=1
                            """,temporary?"TEMPORARY":"ACTIVE",content.digest(),temporary,id)==1,409);
                        access.success(event);
                        return null;
                    });
                } catch (RuntimeException failure) {
                    // 提交结果不明时仅标记仍处在原上传版本的记录，禁止直接删除对象。
                    try {
                        store.jdbc().update("""
                            UPDATE oss_file SET status='FAILED',updated_at=UTC_TIMESTAMP(6),version=version+1
                            WHERE id=? AND status='UPLOADING' AND version=1
                            """,id);
                    } catch (RuntimeException e) {
                        LoggerFactory.getLogger(FileWriter.class).error("上传状态待核对 fileId={}",id,e);
                    }
                    throw failure;
                }
                return id;
            } catch (IOException e) {
                LoggerFactory.getLogger(FileWriter.class).error("文件流处理失败 fileId={}",id,e);
                throw new Problem(503);
            }
        });
    }
}
