package com.projectai.scaffoldapp;

import java.util.*;
import java.util.concurrent.*;
import com.fasterxml.jackson.databind.*;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.mybatis.guard.SchemaRequirement;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.http.MediaType;
import com.projectai.scaffoldapp.common.security.Center;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={
    "spring.cloud.nacos.discovery.enabled=false","spring.cloud.nacos.config.enabled=false",
    "spring.cloud.nacos.config.import-check.enabled=false","spring.cloud.discovery.enabled=false",
    "spring.datasource.url=jdbc:mysql://192.168.99.100:3306/${SCAFFOLD_TEST_DB}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8",
    "app.bootstrap-subject=first","app.issuer=https://test.invalid","app.trust-store="
})
@AutoConfigureMockMvc
abstract class ManagementSupport {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoSpyBean DateTimeIdGenerator generator;
    @MockitoBean Center center;
    @MockitoSpyBean JwtDecoder decoder;
    @Autowired List<SchemaRequirement> requirements;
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
            for (String table:List.of("dict_binding","dict_item","dict_type","member_role","role_rule","audit","menu","role","permission","policy","member"))
                db.execute("DELETE FROM sys_"+table);
            for (String script : List.of("init.sql", "dictionary-init.sql"))
                ScriptUtils.executeSqlScript(connection,new FileSystemResource("../../../../docs/scaffold-app/backend/"+script));
            assertThat(db.queryForObject("SELECT menu_version FROM sys_policy",Long.class)).isEqualTo(2L);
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
            .audience(List.of("scaffold-app-api")).claim("scope","scaffold-app.api")))).andReturn().getResponse();
        String body=res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(res.getStatus()).as(body).isEqualTo(status);
        assertThat(res.getHeader("Cache-Control")).contains("no-store");
        assertThat(res.getHeader("X-Request-Id")).isNotBlank();
        var result = json.readTree(body);
        if (status >= 400) {
            assertThat(result.path("traceId").asText()).isEqualTo(res.getHeader("X-Request-Id"));
            assertThat(result.path("code").asText()).isNotBlank();
            assertThat(result.path("message").asText()).isNotBlank();
        }
        return result;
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
    int postAs(String user,MockHttpServletRequestBuilder request,Object payload,int version) throws Exception {
        return mvc.perform(request.with(jwt().jwt(j -> j.subject(user).issuer("https://test.invalid")
              .audience(List.of("scaffold-app-api")).claim("scope","scaffold-app.api"))).header("If-Match","\""+version+"\"")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload))).andReturn().getResponse().getStatus();
    }
}
