package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.config.SlidingWindowRateLimiter;
import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Bill;
import com.isaacggr.goldforge.domain.entity.Goal;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserQuest;
import com.isaacggr.goldforge.domain.enums.BillRecurrence;
import com.isaacggr.goldforge.domain.enums.BillStatus;
import com.isaacggr.goldforge.domain.enums.GoalStatus;
import com.isaacggr.goldforge.domain.enums.QuestCategory;
import com.isaacggr.goldforge.domain.enums.QuestStatus;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.GoalContributionRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserQuestRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SeniorHardeningTest {

    @Mock private TransactionRepository transactionRepository;
    @Mock private BudgetAlertEvaluator budgetAlertEvaluator;
    @Mock private GoalContributionRepository goalContributionRepository;
    @Mock private GoalRepository goalRepository;
    @Mock private BillRepository billRepository;
    @Mock private UserGameProfileRepository gameProfileRepository;
    @Mock private UserQuestRepository questRepository;

    @Test
    @DisplayName("Goal: deve bloquear com ConflictException estorno de aporte acima do saldo atual após saque (sem saldo fantasma)")
    void goalShouldPreventPhantomBalanceOnContributionRevertAfterWithdrawal() {
        User user = new User("Isaac", "isaac@test.com", "hash");
        Goal goal = new Goal(user, "Viagem", null, new BigDecimal("500.00"), null, false);
        goal.applyContribution(new BigDecimal("500.00"));
        goal.applyWithdrawal(new BigDecimal("500.00"));
        goal.markAsRealized();

        assertThrows(ConflictException.class, () -> goal.revertContribution(new BigDecimal("500.00")));

        // Ao estornar o saque primeiro, destrava REALIZED e permite estornar o aporte depois
        goal.revertWithdrawal(new BigDecimal("500.00"));
        assertEquals(GoalStatus.COMPLETED, goal.getStatus());
        assertEquals(0, new BigDecimal("500.00").compareTo(goal.getCurrentAmount()));

        goal.revertContribution(new BigDecimal("500.00"));
        assertEquals(GoalStatus.IN_PROGRESS, goal.getStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(goal.getCurrentAmount()));
    }

    @Test
    @DisplayName("TransactionService: deve barrar SAVINGS avulso sem meta e reabrir Bill paga ao excluir sua transação")
    void transactionServiceShouldGuardOrphanSavingsAndReopenPaidBill() {
        TransactionService service = new TransactionService(
                transactionRepository, budgetAlertEvaluator, goalContributionRepository, goalRepository, billRepository
        );
        User user = new User("Isaac", "isaac@test.com", "hash");
        UUID userId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", userId);

        assertThrows(ConflictException.class, () ->
                service.create(user, new BigDecimal("100.00"), TransactionType.SAVINGS, "METAS", AppTime.today(), "Avulso")
        );

        UUID txId = UUID.randomUUID();
        Transaction paidTx = new Transaction(user, new BigDecimal("200.00"), TransactionType.EXPENSE, "MORADIA", AppTime.today(), "Energia");
        ReflectionTestUtils.setField(paidTx, "id", txId);

        Bill paidBill = new Bill(user, "Conta de Luz", null, "MORADIA", new BigDecimal("200.00"), AppTime.today(), BillRecurrence.MONTHLY);
        paidBill.markAsPaid(AppTime.today(), txId);

        when(transactionRepository.findByIdAndUserId(txId, userId)).thenReturn(Optional.of(paidTx));
        when(goalContributionRepository.findByTransactionId(txId)).thenReturn(Optional.empty());
        when(billRepository.findByPaidTransactionIdAndUserId(txId, userId)).thenReturn(Optional.of(paidBill));

        service.delete(txId, userId);

        assertFalse(paidBill.isPaid());
        assertEquals(BillStatus.PENDING, paidBill.getStatusOn(AppTime.today()));
        assertNull(paidBill.getPaidTransactionId());
        verify(billRepository).save(paidBill);
        verify(transactionRepository).delete(paidTx);
    }

    @Test
    @DisplayName("GamificationService: NO_SPEND_DAY deve avaliar o dia anterior encerrado e não concluir para conta criada hoje")
    void noSpendDayShouldEvaluateYesterdayOnlyForExistingAccounts() {
        GamificationService gamificationService = new GamificationService(
                gameProfileRepository, questRepository, transactionRepository
        );
        LocalDate today = AppTime.today();
        LocalDate yesterday = today.minusDays(1);

        User brandNewUser = new User("Novo", "novo@test.com", "hash");
        ReflectionTestUtils.setField(brandNewUser, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(brandNewUser, "createdAt", today.atTime(8, 0));

        gamificationService.evaluateAutomaticQuests(brandNewUser);
        verify(questRepository, never()).findByUserIdAndQuestCodeAndPeriodKey(any(), any(), any());

        User existingUser = new User("Veterano", "vet@test.com", "hash");
        ReflectionTestUtils.setField(existingUser, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(existingUser, "createdAt", yesterday.atTime(10, 0));

        UserQuest noSpendQuest = new UserQuest(
                existingUser, "NO_SPEND_DAY", QuestCategory.DAILY,
                "Escudo de Gasto Zero", "Desc", 30, 1, today.toString(), today.atTime(23, 59)
        );
        when(questRepository.findByUserIdAndQuestCodeAndPeriodKey(existingUser.getId(), "NO_SPEND_DAY", today.toString()))
                .thenReturn(Optional.of(noSpendQuest));
        when(transactionRepository.existsByUserIdAndDateAndType(existingUser.getId(), yesterday, TransactionType.EXPENSE))
                .thenReturn(false);

        gamificationService.evaluateAutomaticQuests(existingUser);

        assertEquals(QuestStatus.COMPLETED, noSpendQuest.getStatus());
        verify(questRepository).save(noSpendQuest);
    }

    @Test
    @DisplayName("SlidingWindowRateLimiter: rotação de IPs não deve expulsar bucket por conta/e-mail")
    void rateLimiterShouldIsolateAccountBucketsFromIpRotation() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC);
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(fixedClock, 5);

        // Consome limite da conta da vítima
        assertTrue(limiter.tryConsume("AUTH_LOGIN:account:vitima@test.com", 1, Duration.ofMinutes(1)).allowed());
        assertFalse(limiter.tryConsume("AUTH_LOGIN:account:vitima@test.com", 1, Duration.ofMinutes(1)).allowed());

        // Simula inundação com 20 IPs diferentes no mapa primário
        for (int i = 0; i < 20; i++) {
            limiter.tryConsume("AUTH_LOGIN:203.0.113." + i, 10, Duration.ofMinutes(1));
        }

        // Bucket da conta continua bloqueado mesmo após evicção LRU no mapa de IPs
        assertFalse(limiter.tryConsume("AUTH_LOGIN:account:vitima@test.com", 1, Duration.ofMinutes(1)).allowed());
    }
}
