package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import com.projectai.scaffoldapp.common.security.TokenClaimsAdapter;
import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import com.projectai.scaffoldapp.module.audit.api.Audit;
import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import com.projectai.scaffoldapp.common.security.PublishedEndpoints;
import jakarta.servlet.http.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.dal.MemberMapper;
import com.projectai.scaffoldapp.common.security.Center;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Configuration
public class RoutePolicy implements WebMvcConfigurer, HandlerInterceptor, SmartInitializingSingleton {
    public static final String PREFIX="/api/scaffold-app/v1/system";
    private final Audit audit;
    private final PublishedEndpoints published;
    private final Center center;
    private final MemberMapper members;
    private final Access grants;
    private final Catalog catalog;
    private final JdbcTemplate db;
    private final ObjectProvider<RequestMappingHandlerMapping> mappings;

    public RoutePolicy(Audit audit,PublishedEndpoints published,Center center,MemberMapper members,Access grants,Catalog catalog,JdbcTemplate db,
                       @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> mappings) {
        this.audit=audit; this.published=published; this.center=center; this.members=members; this.grants=grants; this.catalog=catalog; this.db=db; this.mappings=mappings;
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override public void afterSingletonsInstantiated() {
        var active=db.queryForList("SELECT code FROM sys_permission WHERE lifecycle='ACTIVE'",String.class);
        mappings.getObject().getHandlerMethods().forEach((info,method) -> {
            for (String path:info.getPatternValues()) {
                if (!path.startsWith("/api/")) continue;
                Guard g=method.getMethodAnnotation(Guard.class);
                check(g!=null && info.getMethodsCondition().getMethods().size()==1,409);
                if (g.mode()==Guard.Mode.PUBLIC) published.register(info.getMethodsCondition().getMethods().iterator().next().name(),path);
                check(g.mode()==Guard.Mode.PERMISSION ? g.value().length>0 : g.value().length==0,409);
                if (g.value().length>1) check(g.combination()!=Guard.Combination.SINGLE,409);
                for (String code:g.value()) {
                    if (catalog.enabled(code)) check(active.contains(code) && catalog.operation(code)!=null,409);
                    catalog.bind(code,info.getMethodsCondition().getMethods().iterator().next()+" "+path);
                }
            }
        });
        check(active.containsAll(Catalog.ADMIN_ONLY),409);
        for (var p:catalog.pages()) if (catalog.enabled(p.query())) check(active.contains(p.query()),409);
        catalog.validateRoles(code -> {
            var id=db.queryForObject("SELECT id FROM sys_role WHERE code=? AND role_type='MODULE'",Long.class,code);
            return new HashSet<>(db.queryForList("SELECT permission_code FROM sys_role_rule WHERE role_id=?",String.class,id));
        });
        var adminRoles=db.queryForList("""
            SELECT id FROM sys_role WHERE code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
            """,Long.class);
        check(adminRoles.size()==1,409);
        long adminRoleId=adminRoles.getFirst();
        var fixed=new HashSet<>(Catalog.ADMIN_ONLY);
        for (var page:catalog.pages()) if (page.query().startsWith("sys.")) fixed.add(page.query());
        check(fixed.equals(new HashSet<>(db.queryForList("SELECT permission_code FROM sys_role_rule WHERE role_id=?",String.class,adminRoleId))),409);
        db.query("SELECT permission_code,owner_route_key FROM sys_menu WHERE node_type='BUTTON'",rs -> {
            var op=catalog.operation(rs.getString(1));
            if (op!=null) check(Objects.equals(op.page(),rs.getString(2)),409);
        });
        db.query("SELECT permission_code,scope_type,scope_target FROM sys_role_rule",rs -> {
            String code=rs.getString(1);
            if (catalog.operation(code)!=null && catalog.enabled(code))
                check(catalog.valid(code,new Access.Scope(rs.getString(2),rs.getString(3))),409);
        });
    }

    @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) {
        if (!(handler instanceof HandlerMethod method)) throw new Problem(403);
        var guard=method.getMethodAnnotation(Guard.class);
        check(guard!=null && !"HEAD".equals(req.getMethod()),403);
        if (guard.mode()==Guard.Mode.PUBLIC) {
            check(published.matches(req),403);
            return true;
        }
        check(req.getUserPrincipal() instanceof JwtAuthenticationToken,401);
        if ((PREFIX+"/me").equals(req.getRequestURI())) return true;
        var token=TokenClaimsAdapter.from(((JwtAuthenticationToken)req.getUserPrincipal()).getToken());
        try {
            authorize(req,res,guard,token);
            return true;
        } catch (Problem failure) {
            if (Set.of("POST","PUT","PATCH","DELETE").contains(req.getMethod())) {
                var member=members.find(token.issuer(),token.subject());
                var params=req.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                String target=params instanceof Map<?,?> vars && vars.get("id") instanceof String id
                    && id.matches("[1-9][0-9]{17}") ? id : "unspecified";
                String action=guard.value().length==1 ? guard.value()[0] : "request.rejected";
                try {
                    audit.failure(new Audit.Event(member==null?null:member.id(),"MEMBER",
                        action.length()<=64?action:"request.rejected","request",target,
                        (String)req.getAttribute("traceId"),failure.getMessage(),Map.of("method",req.getMethod())),
                        failure.status<500);
                } catch (IdGenerationException ex) {
                    LoggerFactory.getLogger(RoutePolicy.class).error("拒绝请求审计因发号故障未落库，trace={}", req.getAttribute("traceId"));
                }
            }
            throw failure;
        }
    }

    private void authorize(HttpServletRequest req,HttpServletResponse res,Guard guard,
                           TokenClaims token) {
        boolean sensitive=guard.sensitive() || Arrays.stream(guard.value()).anyMatch(code ->
            !"NORMAL".equals(db.queryForObject("SELECT sensitivity FROM sys_permission WHERE code=?",String.class,code)));
        if (sensitive) center.active(token);
        var member=members.find(token.issuer(),token.subject());
        check(member!=null && member.enabled(),403);
        var who=grants.current(member.id());
        res.setHeader("X-Policy-Version",db.queryForObject("SELECT policy_version FROM sys_policy WHERE singleton=1",String.class));
        if (guard.mode()==Guard.Mode.PERMISSION) {
            var codes=Arrays.stream(guard.value());
            check(guard.combination()==Guard.Combination.ANY ? codes.anyMatch(who::has) : codes.allMatch(who::has),403);
        }
        check(!guard.admin() || who.admin(),403);
        req.setAttribute("actor",new Actor(token,who,(String)req.getAttribute("traceId")));
    }
}
