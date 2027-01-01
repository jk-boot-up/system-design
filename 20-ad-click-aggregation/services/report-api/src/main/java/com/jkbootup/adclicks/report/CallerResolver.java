package com.jkbootup.adclicks.report;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Turns the API key into a {@link Caller}. A method with a Caller parameter cannot be called without a valid key. */
@Configuration
class CallerResolver implements HandlerMethodArgumentResolver, WebMvcConfigurer {
    private final ReportProperties settings;

    CallerResolver(ReportProperties settings) {
        this.settings = settings;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(this);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == Caller.class;
    }

    @Override
    public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest request, WebDataBinderFactory b) {
        String key = request.getHeader("X-Api-Key");
        byte[] given = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        String found = null;
        for (String k : settings.keys()) {
            int colon = k.indexOf(':');
            if (MessageDigest.isEqual(given, k.substring(colon + 1).getBytes(StandardCharsets.UTF_8))) found = k.substring(0, colon);
        }
        if (found == null) throw new Problems.Unauthorized();
        return new Caller(found);
    }
}
