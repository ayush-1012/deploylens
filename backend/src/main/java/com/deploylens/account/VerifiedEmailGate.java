package com.deploylens.account;

import com.deploylens.core.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Until the address is proven, an account can look but not change or spend anything. */
@Configuration
class VerifiedEmailGate implements WebMvcConfigurer, HandlerInterceptor {

    private final Recovery recovery;
    private final boolean required;

    VerifiedEmailGate(Recovery recovery, @Value("${app.email.require-verification}") boolean required) {
        this.recovery = recovery;
        this.required = required;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**").excludePathPatterns("/api/auth/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean changes = !request.getMethod().equals("GET") || request.getRequestURI().equals("/api/search")
                || request.getRequestURI().startsWith("/api/github/");
        if (required && changes && authentication != null
                && authentication.getPrincipal() instanceof CurrentUser user
                // The session may predate the verification, so the database decides.
                && !user.emailVerified() && !recovery.verified(user.userId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Verify your email address first");
        }
        return true;
    }
}
