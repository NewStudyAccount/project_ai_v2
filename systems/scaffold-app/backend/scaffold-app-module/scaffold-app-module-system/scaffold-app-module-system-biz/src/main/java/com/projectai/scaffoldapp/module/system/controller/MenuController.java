package com.projectai.scaffoldapp.module.system.controller;

import java.util.*;
import com.projectai.scaffoldapp.common.security.TokenClaimsAdapter;
import org.springframework.jdbc.core.JdbcTemplate;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.service.*;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.module.system.service.RoutePolicy.PREFIX;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import com.projectai.scaffoldapp.common.security.Center;

@RestController
@RequestMapping(PREFIX)
public class MenuController {
    private final Menus menus;
    private final Members members;
    private final Center center;
    private final Changes changes;

    public MenuController(Menus menus,Members members,Center center,Changes changes) {
        this.menus=menus; this.members=members; this.center=center; this.changes=changes;
    }

    @GetMapping("/me") @Guard(mode=Guard.Mode.AUTHENTICATED)
    public Object context(@AuthenticationPrincipal Jwt jwt,HttpServletRequest req,jakarta.servlet.http.HttpServletResponse res) {
        var token=TokenClaimsAdapter.from(jwt);
        var identity=members.login(token,(String)req.getAttribute("traceId"));
        String policyVersion=""+changes.version();
        res.setHeader("X-Policy-Version",policyVersion);
        return Map.of("memberId",""+identity.memberId(),"roles",identity.roles(),
            "permissions",identity.grants().stream().map(Access.Grant::permissionCode).distinct().sorted().toList(),
            "menus",menus.tree(Menus.View.NAVIGATION,identity,false,false),
            "policyVersion",policyVersion,"directory",center.directory(token));
    }

    @GetMapping("/permissions") @Guard("sys.permission.read")
    Object permissions(@RequestParam(required=false) String name,@RequestParam(required=false) String code,
                       @RequestParam(required=false) String routeKey,@RequestParam(required=false) Boolean adminOnly,
                       @RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int limit) {
        return menus.permissions(name,code,routeKey,adminOnly,cursor,limit);
    }

    @GetMapping("/menus") @Guard("sys.menu.read") @Transactional(readOnly=true)
    public Object menus(@RequestAttribute Actor actor) {
        var result=menus.management(actor);
        return tagged(result,result.get("version"));
    }

    @PostMapping("/menus") @Guard(value="sys.menu.write",admin=true)
    Object create(@RequestAttribute Actor actor,@RequestHeader(value="If-Match",required=false) String version,
                  @RequestBody Menus.Input input) {
        var result=menus.save(actor,version,null,input,false);
        return tagged(result,result.get("version"));
    }

    @PatchMapping("/menus/{id}") @Guard(value="sys.menu.write",admin=true)
    Object edit(@RequestAttribute Actor actor,@RequestHeader(value="If-Match",required=false) String version,
                @PathVariable String id,@RequestBody Menus.Input input) {
        var result=menus.save(actor,version,id,input,false);
        return tagged(result,result.get("version"));
    }

    record Delete(String reason) {}
    @DeleteMapping("/menus/{id}") @Guard(value="sys.menu.write",admin=true)
    Object remove(@RequestAttribute Actor actor,@RequestHeader(value="If-Match",required=false) String version,
                  @PathVariable String id,@RequestBody Delete input) {
        var request=new Menus.Input(null,null,null,null,null,null,null,null,null,input.reason());
        return menus.save(actor,version,id,request,true);
    }
}
