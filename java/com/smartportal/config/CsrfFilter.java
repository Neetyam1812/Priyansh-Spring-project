package com.smartportal.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

/**
 * H-4 FIX: Simple CSRF protection filter.
 * Generates a per-session CSRF token and validates it on every state-changing request.
 * Templates must include a hidden field: <input type="hidden" th:name="_csrf" th:value="${_csrf}" />
 *
 * Security-hardened:
 *   - Validates POST, PUT, DELETE, PATCH (all state-changing methods)
 *   - Correctly handles multipart/form-data uploads by resolving multipart before reading params
 *   - Lazy session creation: does not force sessions on anonymous GET requests
 *   - API paths excluded via prefix match, not exact match
 */
@Component
@Order(1)
public class CsrfFilter implements Filter {

    private static final String CSRF_TOKEN_ATTR = "_csrf";
    private static final String CSRF_TOKEN_HEADER = "X-CSRF-TOKEN";

    /** Methods that are state-changing and require CSRF validation. */
    private static final Set<String> PROTECTED_METHODS = Set.of(
            "POST", "PUT", "DELETE", "PATCH"
    );

    /** Paths excluded from CSRF check (public forms, auth flow). */
    // BUG-10 FIX: Added forgot-password, verify-otp, reset-password, contact
    private static final Set<String> EXCLUDED_PATHS = Set.of(
            "/login", "/signup",
            "/forgot-password", "/verify-otp", "/reset-password", "/contact",
            "/logout"
    );

    /** Path prefixes excluded from CSRF check (API endpoints). */
    private static final Set<String> EXCLUDED_PREFIXES = Set.of(
            "/api/"
    );

    private final MultipartResolver multipartResolver = new StandardServletMultipartResolver();

    @Override
    public void doFilter(ServletRequest request, ServletResponse response,
                         FilterChain chain) throws IOException, ServletException {

        HttpServletRequest httpReq = (HttpServletRequest) request;
        HttpServletResponse httpRes = (HttpServletResponse) response;
        String method = httpReq.getMethod().toUpperCase();

        // ── Lazy session handling ──────────────────────────────────────────────
        // Only create a session if one already exists or if we actually need to
        // validate a token (state-changing request). This avoids wasting memory
        // on anonymous visitors hitting public GET pages.
        boolean isProtected = PROTECTED_METHODS.contains(method);
        HttpSession session = httpReq.getSession(isProtected); // create only for state-changing

        if (session != null) {
            // Generate token if not present
            String token = (String) session.getAttribute(CSRF_TOKEN_ATTR);
            if (token == null) {
                byte[] bytes = new byte[32];
                new SecureRandom().nextBytes(bytes);
                token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
                session.setAttribute(CSRF_TOKEN_ATTR, token);
            }
            // Make token available to Thymeleaf via request attribute
            httpReq.setAttribute(CSRF_TOKEN_ATTR, token);
        }

        // ── Validate on state-changing methods ─────────────────────────────────
        if (isProtected) {
            String uri = httpReq.getRequestURI();

            // Skip excluded exact paths
            boolean excluded = EXCLUDED_PATHS.contains(uri);

            // Skip excluded path prefixes (e.g. /api/**)
            if (!excluded) {
                excluded = EXCLUDED_PREFIXES.stream().anyMatch(uri::startsWith);
            }

            if (!excluded) {
                // Resolve multipart request so getParameter() works on
                // multipart/form-data bodies (file uploads).
                HttpServletRequest resolvedReq = httpReq;
                String contentType = httpReq.getContentType();
                if (contentType != null && contentType.toLowerCase().startsWith("multipart/")) {
                    try {
                        resolvedReq = multipartResolver.resolveMultipart(httpReq);
                    } catch (Exception e) {
                        // If multipart resolution fails, fall through to header check
                    }
                }

                // Check form parameter first, then header
                String submitted = resolvedReq.getParameter(CSRF_TOKEN_ATTR);
                if (submitted == null) {
                    submitted = httpReq.getHeader(CSRF_TOKEN_HEADER);
                }

                String token = (session != null)
                        ? (String) session.getAttribute(CSRF_TOKEN_ATTR)
                        : null;

                if (submitted == null || token == null || !submitted.equals(token)) {
                    httpRes.sendError(HttpServletResponse.SC_FORBIDDEN,
                            "Invalid or missing CSRF token");
                    // Clean up multipart if we resolved it
                    if (resolvedReq instanceof MultipartHttpServletRequest) {
                        multipartResolver.cleanupMultipart(
                                (MultipartHttpServletRequest) resolvedReq);
                    }
                    return;
                }

                // If we resolved multipart, pass the resolved request down the chain
                if (resolvedReq instanceof MultipartHttpServletRequest) {
                    chain.doFilter(resolvedReq, response);
                    return;
                }
            }
        }

        chain.doFilter(request, response);
    }
}
