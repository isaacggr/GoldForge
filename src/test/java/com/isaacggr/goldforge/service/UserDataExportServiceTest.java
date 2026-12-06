package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Goal;
import com.isaacggr.goldforge.domain.entity.GoalContribution;
import com.isaacggr.goldforge.domain.entity.LibraryItem;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserLibraryProgress;
import com.isaacggr.goldforge.domain.entity.UserNotificationPreference;
import com.isaacggr.goldforge.domain.enums.LibraryItemType;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.domain.enums.LibraryTrack;
import com.isaacggr.goldforge.dto.user.UserDataExportDTO;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.BudgetRepository;
import com.isaacggr.goldforge.repository.GoalContributionRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.InstallmentGroupRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserLibraryProgressRepository;
import com.isaacggr.goldforge.repository.UserNotificationPreferenceRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserDataExportServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private BudgetRepository budgetRepository;
    @Mock private GoalRepository goalRepository;
    @Mock private GoalContributionRepository goalContributionRepository;
    @Mock private BillRepository billRepository;
    @Mock private InstallmentGroupRepository installmentGroupRepository;
    @Mock private UserGameProfileRepository gameProfileRepository;
    @Mock private UserLibraryProgressRepository libraryProgressRepository;
    @Mock private UserNotificationPreferenceRepository preferenceRepository;

    @InjectMocks
    private UserDataExportService exportService;

    @Test
    @DisplayName("Deve consolidar todos os dados LGPD incluindo gameProfile, preferências, aportes e progresso da Biblioteca")
    void shouldExportCompleteLgpdData() {
        User user = new User("Isaac", "isaac@goldforge.test", "hash");
        UUID userId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", userId);

        UserGameProfile gameProfile = new UserGameProfile(user);
        gameProfile.addXp(150);

        UserNotificationPreference prefs = UserNotificationPreference.defaultFor(user);

        Goal goal = new Goal(user, "Reserva", null, new BigDecimal("1000.00"), null, true);
        ReflectionTestUtils.setField(goal, "id", UUID.randomUUID());
        GoalContribution contribution = new GoalContribution(goal, new BigDecimal("250.00"), AppTime.today(), "Aporte inicial");
        ReflectionTestUtils.setField(contribution, "id", UUID.randomUUID());

        LibraryItem book = new LibraryItem(
                "pai-rico", "Pai Rico, Pai Pobre", "Robert Kiyosaki",
                LibraryTrack.PRIMEIROS_PASSOS, LibraryItemType.BOOK, 1,
                "Resumo", "Ponto 1", "https://www.amazon.com.br/s?k=Pai+Rico", "Clássico", "amber", 1
        );
        ReflectionTestUtils.setField(book, "id", UUID.randomUUID());
        UserLibraryProgress libProgress = new UserLibraryProgress(user, book, LibraryProgressStatus.COMPLETED);

        when(userRepository.findByIdAndDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(gameProfileRepository.findByUserId(userId)).thenReturn(Optional.of(gameProfile));
        when(preferenceRepository.findByUserId(userId)).thenReturn(Optional.of(prefs));
        when(transactionRepository.findByUserIdOrderByDateDescCreatedAtDesc(userId)).thenReturn(List.of());
        when(budgetRepository.findByUserIdOrderByYearDescMonthDescCategoryAsc(userId)).thenReturn(List.of());
        when(goalRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId)).thenReturn(List.of(goal));
        when(goalContributionRepository.findByGoalUserIdOrderByContributionDateDescCreatedAtDesc(userId)).thenReturn(List.of(contribution));
        when(billRepository.findByUserIdOrdered(userId)).thenReturn(List.of());
        when(installmentGroupRepository.findByUserId(userId)).thenReturn(List.of());
        when(libraryProgressRepository.findByUserId(userId)).thenReturn(List.of(libProgress));

        UserDataExportDTO exported = exportService.exportUserData(userId);

        assertNotNull(exported.exportedAt());
        assertEquals("isaac@goldforge.test", exported.profile().email());
        assertNotNull(exported.gameProfile());
        assertEquals(2, exported.gameProfile().level());
        assertNotNull(exported.notificationPreferences());
        assertEquals(1, exported.goalContributions().size());
        assertEquals(1, exported.libraryProgress().size());
        assertEquals("pai-rico", exported.libraryProgress().getFirst().slug());
        assertEquals(LibraryProgressStatus.COMPLETED, exported.libraryProgress().getFirst().status());
    }
}
