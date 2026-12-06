package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserNotificationPreference;
import com.isaacggr.goldforge.domain.entity.VerificationToken;
import com.isaacggr.goldforge.domain.enums.TokenType;
import com.isaacggr.goldforge.dto.auth.AuthenticatedSession;
import com.isaacggr.goldforge.dto.auth.ForgotPasswordRequestDTO;
import com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO;
import com.isaacggr.goldforge.dto.auth.LoginRequestDTO;
import com.isaacggr.goldforge.dto.auth.LoginResponseDTO;
import com.isaacggr.goldforge.dto.auth.ResetPasswordRequestDTO;
import com.isaacggr.goldforge.dto.auth.VerifyEmailRequestDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.exception.ForbiddenException;
import com.isaacggr.goldforge.exception.UnauthorizedException;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserNotificationPreferenceRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@Service
@Transactional(readOnly = true)
public class AuthService {

    private final UserRepository userRepository;
    private final UserNotificationPreferenceRepository preferenceRepository;
    private final UserGameProfileRepository gameProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final VerificationTokenService verificationTokenService;
    private final EmailService emailService;
    private final GoogleTokenVerifierService googleTokenVerifierService;
    private final TransactionTemplate transactionTemplate;
    private final long expirationMillis;

    public AuthService(
            UserRepository userRepository,
            UserNotificationPreferenceRepository preferenceRepository,
            PasswordEncoder passwordEncoder,
            TokenService tokenService,
            VerificationTokenService verificationTokenService,
            EmailService emailService,
            GoogleTokenVerifierService googleTokenVerifierService,
            @Value("${jwt.expiration:86400000}") long expirationMillis
    ) {
        this(
                userRepository,
                preferenceRepository,
                Optional.empty(),
                passwordEncoder,
                tokenService,
                verificationTokenService,
                emailService,
                googleTokenVerifierService,
                Optional.empty(),
                expirationMillis
        );
    }

    @Autowired
    public AuthService(
            UserRepository userRepository,
            UserNotificationPreferenceRepository preferenceRepository,
            Optional<UserGameProfileRepository> gameProfileRepository,
            PasswordEncoder passwordEncoder,
            TokenService tokenService,
            VerificationTokenService verificationTokenService,
            EmailService emailService,
            GoogleTokenVerifierService googleTokenVerifierService,
            Optional<PlatformTransactionManager> transactionManager,
            @Value("${jwt.expiration:86400000}") long expirationMillis
    ) {
        this.userRepository = userRepository;
        this.preferenceRepository = preferenceRepository;
        this.gameProfileRepository = gameProfileRepository != null ? gameProfileRepository.orElse(null) : null;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.verificationTokenService = verificationTokenService;
        this.emailService = emailService;
        this.googleTokenVerifierService = googleTokenVerifierService;
        this.transactionTemplate = transactionManager != null && transactionManager.isPresent()
                ? new TransactionTemplate(transactionManager.get())
                : null;
        this.expirationMillis = expirationMillis;
    }

    @Transactional
    public AuthenticatedSession login(LoginRequestDTO dto) {
        String normalizedEmail = normalizeEmail(dto.email());
        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new UnauthorizedException("Credenciais inválidas"));

        if (!passwordEncoder.matches(dto.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Credenciais inválidas");
        }

        if (user.isDeleted() && !user.canReactivate(AppTime.now())) {
            throw new UnauthorizedException("Credenciais inválidas");
        }

        // 🔒 Bloqueio estrito de contas com e-mail pendente de ativação (HTTP 403 Forbidden)
        if (!user.isEmailVerified()) {
            throw new ForbiddenException("Por favor, confirme seu e-mail antes de efetuar login.");
        }

        // 🔒 Lazy Rehashing: Se a senha foi autenticada via BCrypt ou parâmetros legados,
        // promove de forma transparente e atômica para Argon2id no banco de dados.
        if (passwordEncoder.upgradeEncoding(user.getPasswordHash())) {
            user.updatePassword(passwordEncoder.encode(dto.password()));
            userRepository.save(user);
            log.info("🔒 [LAZY REHASH] Senha do usuário [{}] migrada com sucesso de BCrypt para Argon2id.", user.getId());
        }

        boolean reactivated = false;
        if (user.isDeleted()) {
            user.reactivate();
            userRepository.save(user);
            reactivated = true;
        }

        String token = tokenService.generateToken(user);
        LoginResponseDTO response = reactivated
                ? LoginResponseDTO.reactivated(expirationMillis)
                : LoginResponseDTO.of(expirationMillis);
        return new AuthenticatedSession(token, response);
    }

