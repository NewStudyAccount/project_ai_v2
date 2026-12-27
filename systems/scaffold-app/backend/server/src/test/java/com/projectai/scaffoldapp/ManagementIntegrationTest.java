package com.projectai.scaffoldapp;

import java.util.*;
import java.util.concurrent.*;
import com.fasterxml.jackson.databind.*;
import com.projectai.scaffoldapp.platform.persistence.id.DateTimeIdGenerator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.http.MediaType;
import com.projectai.scaffoldapp.platform.authclient.Center;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SCAFFOLD_TEST_DB",matches="scaffold_app_test_[a-f0-9]{16}")
@SpringBootTest(properties={
    "spring.cloud.nacos.discovery.enabled=false","spring.cloud.nacos.config.enabled=false",
    "spring.cloud.nacos.config.import-check.enabled=false","spring.cloud.discovery.enabled=false",
    "spring.datasource.url=jdbc:mysql://192.168.99.100:3306/${SCAFFOLD_TEST_DB}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8",
    "app.bootstrap-subject=first","app.issuer=https://test.invalid","app.trust-store="
})
@AutoConfigureMockMvc
class ManagementIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired DateTimeIdGenerator generator;
    @MockitoBean Center center;
    final String base="/api/scaffold-app/v1/system";
    String admin;
    String adminRoleId;
    String dirId;
    String memberPageId;
    String auditPageId;
    String addBtnId;

    @AfterEach void resetDatabase() throws Exception {
        assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo(System.getenv("SCAFFOLD_TEST_DB"));
        try (var connection=db.getDataSource().getConnection()) {
            for (String table:List.of("member_role","role_rule","audit","menu","role","permission","policy","member"))
                db.execute("DELETE FROM sys_"+table);
            ScriptUtils.executeSqlScript(connection,new FileSystemResource("../../../../docs/scaffold-app/backend/init.sql"));
        }
    }

    @BeforeEach void prepare() throws Exception {
        resetDatabase();
        adminRoleId=db.queryForObject("SELECT id FROM sys_role WHERE code='ADMIN'",String.class);
        dirId=db.queryForObject("SELECT id FROM sys_menu WHERE node_type='DIRECTORY'",String.class);
        memberPageId=db.queryForObject("SELECT id FROM sys_menu WHERE route_key='member'",String.class);
        auditPageId=db.queryForObject("SELECT id FROM sys_menu WHERE route_key='audit'",String.class);
        addBtnId=db.queryForObject("SELECT id FROM sys_menu WHERE permission_code='sys.member.add'",String.class);
        assertThat(adminRoleId).matches("[1-9][0-9]{17}").isNotEqualTo("1");
        admin=call("first",get(base+"/me"),200).get("memberId").asText();
        assertThat(admin).matches("[1-9][0-9]{17}");
    }

    JsonNode call(String user,MockHttpServletRequestBuilder builder,int status) throws Exception {
        var res=mvc.perform(builder.with(jwt().jwt(j -> j.issuer("https://test.invalid").subject(user)
            .claim("scope","scaffold-app.api")))).andReturn().getResponse();
        String body=res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(res.getStatus()).as(body).isEqualTo(status);
        assertThat(res.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(body);
    }
    JsonNode write(MockHttpServletRequestBuilder b,Object value,int version,int status) throws Exception {
        if (version>0) b.header("If-Match","\""+version+"\"");
        return call("first",b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value)),status);
    }
    JsonNode writeRaw(MockHttpServletRequestBuilder b,String rawJson,int version,int status) throws Exception {
        if (version>0) b.header("If-Match","\""+version+"\"");
        return call("first",b.contentType(MediaType.APPLICATION_JSON).content(rawJson.getBytes(java.nio.charset.StandardCharsets.UTF_8)),status);
    }
    String role(String code) throws Exception {
        String id=write(post(base+"/roles"),Map.of("name",code,"code",code,"reason","创建"),0,200).get("id").asText();
        assertThat(id).matches("[1-9][0-9]{17}");
        return id;
    }
    Map<String,Object> rules(String... codes) {
        return Map.of("reason","修改","rules",Arrays.stream(codes).map(s -> Map.of("permissionCode",s)).toList());
    }
    Map<String,Object> assign(String id,String version) {
        return Map.of("reason","分配","roles",List.of(Map.of("id",id,"version",version)));
    }
    Map<String,Object> button(String code) {
        return Map.of("reason","增加","nodeType","BUTTON","name","导出","sortNo",20,"pageId",memberPageId,"permissionCode",code);
    }

    @Test void authenticationAndGuards() throws Exception {
        mvc.perform(get(base+"/me")).andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
        mvc.perform(get(base+"/me").with(jwt())).andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(403));
        var me=call("first",get(base+"/me"),200);
        assertThat(me.path("permissions").size()).isEqualTo(11);
        assertThat(me.path("menus").get(0).path("children").size()).isEqualTo(5);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_audit WHERE action_code='bootstrap'",Integer.class)).isOne();
        // 中心主体为 18 位数字字符串时仍独立生成本地 18 位成员 ID，不解析中心 sub 为本地主键
        String centerNumericSub="202612270905030042";
        var numericSubMe=call(centerNumericSub,get(base+"/me"),200);
        assertThat(numericSubMe.path("memberId").asText()).matches("[1-9][0-9]{17}").isNotEqualTo(centerNumericSub);
        assertThat(numericSubMe.path("roles").isEmpty()).isTrue();
        call(centerNumericSub,get(base+"/members"),403);
        write(patch(base+"/members/"+admin+"/status"),Map.of("enabled",false,"reason","停用"),2,409);
        write(put(base+"/members/"+admin+"/roles"),Map.of("roles",List.of(),"reason","清空"),2,409);
        doThrow(new com.projectai.scaffoldapp.platform.web.Problem(503)).when(center).active(any());
        call("first",get(base+"/members"),503);
        call("first",get(base+"/me"),200);
        write(post(base+"/roles"),Map.of("code","forbidden","name","失败","reason","测试"),0,503);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_role",Integer.class)).isOne();
    }

    @Test void rejectsNumericAndMalformedLocalIds() throws Exception {
        String r1=role("adj_a");
        String r2=role("adj_b");
        assertThat(r1).isNotEqualTo(r2);
        // 路径参数拒绝短数字与非法 ID
        call("first",get(base+"/roles/1"),400);
        call("first",get(base+"/members/1"),400);
        call("first",get(base+"/audit/1"),400);
        // JSON 请求体拒绝无引号数字 ID 与科学计数法
        writeRaw(put(base+"/members/"+admin+"/roles"),
            "{\"reason\":\"数字ID\",\"roles\":[{\"id\":"+adminRoleId+",\"version\":\"1\"}]}",2,400);
        writeRaw(post(base+"/roles"),
            "{\"code\":\"badcopy\",\"name\":\"非法\",\"sourceId\":"+r1+",\"sourceVersion\":\"1\",\"reason\":\"复制\"}",0,400);
        writeRaw(post(base+"/roles"),
            "{\"code\":\"badsci\",\"name\":\"科学计数\",\"sourceId\":2.0261227e17,\"sourceVersion\":\"1\",\"reason\":\"复制\"}",0,400);
        writeRaw(post(base+"/menus"),
            "{\"nodeType\":\"DIRECTORY\",\"name\":\"数字父\",\"parentId\":"+dirId+",\"visible\":true,\"sortNo\":1,\"reason\":\"测试\"}",1,400);
        // 长度错误的字符串 ID 返回 400
        write(put(base+"/members/"+admin+"/roles"),assign("1","1"),2,400);
        // 相邻角色精确选择与审计追溯
        write(put(base+"/roles/"+r2+"/rules"),rules("sys.audit.read"),1,200);
        assertThat(call("first",get(base+"/roles/"+r1),200).path("rules").isEmpty()).isTrue();
        assertThat(call("first",get(base+"/roles/"+r2),200).path("rules").size()).isOne();
        var audits=call("first",get(base+"/audit?targetId="+r2+"&outcome=SUCCESS"),200).path("items");
        assertThat(audits.size()).isGreaterThanOrEqualTo(2);
        assertThat(audits.get(0).path("id").asText()).matches("[1-9][0-9]{17}");
        assertThat(audits.get(0).path("targetId").asText()).isEqualTo(r2);
    }

    @Test void buttonGrantRevoke() throws Exception {
        String id=role("reader"),path=base+"/roles/"+id+"/rules";
        String code="report.item.export";
        var node=write(post(base+"/menus"),button(code),1,200);
        assertThat(node.path("id").isTextual()).isTrue();
        assertThat(node.path("id").asText()).matches("[1-9][0-9]{17}");
        write(post(base+"/menus"),button(code),2,409);
        write(post(base+"/menus"),button("report.Item.export"),2,400);
        write(put(path),rules(code),1,400);
        write(put(path),rules("sys.member.read","sys.member.add"),1,403);
        write(put(path),rules("sys.member.read",code),0,428);
        write(put(path),rules("sys.member.read",code),1,200);
        write(put(path),rules(),1,412);
        var user=call("reader",get(base+"/me"),200).path("memberId").asText();
        String bindings=base+"/members/"+user+"/roles";
        write(put(bindings),assign(id,"1"),1,412);
        write(put(bindings),assign(id,"2"),1,200);
        call("reader",get(base+"/members"),200);
        call("reader",get(base+"/members/"+admin+"/effective-permissions"),403);
        assertThat(call("first",get(base+"/members/"+user+"/effective-permissions"),200)
            .path("permissions").size()).isEqualTo(2);
        write(patch(base+"/roles/"+id),Map.of("enabled",false,"reason","停用"),2,200);
        call("reader",get(base+"/members"),403);
        String remove=base+"/menus/"+node.get("id").asText();
        assertThat(write(delete(remove),Map.of("reason","删除"),2,409).path("conflicts").size()).isOne();
        // 空规则更新不消耗规则发号，仅记录审计
        write(put(path),rules(),3,200);
        write(delete(remove),Map.of("reason","删除"),2,200);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_permission WHERE code=?",Integer.class,code)).isZero();
        assertThat(call("first",get(base+"/audit?outcome=DENIED"),200).path("items").isEmpty()).isFalse();
    }

    @Test void fixedRulesAndMenuIntegrity() throws Exception {
        write(delete(base+"/menus/"+addBtnId),Map.of("reason","移除"),1,200);
        assertThat(call("first",get(base+"/roles/"+adminRoleId),200).path("rules").size()).isEqualTo(11);
        var data=new HashMap<>(button("sys.member.add"));
        data.put("name","添加成员");
        write(post(base+"/menus"),data,2,200);
        write(patch(base+"/menus/"+dirId),Map.of("name","系统","visible",false,"sortNo",0,"reason","隐藏"),3,409);
        write(delete(base+"/menus/"+dirId),Map.of("reason","删除"),3,409);
        write(delete(base+"/menus/"+memberPageId),Map.of("reason","删除"),3,409);
        write(patch(base+"/roles/"+adminRoleId),Map.of("enabled",false,"reason","停用"),1,403);
        var list=call("first",get(base+"/permissions?limit=2"),200);
        assertThat(list.path("items").size()).isEqualTo(2);
        assertThat(list.has("nextCursor")).isTrue();
    }

    @Test void centerPreAddAndFirstLogin() throws Exception {
        when(center.names(any(),any())).thenReturn(Map.of("second","合成"));
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var added=pool.submit(() -> write(post(base+"/members"),Map.of("userId","second","reason","预添加"),0,200));
            var first=pool.submit(() -> call("second",get(base+"/me"),200));
            assertThat(first.get().path("memberId")).isEqualTo(added.get().path("id"));
        }
        var id=call("second",get(base+"/me"),200).path("memberId").asText();
        db.update("INSERT INTO sys_member(id,issuer,subject,created_at,updated_at) VALUES(?,'https://other.invalid','second',NOW(),NOW())",
                generator.nextId());
        assertThat(call("second",get(base+"/me"),200).path("memberId").asText()).isEqualTo(id);
        write(patch(base+"/members/"+id+"/status"),Map.of("enabled",false,"reason","停用"),1,200);
        call("second",get(base+"/me"),403);
        write(post(base+"/members"),Map.of("userId","second","reason","重复添加"),0,200);
        call("second",get(base+"/me"),403);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_member WHERE subject='second'",Integer.class)).isEqualTo(2);
    }

    @Test void auditFailureRollsBack() throws Exception {
        long version=db.queryForObject("SELECT policy_version FROM sys_policy WHERE singleton=1",Long.class);
        db.execute("""
            CREATE TRIGGER test_reject_audit BEFORE INSERT ON sys_audit FOR EACH ROW
            BEGIN IF NEW.outcome='SUCCESS' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='test'; END IF; END
            """);
        try {
            write(post(base+"/menus"),button("report.data.export"),1,503);
            assertThat(db.queryForObject("SELECT policy_version FROM sys_policy WHERE singleton=1",Long.class)).isEqualTo(version);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_permission",Integer.class)).isEqualTo(11);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_audit WHERE outcome='FAILED'",Integer.class)).isOne();
        } finally { db.execute("DROP TRIGGER test_reject_audit"); }
    }

    @Test void roleChangesAndAuditFilters() throws Exception {
        String r=role("readers");
        write(put(base+"/roles/"+r+"/rules"),rules("sys.audit.read"),1,200);
        var viewer=call("second",get(base+"/me"),200).path("memberId").asText();
        write(put(base+"/members/"+viewer+"/roles"),assign(r,"2"),1,200);
        call("second",get(base+"/members"),403);
        var events=call("second",get(base+"/audit?moduleCode=sys&targetId="+viewer+"&outcome=SUCCESS&actorId="+admin),200);
        var entry=events.path("items").get(0);
        assertThat(entry.has("actorName")).isFalse();
        var detail=call("second",get(base+"/audit/"+entry.path("id").asText()),200);
        assertThat(detail.path("detail").has("after")).isTrue();
        assertThat(detail.toString()).doesNotContain("secret","token","displayName");
        var copy=Map.of("name","副本","code","copy","sourceId",r,"sourceVersion","1","reason","复制");
        write(post(base+"/roles"),copy,0,412);
        var updated=new HashMap<>(copy);
        updated.put("sourceVersion","2");
        String id=write(post(base+"/roles"),updated,0,200).path("id").asText();
        var role=call("first",get(base+"/roles/"+id),200);
        assertThat(role.path("enabled").asBoolean()).isFalse();
        assertThat(role.path("memberCount").asInt()).isZero();
        assertThat(role.path("rules").size()).isOne();
        write(delete(base+"/roles/"+id),Map.of("reason","删除"),1,409);
        write(put(base+"/roles/"+id+"/rules"),rules(),1,200);
        write(delete(base+"/roles/"+id),Map.of("reason","删除"),2,200);
        call("first",get(base+"/roles/"+id),404);
    }

    @Test void concurrentGrantAndDelete() throws Exception {
        String role=role("viewer");
        String code="data.item.print";
        var id=write(post(base+"/menus"),button(code),1,200).get("id").asText();
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var set=pool.submit(() -> postAs("first",put(base+"/roles/"+role+"/rules"),rules("sys.member.read",code),1));
            var remove=pool.submit(() -> postAs("first",delete(base+"/menus/"+id),Map.of("reason","删除"),2));
            assertThat(List.of(set.get(),remove.get())).containsExactlyInAnyOrder(200,409);
        }
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM sys_role_rule r LEFT JOIN sys_permission p ON r.permission_code=p.code
            WHERE p.code IS NULL
            """,Integer.class)).isZero();
    }

    int postAs(String user,MockHttpServletRequestBuilder request,Object payload,int version) throws Exception {
        return mvc.perform(request.with(jwt().jwt(j -> j.subject(user).issuer("https://test.invalid")
              .claim("scope","scaffold-app.api"))).header("If-Match","\""+version+"\"")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload))).andReturn().getResponse().getStatus();
    }

    @Test void simultaneousAdminRemoval() throws Exception {
        String second=call("second",get(base+"/me"),200).path("memberId").asText();
        write(put(base+"/members/"+second+"/roles"),assign(adminRoleId,"1"),1,200);
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var payload=Map.of("reason","撤回","roles",List.of());
            var a=pool.submit(() -> postAs("first",put(base+"/members/"+second+"/roles"),payload,2));
            var b=pool.submit(() -> postAs("second",put(base+"/members/"+admin+"/roles"),payload,2));
            assertThat(List.of(a.get(),b.get())).containsExactlyInAnyOrder(200,403);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_member_role WHERE role_id=?",Integer.class,Long.parseLong(adminRoleId))).isOne();
    }

    @Autowired com.projectai.scaffoldapp.modules.rbac.service.Members members;
    @Autowired com.projectai.scaffoldapp.modules.rbac.service.Changes changes;

    @Test void operatorRecovery() throws Exception {
        // 过期版本不会触发恢复
        var stale=Map.<String,Object>of("replacement","replacement","previous",admin,"expectedVersion",changes.version()+99,
            "recoveryReason","版本不匹配");
        stale.forEach((key,value) -> org.springframework.test.util.ReflectionTestUtils.setField(members,key,value));
        try {
            assertThat(call("replacement",get(base+"/me"),200).path("roles").isEmpty()).isTrue();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(members,"replacement","");
        }
        // 正确版本与管理员集合完成恢复
        var fields=Map.<String,Object>of("replacement","replacement","previous",admin,"expectedVersion",changes.version(),
            "recoveryReason","已核验原人员失效");
        fields.forEach((key,value) -> org.springframework.test.util.ReflectionTestUtils.setField(members,key,value));
        try {
            var me=call("replacement",get(base+"/me"),200);
            assertThat(me.path("roles").toString()).contains("ADMIN");
            call("replacement",get(base+"/me"),200);
            call("first",get(base+"/roles"),403);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_audit WHERE action_code='admin.recover'",Integer.class)).isOne();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(members,"replacement","");
        }
    }

    @Test void bootstrapDisabledAndConcurrent() throws Exception {
        db.update("UPDATE sys_policy SET bootstrapped_at=NULL WHERE singleton=1");
        db.update("DELETE FROM sys_member_role");
        db.update("UPDATE sys_member SET enabled=0");
        call("first",get(base+"/me"),403);
        assertThat(db.queryForObject("SELECT bootstrapped_at IS NULL FROM sys_policy WHERE singleton=1",Boolean.class)).isTrue();
        db.update("UPDATE sys_member SET enabled=1");
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(() -> call("first",get(base+"/me"),200));
            var b=pool.submit(() -> call("first",get(base+"/me"),200));
            assertThat(a.get().path("memberId")).isEqualTo(b.get().path("memberId"));
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_member_role",Integer.class)).isOne();
    }

    @Test void preserveHiddenRulesAndBindings() throws Exception {
        var role=role("observer");
        var code="sys.audit.read";
        write(put(base+"/roles/"+role+"/rules"),rules(code,"sys.role.read","sys.menu.read","sys.member.read","sys.permission.read"),1,200);
        var user=call("viewer",get(base+"/me"),200).get("memberId").asText();
        write(put(base+"/members/"+user+"/roles"),assign(role,"2"),1,200);
        for (var url:List.of("/members","/roles","/permissions","/menus","/audit")) call("viewer",get(base+url),200);
        call("viewer",post(base+"/roles"),403);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_audit WHERE actor_id=? AND outcome='DENIED' AND action_code='sys.role.write'",
            Integer.class,Long.parseLong(user))).isOne();
        var menu=Map.of("name","审计","visible",false,"sortNo",5,"reason","调整","parentId",dirId);
        write(patch(base+"/menus/"+auditPageId),menu,1,200);
        call("viewer",get(base+"/audit"),200);
        write(delete(base+"/menus/"+auditPageId),Map.of("reason","移除导航"),2,200);
        var tree=call("first",get(base+"/roles/"+role),200).path("tree");
        assertThat(tree.toString()).contains("detached",code);
        write(put(base+"/roles/"+role+"/rules"),rules(code),2,200);
        call("viewer",get(base+"/audit"),200);
        call("viewer",get(base+"/roles"),403);
        write(patch(base+"/members/"+user+"/status"),Map.of("enabled",false,"reason","停用"),2,200);
        call("viewer",get(base+"/me"),403);
        write(patch(base+"/members/"+user+"/status"),Map.of("enabled",true,"reason","启用"),3,200);
        call("viewer",get(base+"/audit"),200);
        assertThat(call("viewer",get(base+"/me"),200).path("menus").isEmpty()).isTrue();
    }

    @Test void selfGrantAndPreserveAdmin() throws Exception {
        long originalBindingId=db.queryForObject("SELECT id FROM sys_member_role WHERE member_id=? AND role_id=?",
                Long.class,Long.parseLong(admin),Long.parseLong(adminRoleId));
        var id=role("self");
        write(post(base+"/menus"),button("reports.item.print"),1,200);
        var path=base+"/roles/"+id+"/rules";
        write(put(path),rules("sys.member.read","reports.item.print"),1,200);
        var binding=base+"/members/"+admin+"/roles";
        var adminRole=Map.of("id",adminRoleId,"version","1");
        var payload=Map.of("reason","自授","roles",List.of(adminRole,Map.of("id",id,"version","2")));
        write(put(binding),payload,2,200);
        assertThat(call("first",get(base+"/me"),200).toString()).contains("reports.item.print");
        // 未变更的 ADMIN 绑定行主键不变
        assertThat(db.queryForObject("SELECT id FROM sys_member_role WHERE member_id=? AND role_id=?",
                Long.class,Long.parseLong(admin),Long.parseLong(adminRoleId))).isEqualTo(originalBindingId);
        write(put(binding),assign(adminRoleId,"1"),3,200);
        assertThat(call("first",get(base+"/me"),200).toString()).doesNotContain("reports.item.print");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_audit WHERE actor_id=target_id AND action_code='member.grant'",
            Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT granted_by IS NULL FROM sys_member_role WHERE role_id=?",Boolean.class,Long.parseLong(adminRoleId))).isTrue();
    }

    @Test void menuStructureAndReadOnlyViews() throws Exception {
        var directory=Map.of("reason","分组","nodeType","DIRECTORY","name","分组","visible",true,"sortNo",1,"parentId",dirId);
        String id=write(post(base+"/menus"),directory,1,200).get("id").asText();
        write(patch(base+"/menus/"+dirId),Map.of("reason","循环","name","原目录","visible",true,"sortNo",1,"parentId",id),2,409);
        write(post(base+"/menus"),Map.of("nodeType","PAGE","name","重复","routeKey","member","reason","重复","visible",true,"sortNo",1),2,409);
        write(delete(base+"/menus/"+auditPageId),Map.of("reason","重挂"),2,200);
        write(post(base+"/menus"),Map.of("nodeType","PAGE","name","审计","routeKey","audit","reason","重新挂载","visible",true,"sortNo",1),3,200);
        String role=role("menuReader");
        write(put(base+"/roles/"+role+"/rules"),rules("sys.menu.read"),1,200);
        String user=call("viewer",get(base+"/me"),200).path("memberId").asText();
        write(put(base+"/members/"+user+"/roles"),assign(role,"2"),1,200);
        var view=call("viewer",get(base+"/menus"),200);
        assertThat(view.has("pages")).isFalse();
        assertThat(view.path("items").get(0).path("sortNo").asInt()).isOne();
    }

    @Test void menuChangesDoNotInvalidateRoleOrMember() throws Exception {
        String role=role("reader");
        String user=call("viewer",get(base+"/me"),200).path("memberId").asText();
        write(patch(base+"/menus/"+dirId),Map.of("reason","换图标","name","系统","visible",true,"sortNo",1,"icon","settings"),1,200);
        write(put(base+"/members/"+user+"/roles"),assign(role,"1"),1,200);
        write(put(base+"/roles/"+role+"/rules"),rules("sys.audit.read"),1,200);
        call("viewer",get(base+"/audit"),200);
        write(put(base+"/roles/"+role+"/rules"),Map.of("rules",List.of(
            Map.of("permissionCode","sys.member.read","scopeType","SELF")),"reason","非法范围"),2,400);
        call("viewer",get(base+"/audit"),200);
    }

    @Autowired com.projectai.scaffoldapp.modules.rbac.service.Catalog catalog;
    @Autowired com.projectai.scaffoldapp.modules.rbac.facade.Access access;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

    @Test void treeIndependentPermissionsAndMenuReuse() throws Exception {
        String id=role("custom_reader");
        String custom="orders.item.view";
        write(post(base+"/menus"),button(custom),1,200);
        var ext=mock(com.projectai.scaffoldapp.modules.rbac.facade.Extension.class);
        when(ext.module()).thenReturn("orders");
        when(ext.enabled()).thenReturn(true);
        when(ext.operations()).thenReturn(List.of(
            new com.projectai.scaffoldapp.modules.rbac.facade.Extension.Operation(custom,"member",Set.of()),
            new com.projectai.scaffoldapp.modules.rbac.facade.Extension.Operation("orders.item.count",null,Set.of("SELF","ALL"))));
        var moduleCatalog=new com.projectai.scaffoldapp.modules.rbac.service.Catalog(List.of(ext));
        db.update("""
                INSERT INTO sys_permission(id,code,module_code,name,resource_code,action_code)
                VALUES(?,'orders.item.count','orders','计数','item','count')
                """,generator.nextId());
        var service=new com.projectai.scaffoldapp.modules.rbac.service.Roles(db,changes,moduleCatalog,generator);
        var actor=new com.projectai.scaffoldapp.modules.rbac.facade.Actor(null,access.current(Long.parseLong(admin)),"test");
        var wanted=List.of(
            new com.projectai.scaffoldapp.modules.rbac.service.Roles.Rule("sys.member.read","ALL",""),
            new com.projectai.scaffoldapp.modules.rbac.service.Roles.Rule(custom,"ALL",""),
            new com.projectai.scaffoldapp.modules.rbac.service.Roles.Rule("orders.item.count","SELF",""));
        service.grant(actor,id,"\"1\"",wanted,"测试");
        moduleCatalog.bind(custom,"GET /api/scaffold-app/v1/orders/items");
        assertThat(moduleCatalog.endpoints(custom)).hasSize(1);
        assertThat(db.queryForObject("SELECT origin FROM sys_permission WHERE code=?",String.class,custom)).isEqualTo("MENU");
        service.grant(actor,id,"\"2\"",List.of(wanted.getLast()),"保留独立授权");
        assertThat(service.rules(Long.parseLong(id))).containsExactly(wanted.getLast());
    }

    @Test void targetRemovalAfterConcurrentGrantSeesReference() throws Exception {
        var inserted=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var target=new com.projectai.scaffoldapp.modules.rbac.facade.Access.Scope("report.team","9");
        String role=role("scope_reader");
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var writer=pool.submit(() -> transaction.executeWithoutResult(status -> {
                db.update("""
                    INSERT INTO sys_role_rule(id,role_id,permission_code,scope_type,scope_target)
                    VALUES(?,?,'sys.audit.read','report.team','9')
                    """,generator.nextId(),Long.parseLong(role));
                inserted.countDown();
                try { release.await(3,TimeUnit.SECONDS); }
                catch (InterruptedException e) { throw new IllegalStateException(e); }
            }));
            assertThat(inserted.await(5,TimeUnit.SECONDS)).isTrue();
            var deletion=pool.submit(() -> transaction.executeWithoutResult(status -> access.ensureUnreferenced(target)));
            release.countDown();
            writer.get();
            assertThatThrownBy(deletion::get).hasCauseInstanceOf(com.projectai.scaffoldapp.platform.web.Problem.class);
        }
    }

    @Test void registeredSensitiveAndUnknownEndpoint() throws Exception {
        clearInvocations(center);
        call("first",get(base+"/me"),200);
        verify(center,never()).active(any());
        call("first",get(base+"/members"),200);
        call("first",get(base+"/members"),200);
        verify(center,times(2)).active(any());
        call("first",get(base+"/unregistered"),403);
    }
}
