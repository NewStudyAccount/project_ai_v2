package com.projectai.scaffoldapp.module.audit.controller;

import java.util.*;
import com.projectai.scaffoldapp.module.audit.dal.AuditStore;
import org.springframework.web.bind.annotation.*;
import com.projectai.scaffoldapp.module.system.api.*;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@RestController
@RequestMapping("/api/scaffold-app/v1/system/audit")
public class AuditController {
    private final AuditStore store;
    private final DisplayNames names;

    public AuditController(AuditStore store, DisplayNames names) {
        this.store = store;
        this.names = names;
    }

    @GetMapping @Guard("sys.audit.read")
    Object list(@RequestAttribute Actor actor,@RequestParam Map<String,String> filters,
                @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) String cursor) {
        return page(query(actor,filters,null,limit,cursor),limit,r -> (String)r.get("id"));
    }

    @GetMapping("/{id}") @Guard("sys.audit.read")
    Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var items=query(actor,Map.of(),localId(id),1,null);
        check(!items.isEmpty(),404);
        return items.getFirst();
    }

    private List<Map<String,Object>> query(Actor actor,Map<String,String> filters,Long id,int limit,String cursor) {
        var rows=store.query(filters,id,limit,cursor);
        var display=names.display(actor,rows.stream().limit(limit).map(r -> (String)r.get("actorId"))
            .filter(Objects::nonNull).distinct().map(Long::valueOf).toList());
        for (var row:rows) if (row.get("actorId")!=null) {
            var name=display.get(localId((String)row.get("actorId")));
            if (name!=null) row.put("actorName",name);
        }
        return rows;
    }
}
