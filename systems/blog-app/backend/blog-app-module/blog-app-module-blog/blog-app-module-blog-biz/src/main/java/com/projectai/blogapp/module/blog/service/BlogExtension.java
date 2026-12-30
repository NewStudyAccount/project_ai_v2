package com.projectai.blogapp.module.blog.service;

import com.projectai.blogapp.module.system.api.Extension;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class BlogExtension implements Extension {
    public static final String POST_READ = "blog.post.read";
    public static final String POST_WRITE = "blog.post.write";
    public static final String POST_PUBLISH = "blog.post.publish";
    public static final String CATEGORY_READ = "blog.category.read";
    public static final String CATEGORY_WRITE = "blog.category.write";
    public static final String TAG_READ = "blog.tag.read";
    public static final String TAG_WRITE = "blog.tag.write";

    @Override
    public String module() {
        return "blog";
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public List<Page> pages() {
        return List.of(
                new Page("blogPost", "文章管理", POST_READ, "blogPost"),
                new Page("blogCategory", "分类管理", CATEGORY_READ, "blogCategory"),
                new Page("blogTag", "标签管理", TAG_READ, "blogTag")
        );
    }

    @Override
    public List<Operation> operations() {
        return List.of(
                new Operation(POST_READ, "blogPost", Set.of()),
                new Operation(POST_WRITE, "blogPost", Set.of()),
                new Operation(POST_PUBLISH, "blogPost", Set.of()),
                new Operation(CATEGORY_READ, "blogCategory", Set.of()),
                new Operation(CATEGORY_WRITE, "blogCategory", Set.of()),
                new Operation(TAG_READ, "blogTag", Set.of()),
                new Operation(TAG_WRITE, "blogTag", Set.of())
        );
    }
}
