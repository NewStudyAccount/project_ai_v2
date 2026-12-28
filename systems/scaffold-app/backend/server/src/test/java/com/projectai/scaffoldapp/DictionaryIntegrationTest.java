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

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.module.system.api.Access;
import com.projectai.scaffoldapp.module.system.api.dictionary.*;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore;
import com.projectai.scaffoldapp.module.system.service.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@EnabledIfEnvironmentVariable(named="SCAFFOLD_TEST_DB",matches="scaffold_app_test_[a-f0-9]{16}")
@Import(DictionaryIntegrationTest.Consumers.class)
class DictionaryIntegrationTest extends ManagementSupport {
    @Autowired Dictionaries dictionaries;
    @Autowired DictionaryManager manager;
    @Autowired DictionaryStore store;
    @Autowired DictionaryCatalog declarations;
    @Autowired Access access;
    @Autowired Changes changes;
    @Autowired Catalog catalog;
    @Autowired TransactionTemplate tx;
    @Autowired com.projectai.scaffoldapp.common.mybatis.guard.DatabaseGuard guard;

    private static final String KEY="test.role.code";
    private final String root=base+"/dictionaries";
    private final Map<String,String> reason=Map.of("reason","变更");

    // 仅隔离库用自定义角色作为消费方，查询真实事务中提交的记录。
    @TestConfiguration
    static class Consumers {
        @Bean DictionaryField codeField(JdbcTemplate db) { return field(db,KEY); }
        @Bean DictionaryField otherField(JdbcTemplate db) { return field(db,"test.role.other"); }
        DictionaryField field(JdbcTemplate db,String key) {
            return new DictionaryField() {
                public String field() { return key; }
                public String permission() { return "sys.role.read"; }
                public List<String> positions() { return List.of("创建","列表","详情"); }
                public Map<String,Set<Long>> references() {
                    var refs=new HashMap<String,Set<Long>>();
                    db.query("SELECT id,code FROM sys_role WHERE role_type='CUSTOM'",rs -> {
                        refs.computeIfAbsent(rs.getString(2),k -> new HashSet<>()).add(rs.getLong(1));
                    });
                    return refs;
                }
            };
        }
    }

    Actor actor() { return new Actor(null,access.current(Long.parseLong(admin),"ADMIN"),"dict-test"); }
    String create(String code) throws Exception {
        return write(post(root),Map.of("code",code,"name",code,"structure","TREE","reason","创建"),0,200).get("id").asText();
    }
    JsonNode read(String id) throws Exception { return call("first",get(root+"/"+id),200); }
    Map<String,Object> item(String value,String name,boolean enabled,boolean def) {
        return Map.of("option",Map.of("value",value,"label",name,"enabled",enabled),"makeDefault",def,"reason","编辑");
    }
    String add(String id) throws Exception {
        write(post(root+"/"+id+"/items"),item("A","甲",true,false),1,200);
        return read(id).at("/items/0/id").asText();
    }

