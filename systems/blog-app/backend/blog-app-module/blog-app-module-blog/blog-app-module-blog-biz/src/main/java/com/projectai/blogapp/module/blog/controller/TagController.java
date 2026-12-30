package com.projectai.blogapp.module.blog.controller;

import com.projectai.blogapp.module.blog.service.TagService;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.Guard;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.projectai.blogapp.common.core.exception.Problem.localId;
import static com.projectai.blogapp.module.blog.service.BlogExtension.TAG_READ;
import static com.projectai.blogapp.module.blog.service.BlogExtension.TAG_WRITE;

@RestController
@RequestMapping("/api/blog-app/v1/blog/tags")
public class TagController {
    private final TagService tags;

    public TagController(TagService tags) {
        this.tags = tags;
    }

    @GetMapping
    @Guard(TAG_READ)
    public Map<String, Object> list(@RequestAttribute Actor actor,
                                    @RequestParam(required = false) String keyword) {
        return Map.of("items", tags.list(actor, keyword));
    }

    @PostMapping
    @Guard(TAG_WRITE)
    public TagService.TagView create(@RequestAttribute Actor actor,
                                     @RequestBody TagService.SaveRequest request) {
        return tags.create(actor, request);
    }

    @PutMapping("/{id}")
    @Guard(TAG_WRITE)
    public TagService.TagView update(@RequestAttribute Actor actor,
                                     @PathVariable String id,
                                     @RequestBody TagService.UpdateRequest request) {
        return tags.update(actor, localId(id), request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Guard(TAG_WRITE)
    public void delete(@RequestAttribute Actor actor,
                       @PathVariable String id,
                       @RequestParam String version) {
        tags.delete(actor, localId(id), version);
    }
}
