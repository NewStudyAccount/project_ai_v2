package com.projectai.blogapp.module.blog.controller;

import com.projectai.blogapp.module.blog.service.CategoryService;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.Guard;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.projectai.blogapp.common.core.exception.Problem.localId;
import static com.projectai.blogapp.module.blog.service.BlogExtension.CATEGORY_READ;
import static com.projectai.blogapp.module.blog.service.BlogExtension.CATEGORY_WRITE;

@RestController
@RequestMapping("/api/blog-app/v1/blog/categories")
public class CategoryController {
    public record ToggleEnabledRequest(boolean enabled, String version) {}

    private final CategoryService categories;

    public CategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @GetMapping
    @Guard(CATEGORY_READ)
    public Map<String, Object> list(@RequestAttribute Actor actor,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) Boolean enabled) {
        return Map.of("items", categories.list(actor, keyword, enabled));
    }

    @PostMapping
    @Guard(CATEGORY_WRITE)
    public CategoryService.CategoryView create(@RequestAttribute Actor actor,
                                               @RequestBody CategoryService.SaveRequest request) {
        return categories.create(actor, request);
    }

    @PutMapping("/{id}")
    @Guard(CATEGORY_WRITE)
    public CategoryService.CategoryView update(@RequestAttribute Actor actor,
                                               @PathVariable String id,
                                               @RequestBody CategoryService.UpdateRequest request) {
        return categories.update(actor, localId(id), request);
    }

    @PatchMapping("/{id}/enabled")
    @Guard(CATEGORY_WRITE)
    public CategoryService.CategoryView toggleEnabled(@RequestAttribute Actor actor,
                                                      @PathVariable String id,
                                                      @RequestBody ToggleEnabledRequest request) {
        return categories.toggleEnabled(actor, localId(id), request.enabled(), request.version());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Guard(CATEGORY_WRITE)
    public void delete(@RequestAttribute Actor actor,
                       @PathVariable String id,
                       @RequestParam String version) {
        categories.delete(actor, localId(id), version);
    }
}
