package com.projectai.scaffoldapp.module.audit.controller;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.web.Pages;
import com.projectai.scaffoldapp.module.audit.dal.AuditStore;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.module.system.api.DisplayNames;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditControllerTest {
    @Test void resolvesOnlyVisibleActorsAndReturnsStringCursor() {
        var store = mock(AuditStore.class);
        var names = mock(DisplayNames.class);
        var api = new AuditController(store, names);
        var actor = new Actor(null, null, "trace");
        var first = new HashMap<String,Object>(Map.of("id", "202612270905030043", "actorId", "202612270905030041"));
        when(store.query(Map.of(), null, 1, null)).thenReturn(List.of(first,
                Map.of("id", "202612270905030042", "actorId", "202612270905030040")));
        when(names.display(actor, List.of(202612270905030041L))).thenReturn(Map.of(202612270905030041L, "操作人"));
        var page = (Pages.Page<?>) api.list(actor, Map.of(), 1, null);
        assertThat(page.nextCursor()).isEqualTo("202612270905030043");
        assertThat(page.items()).hasSize(1);
        assertThat(first).containsEntry("actorName", "操作人");
        assertThatThrownBy(() -> api.detail(actor, "202612270905030044"))
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.status).isEqualTo(404));
    }
}