    // ==========================================
    // LOGIN SOCIAL COM GOOGLE (OIDC / OAuth 2.0)
    // ==========================================
    // Validação externa no Google ocorre fora de transação aberta para não reter conexões do HikariCP.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AuthenticatedSession loginWithGoogle(GoogleLoginRequestDTO dto) {
        GoogleTokenVerifierService.GoogleUserData userData = googleTokenVerifierService.verifyCredentials(dto);
        return executeInWriteTransaction(() -> authenticateGoogleUser(userData));
    }

    private AuthenticatedSession authenticateGoogleUser(GoogleTokenVerifierService.GoogleUserData userData) {
        String email = userData.email();

        Optional<User> optionalUser = userRepository.findByEmail(email);
        User user;
        boolean reactivated = false;

        if (optionalUser.isPresent()) {
            user = optionalUser.get();

            if (user.isDeleted()) {
                if (!user.canReactivate(AppTime.now())) {
                    throw new UnauthorizedException("Conta expirada após 30 dias da exclusão");
                }
                user.reactivate();
                reactivated = true;
            }

            // Conta existente com e-mail pendente é ativada imediatamente pela autoridade do Google;
            // rotaciona o hash anterior e invalida tokens pendentes para evitar pre-hijacking.
            if (!user.isEmailVerified()) {
                String randomSecret = UUID.randomUUID().toString() + UUID.randomUUID();
                user.updatePassword(passwordEncoder.encode(randomSecret));
                verificationTokenService.invalidateAllPendingTokens(user.getId());
                user.verifyEmail();
            }

            if ((user.getName() == null || user.getName().isBlank()) && userData.name() != null && !userData.name().isBlank()) {
                user.changeName(userData.name().trim());
            }

            userRepository.save(user);
            log.info("🌐 [GOOGLE AUTH] Login em conta existente efetuado com sucesso para usuário [{}]", user.getId());
        } else {
            String name = (userData.name() != null && !userData.name().isBlank())
                    ? userData.name().trim()
                    : "Aventureiro";

            // Gera hash seguro aleatório com Argon2id para satisfazer a constraint NOT NULL do banco
            String randomSecret = UUID.randomUUID().toString() + UUID.randomUUID().toString();
            String randomPasswordHash = passwordEncoder.encode(randomSecret);

            user = new User(name, email, randomPasswordHash);
            user.verifyEmail();
            user = userRepository.save(user);
            preferenceRepository.save(UserNotificationPreference.defaultFor(user));
            if (gameProfileRepository != null) {
                gameProfileRepository.save(new UserGameProfile(user));
            }
            log.info("🌐 [GOOGLE AUTH] Nova conta criada com sucesso via Google com ID [{}]", user.getId());
        }

        String token = tokenService.generateToken(user);
        LoginResponseDTO response = reactivated
                ? LoginResponseDTO.reactivated(expirationMillis)
                : LoginResponseDTO.of(expirationMillis);
        return new AuthenticatedSession(token, response);
    }

    @Transactional
    public void logout(User authenticatedUser) {
        if (authenticatedUser == null || authenticatedUser.getId() == null) {
            return;
        }
        userRepository.findByIdAndDeletedFalse(authenticatedUser.getId()).ifPresent(user -> {
            user.revokeTokens();
            userRepository.save(user);
        });
    }

    private AuthenticatedSession executeInWriteTransaction(Supplier<AuthenticatedSession> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    // ==========================================
    // CONFIRMAÇÃO E ATIVAÇÃO DE CONTA
    // ==========================================
    @Transactional(noRollbackFor = BusinessException.class)
    public void verifyEmail(VerifyEmailRequestDTO dto) {
        VerificationToken verificationToken = verificationTokenService.validateTokenWithEmail(
                normalizeEmail(dto.email()),
                dto.code(),
                TokenType.EMAIL_VERIFICATION
        );
        User user = verificationToken.getUser();
        user.verifyEmail();
        userRepository.save(user);
    }

    // ==========================================
    // REENVIO DE E-MAIL DE CONFIRMAÇÃO
    // ==========================================
    @Transactional
    public void resendVerificationEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail.isEmpty()) {
            return;
        }
        userRepository.findByEmail(normalizedEmail)
                .filter(User::isActive)
                .ifPresent(user -> {
                    if (!user.isEmailVerified()) {
                        VerificationToken token = verificationTokenService.createEmailVerificationToken(user);
                        String targetEmail = user.getEmail();
                        String targetName = user.getName();
                        String code = token.getToken();
                        runAfterCommit(() -> emailService.sendVerificationEmail(targetEmail, targetName, code));
                    }
                });
    }

    // ==========================================
    // RECUPERAÇÃO DE SENHA - SOLICITAÇÃO (OWASP Anti-Enumeração)
    // ==========================================
    @Transactional
    public void forgotPassword(ForgotPasswordRequestDTO dto) {
        userRepository.findByEmail(normalizeEmail(dto.email()))
                .filter(User::isActive)
                .ifPresent(user -> {
                    VerificationToken token = verificationTokenService.createPasswordResetToken(user);
                    String targetEmail = user.getEmail();
                    String targetName = user.getName();
                    String code = token.getToken();
                    runAfterCommit(() -> emailService.sendPasswordResetEmail(targetEmail, targetName, code));
                });
    }

    // ==========================================
    // RECUPERAÇÃO DE SENHA - REDEFINIÇÃO
    // ==========================================
    @Transactional(noRollbackFor = BusinessException.class)
    public void resetPassword(ResetPasswordRequestDTO dto) {
        VerificationToken verificationToken = verificationTokenService.validateTokenWithEmail(
                normalizeEmail(dto.email()),
                dto.code(),
                TokenType.PASSWORD_RESET
        );
        User user = verificationToken.getUser();
        user.updatePassword(passwordEncoder.encode(dto.newPassword()));
        userRepository.save(user);
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}

