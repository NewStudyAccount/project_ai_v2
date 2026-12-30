package com.projectai.scaffoldapp.module.system.service;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import com.projectai.scaffoldapp.common.security.Center;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.api.Access.*;
import com.projectai.scaffoldapp.module.system.api.Extension.*;
import com.projectai.scaffoldapp.module.system.dal.MemberMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BuiltinRolePolicyTest {
    private static final String ISSUER = "http://localhost:8443";
    private static final long MEMBER_ID = 202612270905030042L;
    private static final String SUBJECT = "202612270905030099";

    @Test void adminGetsAllScopeForSelfAndCustomScopedOperationsAndRejectsBuiltinModuleRole() {
        var ext = mock(Extension.class);
        when(ext.module()).thenReturn("orders");
        when(ext.enabled()).thenReturn(true);
        when(ext.pages()).thenReturn(List.of(new Page("order", "订单", "orders.order.read", "doc")));
        when(ext.operations()).thenReturn(List.of(
                new Operation("orders.order.read", "order", Set.of("SELF", "orders.dept"))));
        var dept = mock(Resolver.class);
        when(dept.valid("d1")).thenReturn(true);
        when(dept.covers("d1", "r-d1")).thenReturn(true);
        when(ext.resolvers()).thenReturn(Map.of("orders.dept", dept));
        when(ext.roles()).thenReturn(List.of());

        var catalog = new Catalog(List.of(ext));
        var admin = new Identity(MEMBER_ID, Set.of("ADMIN"),
                List.of(new Grant("orders.order.read", "202612270905030001", "ADMIN", new Scope("ALL", ""))));
        var ordinary = new Identity(MEMBER_ID, Set.of("DEFAULT"),
                List.of(new Grant("orders.order.read", "202612270905030002", "DEFAULT", new Scope("SELF", ""))));

        assertThat(catalog.covers(admin, "orders.order.read", 999L, "other-res")).isTrue();
        assertThat(catalog.covers(ordinary, "orders.order.read", MEMBER_ID, "self-res")).isTrue();
        assertThat(catalog.covers(ordinary, "orders.order.read", 999L, "other-res")).isFalse();
        assertThat(catalog.valid("orders.order.read", new Scope("ALL", ""))).isFalse();

        when(ext.enabled()).thenReturn(false);
        assertThat(catalog.covers(admin, "orders.order.read", 999L, "other-res")).isFalse();

        when(ext.enabled()).thenReturn(true);
        when(ext.roles()).thenReturn(List.of(new ModuleRole("default", Set.of("orders.order.read"))));
        assertThatThrownBy(() -> new Catalog(List.of(ext))).isInstanceOf(Problem.class);
    }

    @Test void statusCoordinationCancelsOnlyOnLastSystemAdminAndKeepsPendingOnVersionConflict() {
        var db = mock(JdbcTemplate.class);
        var mapper = mock(MemberMapper.class);
        var tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        var changes = mock(Changes.class);
        var center = mock(Center.class);
        var access = mock(Access.class);
        var ids = mock(DateTimeIdGenerator.class);
        var members = new Members(db, mapper, tx, changes, center, access, ids, ISSUER);

        var token = new TokenClaims("tok", ISSUER, SUBJECT, "jti-1", "scaffold-app-web",
                Set.of("scaffold-app-api"), Set.of("scaffold-app.api"), Instant.now().plusSeconds(300));
        var actor = new Actor(token, new Identity(202612270905030001L, Set.of("ADMIN"), List.of()), "trace-1");

        var actions = new ArrayList<String>();
        when(changes.write(eq(actor), eq("sys.member.status"), anyString(), eq("member"), eq("" + MEMBER_ID), anyString(), any()))
                .thenAnswer(inv -> {
                    actions.add(inv.getArgument(2));
                    @SuppressWarnings("unchecked")
                    var supplier = (Supplier<Changes.Changed<Object>>) inv.getArgument(6);
                    return supplier.get().value();
                });

        // 1. 停用时中心返回 409 STATE_CONFLICT（版本冲突），不得调用 member.status.cancel 清除待办
        when(mapper.byId(MEMBER_ID)).thenReturn(new MemberMapper.Member(MEMBER_ID, ISSUER, SUBJECT, true, 1L));
        when(db.queryForObject(eq("SELECT pending_enabled FROM sys_member WHERE id=?"), eq(Boolean.class), eq(MEMBER_ID)))
                .thenReturn(null);
        doThrow(new Problem(409, "STATE_CONFLICT")).when(center).availability(token, SUBJECT, false, "2");

        assertThatThrownBy(() -> members.update(actor, MEMBER_ID, "\"1\"", false, null, "停用测试"))
                .isInstanceOfSatisfying(Problem.class, p -> {
                    assertThat(p.status).isEqualTo(409);
                    assertThat(p.code).isEqualTo("STATE_CONFLICT");
                });
        assertThat(actions).containsExactly("member.status.request");

        // 2. 停用时中心明确返回 409 LAST_SYSTEM_ADMIN，自动取消停用待办恢复启用
        actions.clear();
        doThrow(new Problem(409, "LAST_SYSTEM_ADMIN")).when(center).availability(token, SUBJECT, false, "2");
        when(db.update(contains("pending_enabled=NULL"), eq(true), eq(MEMBER_ID), eq(2L), eq(false))).thenReturn(1);

        assertThatThrownBy(() -> members.update(actor, MEMBER_ID, "\"1\"", false, null, "停用最后管理员"))
                .isInstanceOfSatisfying(Problem.class, p -> {
                    assertThat(p.status).isEqualTo(409);
                    assertThat(p.code).isEqualTo("LAST_SYSTEM_ADMIN");
                });
        assertThat(actions).containsExactly("member.status.request", "member.status.cancel");

        // 3. 待办恢复时中心 memberVersion 高于本地待办版本，409 保留待办且不覆写
        actions.clear();
        when(mapper.byId(MEMBER_ID)).thenReturn(new MemberMapper.Member(MEMBER_ID, ISSUER, SUBJECT, true, 2L));
        when(db.queryForObject(eq("SELECT pending_enabled FROM sys_member WHERE id=?"), eq(Boolean.class), eq(MEMBER_ID)))
                .thenReturn(false);
        when(center.roles(token, List.of(SUBJECT)))
                .thenReturn(Map.of(SUBJECT, new Center.RoleState(SUBJECT, "ADMIN", 1L, true, "5")));

        assertThatThrownBy(() -> members.update(actor, MEMBER_ID, "\"2\"", false, null, "核对恢复"))
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.status).isEqualTo(409));
        assertThat(actions).containsExactly("member.status.request");
        verify(center, times(2)).availability(any(), any(), anyBoolean(), any());
    }

    @Test void grantsExpandsAdminDynamically() throws Exception {
        var db = mock(JdbcTemplate.class);
        var catalog = new Catalog(List.of());
        var mapper = mock(MemberMapper.class);
        var grants = new Grants(db, catalog, mapper);

        when(mapper.byId(MEMBER_ID)).thenReturn(new MemberMapper.Member(MEMBER_ID, ISSUER, SUBJECT, true, 1L));
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("module_code")).thenReturn("sys");
            when(rs.getString("code")).thenReturn("ADMIN");
            when(rs.getString("permission_code")).thenReturn(null);
            handler.processRow(rs);
            return null;
        }).when(db).query(anyString(), any(RowCallbackHandler.class), eq("ADMIN"), eq(MEMBER_ID));
        when(db.queryForObject("SELECT id FROM sys_role WHERE code='ADMIN'", String.class))
                .thenReturn("202612270905030001");
        when(db.queryForList("SELECT code FROM sys_permission WHERE lifecycle='ACTIVE' ORDER BY code", String.class))
                .thenReturn(List.of("sys.home.read", "sys.profile.read", "sys.dictionary.write", "custom.btn.export"));

        var adminId = grants.current(MEMBER_ID, "ADMIN");
        assertThat(adminId.admin()).isTrue();
        assertThat(adminId.has("sys.dictionary.write")).isTrue();
        assertThat(adminId.has("custom.btn.export")).isTrue();
    }
}
