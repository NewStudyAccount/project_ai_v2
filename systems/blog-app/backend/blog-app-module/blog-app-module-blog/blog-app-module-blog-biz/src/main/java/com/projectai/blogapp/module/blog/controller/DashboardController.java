package com.projectai.blogapp.module.blog.controller;

import com.projectai.blogapp.module.blog.service.DashboardService;
import com.projectai.blogapp.module.system.api.Actor;
import com.projectai.blogapp.module.system.api.Guard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import static com.projectai.blogapp.module.blog.service.BlogExtension.POST_READ;

@RestController
@RequestMapping("/api/blog-app/v1/blog/dashboard")
public class DashboardController {
    private final DashboardService dashboard;

    public DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping
    @Guard(POST_READ)
    public DashboardService.DashboardView get(@RequestAttribute Actor actor) {
        return dashboard.getDashboard(actor);
    }
}
