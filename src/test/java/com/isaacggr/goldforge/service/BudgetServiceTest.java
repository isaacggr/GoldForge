package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.entity.Budget;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.budget.BudgetCreateDTO;
import com.isaacggr.goldforge.dto.budget.BudgetProgressDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetUpdateDTO;
import com.isaacggr.goldforge.dto.dashboard.CategoryExpenseDTO;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.BudgetRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BudgetServiceTest {

    @Mock
    private BudgetRepository budgetRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private BudgetAlertEvaluator budgetAlertEvaluator;

    @InjectMocks
    private BudgetService budgetService;

    private User sampleUser;
    private UUID userId;
    private UUID budgetId;
    private Budget sampleBudget;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        budgetId = UUID.randomUUID();
        sampleUser = new User("Isaac Gregorio", "isaac@example.com", "hash123");
        ReflectionTestUtils.setField(sampleUser, "id", userId);

        sampleBudget = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("800.00"), 11, 2026);
        ReflectionTestUtils.setField(sampleBudget, "id", budgetId);
    }

    @Test
    @DisplayName("Deve criar um orçamento avulso com sucesso")
    void create_Success() {
        BudgetCreateDTO dto = new BudgetCreateDTO("ALIMENTACAO", new BigDecimal("800.00"), 11, 2026);

        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "ALIMENTACAO", 11, 2026, Budget.toYearMonthValue(2026, 11)))
                .thenReturn(List.of());
        when(budgetRepository.save(any(Budget.class))).thenReturn(sampleBudget);

        BudgetResponseDTO response = budgetService.create(userId, sampleUser, dto);

        assertNotNull(response);
        assertEquals(dto.category(), response.category());
        assertEquals(new BigDecimal("800.00"), response.amount());
        assertEquals(11, response.month());
        assertEquals(2026, response.year());
        assertFalse(response.recurring());
        assertFalse(response.inherited());
        verify(budgetRepository, times(1)).save(any(Budget.class));
    }

    @Test
    @DisplayName("Deve criar orçamento recorrente limitando o fim antes de um orçamento futuro existente")
    void create_Recurring_CapsBeforeExistingFutureBudget() {
        BudgetCreateDTO dto = new BudgetCreateDTO("ALIMENTACAO", new BigDecimal("800.00"), 10, 2026, true);
        Budget futureBudget = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("1000.00"), 1, 2027, false);
        ReflectionTestUtils.setField(futureBudget, "id", UUID.randomUUID());

        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "ALIMENTACAO", 10, 2026, Budget.toYearMonthValue(2026, 10)))
                .thenReturn(List.of());
        when(budgetRepository.findFutureBudgetsForCategory(
                userId, "ALIMENTACAO", Budget.toYearMonthValue(2026, 10), null))
                .thenReturn(List.of(futureBudget));
        when(budgetRepository.save(any(Budget.class))).thenAnswer(invocation -> {
            Budget b = invocation.getArgument(0);
            ReflectionTestUtils.setField(b, "id", budgetId);
            return b;
        });

        BudgetResponseDTO response = budgetService.create(userId, sampleUser, dto);

        assertTrue(response.recurring());
        ArgumentCaptor<Budget> captor = ArgumentCaptor.forClass(Budget.class);
        verify(budgetRepository).save(captor.capture());
        assertEquals(12, captor.getValue().getRecurrenceEndMonth());
        assertEquals(2026, captor.getValue().getRecurrenceEndYear());
    }

    @Test
    @DisplayName("Deve lançar ConflictException quando já existir orçamento ativo (concreto ou herdado) no mês/ano")
    void create_ThrowsConflictException_WhenAlreadyExists() {
        BudgetCreateDTO dto = new BudgetCreateDTO("ALIMENTACAO", new BigDecimal("800.00"), 11, 2026);

        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "ALIMENTACAO", 11, 2026, Budget.toYearMonthValue(2026, 11)))
                .thenReturn(List.of(sampleBudget));

        assertThrows(ConflictException.class, () -> budgetService.create(userId, sampleUser, dto));
        verify(budgetRepository, never()).save(any(Budget.class));
    }

    @Test
    @DisplayName("Deve listar orçamentos do período incluindo recorrentes herdados e priorizando concreto do mês")
    void listByPeriod_IncludesInheritedAndPrioritizesConcrete() {
        Budget inheritedRecurring = new Budget(sampleUser, "MORADIA", new BigDecimal("1500.00"), 10, 2026, true);
        ReflectionTestUtils.setField(inheritedRecurring, "id", UUID.randomUUID());
        Budget olderFood = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("700.00"), 10, 2026, true);
        ReflectionTestUtils.setField(olderFood, "id", UUID.randomUUID());

        when(budgetRepository.findActiveCandidatesForPeriod(
                userId, 11, 2026, Budget.toYearMonthValue(2026, 11)))
                .thenReturn(List.of(olderFood, sampleBudget, inheritedRecurring));

        List<BudgetResponseDTO> result = budgetService.listByPeriod(userId, 11, 2026);

        assertEquals(2, result.size());
        assertEquals("ALIMENTACAO", result.get(0).category());
        assertEquals(new BigDecimal("800.00"), result.get(0).amount());
        assertFalse(result.get(0).inherited());

        assertEquals("MORADIA", result.get(1).category());
        assertEquals(11, result.get(1).month());
        assertEquals(2026, result.get(1).year());
        assertTrue(result.get(1).recurring());
        assertTrue(result.get(1).inherited());
    }

    @Test
    @DisplayName("Deve calcular progresso do orçamento dentro do limite, excedido e sem gastos")
    void getProgress_CalculatesWithinExceededAndZeroSpentBudgets() {
        assertBudgetProgress(List.of(new CategoryExpenseDTO("ALIMENTACAO", new BigDecimal("400.00"))),
                "400.00", "400.00", "50.00", false);
        assertBudgetProgress(List.of(new CategoryExpenseDTO("ALIMENTACAO", new BigDecimal("1000.00"))),
                "1000.00", "-200.00", "125.00", true);
        assertBudgetProgress(List.of(), "0.00", "800.00", "0.00", false);
    }

    private void assertBudgetProgress(
            List<CategoryExpenseDTO> expenses,
            String expectedSpent,
            String expectedRemaining,
            String expectedPercentage,
            boolean expectedExceeded
    ) {
        when(budgetRepository.findActiveCandidatesForPeriod(
                userId, 11, 2026, Budget.toYearMonthValue(2026, 11)))
                .thenReturn(List.of(sampleBudget));
        when(transactionRepository.sumAmountByCategory(eq(userId), eq(TransactionType.EXPENSE), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(expenses);

        List<BudgetProgressDTO> progressList = budgetService.getProgress(userId, 11, 2026);

        assertEquals(1, progressList.size());
        BudgetProgressDTO progress = progressList.getFirst();
        assertEquals("ALIMENTACAO", progress.category());
        assertEquals(new BigDecimal("800.00"), progress.budgetAmount());
        assertEquals(new BigDecimal(expectedSpent), progress.spentAmount());
        assertEquals(new BigDecimal(expectedRemaining), progress.remainingAmount());
        assertEquals(new BigDecimal(expectedPercentage), progress.percentageUsed());
        assertEquals(expectedExceeded, progress.exceeded());
        assertFalse(progress.recurring());
        assertFalse(progress.inherited());
    }

    @Test
    @DisplayName("Deve atualizar apenas o valor do orçamento existente mantendo categoria e período")
    void update_Success_AmountOnly() {
        BudgetUpdateDTO dto = new BudgetUpdateDTO(null, new BigDecimal("1200.0"), null, null);
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(sampleBudget));
        when(budgetRepository.save(sampleBudget)).thenReturn(sampleBudget);

        BudgetResponseDTO response = budgetService.update(budgetId, userId, dto);

        assertEquals("ALIMENTACAO", response.category());
        assertEquals(new BigDecimal("1200.00"), response.amount());
        assertEquals(11, response.month());
        assertEquals(2026, response.year());
        verify(budgetRepository, never()).findActiveCandidatesForCategoryAndPeriod(any(), any(), anyInt(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("Deve atualizar categoria e período do orçamento avulso quando não houver conflito")
    void update_Success_ChangingCategoryAndPeriod() {
        BudgetUpdateDTO dto = new BudgetUpdateDTO("transporte", new BigDecimal("550.00"), 12, 2026);
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(sampleBudget));
        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "TRANSPORTE", 12, 2026, Budget.toYearMonthValue(2026, 12)))
                .thenReturn(List.of());
        when(budgetRepository.save(sampleBudget)).thenReturn(sampleBudget);

        BudgetResponseDTO response = budgetService.update(budgetId, userId, dto);

        assertEquals("TRANSPORTE", response.category());
        assertEquals(new BigDecimal("550.00"), response.amount());
        assertEquals(12, response.month());
        assertEquals(2026, response.year());
        verify(budgetRepository).save(sampleBudget);
    }

    @Test
    @DisplayName("Deve dividir orçamento recorrente ao editar em mês subsequente preservando histórico anterior")
    void update_RecurringInSubsequentMonth_SplitsAndPreservesPastHistory() {
        Budget recurringOrigin = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("800.00"), 10, 2026, true);
        ReflectionTestUtils.setField(recurringOrigin, "id", budgetId);

        UUID splitId = UUID.randomUUID();
        BudgetUpdateDTO dto = new BudgetUpdateDTO("ALIMENTACAO", new BigDecimal("1000.00"), 12, 2026, true);

        when(budgetRepository.findByIdAndUserId(budgetId, userId)).thenReturn(Optional.of(recurringOrigin));
        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "ALIMENTACAO", 12, 2026, Budget.toYearMonthValue(2026, 12)))
                .thenReturn(List.of(recurringOrigin));
        when(budgetRepository.findFutureBudgetsForCategory(
                userId, "ALIMENTACAO", Budget.toYearMonthValue(2026, 12), budgetId))
                .thenReturn(List.of());
        when(budgetRepository.save(any(Budget.class))).thenAnswer(invocation -> {
            Budget b = invocation.getArgument(0);
            if (b.getId() == null) {
                ReflectionTestUtils.setField(b, "id", splitId);
            }
            return b;
        });

        BudgetResponseDTO response = budgetService.update(budgetId, userId, dto);

        // Origem (Out/2026) preservada com R$ 800 e encerrada em Nov/2026
        assertEquals(new BigDecimal("800.00"), recurringOrigin.getAmount());
        assertEquals(11, recurringOrigin.getRecurrenceEndMonth());
        assertEquals(2026, recurringOrigin.getRecurrenceEndYear());

        // Novo registro concreto em Dez/2026 com R$ 1.000 e recurring=true
        assertEquals(splitId, response.id());
        assertEquals(new BigDecimal("1000.00"), response.amount());
        assertEquals(12, response.month());
        assertEquals(2026, response.year());
        assertTrue(response.recurring());
        assertFalse(response.inherited());
    }

    @Test
    @DisplayName("Deve lançar ConflictException ao atualizar orçamento para chave já ocupada por outro orçamento")
    void update_ThrowsConflict_WhenTargetKeyAlreadyExists() {
        Budget anotherBudget = new Budget(sampleUser, "TRANSPORTE", new BigDecimal("500.00"), 11, 2026);
        ReflectionTestUtils.setField(anotherBudget, "id", UUID.randomUUID());

        BudgetUpdateDTO dto = new BudgetUpdateDTO("transporte", new BigDecimal("500.00"), 11, 2026);
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(sampleBudget));
        when(budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId, "TRANSPORTE", 11, 2026, Budget.toYearMonthValue(2026, 11)))
                .thenReturn(List.of(anotherBudget));

        assertThrows(ConflictException.class, () -> budgetService.update(budgetId, userId, dto));
        verify(budgetRepository, never()).save(any(Budget.class));
    }

    @Test
    @DisplayName("Deve lançar NotFoundException ao tentar atualizar orçamento inexistente ou de outro usuário")
    void update_ThrowsNotFound_WhenNotFoundOrNotOwned() {
        BudgetUpdateDTO dto = new BudgetUpdateDTO(null, new BigDecimal("500.00"), null, null);
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> budgetService.update(budgetId, userId, dto));
    }

    @Test
    @DisplayName("Deve excluir fisicamente o orçamento no mês de origem (Hard Delete)")
    void delete_Success() {
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(sampleBudget));

        budgetService.delete(budgetId, userId);

        verify(budgetRepository, times(1)).delete(sampleBudget);
    }

    @Test
    @DisplayName("Deve encerrar recorrência preservando meses anteriores ao excluir em mês subsequente")
    void delete_RecurringInSubsequentMonth_EndsRecurrenceWithoutDeletingHistory() {
        Budget recurringOrigin = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("800.00"), 10, 2026, true);
        ReflectionTestUtils.setField(recurringOrigin, "id", budgetId);

        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(recurringOrigin));

        budgetService.delete(budgetId, userId, 12, 2026);

        assertEquals(11, recurringOrigin.getRecurrenceEndMonth());
        assertEquals(2026, recurringOrigin.getRecurrenceEndYear());
        verify(budgetRepository).save(recurringOrigin);
        verify(budgetRepository, never()).delete(any(Budget.class));
    }

    @Test
    @DisplayName("Deve excluir fisicamente orçamento recorrente quando excluído no próprio mês de origem")
    void delete_RecurringInOriginMonth_HardDeletes() {
        Budget recurringOrigin = new Budget(sampleUser, "ALIMENTACAO", new BigDecimal("800.00"), 10, 2026, true);
        ReflectionTestUtils.setField(recurringOrigin, "id", budgetId);

        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.of(recurringOrigin));

        budgetService.delete(budgetId, userId, 10, 2026);

        verify(budgetRepository).delete(recurringOrigin);
        verify(budgetRepository, never()).save(any(Budget.class));
    }

    @Test
    @DisplayName("Deve lançar NotFoundException ao tentar excluir orçamento inexistente ou de outro usuário")
    void delete_ThrowsNotFound_WhenNotFoundOrNotOwned() {
        when(budgetRepository.findByIdAndUserId(budgetId, userId))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> budgetService.delete(budgetId, userId));
    }
}
