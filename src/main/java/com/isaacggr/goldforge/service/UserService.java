package com.isaacggr.goldforge.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserNotificationPreference;
import com.isaacggr.goldforge.domain.entity.VerificationToken;
import com.isaacggr.goldforge.dto.user.UserCreateDTO;
import com.isaacggr.goldforge.dto.user.UserPasswordUpdateDTO;
import com.isaacggr.goldforge.dto.user.UserProfileUpdateDTO;
import com.isaacggr.goldforge.dto.user.UserResponseDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.CronEmailDispatchRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserNotificationPreferenceRepository;
import com.isaacggr.goldforge.repository.UserRepository;

@Service
@Transactional
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    private static final long CRON_DISPATCH_RETENTION_DAYS = 90L;

    private final UserRepository userRepository;
    private final UserNotificationPreferenceRepository preferenceRepository;
    private final UserGameProfileRepository gameProfileRepository;
    private final CronEmailDispatchRepository cronEmailDispatchRepository;
    private final PasswordEncoder passwordEncoder;
    private final VerificationTokenService verificationTokenService;
    private final EmailService emailService;
    private final TransactionTemplate writeTransactionTemplate;
    private final TransactionTemplate readTransactionTemplate;

    public UserService(
            UserRepository userRepository,
            UserNotificationPreferenceRepository preferenceRepository,
            PasswordEncoder passwordEncoder,
            VerificationTokenService verificationTokenService,
            EmailService emailService
    ) {
        this(
                userRepository,
                preferenceRepository,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                passwordEncoder,
                verificationTokenService,
                emailService
        );
    }

    @Autowired
    public UserService(
            UserRepository userRepository,
            UserNotificationPreferenceRepository preferenceRepository,
            Optional<UserGameProfileRepository> gameProfileRepository,
            Optional<CronEmailDispatchRepository> cronEmailDispatchRepository,
            Optional<PlatformTransactionManager> transactionManager,
            PasswordEncoder passwordEncoder,
            VerificationTokenService verificationTokenService,
            EmailService emailService
    ) {
        this.userRepository = userRepository;
        this.preferenceRepository = preferenceRepository;
        this.gameProfileRepository = gameProfileRepository != null ? gameProfileRepository.orElse(null) : null;
        this.cronEmailDispatchRepository = cronEmailDispatchRepository != null ? cronEmailDispatchRepository.orElse(null) : null;
        this.passwordEncoder = passwordEncoder;
        this.verificationTokenService = verificationTokenService;
        this.emailService = emailService;
        if (transactionManager != null && transactionManager.isPresent()) {
            this.writeTransactionTemplate = new TransactionTemplate(transactionManager.get());
            TransactionTemplate readTemplate = new TransactionTemplate(transactionManager.get());
            readTemplate.setReadOnly(true);
            this.readTransactionTemplate = readTemplate;
        } else {
            this.writeTransactionTemplate = null;
            this.readTransactionTemplate = null;
        }
    }

    // ======================
    // CREATE
    // ======================
    // Executa Argon2id fora de transação aberta para não reter conexões do HikariCP durante trabalho de CPU/RAM.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UserResponseDTO create(UserCreateDTO dto) {
        String normalizedEmail = normalizeEmail(dto.email());

        executeInReadTransaction(() -> {
            assertEmailAvailable(normalizedEmail);
            return null;
        });

        String encodedPassword = passwordEncoder.encode(dto.password());

        return executeInWriteTransaction(() -> {
            // Revalida dentro da transação de escrita em produção (quando transactionTemplate está ativo)
            if (writeTransactionTemplate != null) {
                assertEmailAvailable(normalizedEmail);
            }

            User user = new User(
                    dto.name().trim(),
                    normalizedEmail,
                    encodedPassword
            );

            User savedUser = userRepository.save(user);
            preferenceRepository.save(UserNotificationPreference.defaultFor(savedUser));
            if (gameProfileRepository != null) {
                gameProfileRepository.save(new UserGameProfile(savedUser));
            }

            // Gera token temporário de ativação (24h) e dispara e-mail somente após commit da transação
            VerificationToken token = verificationTokenService.createEmailVerificationToken(savedUser);
            String targetEmail = savedUser.getEmail();
            String targetName = savedUser.getName();
            String verificationCode = token.getToken();
            runAfterCommit(() -> emailService.sendVerificationEmail(targetEmail, targetName, verificationCode));

            return UserResponseDTO.fromEntity(savedUser);
        });
    }

    private void assertEmailAvailable(String normalizedEmail) {
        userRepository.findByEmail(normalizedEmail).ifPresent(user -> {
            if (user.isActive()) {
                throw new ConflictException("Email já cadastrado");
            } else {
                throw new ConflictException(
                        "Existe uma conta desativada com este email. Faça login em até 30 dias para reativá-la ou aguarde a exclusão definitiva."
                );
            }
        });
    }

    // ======================
    // DELETE (soft)
    // ======================
    public void delete(UUID id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Usuário não encontrado"));

        if (!user.isActive()) {
            throw new ConflictException("Usuário já foi deletado");
        }

        user.markAsDeleted();
        userRepository.save(user);
    }

    // ======================
    // EXPURGO DEFINITIVO APÓS 30 DIAS (LGPD) + LIMPEZA DE CRONS ANTIGOS
    // Executa diariamente às 04:00 da manhã
    // ======================
    @Scheduled(cron = "0 0 4 * * ?", zone = AppTime.SAO_PAULO_ZONE_ID)
    public int purgeExpiredDeletedUsers() {
        LocalDateTime now = AppTime.now();
        LocalDateTime cutoff = now.minusDays(User.ACCOUNT_RETENTION_DAYS);
        int purgedCount = userRepository.deleteDeletedUsersBefore(cutoff);
        if (purgedCount > 0) {
            log.info("🧹 [EXPURGO LGPD] {} conta(s) excluída(s) definitivamente após {} dias de retenção.",
                    purgedCount, User.ACCOUNT_RETENTION_DAYS);
        }
        if (cronEmailDispatchRepository != null) {
            int purgedDispatches = cronEmailDispatchRepository.deleteBySentAtBefore(now.minusDays(CRON_DISPATCH_RETENTION_DAYS));
            if (purgedDispatches > 0) {
                log.info("🧹 [LIMPEZA CRON] {} registro(s) antigo(s) de deduplicação de e-mail removidos.", purgedDispatches);
            }
        }
        return purgedCount;
    }

    // ======================
    // UPDATE PROFILE (Sem reenvio de e-mail)
    // ======================
    public UserResponseDTO updateProfile(UUID id, UserProfileUpdateDTO dto) {
        User user = findActiveUserById(id);

        String normalizedName = dto.name().trim();
        if (normalizedName.length() < 2 || normalizedName.length() > 50) {
            throw new BusinessException("O nome deve ter entre 2 e 50 caracteres");
        }
        user.changeName(normalizedName);

        if (dto.avatarId() != null && !dto.avatarId().isBlank()) {
            user.changeAvatar(dto.avatarId());
        }

        return UserResponseDTO.fromEntity(userRepository.save(user));
    }

    public UserResponseDTO updateAvatar(UUID id, String avatarId) {
        User user = findActiveUserById(id);
        if (avatarId == null || avatarId.isBlank()) {
            throw new BusinessException("O identificador do avatar é obrigatório");
        }
        user.changeAvatar(avatarId);
        return UserResponseDTO.fromEntity(userRepository.save(user));
    }

    // ======================
    // CHANGE PASSWORD (Autenticado com senha atual, revoga sessões anteriores via token_version)
    // ======================
    // Executa Argon2id fora de transação aberta para não reter conexões do HikariCP durante trabalho de CPU/RAM.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public User changePassword(UUID id, UserPasswordUpdateDTO dto) {
        User snapshot = executeInReadTransaction(() -> findActiveUserById(id));

        if (!passwordEncoder.matches(dto.currentPassword(), snapshot.getPasswordHash())) {
            throw new BusinessException("Senha atual incorreta");
        }

        // Como currentPassword já foi comprovadamente validada contra o hash salvo, basta comparar as strings em O(1)
        if (dto.currentPassword().equals(dto.newPassword())) {
            throw new BusinessException("A nova senha deve ser diferente da senha atual");
        }

        String newHash = passwordEncoder.encode(dto.newPassword());

        return executeInWriteTransaction(() -> {
            User managed = writeTransactionTemplate != null ? findActiveUserById(id) : snapshot;
            managed.updatePassword(newHash);
            User saved = userRepository.save(managed);
            return saved != null ? saved : managed;
        });
    }

    private <T> T executeInWriteTransaction(Supplier<T> action) {
        if (writeTransactionTemplate == null) {
            return action.get();
        }
        return writeTransactionTemplate.execute(status -> action.get());
    }

    private <T> T executeInReadTransaction(Supplier<T> action) {
        if (readTransactionTemplate == null) {
            return action.get();
        }
        return readTransactionTemplate.execute(status -> action.get());
    }

    // ======================
    // FIND BY ID
    // ======================
    @Transactional(readOnly = true)
    public UserResponseDTO findById(UUID id) {
        return UserResponseDTO.fromEntity(findActiveUserById(id));
    }

    private User findActiveUserById(UUID id) {
        return userRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new NotFoundException("Usuário não encontrado"));
    }

    // ======================
    // LIST ACTIVE USERS
    // ======================
    @Transactional(readOnly = true)
    public List<UserResponseDTO> findAllActive() {
        return userRepository.findAllByDeletedFalse()
                .stream()
                .map(UserResponseDTO::fromEntity)
                .toList();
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
