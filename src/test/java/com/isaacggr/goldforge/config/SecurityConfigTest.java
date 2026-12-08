package com.isaacggr.goldforge.config;

import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.support.AbstractWebIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SecurityConfigTest extends AbstractWebIntegrationTest {

    @Test
    @DisplayName("Deve retornar 401 Unauthorized com WWW-Authenticate Bearer quando token estiver ausente ou inválido")
    void shouldReturn401WithBearerHeader_WhenTokenMissingOrInvalid() throws Exception {
        assertUnauthorizedBearer(null);
        assertUnauthorizedBearer("Bearer token.invalido.aqui");
    }

    private void assertUnauthorizedBearer(String authorizationHeader) throws Exception {
        var request = get("/transactions");
        if (authorizationHeader != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorizationHeader);
        }

        mockMvc.perform(request)
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("Deve permitir acesso (200 OK) com token JWT válido de usuário ativo e verificado")
    @SuppressWarnings("unchecked")
    void shouldAllowAccess_WhenTokenValid() throws Exception {
        User user = createVerifiedUser("Isaac", "isaac@example.com", "Senha123!");
        String jwt = tokenService.generateToken(user);

        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));
        when(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(Page.empty());

        mockMvc.perform(get("/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }

    @Test
    @DisplayName("Deve manter 403 Forbidden no login quando conta existe mas e-mail não foi verificado")
    void shouldReturn403_WhenLoginWithUnverifiedEmail() throws Exception {
        String rawPassword = "SenhaForte123";
        User unverified = new User("Pendente", "pendente@example.com", passwordEncoder.encode(rawPassword));
        ReflectionTestUtils.setField(unverified, "id", UUID.randomUUID());

        when(userRepository.findByEmail("pendente@example.com")).thenReturn(Optional.of(unverified));

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"pendente@example.com\",\"password\":\"SenhaForte123\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @DisplayName("Deve aceitar CORS preflight das origens permitidas (5173/5174), remover barras finais e rejeitar origem não configurada")
    void shouldEnforceConfiguredCorsOrigins() throws Exception {
        mockMvc.perform(options("/transactions")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));

        mockMvc.perform(options("/transactions")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5174")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5174"));

        mockMvc.perform(options("/transactions")
                        .header(HttpHeaders.ORIGIN, "https://site-malicioso.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));

        SecurityConfig configWithTrailingSlashes = new SecurityConfig(
                null,
                null,
                "http://localhost:5174/, https://finangame.vercel.app///"
        );
        var corsConfig = configWithTrailingSlashes.corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest("GET", "/auth/login"));
        assertNotNull(corsConfig);
        assertEquals(
                List.of("http://localhost:5174", "https://finangame.vercel.app"),
                corsConfig.getAllowedOrigins()
        );

        SecurityConfig wildcardConfig = new SecurityConfig(null, null, "https://*.vercel.app");
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                wildcardConfig::corsConfigurationSource
        );
    }

    @Test
    @DisplayName("Deve expor /actuator/health publicamente com headers de segurança incluindo CSP e manter demais endpoints protegidos")
    void shouldExposeOnlyHealthEndpointPublicly() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @Test
    @DisplayName("Deve aplicar Rate Limit em POST /auth/login após 10 tentativas preservando headers CORS e Retry-After")
    void shouldRateLimitLoginAndPreserveCorsHeaders() throws Exception {
        String ip = "198.51.100.10";
        when(userRepository.findByEmail("bruteforce@example.com")).thenReturn(Optional.empty());

        for (int i = 1; i <= 10; i++) {
            mockMvc.perform(post("/auth/login")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"bruteforce@example.com\",\"password\":\"Errada123\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("X-RateLimit-Limit", "10"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(10 - i)));
        }

        // 11ª tentativa no mesmo IP recebe 429 mantendo cabeçalhos CORS para o front-end ler a resposta
        mockMvc.perform(post("/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bruteforce@example.com\",\"password\":\"Errada123\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string("X-RateLimit-Limit", "10"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, containsString("Retry-After")))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message").exists());

        // Preflight CORS e rotas privadas autenticadas não devem ficar bloqueados pelo limite de /auth/login
        mockMvc.perform(options("/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk());

        User user = createVerifiedUser("Isaac", "isaac.ratelimit@example.com", "Senha123!");
        String jwt = tokenService.generateToken(user);
        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));
        when(transactionRepository.findAll(ArgumentMatchers.<Specification<Transaction>>any(), any(Pageable.class))).thenReturn(Page.empty());

        mockMvc.perform(get("/transactions")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Deve aplicar Rate Limit estrito (5 req/min) em POST /users e POST /auth/forgot-password")
    void shouldRateLimitUserRegistrationAndForgotPassword() throws Exception {
        String registerIp = "198.51.100.11";
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/users")
                            .with(req -> {
                                req.setRemoteAddr(registerIp);
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(post("/users")
                        .with(req -> {
                            req.setRemoteAddr(registerIp);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("X-RateLimit-Limit", "5"));

        String forgotIp = "198.51.100.12";
        when(userRepository.findByEmail("naoexiste@example.com")).thenReturn(Optional.empty());
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/forgot-password")
                            .with(req -> {
                                req.setRemoteAddr(forgotIp);
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"naoexiste@example.com\"}"))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/auth/forgot-password")
                        .with(req -> {
                            req.setRemoteAddr(forgotIp);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"naoexiste@example.com\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("X-RateLimit-Limit", "5"));
    }

    @Test
    @DisplayName("Deve autenticar usuário via Cookie HTTP-Only e limpar cookie no POST /auth/logout")
    @SuppressWarnings("unchecked")
    void shouldAuthenticateWithHttpOnlyCookieAndClearOnLogout() throws Exception {
        User user = createVerifiedUser("Isaac Cookie", "cookie@example.com", "Senha123!");
        String jwt = tokenService.generateToken(user);

        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));
        when(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(Page.empty());

        mockMvc.perform(get("/transactions")
                        .cookie(new Cookie("goldforge_access_token", jwt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        mockMvc.perform(get("/transactions")
                        .cookie(new Cookie("goldforge_access_token", "jwt.invalido")))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/auth/logout"))
                .andExpect(status().isNoContent())
                .andExpect(cookie().exists("goldforge_access_token"))
                .andExpect(cookie().value("goldforge_access_token", ""))
                .andExpect(cookie().maxAge("goldforge_access_token", 0))
                .andExpect(cookie().httpOnly("goldforge_access_token", true));
    }

    @Test
    @DisplayName("POST /auth/google deve autenticar com idToken e emitir cookie HTTP-Only")
    void shouldLoginWithGoogleAndEmitHttpOnlyCookie() throws Exception {
        var googleData = new com.isaacggr.goldforge.service.GoogleTokenVerifierService.GoogleUserData(
                "google.user@example.com", "Google User", true
        );
        when(googleTokenVerifierService.verifyCredentials(any(com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO.class)))
                .thenReturn(googleData);
        when(userRepository.findByEmail("google.user@example.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });

        mockMvc.perform(post("/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"valid.google.jwt\"}"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("goldforge_access_token"))
                .andExpect(cookie().httpOnly("goldforge_access_token", true))
                .andExpect(jsonPath("$.type").value("Cookie"))
                .andExpect(jsonPath("$.expiresIn").exists())
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    @DisplayName("POST /auth/google deve autenticar com accessToken e emitir cookie HTTP-Only")
    void shouldLoginWithGoogleAccessTokenAndEmitHttpOnlyCookie() throws Exception {
        var googleData = new com.isaacggr.goldforge.service.GoogleTokenVerifierService.GoogleUserData(
                "google.oauth@example.com", "Google OAuth User", true
        );
        when(googleTokenVerifierService.verifyCredentials(any(com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO.class)))
                .thenReturn(googleData);
        when(userRepository.findByEmail("google.oauth@example.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });

        mockMvc.perform(post("/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessToken\":\"ya29.valid.access.token\"}"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("goldforge_access_token"))
                .andExpect(cookie().httpOnly("goldforge_access_token", true))
                .andExpect(jsonPath("$.type").value("Cookie"))
                .andExpect(jsonPath("$.expiresIn").exists());
    }

    @Test
    @DisplayName("POST /auth/google deve retornar 400 quando nem idToken nem accessToken forem informados")
    void shouldRejectGoogleLoginWithoutToken() throws Exception {
        mockMvc.perform(post("/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Erro de validação nos campos informados"));
    }

    @Test
    @DisplayName("Deve revogar JWT anterior imediatamente quando token_version do usuário for incrementado (troca de senha)")
    @SuppressWarnings("unchecked")
    void shouldRevokeOldJwtAfterTokenVersionIncrement() throws Exception {
        User user = createVerifiedUser("Isaac Revoke", "revoke@example.com", "Senha123!");
        String oldJwt = tokenService.generateToken(user);

        // Simula troca de senha incrementando tokenVersion
        user.updatePassword(passwordEncoder.encode("NovaSenha123!"));
        String newJwt = tokenService.generateToken(user);

        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));
        when(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(Page.empty());

        mockMvc.perform(get("/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + oldJwt))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + newJwt))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Deve bloquear mutação via Cookie de Origin não permitida (403) e rejeitar payload > 16KB em /auth/login (413)")
    void shouldBlockUntrustedOriginOnCookieMutationAndOversizedAuthPayload() throws Exception {
        User user = createVerifiedUser("Isaac Origin", "origin@example.com", "Senha123!");
        String jwt = tokenService.generateToken(user);
        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));

        mockMvc.perform(post("/transactions")
                        .cookie(new Cookie("goldforge_access_token", jwt))
                        .header(HttpHeaders.ORIGIN, "https://atacante.example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // Fail-closed CSRF: mutação via cookie sem Origin e sem Referer também deve ser bloqueada com 403
        mockMvc.perform(post("/transactions")
                        .cookie(new Cookie("goldforge_access_token", jwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // Fallback via Referer confiável permite prosseguir (aqui retorna 400 pela validação do payload vazio)
        mockMvc.perform(post("/transactions")
                        .cookie(new Cookie("goldforge_access_token", jwt))
                        .header(HttpHeaders.REFERER, "http://localhost:5173/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        // POST /auth/resend-code aceita e-mail no corpo JSON (sem expor PII na query string)
        when(userRepository.findByEmail("reenvio@example.com")).thenReturn(Optional.empty());
        mockMvc.perform(post("/auth/resend-code")
                        .with(req -> {
                            req.setRemoteAddr("198.51.100.78");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"reenvio@example.com\"}"))
                .andExpect(status().isOk());

        String oversizedBody = "{\"email\":\"a@b.com\",\"password\":\"" + "x".repeat(17_000) + "\"}";
        mockMvc.perform(post("/auth/login")
                        .with(req -> {
                            req.setRemoteAddr("198.51.100.77");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversizedBody))
                .andExpect(status().isContentTooLarge());
    }

    @Test
    @DisplayName("Swagger deve ser fail-closed (401) por padrão e GET /users/me/export deve exportar dados LGPD")
    void shouldKeepSwaggerProtectedByDefaultAndExportUserData() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().isUnauthorized());

        User user = createVerifiedUser("Isaac Export", "export@example.com", "Senha123!");
        String jwt = tokenService.generateToken(user);
        when(userRepository.findByIdAndDeletedFalse(user.getId())).thenReturn(Optional.of(user));
        when(transactionRepository.findByUserIdOrderByDateDescCreatedAtDesc(user.getId())).thenReturn(List.of());
        when(budgetRepository.findByUserIdOrderByYearDescMonthDescCategoryAsc(user.getId())).thenReturn(List.of());
        when(goalRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(user.getId())).thenReturn(List.of());
        when(billRepository.findByUserIdOrdered(user.getId())).thenReturn(List.of());
        when(installmentGroupRepository.findByUserId(user.getId())).thenReturn(List.of());

        mockMvc.perform(get("/users/me/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("goldforge-export.json")))
                .andExpect(jsonPath("$.profile.email").value("export@example.com"))
                .andExpect(jsonPath("$.transactions").isArray());
    }
}
