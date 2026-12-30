package com.projectai.scaffoldapp.module.oss.dal;

import java.time.Instant;
import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Repository
public class OssStore {
    private final JdbcTemplate db;
    public JdbcTemplate jdbc() { return db; }
    public OssStore(JdbcTemplate db) { this.db=db; }

    public record Storage(long id,String name,String endpoint,String bucket,String region,String addressStyle,
                          String publicUrl,byte[] secret,boolean enabled,boolean isDefault,long version) {
        public boolean sameLocation(Storage s) {
            return endpoint.equals(s.endpoint) && bucket.equals(s.bucket) && region.equals(s.region)
                    && addressStyle.equals(s.addressStyle);
        }
    }
    public static final RowMapper<Storage> STORAGE=(r,n)->new Storage(r.getLong("id"),r.getString("name"),
        r.getString("endpoint"),r.getString("bucket"),r.getString("region"),r.getString("address_style"),
        r.getString("public_url"),r.getBytes("credentials_ciphertext"),r.getBoolean("enabled"),
        r.getBoolean("default_slot"),r.getLong("version"));

    public Storage storage(long id,boolean lock) {
        var rows=db.query("SELECT * FROM oss_storage WHERE id=?"+(lock?" FOR UPDATE":""),STORAGE,id);
        check(!rows.isEmpty(),404);
        return rows.getFirst();
    }

    public boolean locked(long id) {
        return db.queryForObject("SELECT EXISTS(SELECT 1 FROM oss_file WHERE storage_id=? AND status<>'DELETED')",
            Boolean.class,id);
    }

    public record FileRow(long id,long storageId,String key,String name,String extension,String mime,long bytes,
                          long owner,String status,long version,Instant created,Instant expire) {
        public boolean visible() { return status.equals("ACTIVE") || status.equals("TEMPORARY"); }
    }
    public static final RowMapper<FileRow> FILE=(r,n)->{
        Timestamp expiry=r.getTimestamp("expire_at");
        return new FileRow(r.getLong("id"),r.getLong("storage_id"),r.getString("object_key"),
            r.getString("original_name"),r.getString("extension"),r.getString("content_type"),r.getLong("file_size"),
            r.getLong("uploader_id"),r.getString("status"),r.getLong("version"),r.getTimestamp("created_at").toInstant(),
            expiry==null?null:expiry.toInstant());
    };

    public FileRow file(long id,boolean lock) {
        var rows=db.query("SELECT * FROM oss_file WHERE id=?"+(lock?" FOR UPDATE":""),FILE,id);
        check(!rows.isEmpty(),404);
        return rows.getFirst();
    }

    public int references(long id) {
        return db.queryForObject("SELECT COUNT(*) FROM oss_file_reference WHERE file_id=?",Integer.class,id);
    }
}
