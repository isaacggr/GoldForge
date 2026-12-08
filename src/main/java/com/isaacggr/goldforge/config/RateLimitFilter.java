package com.isaacggr.goldforge.config;

import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/**
 * Filtro HTTP que aplica Rate Limiting por IP, por conta/e-mail (em fluxos de autenticação)
 * e por usuário autenticado em endpoints custosos ({@code POST /reports/&#42;/send-me} e {@code POST /installments}).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_INSPECTABLE_BODY_BYTES = 16 * 1024;

    private record RateLimitPolicy(String scope, int maxRequests, boolean inspectAccountEmail, boolean preferAuthenticatedUser) {}

    private final SlidingWindowRateLimiter rateLimiter;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(
            SlidingWindowRateLimiter rateLimiter,
            RateLimitProperties properties,
            ObjectMapper objectMapper
    ) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        if (!properties.isEnabled() || HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = extractNormalizedPath(request);
        RateLimitPolicy policy = resolvePolicy(request.getMethod(), path);
        if (policy == null) {
            filterChain.doFilter(request, response);
            return;
        }

        HttpServletRequest effectiveRequest = request;
        String accountEmail = null;
        if (policy.inspectAccountEmail()) {
            accountEmail = normalizeEmail(request.getParameter("email"));
            if (accountEmail == null && isJsonRequest(request)) {
                CachedBodyHttpServletRequest wrapped = CachedBodyHttpServletRequest.tryWrap(request, MAX_INSPECTABLE_BODY_BYTES);
                if (wrapped == null) {
                    response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    ErrorResponse body = new ErrorResponse(
                            HttpStatus.CONTENT_TOO_LARGE.value(),
                            "O corpo da requisição excede o limite máximo permitido de 16 KB."
                    );
                    response.getWriter().write(objectMapper.writeValueAsString(body));
                    return;
                }
                effectiveRequest = wrapped;
                accountEmail = extractEmailFromJson(wrapped.getCachedBody());
            }
        }

        String primaryIdentifier = resolvePrimaryIdentifier(effectiveRequest, policy.preferAuthenticatedUser());
        String primaryKey = policy.scope() + ":" + primaryIdentifier;
        Duration window = Duration.ofSeconds(properties.getWindowSeconds());

        SlidingWindowRateLimiter.RateLimitDecision decision =
                rateLimiter.tryConsume(primaryKey, policy.maxRequests(), window);

        if (decision.allowed() && accountEmail != null) {
            String accountKey = policy.scope() + ":account:" + accountEmail;
            SlidingWindowRateLimiter.RateLimitDecision accountDecision =
                    rateLimiter.tryConsume(accountKey, policy.maxRequests(), window);
            if (!accountDecision.allowed() || accountDecision.remaining() < decision.remaining()) {
                decision = accountDecision;
            }
        }

        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));

        if (!decision.allowed()) {
            long retryAfter = decision.retryAfterSeconds();
            String unit = retryAfter == 1 ? "segundo" : "segundos";
            String message = "Muitas tentativas em sequência. Aguarde " + retryAfter + " " + unit + " antes de tentar novamente.";

            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");

            ErrorResponse body = new ErrorResponse(HttpStatus.TOO_MANY_REQUESTS.value(), message);
            response.getWriter().write(objectMapper.writeValueAsString(body));
            return;
        }

        filterChain.doFilter(effectiveRequest, response);
    }

    private RateLimitPolicy resolvePolicy(String method, String path) {
        if ("/users".equals(path) && HttpMethod.POST.matches(method)) {
            return new RateLimitPolicy("USER_REGISTER", properties.getEmailDispatchMaxRequests(), true, false);
        }

        if (HttpMethod.POST.matches(method) && path.startsWith("/reports/") && path.endsWith("/send-me")) {
            return new RateLimitPolicy("REPORT_EMAIL_DISPATCH", properties.getReportEmailMaxRequests(), false, true);
        }

        if (HttpMethod.POST.matches(method) && "/installments".equals(path)) {
            return new RateLimitPolicy("INSTALLMENT_CREATE", properties.getInstallmentCreateMaxRequests(), false, true);
        }

        if (HttpMethod.GET.matches(method) && "/users/me/export".equals(path)) {
            return new RateLimitPolicy("USER_DATA_EXPORT", properties.getDataExportMaxRequests(), false, true);
        }

        if (HttpMethod.PATCH.matches(method) && "/users/me/password".equals(path)) {
            return new RateLimitPolicy("USER_PASSWORD_CHANGE", properties.getPasswordChangeMaxRequests(), false, true);
        }

        if (HttpMethod.POST.matches(method) && path.startsWith("/library/") && path.endsWith("/click")) {
            return new RateLimitPolicy("LIBRARY_CLICK", properties.getLibraryClickMaxRequests(), false, true);
        }

        if (!"/auth".equals(path) && !path.startsWith("/auth/")) {
            if (!path.startsWith("/actuator/") && !"/actuator".equals(path) && hasAuthenticatedUser()) {
                return new RateLimitPolicy("API_GENERAL", properties.getAuthenticatedGeneralMaxRequests(), false, true);
            }
            return null;
        }

        if ("/auth/login".equals(path) && HttpMethod.POST.matches(method)) {
            return new RateLimitPolicy("AUTH_LOGIN", properties.getLoginMaxRequests(), true, false);
        }
        if (("/auth/verify-email".equals(path) || "/auth/reset-password".equals(path))
                && HttpMethod.POST.matches(method)) {
            return new RateLimitPolicy("AUTH_VERIFICATION", properties.getVerificationMaxRequests(), true, false);
        }
        if (("/auth/resend-code".equals(path) || "/auth/forgot-password".equals(path))
                && HttpMethod.POST.matches(method)) {
            return new RateLimitPolicy("AUTH_EMAIL_DISPATCH", properties.getEmailDispatchMaxRequests(), true, false);
        }

        return new RateLimitPolicy("AUTH_GENERAL", properties.getLoginMaxRequests(), false, false);
    }

    private boolean hasAuthenticatedUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof User user && user.getId() != null;
    }

    private String resolvePrimaryIdentifier(HttpServletRequest request, boolean preferAuthenticatedUser) {
        if (preferAuthenticatedUser) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof User user && user.getId() != null) {
                return "user:" + user.getId();
            }
        }
        return resolveClientIp(request);
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (properties.isTrustForwardedHeaders() && isTrustedProxyAddress(remoteAddr)) {
            // Prioriza cabeçalho autêntico da borda Cloudflare (Cloudflare Tunnel / Proxy)
            String cfConnectingIp = request.getHeader("CF-Connecting-IP");
            if (cfConnectingIp != null && !cfConnectingIp.isBlank()) {
                return cfConnectingIp.trim();
            }
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                String firstIp = forwardedFor.split(",")[0].trim();
                if (!firstIp.isEmpty()) {
                    return firstIp;
                }
            }
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr.trim();
    }

    private boolean isTrustedProxyAddress(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(remoteAddr.trim());
            return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    private boolean isJsonRequest(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase(Locale.ROOT).contains(MediaType.APPLICATION_JSON_VALUE);
    }

    private String extractEmailFromJson(byte[] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root != null && root.has("email") && root.get("email").isString()) {
                return normalizeEmail(root.get("email").asString());
            }
        } catch (Exception ignored) {
            // Payload malformado segue para o controller/GlobalExceptionHandler retornar 400
        }
        return null;
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    private String extractNormalizedPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.isEmpty()) {
            return "/";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        // Remove matrix/path parameters (ex: /auth/login;jsessionid=...) para impedir bypass de rota
        int semicolonIdx = uri.indexOf(';');
        if (semicolonIdx >= 0) {
            uri = uri.substring(0, semicolonIdx);
        }
        uri = uri.replaceAll("/{2,}", "/");
        if (uri.length() > 1 && uri.endsWith("/")) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri.isEmpty() ? "/" : uri;
    }

    /**
     * Wrapper leve para leitura repetível de payloads JSON pequenos (<= 16 KB) em rotas de autenticação.
     */
    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

        private final byte[] cachedBody;

        private CachedBodyHttpServletRequest(HttpServletRequest request, byte[] cachedBody) {
            super(request);
            this.cachedBody = cachedBody;
        }

        static CachedBodyHttpServletRequest tryWrap(HttpServletRequest request, int maxBytes) throws IOException {
            int contentLength = request.getContentLength();
            if (contentLength > maxBytes) {
                return null;
            }
            InputStream inputStream = request.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[1024];
            int total = 0;
            int read;
            while ((read = inputStream.read(chunk)) != -1) {
                total += read;
                if (total > maxBytes) {
                    return null;
                }
                buffer.write(chunk, 0, read);
            }
            return new CachedBodyHttpServletRequest(request, buffer.toByteArray());
        }

        byte[] getCachedBody() {
            return cachedBody;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // Síncrono
                }

                @Override
                public int read() {
                    return bais.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
