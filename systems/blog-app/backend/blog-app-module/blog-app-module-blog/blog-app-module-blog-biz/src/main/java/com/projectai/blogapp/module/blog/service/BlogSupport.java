package com.projectai.blogapp.module.blog.service;

import com.projectai.blogapp.common.core.exception.Problem;
import com.projectai.blogapp.common.core.id.IdGenerationException;
import com.projectai.blogapp.module.audit.api.Audit;
import com.projectai.blogapp.module.oss.api.OssFiles;
import com.projectai.blogapp.module.system.api.Access;
import com.projectai.blogapp.module.system.api.Actor;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static com.projectai.blogapp.common.core.exception.Problem.check;
import static com.projectai.blogapp.common.core.exception.Problem.number;

@Component
public class BlogSupport {
    private static final String CODE_PATTERN = "^[a-z0-9][a-z0-9-]{0,63}$";

    private final Access access;
    private final Audit audit;
    private final TransactionTemplate transactions;

    public BlogSupport(Access access, Audit audit, PlatformTransactionManager manager) {
        this.access = access;
        this.audit = audit;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T tx(Supplier<T> action) {
        return transactions.execute(status -> action.get());
    }

    public Access.Identity requirePermissions(Actor actor, String... codes) {
        var who = access.current(actor.id(), actor.admin() ? "ADMIN" : "DEFAULT");
        for (String code : codes) {
            check(who.has(code), 403);
        }
        return who;
    }

    public OssFiles.Caller ossCaller(Actor actor) {
        return new OssFiles.Caller(actor.id(), actor.admin() ? "ADMIN" : "DEFAULT", actor.trace());
    }

    public static OssFiles.Field coverField(long postId) {
        return new OssFiles.Field("blog", "post", postId, "cover");
    }

    public static OssFiles.Field contentField(long postId) {
        return new OssFiles.Field("blog", "post", postId, "content");
    }

    public static String normalizeCode(String raw) {
        check(raw != null, 400);
        String code = raw.strip().toLowerCase();
        check(code.matches(CODE_PATTERN), 400);
        return code;
    }

    public static String optionalText(String raw, int max) {
        if (raw == null) return null;
        String s = raw.strip();
        check(s.length() <= max, 400);
        return s.isEmpty() ? null : s;
    }

    public static long parseVersion(String raw) {
        return number(raw);
    }

    public static void checkVersion(long actual, long expected) {
        if (actual != expected) {
            throw new Problem(409, "VERSION_CONFLICT");
        }
    }

    public static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public static Instant toInstant(LocalDateTime dt) {
        return dt == null ? null : dt.toInstant(ZoneOffset.UTC);
    }

    public Audit.Event event(Actor actor, String action, String targetType, String targetId, String reason, Map<String, ?> detail) {
        return new Audit.Event(actor.id(), "MEMBER", action, targetType, targetId, actor.trace(), reason, detail);
    }

    public void auditSuccess(Audit.Event event) {
        audit.success(event, access.policyVersion());
    }

    public <T> T observe(Audit.Event event, Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException failure) {
            for (Throwable c = failure; c != null; c = c.getCause()) {
                if (c instanceof IdGenerationException) throw failure;
            }
            boolean denied = (failure instanceof Problem p && p.status < 500) || failure instanceof DuplicateKeyException;
            try {
                audit.failure(event, denied);
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(BlogSupport.class).error("博客失败审计记录异常 trace={}", event.requestId(), e);
            }
            if (failure instanceof DuplicateKeyException) {
                throw new Problem(409, "DUPLICATE_VALUE");
            }
            throw failure;
        }
    }
}
