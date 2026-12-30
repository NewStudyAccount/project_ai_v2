package com.projectai.scaffoldapp.module.system.controller;

import com.projectai.scaffoldapp.module.audit.api.AuditHistory;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.module.system.api.Guard;
import com.projectai.scaffoldapp.module.system.api.dictionary.Dictionaries;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore.Entry;
import com.projectai.scaffoldapp.module.system.service.DictionaryManager;
import com.projectai.scaffoldapp.module.system.service.DictionaryManager.*;
import com.projectai.scaffoldapp.common.web.Pages;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.localId;
import static com.projectai.scaffoldapp.module.system.service.RoutePolicy.PREFIX;

@RestController
@RequestMapping(PREFIX+"/dictionaries")
public class DictionaryController {
    private static final String READ="sys.dictionary.read", WRITE="sys.dictionary.write";
    private final DictionaryManager manager;
    private final Dictionaries dictionaries;
    private final AuditHistory history;

    public DictionaryController(DictionaryManager manager,Dictionaries dictionaries,AuditHistory history) {
        this.manager=manager;
        this.dictionaries=dictionaries;
        this.history=history;
    }

    public record Fields(List<String> fields) {}

    @PostMapping("/options") @Guard(mode=Guard.Mode.AUTHENTICATED)
    Object options(@RequestAttribute Actor actor,@RequestBody Fields request) {
        return dictionaries.options(actor,request.fields());
    }

    @GetMapping @Guard(READ)
    Object list(@RequestParam(required=false) String origin,@RequestParam(defaultValue="") String q,
                @RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int limit) {
        return manager.list(origin,q,cursor,limit);
    }

    @GetMapping("/{id}") @Guard(READ)
    Object detail(@PathVariable String id) {
        var d=manager.detail(id);
        return Pages.tagged(d,d.head().version());
    }

    @GetMapping("/{id}/export") @Guard(READ)
    Object export(@PathVariable String id) {
        return manager.detail(id).items().stream().map(Entry::option).toList();
    }

    @GetMapping("/{id}/references") @Guard(READ)
    Object references(@PathVariable String id) {
        return manager.references(id);
    }

    @GetMapping("/{id}/history")
    @Guard(value={READ,"sys.audit.read"},combination=Guard.Combination.ALL)
    Object history(@PathVariable String id,@RequestParam(required=false) String cursor,
                   @RequestParam(defaultValue="20") int limit) {
        localId(id);
        return Pages.page(history.forTarget("dictionary",id,limit,cursor),limit,r -> (String)r.get("id"));
    }

    @PostMapping @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object create(@RequestAttribute Actor actor,@RequestBody Create input) {
        return manager.create(actor,input);
    }

    @PutMapping("/{id}") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object edit(@RequestAttribute Actor actor,@PathVariable String id,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Edit input) {
        return manager.edit(actor,id,version,input);
    }

    @DeleteMapping("/{id}") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object retire(@RequestAttribute Actor actor,@PathVariable String id,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Reason input) {
        return manager.retire(actor,id,version,input);
    }

    @PostMapping("/{id}/copy") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object copy(@RequestAttribute Actor actor,@PathVariable String id,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Copy input) {
        return manager.copy(actor,id,version,input);
    }

    @PostMapping("/{id}/import") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object append(@RequestAttribute Actor actor,@PathVariable String id,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Batch input) {
        return manager.append(actor,id,version,input);
    }

    @PostMapping("/{id}/items") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object add(@RequestAttribute Actor actor,@PathVariable String id,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Save input) {
        return manager.save(actor,id,version,null,input);
    }

    @PutMapping("/{id}/items/{itemId}") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object save(@RequestAttribute Actor actor,@PathVariable String id,@PathVariable String itemId,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Save input) {
        return manager.save(actor,id,version,itemId,input);
    }

    @DeleteMapping("/{id}/items/{itemId}") @Guard(value={READ,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object remove(@RequestAttribute Actor actor,@PathVariable String id,@PathVariable String itemId,
                  @RequestHeader(value="If-Match",required=false) String version,@RequestBody Reason input) {
        return manager.remove(actor,id,version,itemId,input);
    }
}
