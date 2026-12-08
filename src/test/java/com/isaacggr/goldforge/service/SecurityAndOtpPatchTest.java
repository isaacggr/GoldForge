package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.config.AuthCookieProperties;
import com.isaacggr.goldforge.config.RateLimitFilter;
import com.isaacggr.goldforge.config.RateLimitProperties;
import com.isaacggr.goldforge.config.SlidingWindowRateLimiter;
import com.isaacggr.goldforge.domain.entity.Goal;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.enums.GoalStatus;
import com.isaacggr.goldforge.dto.goal.GoalContributionCreateDTO;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.repository.GoalContributionRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("Testes - Patch de Segurança, Rate Limit e Domínio de Metas")
class SecurityAndOtpPatchTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("AuthCookieService deve falhar no startup se SameSite=None estiver com secure=false")
    void authCookieService_RejectsSameSiteNoneWithoutSecure() {
        AuthCookieProperties props = new AuthCookieProperties();
        props.setSameSite("None");
        props.setSecure(false);

        assertThrows(IllegalStateException.class, () -> new AuthCookieService(props));

        props.setSecure(true);
        assertDoesNotThrow(() -> new AuthCookieService(props));
    }

    @Test
    @DisplayName("GoalService.addContribution deve rejeitar aportes em meta já REALIZED (409 Conflict)")
    void goalService_RejectsContributionOnRealizedGoal() {
        GoalRepository goalRepository = mock(GoalRepository.class);
        GoalContributionRepository contributionRepository = mock(GoalContributionRepository.class);
        NotificationService notificationService = mock(NotificationService.class);
        TransactionService transactionService = mock(TransactionService.class);
        TransactionRepository transactionRepository = mock(TransactionRepository.class);
        GamificationService gamificationService = mock(GamificationService.class);

        GoalService goalService = new GoalService(
                goalRepository,
                contributionRepository,
                notificationService,
                gamificationService,
                transactionService,
                transactionRepository
        );

        User user = new User("Isaac", "isaac@example.com", "hash");
        UUID userId = UUID.randomUUID();
        UUID goalId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", userId);

        Goal goal = new Goal(user, "Viagem", null, new BigDecimal("1000.00"), null, false);
        ReflectionTestUtils.setField(goal, "id", goalId);
        goal.applyContribution(new BigDecimal("1000.00"));
        goal.applyWithdrawal(new BigDecimal("1000.00"));
        goal.markAsRealized();
        assertEquals(GoalStatus.REALIZED, goal.getStatus());

        when(goalRepository.findByIdAndUserId(goalId, userId)).thenReturn(Optional.of(goal));

        assertThrows(ConflictException.class, () -> goalService.addContribution(
                goalId,
                userId,
                new GoalContributionCreateDTO(new BigDecimal("50.00"), null, "Extra")
        ));
        verify(transactionService, never()).create(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("RateLimitFilter deve ignorar CF-Connecting-IP forjado de IP público e aceitar quando vier de proxy local/privado")
    void rateLimitFilter_OnlyTrustsForwardedHeadersFromPrivateOrLoopbackProxy() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setTrustForwardedHeaders(true);
        props.setLoginMaxRequests(1);

        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(props);
        RateLimitFilter filter = new RateLimitFilter(limiter, props, new ObjectMapper());
        FilterChain chain = mock(FilterChain.class);

        // Origem pública tentando forjar CF-Connecting-IP diferente a cada tentativa -> bloqueado pelo remoteAddr real
        MockHttpServletRequest req1 = new MockHttpServletRequest("POST", "/auth/login");
        req1.setRemoteAddr("203.0.113.10");
        req1.addHeader("CF-Connecting-IP", "198.51.100.1");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(req1, res1, chain);
        assertEquals(200, res1.getStatus());

        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/auth/login");
        req2.setRemoteAddr("203.0.113.10");
        req2.addHeader("CF-Connecting-IP", "198.51.100.2");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(req2, res2, chain);
        assertEquals(429, res2.getStatus(), "Cabeçalho CF-Connecting-IP vindo de IP público não deve ser confiado");

        // Origem loopback (cloudflared local) -> diferencia clientes pelo CF-Connecting-IP
        MockHttpServletRequest req3 = new MockHttpServletRequest("POST", "/auth/login");
        req3.setRemoteAddr("127.0.0.1");
        req3.addHeader("CF-Connecting-IP", "198.51.100.50");
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(req3, res3, chain);
        assertEquals(200, res3.getStatus());

        MockHttpServletRequest req4 = new MockHttpServletRequest("POST", "/auth/login");
        req4.setRemoteAddr("127.0.0.1");
        req4.addHeader("CF-Connecting-IP", "198.51.100.51");
        MockHttpServletResponse res4 = new MockHttpServletResponse();
        filter.doFilter(req4, res4, chain);
        assertEquals(200, res4.getStatus());
    }

    @Test
    @DisplayName("RateLimitFilter deve aplicar teto geral por usuário autenticado em rotas da API")
    void rateLimitFilter_AppliesGeneralLimitForAuthenticatedUser() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setAuthenticatedGeneralMaxRequests(10);

        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(props);
        RateLimitFilter filter = new RateLimitFilter(limiter, props, new ObjectMapper());
        FilterChain chain = mock(FilterChain.class);

        User user = new User("Isaac", "isaac@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of())
        );

        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/dashboard/summary");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertEquals(200, res.getStatus());
            assertEquals("10", res.getHeader("X-RateLimit-Limit"));
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("GET", "/dashboard/summary");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, chain);
        assertEquals(429, blockedRes.getStatus());
    }
}
