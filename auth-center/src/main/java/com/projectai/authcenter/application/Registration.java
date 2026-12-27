package com.projectai.authcenter.application;

import java.util.List;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.Revocations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Service
@Transactional
public class Registration {
    private final Access access;
    private final Clients clients;
    private final Events events;
    private final Revocations revoke;
    public Registration(Access access,Clients clients,Events events,Revocations revoke) {
        this.access=access;
        this.clients=clients;
        this.events=events;
        this.revoke=revoke;
    }

    public void siteStatus(String actor,String id,long expected,String status) {
        var site=access.lock(id);
        version(site.version(),expected);
        if (site.status().equals(status)) return;
        if ("ENABLED".equals(status)) state(clients.ready(id,""));
        access.status(id,status);
        if (site.enabled()) revoke.system(id);
        events.success(actor,Action.SYSTEM_CHANGE,Target.SYSTEM,id);
    }

    public Clients.Created create(String actor,String system,String client,String purpose,List<String> urls,
                                  List<String> scopes,Boolean directory) {
        var site=access.lock(system);
        var result=clients.register(system,site.systemKey(),client,purpose,urls,scopes,directory);
        events.success(actor,Action.CLIENT_CHANGE,Target.CLIENT,result.client().id());
        return result;
    }

    public Clients.Created change(String actor,String id,long expected,String status,List<String> urls,
                                  List<String> scopes,Boolean directory,boolean rotate) {
        String system=clients.systemOf(id);
        var site=access.lock(system);
        var client=clients.lock(id);
        allowed(!client.center());
        version(client.version(),expected);
        Clients.Created updated;
        if (status!=null) {
            if (client.status().equals(status)) return new Clients.Created(client,null);
            if ("DISABLED".equals(status) && site.enabled()) state(clients.ready(system,id));
            clients.update(id,status,client.directoryEnabled());
            updated=new Clients.Created(clients.lock(id),null);
        } else updated=clients.edit(client,site.systemKey(),urls,scopes,directory,rotate);
        if (!client.resource()) revoke.client(id);
        events.success(actor,rotate?Action.KEY_ROTATE:Action.CLIENT_CHANGE,Target.CLIENT,id);
        return updated;
    }
}
