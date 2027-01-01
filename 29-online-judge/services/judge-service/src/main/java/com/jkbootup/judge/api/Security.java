package com.jkbootup.judge.api;

import com.jkbootup.judge.JudgeProperties;
import com.jkbootup.judge.core.Tokens;
import com.jkbootup.judge.service.Problem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Two separate worlds: people with signed tokens under /api, runners with one shared secret under /internal. Neither opens the other's door. */
@Configuration
class Security implements WebMvcConfigurer {
    /** The signed-in person. A controller method that takes one cannot be called without a valid token. */
    record Caller(String user, boolean admin) { }

    private final Tokens tokens;
    private final JudgeProperties properties;

    Security(Tokens tokens, JudgeProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    @Override public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new HandlerMethodArgumentResolver() {
            @Override public boolean supportsParameter(MethodParameter p) { return p.getParameterType() == Caller.class; }
            @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest r, WebDataBinderFactory f) {
                String user = tokens.user(bearer(r.getHeader("Authorization"))).orElseThrow(() -> new Problem(401, "unauthorized", "A valid token is needed."));
                return new Caller(user, properties.adminUsers().contains(user));
            }
        });
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest q, HttpServletResponse a, Object handler) {
                byte[] given = bearer(q.getHeader("Authorization")).getBytes(StandardCharsets.UTF_8), wanted = properties.runnerToken().getBytes(StandardCharsets.UTF_8);
                if (!MessageDigest.isEqual(given, wanted)) throw new Problem(401, "unauthorized", "Only runners may call this.");
                return true;
            }
        }).addPathPatterns("/internal/**");
    }

    private static String bearer(String header) { return header != null && header.startsWith("Bearer ") ? header.substring(7) : ""; }

    static void requireAdmin(Caller c) { if (!c.admin()) throw new Problem(403, "forbidden", "Only administrators may do this."); }
}
