package com.projectai.blogapp.module.blog.controller;

import com.projectai.blogapp.module.blog.api.PostStatus;
import com.projectai.blogapp.module.blog.service.PostService;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.Guard;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.projectai.blogapp.common.core.exception.Problem.localId;
import static com.projectai.blogapp.module.blog.service.BlogExtension.*;

@RestController
@RequestMapping("/api/blog-app/v1/blog/posts")
public class PostController {
    public record StatusRequest(PostStatus status, String version) {}
    public record PinnedRequest(boolean pinned, String version) {}

    private final PostService posts;

    public PostController(PostService posts) {
        this.posts = posts;
    }

    @GetMapping
    @Guard(POST_READ)
    public PostService.PostPageView list(@RequestAttribute Actor actor,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) PostStatus status,
                                         @RequestParam(required = false) String categoryId,
                                         @RequestParam(required = false) String tagId,
                                         @RequestParam(defaultValue = "false") boolean pinnedOnly,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "10") int size) {
        return posts.list(actor, keyword, status, categoryId, tagId, pinnedOnly, page, size);
    }

    @GetMapping("/{id}")
    @Guard(POST_READ)
    public PostService.PostDetailView detail(@RequestAttribute Actor actor, @PathVariable String id) {
        return posts.detail(actor, localId(id));
    }

    @PostMapping
    @Guard(POST_WRITE)
    public PostService.PostDetailView create(@RequestAttribute Actor actor,
                                             @RequestBody PostService.SaveRequest request) {
        return posts.create(actor, request);
    }

    @PutMapping("/{id}")
    @Guard(POST_WRITE)
    public PostService.PostDetailView update(@RequestAttribute Actor actor,
                                             @PathVariable String id,
                                             @RequestBody PostService.UpdateRequest request) {
        return posts.update(actor, localId(id), request);
    }

    @PatchMapping("/{id}/status")
    @Guard(POST_PUBLISH)
    public PostService.PostDetailView changeStatus(@RequestAttribute Actor actor,
                                                   @PathVariable String id,
                                                   @RequestBody StatusRequest request) {
        return posts.changeStatus(actor, localId(id), request.status(), request.version());
    }

    @PatchMapping("/{id}/pinned")
    @Guard(POST_WRITE)
    public PostService.PostDetailView togglePinned(@RequestAttribute Actor actor,
                                                   @PathVariable String id,
                                                   @RequestBody PinnedRequest request) {
        return posts.togglePinned(actor, localId(id), request.pinned(), request.version());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Guard(POST_WRITE)
    public void delete(@RequestAttribute Actor actor,
                       @PathVariable String id,
                       @RequestParam String version) {
        posts.delete(actor, localId(id), version);
    }
}
