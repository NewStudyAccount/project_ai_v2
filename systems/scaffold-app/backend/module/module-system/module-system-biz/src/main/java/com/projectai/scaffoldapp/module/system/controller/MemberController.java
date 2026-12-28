package com.projectai.scaffoldapp.module.system.controller;

import java.util.*;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.service.*;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.module.system.service.RoutePolicy.PREFIX;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.web.bind.annotation.*;
import com.projectai.scaffoldapp.common.security.Center;

@RestController
@RequestMapping(PREFIX)
public class MemberController {
    private final Members members;
    private final Center center;
    public MemberController(Members members,Center center) { this.members=members; this.center=center; }

    @GetMapping("/members") @Guard("sys.member.read")
    Object list(@RequestAttribute Actor actor,@RequestParam(required=false) String cursor,
                @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) String id,
                @RequestParam(required=false) String roleId,@RequestParam(required=false) Boolean enabled) {
        return members.list(actor,cursor,limit,id,roleId,enabled);
    }

    @GetMapping("/members/{id}") @Guard("sys.member.read")
    Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var rows=members.list(actor,null,1,id,null,null).items();
        check(!rows.isEmpty(),404);
        return tagged(rows.getFirst(),rows.getFirst().version());
    }

    @GetMapping("/directory") @Guard(value="sys.member.add",admin=true)
    Object directory(@RequestAttribute Actor actor,@RequestParam(required=false) String cursor,
                     @RequestParam(defaultValue="20") int limit) {
        return center.people(actor.token(),cursor,limit);
    }

    record Add(String userId,String reason) {}
    @PostMapping("/members") @Guard(value="sys.member.add",admin=true)
    Object add(@RequestAttribute Actor actor,@RequestBody Add input) {
        return members.add(actor,input.userId(),input.reason());
    }

    @GetMapping("/members/{id}/effective-permissions") @Guard(value="sys.member.read",admin=true)
    Object effective(@RequestAttribute Actor actor,@PathVariable String id) {
        return members.effective(actor,localId(id));
    }

    record Status(Boolean enabled,String reason) {}
    @PatchMapping("/members/{id}/status") @Guard(value="sys.member.status",admin=true)
    Object status(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Status input,
                  @RequestHeader(value="If-Match",required=false) String version) {
        var r=members.update(actor,localId(id),version,input.enabled(),null,input.reason());
        return tagged(r,r.get("version"));
    }

    record Assign(List<Members.Binding> roles,String reason) {}
    @PutMapping("/members/{id}/roles") @Guard(value="sys.member.grant",admin=true)
    Object assign(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Assign input,
                  @RequestHeader(value="If-Match",required=false) String version) {
        check(input.roles()!=null,400);
        var r=members.update(actor,localId(id),version,null,input.roles(),input.reason());
        return tagged(r,r.get("version"));
    }
}
