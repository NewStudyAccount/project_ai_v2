package com.projectai.scaffoldapp.module.system.controller;

import java.util.*;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.service.*;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.module.system.service.RoutePolicy.PREFIX;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping(PREFIX+"/roles")
public class RoleController {
    private final Roles roles;
    private final Menus menus;
    public RoleController(Roles roles,Menus menus) { this.roles=roles; this.menus=menus; }

    @GetMapping @Guard("sys.role.read")
    Object list(@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int limit) {
        return roles.list(cursor,limit,null);
    }

    @GetMapping("/{id}") @Guard("sys.role.read") @Transactional(readOnly=true)
    public Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var role=roles.role(id);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("id",id); result.put("code",role.code()); result.put("name",role.name());
        result.put("description",role.description()); result.put("enabled",role.enabled());
        result.put("roleType",role.roleType()); result.put("version",role.version());
        result.put("memberCount",role.memberCount()); result.put("rules",roles.rules(localId(id)));
        result.put("tree",menus.tree(Menus.View.GRANT,actor.identity(),actor.admin() && "CUSTOM".equals(role.roleType()),
            "ADMIN".equals(role.code())));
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
