package com.projectai.blogapp.module.blog.controller;

import com.projectai.blogapp.common.core.exception.Problem;
import com.projectai.blogapp.module.blog.service.PostService;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.Guard;
import java.io.IOException;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import static com.projectai.blogapp.common.core.exception.Problem.check;
import static com.projectai.blogapp.module.blog.service.BlogExtension.POST_WRITE;

@RestController
@RequestMapping("/api/blog-app/v1/blog/media")
public class BlogMediaController {
    private final PostService posts;

    public BlogMediaController(PostService posts) {
        this.posts = posts;
    }

    @PostMapping(value = "/stage", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Guard(POST_WRITE)
    public PostService.MediaItem stage(@RequestAttribute Actor actor, MultipartHttpServletRequest request) {
        MultipartFile file = request.getFile("file");
        check(file != null && request.getMultiFileMap().size() == 1 && request.getFiles("file").size() == 1, 400);
        try {
            return posts.stageMedia(actor, file.getOriginalFilename(), file.getContentType(), file.getInputStream());
        } catch (IOException e) {
            LoggerFactory.getLogger(BlogMediaController.class).error("读取博客上传图片流失败 trace={}", actor.trace(), e);
            throw new Problem(400);
        }
    }
}
