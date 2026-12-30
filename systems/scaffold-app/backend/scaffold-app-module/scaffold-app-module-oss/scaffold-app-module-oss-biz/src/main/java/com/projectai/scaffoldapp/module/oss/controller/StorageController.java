package com.projectai.scaffoldapp.module.oss.controller;

import com.projectai.scaffoldapp.common.web.Pages;
import com.projectai.scaffoldapp.module.oss.service.StorageManager;
import com.projectai.scaffoldapp.module.oss.service.StorageManager.Input;
import com.projectai.scaffoldapp.module.system.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import static com.projectai.scaffoldapp.module.oss.service.OssExtension.*;

@RestController
@RequestMapping("/api/scaffold-app/v1/oss/storages")
public class StorageController {
    private final StorageManager manager;
    public StorageController(StorageManager manager) { this.manager=manager; }

    public record Status(Boolean enabled,String reason) {}
    public record ChangeDefault(String currentDefaultId,String reason) {}
    public record Reason(String reason) {}

    @GetMapping @Guard(value=STORAGE,admin=true)
    Object list(@RequestParam(defaultValue="") String q,@RequestParam(required=false) Boolean enabled,
                @RequestParam(required=false) String cursor,@RequestParam(defaultValue="8") int limit) {
        return manager.list(q,enabled,cursor,limit);
    }

    @GetMapping("/{id}") @Guard(value=STORAGE,admin=true)
    Object detail(@PathVariable String id) {
        var row=manager.detail(localId(id));
        return Pages.tagged(row,row.version());
    }

    @PostMapping @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object create(@RequestAttribute Actor actor,@RequestBody Input input) {
        var row=manager.save(actor,null,null,input);
        return Pages.tagged(row,row.version());
    }

    @PutMapping("/{id}") @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object edit(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Input input,
                @RequestHeader(value="If-Match",required=false) String tag) {
        var row=manager.save(actor,localId(id),tag,input);
        return Pages.tagged(row,row.version());
    }

    @PutMapping("/{id}/status") @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object status(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Status input,
                  @RequestHeader(value="If-Match",required=false) String tag) {
        var row=manager.status(actor,localId(id),tag,input.enabled(),input.reason());
        return Pages.tagged(row,row.version());
    }

    @PutMapping("/{id}/default") @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object changeDefault(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody ChangeDefault input,
                         @RequestHeader(value="If-Match",required=false) String tag) {
        var row=manager.changeDefault(actor,localId(id),tag,localId(input.currentDefaultId()),input.reason());
        return Pages.tagged(row,row.version());
    }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    void delete(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Reason input,
                @RequestHeader(value="If-Match",required=false) String tag) {
        manager.delete(actor,localId(id),tag,input.reason());
    }

    @PostMapping("/test-connection") @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object testDraft(@RequestAttribute Actor actor,@RequestBody Input input) {
        return manager.test(actor,null,null,input);
    }

    @PostMapping("/{id}/test-connection") @Guard(value={STORAGE,WRITE},combination=Guard.Combination.ALL,admin=true)
    Object test(@RequestAttribute Actor actor,@PathVariable String id,@RequestBody Input input,
                @RequestHeader(value="If-Match",required=false) String tag) {
        return manager.test(actor,localId(id),tag,input);
    }
}
