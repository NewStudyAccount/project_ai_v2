package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.api.Access.*;
import com.projectai.scaffoldapp.module.system.api.Extension.*;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogTest {
    static final String READ="report.line.read", WRITE="report.line.write";
    private Extension extension() {
        var ext=mock(Extension.class);
        when(ext.module()).thenReturn("report");
        when(ext.enabled()).thenReturn(true);
        when(ext.pages()).thenReturn(List.of(new Page("report","报表",READ,"")));
        when(ext.operations()).thenReturn(List.of(new Operation(READ,"report",Set.of("ALL","SELF")),
            new Operation(WRITE,"report",Set.of("SELF"))));
        return ext;
    }
    private Identity identity() {
        return new Identity(3,Set.of("A","B"),List.of(
            new Grant(READ,"1","A",new Scope("ALL","")),
            new Grant(READ,"2","B",new Scope("SELF","")),
            new Grant(WRITE,"2","B",new Scope("SELF",""))));
    }
    @Test void rangeBoundaries() {
        var ext=extension();
        var access=new Catalog(List.of(ext));
        var user=identity();
        assertThat(user.scopes(READ)).hasSize(2);
        assertThat(access.covers(user,READ,4,"object")).isTrue();
        assertThat(access.covers(user,WRITE,4,"object")).isFalse();
        assertThat(access.covers(user,WRITE,3,"object")).isTrue();
        assertThat(access.covers(user,WRITE,3,null)).isFalse();
        assertThat(access.permits(user,List.of(READ,WRITE),Guard.Combination.ALL,4,"object")).isFalse();
        assertThat(access.permits(user,List.of(READ,WRITE),Guard.Combination.ANY,4,"object")).isTrue();
        assertThat(access.valid(WRITE,new Scope("SELF","3"))).isFalse();
        assertThat(access.covers(user,"unknown.code.read",3,"object")).isFalse();
        when(ext.enabled()).thenReturn(false);
        assertThat(access.covers(user,READ,3,"object")).isFalse();
        assertThat(access.enabled("sys.member.read")).isTrue();
    }
    @Test void contractFiltersBeforePaginationAndRechecksResourceAndDownload() {
        var catalog=new Catalog(List.of(extension()));
        record Resource(int id,long owner,boolean editable) {}
        var objects=List.of(new Resource(1,9,true),new Resource(2,3,false),new Resource(3,3,true));
        var user=identity();
        var allowed=objects.stream().filter(r -> catalog.covers(user,WRITE,r.owner(),r)).toList();
        assertThat(allowed).hasSize(2);
        assertThat(allowed.stream().limit(1).toList().getFirst().id()).isEqualTo(2);
        var old=objects.getLast();
        var moved=objects.getFirst();
        assertThat(catalog.covers(user,WRITE,old.owner(),old) && catalog.covers(user,WRITE,moved.owner(),moved)).isFalse();
        assertThat(allowed.stream().filter(Resource::editable).toList()).containsExactly(old);
        assertThat(catalog.covers(user,READ,old.owner(),old)).isTrue();
        var revoked=new Identity(user.memberId(),Set.of(),List.of());
        assertThat(catalog.covers(revoked,READ,old.owner(),old)).isFalse();
    }
    @Test void rejectMissingResolverDuplicateModuleAndAdministratorGrant() {
        var ext=extension();
        assertThatThrownBy(() -> new Catalog(List.of(ext,ext))).isInstanceOf(Problem.class);
        when(ext.roles()).thenReturn(List.of(new ModuleRole("BAD",Set.of("sys.role.grant"))));
        assertThatThrownBy(() -> new Catalog(List.of(ext))).isInstanceOf(Problem.class);
        when(ext.roles()).thenReturn(List.of());
        when(ext.operations()).thenReturn(List.of(new Operation(READ,"report",Set.of("report.group"))));
        assertThatThrownBy(() -> new Catalog(List.of(ext))).isInstanceOf(Problem.class);
    }
}
