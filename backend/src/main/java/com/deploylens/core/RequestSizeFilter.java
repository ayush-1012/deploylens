package com.deploylens.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Refuses oversized bodies before anything reads them into memory. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class RequestSizeFilter extends OncePerRequestFilter {

    private static final long JSON_LIMIT = 256 * 1024;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        // Uploads are limited by the multipart settings, webhooks by their controller.
        if (!path.equals("/api/documents") && !path.startsWith("/api/webhooks/")) {
            if (request.getContentLengthLong() > JSON_LIMIT) {
                response.sendError(413);
                return;
            }
            if (request.getHeader("Transfer-Encoding") != null) {
                response.sendError(411); // an unknown length cannot be checked
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
