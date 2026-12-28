package com.projectai.scaffoldapp.common.security;

import com.projectai.scaffoldapp.common.web.HttpErrors;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.config.Customizer;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@Configuration
public class SecurityConfig {
    @Bean SecurityFilterChain filter(HttpSecurity http,HttpErrors errors, PublishedEndpoints published) throws Exception {
        AuthenticationEntryPoint entry=(req,res,e) -> errors.send(req,res,e instanceof AuthenticationServiceException ? 503 : 401);
        return http.csrf(c -> c.disable()).requestCache(c -> c.disable())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                        throws ServletException, IOException {
                    try {
                        chain.doFilter(req, res);
                    } catch (AuthenticationServiceException ex) {
                        if (res.isCommitted()) throw ex;
                        entry.commence(req, res, ex);
                    }
                }
            }, BearerTokenAuthenticationFilter.class)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers(published).permitAll().requestMatchers("/api/scaffold-app/v1/**").hasAuthority("SCOPE_scaffold-app.api")
                .anyRequest().denyAll())
            .exceptionHandling(e -> e.authenticationEntryPoint(entry).accessDeniedHandler((req,res,ex) -> errors.send(req,res,403)))
            .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()).authenticationEntryPoint(entry)
                .accessDeniedHandler((req,res,e) -> errors.send(req,res,403))).build();
    }
}
