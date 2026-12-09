package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Bill;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserNotificationPreference;
import com.isaacggr.goldforge.domain.enums.BillRecurrence;
import com.isaacggr.goldforge.domain.enums.BillStatus;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.bill.BillPayRequestDTO;
import com.isaacggr.goldforge.dto.bill.BillPayResponseDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.CronEmailDispatchRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("Testes - Confiabilidade de Relatórios, Alertas e Recorrência de Contas")
class UxAndReliabilityPolishTest {

    @Test
    @DisplayName("BillAlertService deve rejeitar daysAhead fora de 1..30 e reaproveitar preferências no cron (sem N+1)")
    void billAlertService_ValidatesDaysRangeAndReusesPreferences() {
        UserRepository userRepository = mock(UserRepository.class);
        BillRepository billRepository = mock(BillRepository.class);
        EmailService emailService = mock(EmailService.class);
        NotificationPreferenceService preferenceService = mock(NotificationPreferenceService.class);
        NotificationService notificationService = mock(NotificationService.class);
        CronEmailDispatchRepository cronRepo = mock(CronEmailDispatchRepository.class);

        BillAlertService service = new BillAlertService(
                userRepository, billRepository, emailService, preferenceService, notificationService, cronRepo
        );

        User user = new User("Isaac", "isaac@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());

        assertThrows(BusinessException.class, () -> service.sendAlertsForUser(user, 0));
        assertThrows(BusinessException.class, () -> service.sendAlertsForUser(user, 999));

        UserNotificationPreference prefs = UserNotificationPreference.defaultFor(user);
        Bill dueBill = new Bill(user, "Luz", null, "MORADIA", new BigDecimal("150.00"), AppTime.today(), BillRecurrence.MONTHLY);
        ReflectionTestUtils.setField(dueBill, "id", UUID.randomUUID());

        when(preferenceService.getEntityOrDefault(user)).thenReturn(prefs);
        when(billRepository.findOpenBillsUpTo(eq(user.getId()), any(LocalDate.class))).thenReturn(List.of(dueBill));

        int count = service.sendAlertsForUser(user, 5);
        assertEquals(1, count);
        verify(preferenceService, times(1)).getEntityOrDefault(user);
        verify(notificationService).notifyBillDueAlert(eq(user), eq(dueBill), eq(0L), eq(prefs));
    }

    @Test
    @DisplayName("MonthlyReportService deve rejeitar ano sem mês informado (400 BusinessException)")
    void monthlyReportService_RejectsYearWithoutMonth() {
        MonthlyReportService service = new MonthlyReportService(
                mock(UserRepository.class),
                mock(DashboardService.class),
                mock(EmailService.class),
                mock(NotificationPreferenceService.class),
                mock(NotificationService.class),
                mock(CronEmailDispatchRepository.class)
        );

        User user = new User("Isaac", "isaac@example.com", "hash");
        assertThrows(BusinessException.class, () -> service.sendReportForUser(user, null, 2025));
    }

    @Test
    @DisplayName("BillService.pay não deve duplicar próxima conta recorrente se já existir pendente no mês seguinte")
    void billService_DoesNotDuplicateNextRecurringBillWhenAlreadyPending() {
        BillRepository billRepository = mock(BillRepository.class);
        TransactionService transactionService = mock(TransactionService.class);
        NotificationService notificationService = mock(NotificationService.class);
        GamificationService gamificationService = mock(GamificationService.class);

        BillService billService = new BillService(
                billRepository,
                transactionService,
                notificationService,
                mock(NotificationPreferenceService.class),
                gamificationService
        );

        User user = new User("Isaac", "isaac@example.com", "hash");
        UUID userId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", userId);

        Bill bill = new Bill(user, "Aluguel", null, "MORADIA", new BigDecimal("1800.00"),
                LocalDate.of(2026, 5, 10), BillRecurrence.MONTHLY);
        UUID billId = UUID.randomUUID();
        ReflectionTestUtils.setField(bill, "id", billId);

        Transaction generatedTx = new Transaction(user, new BigDecimal("1800.00"), TransactionType.EXPENSE,
                "MORADIA", LocalDate.of(2026, 5, 10), "Conta paga: Aluguel");
        ReflectionTestUtils.setField(generatedTx, "id", UUID.randomUUID());

        when(billRepository.findByIdAndUserIdForUpdate(billId, userId)).thenReturn(Optional.of(bill));
        when(transactionService.create(eq(user), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(generatedTx);
        when(billRepository.save(bill)).thenReturn(bill);
        when(billRepository.existsByUserIdAndTitleAndCategoryAndDueDateAndStatus(
                userId, "Aluguel", "MORADIA", LocalDate.of(2026, 6, 10), BillStatus.PENDING
        )).thenReturn(true);

        BillPayResponseDTO response = billService.pay(billId, user, new BillPayRequestDTO(true, LocalDate.of(2026, 5, 10)));

        assertNull(response.nextBill(), "Não deve criar conta duplicada se a próxima ocorrência já existir");
        verify(billRepository, times(1)).save(any(Bill.class));
    }
}
