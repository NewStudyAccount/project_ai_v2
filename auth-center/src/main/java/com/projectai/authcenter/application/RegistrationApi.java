package com.projectai.authcenter.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.client.Clients;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@RestController
@RequestMapping("/api/v1/admin")
class RegistrationApi {
    private final CenterAccess security;
    private final Pages pages;
    private final Access sites;
    private final Clients clients;
    private final Registration registration;
    private final Events events;

    RegistrationApi(CenterAccess security,Pages pages,Access sites,Clients clients,Registration registration,Events events) {
        this.security=security;
        this.pages=pages;
        this.sites=sites;
        this.clients=clients;
        this.registration=registration;
        this.events=events;
    }

    @GetMapping("/systems")
    Pages.Page<Access.Site> systems(HttpServletRequest req) {
        return security.run(req, i -> {
            var c = pages.read(req, i.user().id(), "q", "status");
            String q = req.getParameter("q");
            String status = req.getParameter("status");
            Problem.require((q == null || q.length() <= 100)
                    && (status == null || java.util.Set.of("ENABLED", "DISABLED").contains(status)));
            return c.page(sites.search(q, status, c.after, c.limit + 1), Access.Site::id);
        });
    }

    @GetMapping("/systems/{id}")
    Access.Site system(HttpServletRequest req,@PathVariable String id) {
        return security.run(req,i->sites.lock(id));
    }

    @PostMapping("/systems")
    @ResponseStatus(HttpStatus.CREATED)
    Access.Site create(HttpServletRequest req,@RequestBody JsonNode body) {
        return security.run(req,i->{
            var input=Inputs.only(body,"systemKey","name","entryUrl");
            var site=sites.create(input.text("systemKey"),input.text("name"),input.text("entryUrl"));
            events.success(i.user().id(),Action.SYSTEM_CHANGE,Target.SYSTEM,site.id());
            return site;
        });
    }

    @PatchMapping("/systems/{id}")
    Access.Site edit(HttpServletRequest req,@PathVariable String id,@RequestBody JsonNode body) {
        return security.run(req,i->{
            var input=Inputs.only(body,"version","name","entryUrl");
            var site=sites.edit(id,input.version(),input.optional("name"),input.optional("entryUrl"));
            events.success(i.user().id(),Action.SYSTEM_CHANGE,Target.SYSTEM,id);
            return site;
        });
    }

    @PutMapping("/systems/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void siteStatus(HttpServletRequest req,@PathVariable String id,@RequestBody JsonNode body) {
        security.run(req,i->{
            var input=Inputs.only(body,"version","status","firstAdminId");
            var first=input.optional("firstAdminId");
            registration.siteStatus(i.user().id(),id,input.version(),input.text("status"),
                    first==null?null:Inputs.recordId(first));
            return null;
        });
    }

    @GetMapping("/clients")
    Pages.Page<Clients.Client> clients(HttpServletRequest req) {
        return security.run(req, i -> {
            var c = pages.read(req, i.user().id(), "q", "purpose", "systemId", "status");
            String q = req.getParameter("q");
            String purpose = req.getParameter("purpose");
            String systemId = req.getParameter("systemId");
            String status = req.getParameter("status");
            if (systemId != null) Inputs.recordId(systemId);
            Problem.require((q == null || q.length() <= 100)
                    && (purpose == null || java.util.Set.of("SYSTEM_SPA", "RESOURCE_SERVER").contains(purpose))
                    && (status == null || java.util.Set.of("ENABLED", "DISABLED").contains(status)));
            return c.page(clients.search(q, purpose, systemId, status, c.after, c.limit + 1), Clients.Client::id);
        });
    }

    @GetMapping("/clients/{id}")
    Clients.Client client(HttpServletRequest req,@PathVariable String id) {
        return security.run(req,i->{
            var app=clients.byId(id);
            if (app.center()) throw Problem.missing();
            return app;
        });
    }

    @PostMapping("/clients")
    @ResponseStatus(HttpStatus.CREATED)
    Clients.Created register(HttpServletRequest req,@RequestBody JsonNode body) {
        return security.run(req,i->{
            var input=Inputs.only(body,"systemId","clientId","purpose","redirectUris","scopes","directoryEnabled");
            return registration.create(i.user().id(),Inputs.recordId(input.text("systemId")),input.text("clientId"),input.text("purpose"),
                    input.list("redirectUris"),input.list("scopes"),input.flag("directoryEnabled"));
        });
    }

    @PatchMapping("/clients/{id}")
    Clients.Client update(HttpServletRequest req,@PathVariable String id,@RequestBody JsonNode body) {
        return security.run(req,i->{
            var input=Inputs.only(body,"version","redirectUris","scopes","directoryEnabled");
            return registration.change(i.user().id(),id,input.version(),null,input.list("redirectUris"),input.list("scopes"),
                    input.flag("directoryEnabled"),false).client();
        });
    }

    @PutMapping("/clients/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clientStatus(HttpServletRequest req,@PathVariable String id,@RequestBody JsonNode body) {
        security.run(req,i->{
            var input=Inputs.only(body,"version","status");
            registration.change(i.user().id(),id,input.version(),input.text("status"),null,null,null,false);
            return null;
        });
    }

    @PostMapping("/clients/{id}/secret-rotation")
    Clients.Created rotate(HttpServletRequest req,@PathVariable String id,@RequestBody JsonNode body) {
        return security.run(req,i->registration.change(i.user().id(),id,Inputs.only(body,"version").version(),
                null,null,null,null,true));
    }
}
