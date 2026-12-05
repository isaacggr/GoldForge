package com.isaacggr.goldforge.config;

import com.isaacggr.goldforge.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Proteção adicional contra CSRF para requisições mutáveis autenticadas via Cookie HTTP-Only:
 * valida que o header Origin (quando enviado pelo navegador) pertence às origens confiáveis.
 */
@Component
public class CookieOriginValidationFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final Set<String> allowedOrigins;
    private final ObjectMapper objectMapper;

    public CookieOriginValidationFilter(
            @Value("${app.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173,http://localhost:5174,http://127.0.0.1:5174,http://localhost:4173}") String allowedOrigins,
            ObjectMapper objectMapper
    ) {
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .map(origin -> origin.replaceAll("/+$", ""))
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toSet());
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!SAFE_METHODS.contains(request.getMethod())
                && Boolean.TRUE.equals(request.getAttribute(SecurityFilter.AUTH_VIA_COOKIE_ATTR))) {
            String origin = request.getHeader(HttpHeaders.ORIGIN);
            if (origin != null && !origin.isBlank()) {
                String normalizedOrigin = origin.trim().replaceAll("/+$", "");
                if (!allowedOrigins.contains(normalizedOrigin)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    ErrorResponse body = new ErrorResponse(
                            HttpServletResponse.SC_FORBIDDEN,
                            "Origem da requisição não autorizada para sessão via cookie."
                    );
                    response.getWriter().write(objectMapper.writeValueAsString(body));
                    return;
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
