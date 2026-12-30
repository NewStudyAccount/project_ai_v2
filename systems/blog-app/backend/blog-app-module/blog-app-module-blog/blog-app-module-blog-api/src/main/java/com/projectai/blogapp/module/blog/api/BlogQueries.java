package com.projectai.blogapp.module.blog.api;

import java.time.Instant;
import java.util.Optional;

/** 博客业务域对外只读契约。 */
public interface BlogQueries {
    record PostBrief(long id, String title, PostStatus status, long categoryId, long authorId, Instant updatedAt) {}

    Optional<PostBrief> findPost(long postId);
}
