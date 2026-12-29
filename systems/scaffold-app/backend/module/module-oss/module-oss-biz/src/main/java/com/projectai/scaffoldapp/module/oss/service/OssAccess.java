package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.module.audit.api.Audit;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import com.projectai.scaffoldapp.common.web.Pages;
import java.util.*;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@Component
public class OssAccess {
    private final Access access;
    private final ResourceAccess resources;
    private final Audit audit;
    private final TransactionTemplate transactions;

    public OssAccess(Access access,ResourceAccess resources,Audit audit,PlatformTransactionManager manager) {
        this.access=access; this.resources=resources; this.audit=audit;
        transactions=new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T tx(Supplier<T> action) {
        return transactions.execute(status->action.get());
    }

    public Access.Identity current(Actor actor,String... codes) {
        var who=access.current(actor.id(),actor.admin()?"ADMIN":"DEFAULT");
        for (var code:codes) check(who.has(code),403);
        return who;
    }

    public void file(Access.Identity who,long owner,String... codes) {
        check(resources.permits(who,List.of(codes),Guard.Combination.ALL,owner,owner),403);
    }

    public void storage(Actor actor) { check(current(actor,STORAGE,WRITE).admin(),403); }

    public static long cursor(String cursor,int limit) {
        Pages.size(limit);
        return cursor==null?Long.MAX_VALUE:localId(cursor);
    }

    public static <T> Map<String,Object> page(List<T> rows,int limit,java.util.function.Function<T,String> id) {
        var p=Pages.page(rows,limit,id);
        var out=new LinkedHashMap<String,Object>();
        out.put("items",p.items());
        if (p.nextCursor()!=null) out.put("nextCursor",p.nextCursor());
        return out;
    }

    public Audit.Event event(Actor actor,String action,String target,String reason) {
        return new Audit.Event(actor==null?null:actor.id(),actor==null?"SYSTEM":"MEMBER",
            action,action.startsWith("oss.storage.")?"storage":"file",target,
            actor==null?"cleanup-"+target:actor.trace(),required(reason,200),Map.of());
    }

    public void success(Audit.Event event) { audit.success(event,access.policyVersion()); }

    public <T> T observe(Audit.Event event,Supplier<T> action) {
        try { return action.get(); }
        catch (RuntimeException failure) {
            for (Throwable c=failure;c!=null;c=c.getCause()) if (c instanceof IdGenerationException) throw failure;
            boolean denied=failure instanceof Problem p && p.status<500 || failure instanceof DuplicateKeyException;
            try { audit.failure(event,denied); }
            catch (RuntimeException e) {
                LoggerFactory.getLogger(OssAccess.class).error("OSS 失败审计异常 trace={}",event.requestId(),e);
            }
            throw failure;
        }
    }
}
