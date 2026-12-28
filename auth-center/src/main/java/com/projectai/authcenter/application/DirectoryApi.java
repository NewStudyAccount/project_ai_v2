package com.projectai.authcenter.application;

import java.util.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.fasterxml.jackson.databind.JsonNode;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.user.Accounts;
import com.projectai.authcenter.modules.user.Accounts.Person;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/directory/users")
class DirectoryApi {
    private final LiveGrants live;
    private final OAuthRequests requests;
    private final Accounts users;
    private final Access sites;
    private final Pages pages;
    private final Events events;

    DirectoryApi(LiveGrants live,OAuthRequests requests,Accounts users,Access sites,Pages pages,Events events) {
        this.live=live;
        this.events=events;
        this.requests=requests;
        this.users=users;
        this.sites=sites;
        this.pages=pages;
    }

    private record Caller(String site,String key) {}

    private <T> T read(HttpServletRequest req,Function<Caller,T> query) {
        if (OAuthRequests.header(req,"Authorization","Basic ").isEmpty()) throw new Problem(401,"AUTHENTICATION_FAILED");
        return live.transaction(()->{
            var identity=live.bearer(OAuthRequests.header(req,"X-User-Access-Token",""));
            var client=requests.server(req);
            Problem.allowed(client.directoryEnabled() && client.systemId().equals(identity.binding().system())
                    && identity.scopes().contains("directory.read")
                    && identity.scopes().contains(identity.site().systemKey()+".api"));
            return query.apply(new Caller(client.systemId(),client.id()+"|"+client.systemId()+"|"+identity.user().id()));
        });
    }

    @GetMapping
    Pages.Page<Person> list(HttpServletRequest req) {
        return read(req,caller->{
            var c=pages.read(req,caller.key());
            String last=c.after;
            List<Person> result=new ArrayList<>();
            while (result.size()<=c.limit) {
                var ids=sites.candidates(caller.site(),last,101);
                result.addAll(users.active(ids));
                if (ids.size()<101) break;
                last=ids.getLast();
            }
            return c.page(result,Person::id);
        });
    }

    @GetMapping("/{userId}")
    Person one(HttpServletRequest req,@PathVariable String userId) {
        return read(req,c->{
            Problem.require(req.getParameterMap().isEmpty());
            Inputs.recordId(userId);
            if (sites.granted(c.site(),List.of(userId)).isEmpty()) throw Problem.missing();
            return users.active(List.of(userId)).stream().findFirst().orElseThrow(Problem::missing);
        });
    }

    @PostMapping("/batch")
    List<Person> batch(HttpServletRequest req,@RequestBody JsonNode body) {
        return read(req,c->{
            var ids=Inputs.only(body,"userIds").list("userIds");
            Problem.require(req.getParameterMap().isEmpty() && ids!=null);
            ids.forEach(Inputs::recordId);
            var visible=users.active(List.copyOf(sites.granted(c.site(),ids))).stream()
                    .collect(Collectors.toMap(Person::id,Function.identity()));
            return ids.stream().map(visible::get).filter(Objects::nonNull).toList();
        });
    }

    private <T> T administer(HttpServletRequest req,Function<LiveGrants.Identity,T> query) {
        if (OAuthRequests.header(req,"Authorization","Basic ").isEmpty()) throw new Problem(401,"AUTHENTICATION_FAILED");
        Problem.require(req.getParameterMap().isEmpty());
        return live.transaction(()->{
            var identity=live.bearer(OAuthRequests.header(req,"X-User-Access-Token",""));
            var client=requests.server(req);
            if (!client.systemId().equals(identity.binding().system())
                    || !"ADMIN".equals(identity.systemRole())
                    || !identity.scopes().contains(identity.site().systemKey()+".api")) {
                events.rejectSafely(identity.user().id(),Action.ACCESS_CHANGE,Target.ACCESS,identity.user().id(),Result.DENIED,null);
                throw new Problem(403,"ACCESS_DENIED");
            }
            return query.apply(identity);
        });
    }

    @PostMapping("/roles")
    List<Access.RoleState> roles(HttpServletRequest req,@RequestBody JsonNode body) {
        return administer(req,i->{
            var ids=Inputs.only(body,"userIds").list("userIds");
            Problem.require(ids!=null);
            ids.forEach(Inputs::recordId);
            return sites.states(i.site().id(),ids);
        });
    }

    @PostMapping("/availability")
    Access.RoleState availability(HttpServletRequest req,@RequestBody JsonNode body) {
        return administer(req,i->{
            String user=null;
            try {
                var input=Inputs.only(body,"userId","enabled","memberVersion");
                user=Inputs.recordId(input.text("userId"));
                Boolean enabled=input.flag("enabled");
                String version=input.text("memberVersion");
                Problem.require(enabled!=null && version.matches("[1-9][0-9]{0,18}")
                        && (version.length()<19 || version.compareTo(Long.toString(Long.MAX_VALUE))<=0));
                var result=sites.availability(i.site().id(),user,enabled,Long.parseLong(version),i.user().id());
                if (result.changed()) {
                    events.success(i.user().id(),Action.ACCESS_CHANGE,Target.ACCESS,user,
                            Map.of("systemKey",i.site().systemKey(),"memberVersion",version,"enabled",enabled));
                }
                return result.state();
            } catch (Problem ex) {
                events.rejectSafely(i.user().id(),Action.ACCESS_CHANGE,Target.ACCESS,user,
                        ex.status==403?Result.DENIED:Result.FAILURE,Map.of("systemKey",i.site().systemKey()));
                throw ex;
            }
        });
    }
}
