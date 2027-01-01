package com.jkbootup.objects.api;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.ObjectsProperties.Account;
import com.jkbootup.objects.core.SigV4;
import com.jkbootup.objects.service.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Map;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Every request must be signed. The names of the paths decide nothing here: what a caller may do with a bucket is decided by the bucket's owner. */
@Configuration
class Security implements WebMvcConfigurer, HandlerInterceptor {
    static final String CALLER = Security.class.getName() + ".caller";
    static final String PAYLOAD = Security.class.getName() + ".payload";

    private final Map<String, Account> accounts;
    private final Clock clock;

    Security(ObjectsProperties props, Clock clock) {
        this.accounts = props.accounts();
        this.clock = clock;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) { registry.addInterceptor(this); }

    @Override
    public boolean preHandle(HttpServletRequest q, HttpServletResponse a, Object handler) {
        if (q.getAttribute(CALLER) != null) return true;                    // an error dispatch of a request that was checked
        var v = SigV4.verify(new SigV4.Request(q.getMethod(), q.getRequestURI(), q.getQueryString(), q::getHeader),
                k -> accounts.containsKey(k) ? accounts.get(k).secret() : null, clock.instant());
        Account caller = accounts.get(v.accessKey());
        if (q.getRequestURI().startsWith("/_admin") && !caller.admin()) throw new ApiException(403, "AccessDenied", "only an administrator may do this");
        q.setAttribute(CALLER, caller);
        q.setAttribute(PAYLOAD, v.payloadHash());
        return true;
    }
}
