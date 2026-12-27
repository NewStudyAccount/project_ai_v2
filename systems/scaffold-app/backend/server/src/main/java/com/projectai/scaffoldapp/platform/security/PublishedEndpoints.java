package com.projectai.scaffoldapp.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

@Component
public class PublishedEndpoints implements RequestMatcher {
    private final Set<String> routes=ConcurrentHashMap.newKeySet();

    public void register(String method,String path) {
        if (!path.startsWith("/api/scaffold-app/v1/") || path.startsWith("/api/scaffold-app/v1/system/")
            || !path.matches("/[a-z0-9/_-]+") || !routes.add(method+" "+path))
            throw new IllegalArgumentException("公开端点必须是独立登记的业务路径");
    }

    public boolean matches(HttpServletRequest request) {
        return routes.contains(request.getMethod()+" "+request.getRequestURI());
    }
}
