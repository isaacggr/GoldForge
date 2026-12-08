package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Bill;
import com.isaacggr.goldforge.domain.entity.Goal;
import com.isaacggr.goldforge.domain.entity.InstallmentGroup;
import com.isaacggr.goldforge.domain.entity.LibraryItem;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.VerificationToken;
import com.isaacggr.goldforge.domain.enums.BillRecurrence;
import com.isaacggr.goldforge.domain.enums.LibraryItemType;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.domain.enums.LibraryTrack;
import com.isaacggr.goldforge.domain.enums.TokenType;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.auth.ResetPasswordRequestDTO;
import com.isaacggr.goldforge.dto.auth.VerifyEmailRequestDTO;
import com.isaacggr.goldforge.dto.budget.BudgetCreateDTO;
import com.isaacggr.goldforge.dto.budget.BudgetProgressDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetUpdateDTO;
import com.isaacggr.goldforge.dto.library.LibraryItemResponseDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.service.AuthService;
import com.isaacggr.goldforge.service.BudgetService;
import com.isaacggr.goldforge.service.InstallmentService;
import com.isaacggr.goldforge.service.LibraryService;
import com.isaacggr.goldforge.service.VerificationTokenService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes de integração com JPA/Hibernate reais (H2 em modo MySQL) validando queries JPQL,
 * @EntityGraph fora de transação, persistência REQUIRES_NEW e locking otimista (@Version).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:goldforge_jpa_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=MONTH,YEAR;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false",
        "spring.flyway.enabled=false"
})
class JpaPersistenceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private GoalRepository goalRepository;

    @Autowired
    private BillRepository billRepository;

    @Autowired
    private InstallmentGroupRepository installmentGroupRepository;

    @Autowired
    private VerificationTokenRepository verificationTokenRepository;

    @Autowired
    private VerificationTokenService verificationTokenService;

    @Autowired
    private AuthService authService;

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Autowired
    private BudgetRepository budgetRepository;

    @Autowired
    private BudgetService budgetService;

    @Autowired
    private InstallmentService installmentService;

    @Autowired
    private LibraryItemRepository libraryItemRepository;

    @Autowired
    private UserLibraryProgressRepository userLibraryProgressRepository;

    @Autowired
    private LibraryService libraryService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoBean
    private JavaMailSender mailSender;

    @MockitoBean
    private com.isaacggr.goldforge.service.GoogleTokenVerifierService googleTokenVerifierService;

    private User user;

    @BeforeEach
    void setUp() {
        userLibraryProgressRepository.deleteAll();
        libraryItemRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        billRepository.deleteAll();
        installmentGroupRepository.deleteAll();
        budgetRepository.deleteAll();
        transactionRepository.deleteAll();
        goalRepository.deleteAll();
        userRepository.deleteAll();

        User created = new User("Isaac JPA", "jpa@goldforge.test", "$argon2id$hash");
        created.verifyEmail();
        user = userRepository.save(created);
    }

    @Test
    @DisplayName("Deve agregar receitas, despesas e aportes (SAVINGS) em uma única consulta JPQL agrupada por tipo")
    void transactionRepository_SumAmountGroupedByTypeAndPeriod_WorksOnRealJpa() {
        LocalDate d1 = LocalDate.of(2026, 11, 5);
        LocalDate d2 = LocalDate.of(2026, 11, 10);
        LocalDate outOfRange = LocalDate.of(2026, 10, 31);

        transactionRepository.saveAll(List.of(
                new Transaction(user, new BigDecimal("5000.00"), TransactionType.INCOME, "SALARIO", d1, "Salário"),
                new Transaction(user, new BigDecimal("1200.50"), TransactionType.EXPENSE, "MORADIA", d1, "Aluguel"),
                new Transaction(user, new BigDecimal("300.00"), TransactionType.EXPENSE, "ALIMENTACAO", d2, "Mercado"),
                new Transaction(user, new BigDecimal("800.00"), TransactionType.SAVINGS, "METAS", d2, "Reserva"),
                new Transaction(user, new BigDecimal("999.00"), TransactionType.INCOME, "EXTRA", outOfRange, "Fora")
        ));

        List<TransactionRepository.TypeAggregate> rows = transactionRepository.sumAmountGroupedByTypeAndPeriod(
                user.getId(), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)
        );
        Map<TransactionType, BigDecimal> map = rows.stream()
                .collect(Collectors.toMap(TransactionRepository.TypeAggregate::type, TransactionRepository.TypeAggregate::total));

        assertEquals(0, new BigDecimal("5000.00").compareTo(map.get(TransactionType.INCOME)));
        assertEquals(0, new BigDecimal("1500.50").compareTo(map.get(TransactionType.EXPENSE)));
        assertEquals(0, new BigDecimal("800.00").compareTo(map.get(TransactionType.SAVINGS)));
    }

    @Test
    @DisplayName("Deve hidratar bills via @EntityGraph em InstallmentGroupRepository sem LazyInitializationException fora de transação")
    void installmentGroupRepository_EntityGraphHydratesBillsOutsideTransaction() {
        InstallmentGroup group = installmentGroupRepository.save(new InstallmentGroup(
                user, "Notebook", new BigDecimal("1200.00"), 2, "ELETRONICOS", LocalDate.of(2026, 11, 15)
        ));
        billRepository.saveAll(List.of(
                new Bill(user, "Notebook (1/2)", null, "ELETRONICOS", new BigDecimal("600.00"), LocalDate.of(2026, 11, 15), BillRecurrence.ONCE, group, 1, 2),
                new Bill(user, "Notebook (2/2)", null, "ELETRONICOS", new BigDecimal("600.00"), LocalDate.of(2026, 12, 15), BillRecurrence.ONCE, group, 2, 2)
        ));

        // Fora de qualquer transação aberta (open-in-view=false): acessar getBills() não deve lançar LazyInitializationException
        InstallmentGroup loaded = installmentGroupRepository.findByIdAndUserId(group.getId(), user.getId()).orElseThrow();
        assertEquals(2, loaded.getBills().size());

        // Paginação real no SQL (sem @EntityGraph na query paginada) com bills hidratadas em lote (@BatchSize)
        Page<InstallmentGroup> page = installmentService.listByUser(user.getId(), PageRequest.of(0, 10));
        assertEquals(1, page.getTotalElements());
        assertEquals(2, page.getContent().getFirst().getBills().size());
    }

    @Test
    @DisplayName("Deve persistir incremento de tentativas OTP no banco mesmo após BusinessException (REQUIRES_NEW + noRollbackFor)")
    void verificationTokenService_PersistsAttemptsAfterBusinessExceptionOnRealDatabase() {
        VerificationToken token = verificationTokenService.createEmailVerificationToken(user);

        for (int attempt = 1; attempt <= VerificationToken.MAX_ATTEMPTS; attempt++) {
            assertThrows(BusinessException.class, () ->
                    verificationTokenService.validateTokenWithEmail(user.getEmail(), "000000", TokenType.EMAIL_VERIFICATION)
            );
            VerificationToken reloaded = verificationTokenRepository.findById(token.getId()).orElseThrow();
            assertEquals(attempt, reloaded.getAttempts());
            assertEquals(attempt >= VerificationToken.MAX_ATTEMPTS, reloaded.isUsed());
        }
    }

    @Test
    @DisplayName("Deve detectar escrita concorrente em Bill via @Version (OptimisticLockingFailureException)")
    void billEntity_OptimisticLockingRejectsStaleUpdate() {
        Bill saved = billRepository.save(new Bill(
                user, "Internet", null, "MORADIA", new BigDecimal("120.00"), AppTime.today().plusDays(5), BillRecurrence.MONTHLY
        ));

        // Simula duas leituras concorrentes da mesma versão
        Bill readerA = billRepository.findById(saved.getId()).orElseThrow();
        Bill readerB = billRepository.findById(saved.getId()).orElseThrow();

        readerA.markAsPaid(AppTime.today(), null);
        billRepository.saveAndFlush(readerA);

        readerB.markAsPaid(AppTime.today(), null);
        assertThrows(OptimisticLockingFailureException.class, () -> billRepository.saveAndFlush(readerB));
    }

    @Test
    @DisplayName("Deve somar saldo global das metas e localizar metas primárias com lock pessimista em transação real")
    void goalRepository_SumAndLockedPrimaryQueryWorkOnRealJpa() {
        Goal g1 = new Goal(user, "Meta A", null, new BigDecimal("1000.00"), null, true);
        g1.applyContribution(new BigDecimal("300.00"));
        Goal g2 = new Goal(user, "Meta B", null, new BigDecimal("1000.00"), null, false);
        g2.applyContribution(new BigDecimal("250.00"));
        goalRepository.saveAll(List.of(g1, g2));

        BigDecimal totalSaved = goalRepository.sumCurrentAmountByUserId(user.getId());
        assertEquals(0, new BigDecimal("550.00").compareTo(totalSaved));

        List<Goal> lockedPrimaries = transactionTemplate.execute(status ->
                goalRepository.findAllPrimaryByUserIdForUpdate(user.getId())
        );
        assertNotNull(lockedPrimaries);
        assertEquals(1, lockedPrimaries.size());
        assertEquals("Meta A", lockedPrimaries.getFirst().getTitle());
    }

    @Test
    @DisplayName("Deve replicar, dividir na edição e encerrar orçamento recorrente preservando histórico em banco JPA real")
    void recurringBudgetLifecycle_WorksEndToEndOnRealJpa() {
        // 1. Cria recorrente em Out/2026 com R$ 800
        BudgetResponseDTO created = budgetService.create(
                user.getId(), user, new BudgetCreateDTO("ALIMENTACAO", new BigDecimal("800.00"), 10, 2026, true)
        );
        assertTrue(created.recurring());
        assertFalse(created.inherited());

        // 2. Não aparece em Set/2026 (antes do início), aparece concreto em Out/2026 e herdado em Nov/2026
        assertTrue(budgetService.getProgress(user.getId(), 9, 2026).isEmpty());

        List<BudgetProgressDTO> oct = budgetService.getProgress(user.getId(), 10, 2026);
        assertEquals(1, oct.size());
        assertFalse(oct.getFirst().inherited());
        assertEquals(0, new BigDecimal("800.00").compareTo(oct.getFirst().budgetAmount()));

        List<BudgetProgressDTO> nov = budgetService.getProgress(user.getId(), 11, 2026);
        assertEquals(1, nov.size());
        assertTrue(nov.getFirst().inherited());
        assertTrue(nov.getFirst().recurring());
        assertEquals(0, new BigDecimal("800.00").compareTo(nov.getFirst().budgetAmount()));

        // 3. Edita em Dez/2026 para R$ 1.000 mantendo recorrência -> preserva Out/Nov em R$ 800 e aplica R$ 1.000 em Dez/Jan
        BudgetResponseDTO updatedDec = budgetService.update(
                created.id(), user.getId(), new BudgetUpdateDTO("ALIMENTACAO", new BigDecimal("1000.00"), 12, 2026, true)
        );
        assertNotEquals(created.id(), updatedDec.id());

        assertEquals(0, new BigDecimal("800.00").compareTo(budgetService.getProgress(user.getId(), 10, 2026).getFirst().budgetAmount()));
        assertEquals(0, new BigDecimal("800.00").compareTo(budgetService.getProgress(user.getId(), 11, 2026).getFirst().budgetAmount()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(budgetService.getProgress(user.getId(), 12, 2026).getFirst().budgetAmount()));

        List<BudgetProgressDTO> jan = budgetService.getProgress(user.getId(), 1, 2027);
        assertEquals(1, jan.size());
        assertTrue(jan.getFirst().inherited());
        assertEquals(0, new BigDecimal("1000.00").compareTo(jan.getFirst().budgetAmount()));

        // 4. Encerra recorrência a partir de Jan/2027 -> Dez/2026 preservado, Jan/Fev/2027 vazios
        budgetService.delete(updatedDec.id(), user.getId(), 1, 2027);
        assertEquals(1, budgetService.getProgress(user.getId(), 12, 2026).size());
        assertTrue(budgetService.getProgress(user.getId(), 1, 2027).isEmpty());
        assertTrue(budgetService.getProgress(user.getId(), 2, 2027).isEmpty());
    }

    @Test
    @DisplayName("Deve persistir progresso de leitura e incrementar cliques atomicamente na Biblioteca da Forja")
    void libraryCatalogProgressAndClicks_WorkEndToEndOnRealJpa() {
        LibraryItem item = libraryItemRepository.save(new LibraryItem(
                "psicologia-financeira-jpa",
                "A Psicologia Financeira",
                "Morgan Housel",
                LibraryTrack.MENTALIDADE,
                LibraryItemType.BOOK,
                1,
                "Resumo sobre comportamento financeiro.",
                "Paciência|Margem de segurança",
                "https://www.amazon.com.br/s?k=Psicologia+Financeira",
                "Destaque",
                "indigo",
                1
        ));

        libraryService.updateProgress(user, item.getId(), LibraryProgressStatus.WANT_TO_READ);
        libraryService.registerClick(item.getId());
        libraryService.registerClick(item.getId());

        List<LibraryItemResponseDTO> catalog = libraryService.listCatalog(user);
        assertEquals(1, catalog.size());
        assertEquals(LibraryProgressStatus.WANT_TO_READ, catalog.getFirst().userStatus());
        assertTrue(catalog.getFirst().recommendedForCurrentLevel());

        LibraryItem reloaded = libraryItemRepository.findById(item.getId()).orElseThrow();
        assertEquals(2L, reloaded.getClickCount());

        libraryService.updateProgress(user, item.getId(), LibraryProgressStatus.NONE);
        assertEquals(LibraryProgressStatus.NONE, libraryService.listCatalog(user).getFirst().userStatus());
    }

    @Test
    @DisplayName("Deve concluir verifyEmail e resetPassword em JPA real (open-in-view=false + REQUIRES_NEW) sem LazyInitializationException")
    void authService_VerifyEmailAndResetPasswordWorkOnRealJpaWithoutLazyException() {
        User pendingUser = userRepository.save(new User(
                "Usuario OTP",
                "otp.real.jpa@example.com",
                passwordEncoder.encode("SenhaAntiga123!")
        ));
        assertFalse(pendingUser.isEmailVerified());

        VerificationToken activationToken = verificationTokenService.createEmailVerificationToken(pendingUser);
        authService.verifyEmail(new VerifyEmailRequestDTO(pendingUser.getEmail(), activationToken.getToken()));

        User verifiedReloaded = userRepository.findById(pendingUser.getId()).orElseThrow();
        assertTrue(verifiedReloaded.isEmailVerified(), "Conta deve ser ativada sem LazyInitializationException");

        VerificationToken resetToken = verificationTokenService.createPasswordResetToken(verifiedReloaded);
        authService.resetPassword(new ResetPasswordRequestDTO(
                verifiedReloaded.getEmail(),
                resetToken.getToken(),
                "NovaSenhaSegura123!"
        ));

        User resetReloaded = userRepository.findById(pendingUser.getId()).orElseThrow();
        assertTrue(passwordEncoder.matches("NovaSenhaSegura123!", resetReloaded.getPasswordHash()));
        assertEquals(verifiedReloaded.getTokenVersion() + 1, resetReloaded.getTokenVersion());
    }
}
