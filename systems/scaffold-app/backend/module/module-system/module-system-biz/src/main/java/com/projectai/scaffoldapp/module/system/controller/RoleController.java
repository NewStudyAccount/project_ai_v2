package com.projectai.scaffoldapp.module.system.controller;

import java.util.*;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.service.*;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.module.system.service.RoutePolicy.PREFIX;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping(PREFIX+"/roles")
public class RoleController {
    private final Roles roles;
    private final Menus menus;
    private final Members members;
    public RoleController(Roles roles,Menus menus,Members members) { this.members=members; this.roles=roles; this.menus=menus; }

    @GetMapping @Guard("sys.role.read")
    Object list(@RequestAttribute Actor actor,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int limit) {
        var result=roles.list(cursor,limit,null);
        if (!actor.admin() || result.items().stream().noneMatch(r->"SYSTEM".equals(r.roleType()))) return result;
        var counts=members.counts(actor);
        return new com.projectai.scaffoldapp.common.web.Pages.Page<>(result.items().stream()
                .map(r->"SYSTEM".equals(r.roleType())?new Roles.Role(r.id(),r.code(),r.name(),r.description(),r.roleType(),
                        r.enabled(),r.version(),counts.getOrDefault(r.code(),0L)):r).toList(),result.nextCursor());
    }

    @GetMapping("/{id}") @Guard("sys.role.read")
    public Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var role=roles.role(id);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("id",id); result.put("code",role.code()); result.put("name",role.name());
        result.put("description",role.description()); result.put("enabled",role.enabled());
        result.put("roleType",role.roleType()); result.put("version",role.version());
        result.put("memberCount",actor.admin() && "SYSTEM".equals(role.roleType())
                ?members.counts(actor).getOrDefault(role.code(),0L):role.memberCount());
        result.put("rules",roles.displayedRules(role));
        result.put("tree",menus.tree(Menus.View.GRANT,actor.identity(),actor.admin() && ("CUSTOM".equals(role.roleType()) || "DEFAULT".equals(role.code())),
            "ADMIN".equals(role.code()),"DEFAULT".equals(role.code())));
        return tagged(result,role.version());
    }

    @PostMapping @Guard(value="sys.role.write",admin=true)
    Object create(@RequestAttribute Actor actor,@RequestBody Roles.Create input) {
        return roles.create(actor,input);
    }

    @PatchMapping("/{id}") @Guard(value="sys.role.write",admin=true)
    Object edit(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Roles.Edit input,
                @RequestHeader(value="If-Match",required=false) String version) {
        var result=roles.edit(actor,id,version,input,false);
        return tagged(result,result.get("version"));
    }

    record Delete(String reason) {}
    @DeleteMapping("/{id}") @Guard(value="sys.role.write",admin=true)
    Object delete(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Delete input,
                  @RequestHeader(value="If-Match",required=false) String version) {
        return roles.edit(actor,id,version,new Roles.Edit(null,null,null,input.reason()),true);
    }

    record Grant(List<Roles.Rule> rules,String reason) {}
    @PutMapping("/{id}/rules") @Guard(value="sys.role.grant",admin=true)
    Object grant(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Grant input,
                 @RequestHeader(value="If-Match",required=false) String version) {
        var result=roles.grant(actor,id,version,input.rules(),input.reason());
        return tagged(result,result.get("version"));
    }
}