    @Test void builtinAndAccess() throws Exception {
        var result=call("first",get(root+"?origin=SYSTEM&limit=2"),200);
        assertThat(result.path("items").size()).isEqualTo(2);
        String id=result.at("/items/0/id").asText();
        assertThat(call("first",get(root+"?cursor="+result.path("nextCursor").asText()),200).path("items").size()).isEqualTo(3);
        write(delete(root+"/"+id),reason,1,403);
        String copy=write(post(root+"/"+id+"/copy"),Map.of("name","副本","code","copy.status","reason","复制"),1,200).get("id").asText();
        assertThat(read(copy).at("/items/0/id")).isNotEqualTo(read(id).at("/items/0/id"));
        assertThat(call("first",get(root+"/"+copy+"/references"),200).get("bindings").asInt()).isZero();
        mvc.perform(get(root)).andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
        String viewer=call("viewer",get(base+"/me"),200).get("memberId").asText();
        var role=role("viewer");
        String grants=base+"/roles/"+role+"/rules";
        write(put(grants),rules("sys.member.read"),1,200);
        write(put(base+"/members/"+viewer+"/roles"),assign(role,"2"),1,200);
        call("viewer",get(root),403);
        var fields=Map.of("fields",List.of("sys.member.enabled"));
        var options=call("viewer",post(root+"/options").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(fields)),200);
        assertThat(options.at("/0/items/0/value").asText()).isEqualTo("true");
        assertThat(options.toString()).doesNotContain("bindings","positions","\"id\"");
        for (String extra:List.of("sys.role.roleType","missing.value.unknown"))
            call("viewer",post(root+"/options").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("fields",List.of("sys.member.enabled",extra)))),403);
        write(put(grants),rules("sys.dictionary.read","sys.dictionary.write"),2,403);
        write(put(grants),rules("sys.dictionary.read"),2,200);
        call("viewer",get(root),200);
        call("viewer",get(root+"/"+copy+"/history"),403);
        call("viewer",delete(root+"/"+copy),403);
        write(put(grants),rules(),3,200);
        call("viewer",get(root),403);
        doThrow(new Problem(401)).when(center).active(any());
        call("first",get(root),401);
        doThrow(new Problem(503)).when(center).active(any());
        write(post(root+"/options"),fields,0,503);
        write(delete(root+"/"+copy),reason,1,503);
    }

    @Test void editableLifecycleAndHistory() throws Exception {
        long policy=changes.version();
        var request=Map.of("code","system.bad","name","内置","structure","TREE","reason","新建");
        write(post(root),request,0,400);
        String id=create("demo.level"),url=root+"/"+id;
        var change=Map.of("name","级别","enabled",true,"reason","修改");
        write(put(url),change,0,428);
        write(put(url),change,2,412);
        write(put(url),change,1,200);
        write(post(url+"/items"),item("01","一级",true,true),2,200);
        var detail=read(id);
        var first=detail.at("/head/defaultItemId").asText();
        assertThat(first).isEqualTo(detail.at("/items/0/id").asText());
        write(delete(url+"/items/"+first),reason,3,409);
        write(post(url+"/items"),item("1","一级",true,false),3,409);
        write(post(url+"/items"),item("1","第二项",true,true),3,200);
        assertThat(read(id).at("/head/defaultItemId").asText()).isNotEqualTo(first);
        write(delete(url+"/items/"+first),reason,4,200);
        write(post(url+"/items"),item("01","新一级",true,false),5,409);
        write(delete(url),reason,5,409);
        var history=call("first",get(url+"/history"),200).path("items");
        assertThat(history.toString()).contains("dictionary.item.add","defaultItemId","STATE_CONFLICT");
        assertThat(changes.version()).isEqualTo(policy);
        String other=create("demo.other");
        write(delete(root+"/"+other),reason,1,200);
        call("first",get(root+"/"+other),404);
        write(post(root),Map.of("code","demo.other","name","新名","structure","FLAT","reason","新增"),0,409);
    }

    @Test void treeAndImportAreAtomic() throws Exception {
        String id=create("demo.tree"),url=root+"/"+id;
        var tree=List.of(Map.of("value","C","label","三级","parent","B"),
                Map.of("value","B","label","二级","parent","A"),Map.of("value","A","label","一级"));
        write(post(url+"/import"),Map.of("items",tree,"reason","树"),1,200);
        var exported=call("first",get(url+"/export"),200);
        assertThat(exported.toString()).doesNotContain("\"id\"","makeDefault","bindings");
        String other=create("demo.roundtrip");
        write(post(root+"/"+other+"/import"),Map.of("items",exported,"reason","往返"),1,200);
        assertThat(call("first",get(root+"/"+other+"/export"),200)).isEqualTo(exported);
        var bad=List.of(Map.of("value","Y","label","合法"),Map.of("value","D","label","四级","parent","C"));
        write(post(url+"/import"),Map.of("items",bad,"reason","拒绝"),2,409);
        write(post(url+"/import"),Map.of("items",List.of(Map.of("label","数字","value",1)),"reason","拒绝"),2,400);
        write(post(url+"/import"),Map.of("items",Collections.nCopies(101,tree.getFirst()),"reason","过量"),2,400);
        assertThat(read(id).get("items").size()).isEqualTo(3);
        String first=read(id).at("/items/0/id").asText(),last=read(id).at("/items/2/id").asText();
        write(put(url+"/items/"+first),Map.of("option",Map.of("value","A","label","一级","parent","C"),
                "makeDefault",false,"reason","成环"),2,409);
        write(put(url+"/items/"+last),Map.of("option",tree.getFirst(),"makeDefault",true,"reason","默认"),2,200);
        write(put(url+"/items/"+first),item("A","一级",false,false),3,200);
        assertThat(read(id).at("/head/defaultItemId").isNull()).isTrue();
        write(put(url+"/items/"+first),item("A","一级",true,false),4,200);
        assertThat(read(id).at("/items/2/option/enabled").asBoolean()).isTrue();
    }

    @Test void simultaneousWritesAndAuditRollback() throws Exception {
        String id=create("demo.race");
        var change=Map.of("name","修改","enabled",true,"reason","测试");
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(() -> postAs("first",put(root+"/"+id),change,1));
            var b=pool.submit(() -> postAs("first",put(root+"/"+id),change,1));
            assertThat(List.of(a.get(),b.get())).containsExactlyInAnyOrder(200,412);
        }
        db.execute("CREATE TRIGGER reject_dict_audit BEFORE INSERT ON sys_audit FOR EACH ROW BEGIN IF NEW.outcome='SUCCESS' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='failure'; END IF; END");
        try {
            write(post(root+"/"+id+"/items"),item("A","甲",true,false),2,503);
            assertThat(read(id).at("/head/version").asText()).isEqualTo("2");
            assertThat(read(id).get("items").size()).isZero();
        } finally { db.execute("DROP TRIGGER reject_dict_audit"); }
        doThrow(new IdGenerationException("failed")).when(generator).nextIdStr();
        write(post(root+"/"+id+"/items"),item("A","甲",true,false),2,503);
    }

    @Test void schemaDriftStopsStartup() {
        db.execute("RENAME TABLE sys_dict_binding TO missing_binding");
        try { assertThatThrownBy(guard::verify).hasMessageContaining("sys_dict_binding"); }
        finally { db.execute("RENAME TABLE missing_binding TO sys_dict_binding"); }
        db.execute("ALTER TABLE sys_dict_item DROP INDEX uq_dict_value");
        try { assertThatThrownBy(guard::verify).hasMessageContaining("item_value"); }
        finally { db.execute("ALTER TABLE sys_dict_item ADD UNIQUE KEY uq_dict_value (dict_id,item_value)"); }
        for (String update: List.of(
                "UPDATE sys_dict_item SET parent_id=100000000000000000 LIMIT 1",
                "UPDATE sys_dict_item SET dict_id=100000000000000000 LIMIT 1",
                "UPDATE sys_dict_type SET default_item_id=100000000000000000 LIMIT 1",
                "UPDATE sys_dict_item SET label='漂移' LIMIT 1",
                "UPDATE sys_dict_binding SET field_code='unexpected' LIMIT 1")) {
            tx.executeWithoutResult(status -> {
                db.update(update);
                assertThatThrownBy(guard::verify).isInstanceOf(RuntimeException.class);
                status.setRollbackOnly();
            });
        }
        guard.verify();
    }

    @Test void twoCachesAndBindingChanges() throws Exception {
        String id=create("demo.cache"),itemId=add(id);
        var actor=actor();
        dictionaries.bind(actor,id,"\"2\"",KEY,"接入");
        var second=new DictionaryService(store,declarations,catalog,generator,changes);
        for (var reader:List.of(dictionaries,second))
            assertThat(reader.options(actor,List.of(KEY)).getFirst().label("A")).isEqualTo("甲");
        write(put(root+"/"+id+"/items/"+itemId),item("A","更新",true,false),3,200);
        for (var reader:List.of(dictionaries,second))
            assertThat(reader.options(actor,List.of(KEY)).getFirst().label("A")).isEqualTo("更新");
        var fake=mock(Catalog.class);
        var disabled=new DictionaryService(store,declarations,fake,generator,changes);
        assertThatThrownBy(() -> disabled.options(actor,List.of(KEY))).isInstanceOf(Problem.class);
        var observed=spy(new DictionaryStore(db));
        var probe=new DictionaryService(observed,declarations,catalog,generator,changes);
        var keys=List.of(KEY,"sys.menu.nodeType","sys.role.roleType");
        probe.options(actor,keys);
        verify(observed,times(1)).entries(argThat(c -> c.size()==3));
        dictionaries.unbind(actor,id,"\"4\"",KEY,"退场");
        assertThatThrownBy(() -> second.options(actor,List.of(KEY))).isInstanceOf(Problem.class);
    }

    @Test void recordDedupAndConsumerFailure() throws Exception {
        String id=create("demo.references"),itemId=add(id);
        var actor=actor();
        dictionaries.bind(actor,id,"\"2\"",KEY,"接入");
        dictionaries.bind(actor,id,"\"3\"","test.role.other","接入");
        role("A");
        var refs=manager.references(id);
        assertThat(refs.bindings()).isEqualTo(2);
        assertThat(refs.positions()).hasSize(3);
        assertThat(refs.total()).isOne();
        assertThat(refs.counts().getFirst().count()).isOne();
        write(delete(root+"/"+id+"/items/"+itemId),reason,4,409);
        assertThatThrownBy(() -> dictionaries.unbind(actor,id,"\"4\"",KEY,"退场")).isInstanceOf(Problem.class);
        write(post(root+"/"+id+"/import"),Map.of("reason","转换","items",List.of(Map.of("value","B","label","下级","parent","A"))),4,409);
        db.update("UPDATE sys_dict_binding SET module_code='absent' WHERE dict_id=?",id);
        assertThat(manager.references(id).available()).isFalse();
        write(delete(root+"/"+id+"/items/"+itemId),reason,4,503);
        db.update("UPDATE sys_dict_binding SET module_code='test' WHERE dict_id=?",id);
        write(put(root+"/"+id+"/items/"+itemId),item("A","甲",false,false),4,200);
        tx.executeWithoutResult(s -> dictionaries.validate(Map.of(KEY,List.of("A")),() -> Map.of(KEY,Set.of("A"))));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> dictionaries.validate(Map.of(KEY,List.of("A")),Map::of)))
                .isInstanceOf(Problem.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> dictionaries.validate(Map.of(KEY,List.of("A","unknown")),() -> Map.of(KEY,Set.of("A")))))
                .isInstanceOf(Problem.class);
    }

    @Test void firstReferenceAndRetirementUseSameLock() throws Exception {
        var locked=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        String id=create("demo.lock"),itemId=add(id);
        dictionaries.bind(actor(),id,"\"2\"",KEY,"接入");
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var writer=pool.submit(() -> tx.executeWithoutResult(status -> {
                dictionaries.validate(Map.of(KEY,List.of("A")),Map::of);
                db.update("INSERT INTO sys_role(id,code,name,module_code,role_type,created_at,updated_at) VALUES(?,'A','角色','sys','CUSTOM',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",generator.nextId());
                locked.countDown();
                try { release.await(5,TimeUnit.SECONDS); }
                catch (InterruptedException e) { throw new IllegalStateException(e); }
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var removal=pool.submit(() -> write(delete(root+"/"+id+"/items/"+itemId),reason,3,409));
            try { assertThatThrownBy(() -> removal.get(200,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
            finally { release.countDown(); }
            writer.get();
            removal.get();
        }
        db.update("DELETE FROM sys_role WHERE code='A'");
        write(delete(root+"/"+id+"/items/"+itemId),reason,3,200);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> dictionaries.validate(Map.of(KEY,List.of("A")),Map::of)))
                .isInstanceOf(Problem.class);
    }

    @Test void consumerTimeoutIsNotZeroAndCapacityIsEnforced() throws Exception {
        String id=create("limits.sample");
        var field=mock(DictionaryField.class);
        when(field.field()).thenReturn(KEY);
        when(field.permission()).thenReturn("sys.role.read");
        when(field.positions()).thenReturn(List.of("详情"));
        when(field.references()).thenThrow(new org.springframework.dao.QueryTimeoutException("timeout"));
        var other=new DictionaryService(store,new DictionaryCatalog(List.of(field)),catalog,generator,changes);
        var proxy=new DictionaryManager(store,other,changes,generator);
        var itemId=add(id);
        dictionaries.bind(actor(),id,"\"2\"",KEY,"接入");
        assertThatThrownBy(() -> proxy.remove(actor(),id,"\"3\"",itemId,new DictionaryManager.Reason("删除")))
                .isInstanceOfSatisfying(Problem.class,x -> assertThat(x.status).isEqualTo(503));
        assertThat(read(id).at("/head/version").asText()).isEqualTo("3");

        var full=create("limits.full");
        for (int batch=0;batch<5;batch++) {
            var rows=java.util.stream.IntStream.range(batch*100,batch*100+100)
                    .mapToObj(i -> Map.of("value","v"+i,"label","L"+i)).toList();
            write(post(root+"/"+full+"/import"),Map.of("items",rows,"reason","容量"),batch+1,200);
        }
        write(post(root+"/"+full+"/items"),item("X","溢出",true,false),6,400);
        assertThat(read(full).get("items").size()).isEqualTo(500);
    }

    @Test void priorDictionaryChangeDefeatsStaleSelection() throws Exception {
        for (String change:List.of("unbind","retire","disable","branch")) {
            String id=create("race."+change);
            String item=add(id);
            var actor=actor();
            dictionaries.bind(actor,id,"\"2\"",KEY,"接入");
            var locked=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
                var adminWrite=pool.submit(() -> tx.executeWithoutResult(s -> {
                    store.lock(Long.parseLong(id));
                    locked.countDown();
                    try { release.await(4,TimeUnit.SECONDS); }
                    catch (InterruptedException e) { throw new IllegalStateException(e); }
                    switch (change) {
                        case "unbind" -> dictionaries.unbind(actor,id,"\"3\"",KEY,"解绑");
                        case "retire" -> manager.remove(actor,id,"\"3\"",item,new DictionaryManager.Reason("删除"));
                        case "disable" -> manager.edit(actor,id,"\"3\"",new DictionaryManager.Edit(change,null,false,"停用"));
                        case "branch" -> manager.append(actor,id,"\"3\"",new DictionaryManager.Batch(
                                List.of(new Dictionaries.Option("B","乙","A","blue",10,true,null)),"转为父项"));
                    }
                }));
                assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
                var writer=pool.submit(() -> tx.executeWithoutResult(status ->
                        dictionaries.validate(Map.of(KEY,List.of("A")),Map::of)));
                try { assertThatThrownBy(() -> writer.get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
                finally {release.countDown();}
                adminWrite.get();
                assertThatThrownBy(writer::get).hasCauseInstanceOf(Problem.class);
            }
            if(!change.equals("unbind")) dictionaries.unbind(actor,id,"\"4\"",KEY,"退场");
        }
    }

    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings;

    @Test void everyDictionaryRouteMatchesContract() throws Exception {
        var doc=java.nio.file.Files.readString(java.nio.file.Path.of("../../../../docs/scaffold-app/contracts/openapi.yaml"));
        JsonNode paths=json.valueToTree(new org.yaml.snakeyaml.Yaml().load(doc));
        var declared=new HashSet<String>();
        paths.get("paths").fields().forEachRemaining(path -> {
            if (path.getKey().startsWith("/dictionaries"))
                path.getValue().fieldNames().forEachRemaining(method -> declared.add(method+" "+path.getKey()));
        });
        assertThat(declared).hasSize(14);
        mappings.getHandlerMethods().forEach((info,method) -> {
            for (var path:info.getPatternValues()) {
                if (!path.startsWith(root)) continue;
                var verb=info.getMethodsCondition().getMethods().iterator().next().name().toLowerCase(Locale.ROOT);
                var suffix=path.substring(base.length());
                assertThat(declared.remove(verb+" "+suffix)).isTrue();
                var op=paths.get("paths").get(suffix).get(verb);
                var guard=method.getMethodAnnotation(com.projectai.scaffoldapp.module.system.api.Guard.class);
                assertThat(guard.sensitive()).isTrue();
                assertThat(guard.mode().name()).isEqualTo(op.get("x-access").textValue());
                assertThat(guard.admin()).isEqualTo(op.get("x-admin-only").asBoolean());
                var permissions=new HashSet<String>();
                for (String key:List.of("x-permission","x-additional-permission"))
                    if (op.path(key).isTextual()) permissions.add(op.get(key).asText());
                assertThat(guard.value()).containsExactlyInAnyOrderElementsOf(permissions);
                if (permissions.size()>1) assertThat(guard.combination().name()).isEqualTo("ALL");
            }
        });
        assertThat(declared).isEmpty();
        var id=create("tagged.sample");
        var response=mvc.perform(get(root+"/"+id).with(jwt().jwt(j -> j.subject("first").issuer("http://test.invalid")
                .audience(List.of("scaffold-app-api")).claim("scope","scaffold-app.api")))).andReturn().getResponse();
        assertThat(response.getHeader("ETag")).isEqualTo("\"1\"");
        assertThat(response.getHeader("X-Policy-Version")).isEqualTo(String.valueOf(changes.version()));
        assertThat(response.getHeader("X-Request-Id")).isNotBlank();
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        write(post(root+"/"+id+"/items"),Map.of("option",Map.of("label","空原因","value","X"),
                "makeDefault",false,"reason","  "),1,400);
        write(post(root+"/"+id+"/items"),item("a","甲",true,false),1,200);
        write(post(root+"/"+id+"/items"),item("A","乙",true,false),2,200);
        assertThat(read(id).get("items")).hasSize(2);
        call("first",get(root+"/12"),400);
    }

    @Test void copiedTreeHasOwnIdsAndDefault() throws Exception {
        String id=create("tree.original"),url=root+"/"+id;
        String first=add(id);
        var child=Map.of("value","a","parent","A","label","节点");
        write(post(url+"/items"),Map.of("option",child,"makeDefault",true,"reason","新增"),2,200);
        write(post(url+"/items"),item("OTHER","甲",true,false),3,409);
        write(post(url+"/items"),item("B","乙",true,false),3,200);
        write(post(url+"/items"),Map.of("option",Map.of("value","b","parent","B","label","节点"),
                "makeDefault",false,"reason","同名不同级"),4,200);
        var copy=write(post(url+"/copy"),Map.of("name","新树","code","tree.new","reason","复制"),5,200).path("id").asText();
        var data=read(copy);
        assertThat(data.at("/head/defaultItemId").asText()).matches("[1-9][0-9]{17}")
                .isNotEqualTo(read(id).at("/head/defaultItemId").asText());
        assertThat(data.at("/items").toString()).doesNotContain(first);
        assertThat(data.at("/items/2/option/parent").asText()).isEqualTo("A");
        write(delete(url+"/items/"+first),reason,5,409);
        write(post(url+"/items"),Map.of("option",Map.of("value","z","parent","missing","label","错"),
                "makeDefault",false,"reason","孤立项"),5,409);
        write(put(url),Map.of("name","原树","enabled",false,"reason","停用"),5,200);
        assertThat(read(id).at("/head/defaultItemId").isTextual()).isTrue();
        write(put(url),Map.of("name","原树","enabled",true,"reason","启用"),6,200);
        assertThat(read(id).at("/head/defaultItemId").isTextual()).isTrue();
    }
}
