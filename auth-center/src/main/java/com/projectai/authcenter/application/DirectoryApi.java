package com.projectai.authcenter.application;

import java.util.*;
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

    DirectoryApi(LiveGrants live,OAuthRequests requests,Accounts users,Access sites,Pages pages) {
        this.live=live;
        this.requests=requests;
        this.users=users;
        this.sites=sites;
        this.pages=pages;
    }

    private record Caller(String site,String key) {}

    private <T> T read(HttpServletRequest req,Function<Caller,T> query) {
        if (OAuthRequests.header(req,"Authorization","Basic ").isEmpty()) throw new Problem(401,"AUTHENTICATION_FAILED");
        return live.transaction(()->{
            var client=requests.server(req);
            var identity=live.bearer(OAuthRequests.header(req,"X-User-Access-Token",""));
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
}
