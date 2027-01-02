package com.deploylens.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Limits how fast one address can call the API, with a tighter limit on sign-in and email endpoints. */
// ponytail: fixed one-minute window, counted per instance; the WAF rule in infra/ limits across instances.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
class RateLimitFilter extends OncePerRequestFilter {

    private final int general;
    private final int auth;
    private final ConcurrentHashMap<String, AtomicInteger> counts = new ConcurrentHashMap<>();
    private volatile long minute;

    RateLimitFilter(@Value("${app.rate-limit.per-minute}") int general,
                    @Value("${app.rate-limit.auth-per-minute}") int auth) {
        this.general = general;
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        // Webhooks come from a few shared GitHub addresses and are checked by signature.
        if (path.startsWith("/api/") && !path.startsWith("/api/webhooks/")) {
            long now = System.currentTimeMillis() / 60_000;
            if (now != minute) {
                minute = now;
                counts.clear();
            }
            boolean signIn = path.startsWith("/api/auth/") && !path.equals("/api/auth/logout");
            String key = (signIn ? "auth|" : "api|") + request.getRemoteAddr();
            if (counts.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet() > (signIn ? auth : general)) {
                response.setHeader("Retry-After", "60");
                response.sendError(429);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
