package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.VerificationToken;
import com.isaacggr.goldforge.domain.enums.TokenType;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.repository.VerificationTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@Transactional(noRollbackFor = BusinessException.class)
public class VerificationTokenService {

    private static final Logger log = LoggerFactory.getLogger(VerificationTokenService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final VerificationTokenRepository verificationTokenRepository;

    public VerificationTokenService(VerificationTokenRepository verificationTokenRepository) {
        this.verificationTokenRepository = verificationTokenRepository;
    }

    // ==========================================
    // CRIAÇÃO DE CÓDIGO DE ATIVAÇÃO DE E-MAIL (6 Dígitos - 24h)
    // ==========================================
    public VerificationToken createEmailVerificationToken(User user) {
        invalidateExistingTokens(user.getId(), TokenType.EMAIL_VERIFICATION);

        String code = generateNumericCode();
        LocalDateTime expiresAt = AppTime.now().plusHours(24);

        VerificationToken verificationToken = new VerificationToken(user, code, TokenType.EMAIL_VERIFICATION, expiresAt);
        return verificationTokenRepository.save(verificationToken);
    }

    // ==========================================
    // CRIAÇÃO DE CÓDIGO DE RESET DE SENHA (6 Dígitos - 30min)
    // ==========================================
    public VerificationToken createPasswordResetToken(User user) {
        invalidateExistingTokens(user.getId(), TokenType.PASSWORD_RESET);

        String code = generateNumericCode();
        LocalDateTime expiresAt = AppTime.now().plusMinutes(30);

        VerificationToken verificationToken = new VerificationToken(user, code, TokenType.PASSWORD_RESET, expiresAt);
        return verificationTokenRepository.save(verificationToken);
    }

    private String generateNumericCode() {
        int code = SECURE_RANDOM.nextInt(1_000_000);
        return String.format("%06d", code);
    }

    // ==========================================
    // VALIDAÇÃO COM PROTEÇÃO ANTI-FORÇA BRUTA (Scoped by Email)
    // ==========================================
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BusinessException.class)
    public VerificationToken validateTokenWithEmail(String email, String code, TokenType type) {
        VerificationToken verificationToken = verificationTokenRepository
                .findByUserEmailAndTypeAndUsedFalse(email, type)
                .orElseThrow(() -> new BusinessException("Código inválido ou já utilizado"));

        if (verificationToken.isExpired()) {
            verificationToken.markAsUsed();
            verificationTokenRepository.save(verificationToken);
            throw new BusinessException("Código expirado. Por favor, solicite um novo código.");
        }

        if (!verificationToken.getToken().equals(code)) {
            verificationToken.recordFailedAttempt();
            verificationTokenRepository.save(verificationToken);

            if (verificationToken.isMaxAttemptsReached()) {
                throw new BusinessException("Número máximo de tentativas excedido (5). Código invalidado por segurança.");
            }

            int remaining = VerificationToken.MAX_ATTEMPTS - verificationToken.getAttempts();
            throw new BusinessException("Código incorreto. Tentativas restantes: " + remaining);
        }

        verificationToken.markAsUsed();
        return verificationTokenRepository.save(verificationToken);
    }

    /**
     * Valida o código OTP em transação isolada (REQUIRES_NEW) e extrai o {@code userId}
     * enquanto a sessão JPA ainda está aberta, evitando {@code LazyInitializationException}
     * ao retornar para o chamador com {@code open-in-view=false}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BusinessException.class)
    public UUID validateTokenWithEmailForUserId(String email, String code, TokenType type) {
        VerificationToken verificationToken = validateTokenWithEmail(email, code, type);
        return verificationToken.getUser().getId();
    }

    // ==========================================
    // VALIDAÇÃO E CONSUMO DO TOKEN (Uso Único - Legado)
    // ==========================================
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BusinessException.class)
    public VerificationToken validateToken(String token, TokenType type) {
        VerificationToken verificationToken = verificationTokenRepository
                .findByTokenAndTypeAndUsedFalse(token, type)
                .orElseThrow(() -> new BusinessException("Token inválido ou já utilizado"));

        if (verificationToken.isExpired()) {
            verificationToken.markAsUsed();
            verificationTokenRepository.save(verificationToken);
            throw new BusinessException("Token expirado. Por favor, solicite um novo link.");
        }

        verificationToken.markAsUsed();
        return verificationTokenRepository.save(verificationToken);
    }

    // ==========================================
    // LIMPEZA AGENDADA DE TOKENS EXPIRADOS
    // Executa diariamente às 03:00 da manhã
    // ==========================================
    @Scheduled(cron = "0 0 3 * * ?", zone = AppTime.SAO_PAULO_ZONE_ID)
    public void purgeExpiredTokens() {
        int deleted = verificationTokenRepository.deleteByExpiresAtBefore(AppTime.now());
        if (deleted > 0) {
            log.info("🧹 Expurgo de tokens agendado: {} registros expirados removidos.", deleted);
        }
    }

    public void invalidateAllPendingTokens(UUID userId) {
        invalidateExistingTokens(userId, TokenType.EMAIL_VERIFICATION);
        invalidateExistingTokens(userId, TokenType.PASSWORD_RESET);
    }

    private void invalidateExistingTokens(UUID userId, TokenType type) {
        List<VerificationToken> pendingTokens = verificationTokenRepository.findByUserIdAndTypeAndUsedFalse(userId, type);
        if (!pendingTokens.isEmpty()) {
            pendingTokens.forEach(VerificationToken::markAsUsed);
            verificationTokenRepository.saveAll(pendingTokens);
        }
    }
}

