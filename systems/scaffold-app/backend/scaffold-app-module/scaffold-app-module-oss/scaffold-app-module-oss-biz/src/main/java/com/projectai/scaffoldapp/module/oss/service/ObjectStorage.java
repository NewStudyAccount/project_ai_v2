package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.common.oss.*;
import com.projectai.scaffoldapp.common.oss.CredentialVault.Keys;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.module.oss.dal.OssStore.Storage;
import java.io.*;
import java.net.URI;
import java.security.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Component
public class ObjectStorage {
    private final Set<String> endpoints,origins;
    private final CredentialVault vault;
    private static final SecureRandom RANDOM=new SecureRandom();

    public ObjectStorage(@Value("${app.oss.trusted-endpoints:}") Set<String> endpoints,
                         @Value("${app.oss.trusted-public-origins:}") Set<String> origins,
                         @Value("${app.oss.master-key:}") String masterKey) {
        this.endpoints=endpoints; this.origins=origins; vault=new CredentialVault(masterKey);
    }

    public static String randomName() {
        byte[] bytes=new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public String address(String value,boolean endpoint) {
        String raw=required(value,512).replaceAll("/+$","");
        URI uri=URI.create(raw);
        check(uri.getHost()!=null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
            && uri.getRawUserInfo()==null && uri.getRawQuery()==null && uri.getRawFragment()==null
            && uri.normalize().equals(uri) && uri.getRawPath().matches("/?[a-zA-Z0-9_./~-]*"),400);
        check(endpoint?endpoints.contains(raw) && uri.getRawPath().isEmpty():
            origins.contains(uri.getScheme()+"://"+uri.getRawAuthority()),400);
        return raw;
    }

    public byte[] seal(long id,Keys keys) {
        check(keys!=null,400);
        required(keys.accessKeyId(),256);
        required(keys.secretAccessKey(),512);
        check(keys.accessKeyId().length()<=256 && keys.secretAccessKey().length()<=512
                && keys.accessKeyId().chars().noneMatch(Character::isISOControl)
                && keys.secretAccessKey().chars().noneMatch(Character::isISOControl),400);
        try { return vault.seal(id,keys); }
        catch (GeneralSecurityException | IOException | IllegalArgumentException e) { throw unavailable(id,e); }
    }

    @FunctionalInterface public interface Operation { void run(S3StorageClient client) throws IOException; }

    public void execute(Storage s,Operation operation) {
        URI endpoint=URI.create(address(s.endpoint(),true));
        try (var client=new S3StorageClient(endpoint,s.bucket(),s.region(),s.addressStyle().equals("PATH"),
                vault.open(s.id(),s.secret()))) {
            operation.run(client);
        } catch (GeneralSecurityException | IOException | RuntimeException e) { throw unavailable(s.id(),e); }
    }

    // 厂商异常可能携带签名、请求和凭据，仅保留异常类型、栈和因果链。
    private static Throwable redacted(Throwable e) {
        var safe=new RuntimeException(e.getClass().getName(),e.getCause()==null?null:redacted(e.getCause()));
        safe.setStackTrace(e.getStackTrace());
        for (var suppressed:e.getSuppressed()) safe.addSuppressed(redacted(suppressed));
        return safe;
    }

    private static Problem unavailable(long id,Exception e) {
        LoggerFactory.getLogger(ObjectStorage.class).error("对象存储操作失败 storageId={}",id,redacted(e));
        return new Problem(503);
    }
}
