package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserQuest;
import com.isaacggr.goldforge.domain.enums.QuestCategory;
import com.isaacggr.goldforge.domain.enums.QuestStatus;
import com.isaacggr.goldforge.dto.gamification.ClaimQuestResponseDTO;
import com.isaacggr.goldforge.dto.gamification.GameProfileResponseDTO;
import com.isaacggr.goldforge.dto.gamification.QuestResponseDTO;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.TransactionRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserQuestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class GamificationService {

    public static final ZoneId ZONE_SP = ZoneId.of("America/Sao_Paulo");
    public static final int DAILY_CHECKIN_XP = 15;

    private final UserGameProfileRepository gameProfileRepository;
    private final UserQuestRepository questRepository;
    private final TransactionRepository transactionRepository;

    @Transactional
    public UserGameProfile getOrCreateProfile(User user) {
        return gameProfileRepository.findByUserId(user.getId())
                .orElseGet(() -> gameProfileRepository.save(new UserGameProfile(user)));
    }

    private UserGameProfile getOrCreateProfileForUpdate(User user) {
        return gameProfileRepository.findByUserIdForUpdate(user.getId())
                .orElseGet(() -> gameProfileRepository.save(new UserGameProfile(user)));
    }

    @Transactional
    public GameProfileResponseDTO getProfile(User user) {
        UserGameProfile profile = getOrCreateProfile(user);
        LocalDate today = AppTime.today();
        return GameProfileResponseDTO.fromEntity(profile, today);
    }

    /**
     * Realiza o check-in diário do jogador.
     * Concede XP pelo hábito de consciência financeira e atualiza a missão de check-in.
     */
    @Transactional
    public ClaimQuestResponseDTO performDailyCheckin(User user) {
        UserGameProfile profile = getOrCreateProfileForUpdate(user);
        LocalDate today = AppTime.today();

        boolean newCheckin = profile.recordCheckin(today);
        int xpGained = 0;
        boolean leveledUp = false;

        ensureActiveQuests(user);

        if (newCheckin) {
            xpGained = DAILY_CHECKIN_XP;
            leveledUp = profile.addXp(xpGained);
            gameProfileRepository.save(profile);

            // Marca a quest diária de check-in como concluída/resgatada
            String dailyPeriod = today.toString();
            questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "FINANCIAL_CHECKIN", dailyPeriod)
                    .ifPresent(quest -> {
                        quest.incrementProgress(1);
                        quest.claim();
                        questRepository.save(quest);
                    });
        }

        String message = leveledUp
                ? String.format("Check-in realizado! Você ganhou +%d XP e subiu para o Nível %d! 🆙", xpGained, profile.getCurrentLevel())
                : (newCheckin
                    ? String.format("Check-in realizado com sucesso! +%d XP por cuidar das suas finanças hoje. 🔥 Streak: %d dias!", xpGained, profile.getStreakDays())
                    : "Você já realizou o check-in diário hoje. Volte amanhã para continuar sua sequência!");

        return new ClaimQuestResponseDTO(
                null,
                xpGained,
                profile.getTotalXp(),
                profile.getCurrentLevel(),
                leveledUp,
                message
        );
    }

    /**
     * Retorna a lista das missões ativas (diárias de hoje, semanais da semana atual e marcos permanentes).
     */
    @Transactional
    public List<QuestResponseDTO> getQuests(User user) {
        ensureActiveQuests(user);
        evaluateAutomaticQuests(user);

        List<String> activePeriodKeys = activePeriodKeysFor(AppTime.today());
        return questRepository.findByUserIdAndPeriodKeyInOrderByCreatedAtDesc(user.getId(), activePeriodKeys)
                .stream()
                .map(QuestResponseDTO::fromEntity)
                .toList();
    }

    /**
     * Resgata a recompensa em XP de uma missão concluída.
     */
    @Transactional
    public ClaimQuestResponseDTO claimQuest(User user, UUID questId) {
        UserQuest quest = questRepository.findByIdAndUserIdForUpdate(questId, user.getId())
                .orElseThrow(() -> new NotFoundException("Missão não encontrada."));

        int xpReward = quest.claim();
        UserGameProfile profile = getOrCreateProfileForUpdate(user);
        boolean leveledUp = profile.addXp(xpReward);

        questRepository.save(quest);
        gameProfileRepository.save(profile);

        String message = leveledUp
                ? String.format("Incrível! Você resgatou +%d XP da missão '%s' e SUBIU PARA O NÍVEL %d! 🏆", xpReward, quest.getTitle(), profile.getCurrentLevel())
                : String.format("Recompensa resgatada! +%d XP da missão '%s'.", xpReward, quest.getTitle());

        return new ClaimQuestResponseDTO(
                quest.getId(),
                xpReward,
                profile.getTotalXp(),
                profile.getCurrentLevel(),
                leveledUp,
                message
        );
    }

    /**
     * Garante que o usuário possua as missões diárias, semanais e marcos iniciais criados
     * em uma única consulta pelos períodos ativos.
     */
    @Transactional
    public void ensureActiveQuests(User user) {
        // Serializa criação de quests na virada de dia/semana pelo lock pessimista do perfil (quando já existe)
        gameProfileRepository.findByUserIdForUpdate(user.getId());

        LocalDate today = AppTime.today();
        String dailyKey = today.toString();
        LocalDateTime endOfDay = today.atTime(LocalTime.MAX);

        String weeklyKey = weeklyKeyFor(today);
        LocalDate endOfCurrentWeek = today.with(TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));
        LocalDateTime endOfWeek = endOfCurrentWeek.atTime(LocalTime.MAX);

        List<String> activeKeys = List.of(dailyKey, weeklyKey, "LIFETIME");
        java.util.Set<String> existingKeys = questRepository
                .findByUserIdAndPeriodKeyInOrderByCreatedAtDesc(user.getId(), activeKeys)
                .stream()
                .map(q -> q.getQuestCode() + "|" + q.getPeriodKey())
                .collect(java.util.stream.Collectors.toSet());

        List<UserQuest> toCreate = new ArrayList<>();

        // 1. Quests Diárias
        addQuestIfAbsent(toCreate, existingKeys, user, "FINANCIAL_CHECKIN", QuestCategory.DAILY,
                "Check-in de Consciência", "Abra o FinanGame para avaliar seu saldo e próximos vencimentos.",
                15, 1, dailyKey, endOfDay);

        addQuestIfAbsent(toCreate, existingKeys, user, "NO_SPEND_DAY", QuestCategory.DAILY,
                "Escudo de Gasto Zero", "Feche o dia anterior inteiro sem despesas registradas para proteger seu saldo.",
                30, 1, dailyKey, endOfDay);

        // 2. Quests Semanais
        addQuestIfAbsent(toCreate, existingKeys, user, "GOAL_SAVINGS", QuestCategory.WEEKLY,
                "Aporte no Tesouro", "Faça ao menos um aporte em qualquer meta financeira durante a semana.",
                60, 1, weeklyKey, endOfWeek);

        addQuestIfAbsent(toCreate, existingKeys, user, "BILLS_ON_TIME", QuestCategory.WEEKLY,
                "Pontualidade Heroica", "Pague uma conta a vencer antes ou no dia do vencimento.",
                50, 1, weeklyKey, endOfWeek);

        // 3. Conquistas Permanentes (LIFETIME)
        addQuestIfAbsent(toCreate, existingKeys, user, "FIRST_GOAL_COMPLETED", QuestCategory.MILESTONE,
                "Primeira Meta Concluída", "Complete 100% de uma meta financeira e celebre sua conquista!",
                200, 1, "LIFETIME", null);

        addQuestIfAbsent(toCreate, existingKeys, user, "FIRST_500_SAVED", QuestCategory.MILESTONE,
                "Guardião dos R$ 500", "Acumule pelo menos R$ 500,00 guardados em suas metas.",
                150, 1, "LIFETIME", null);

        if (!toCreate.isEmpty()) {
            questRepository.saveAll(toCreate);
        }
    }

    private List<String> activePeriodKeysFor(LocalDate today) {
        return List.of(today.toString(), weeklyKeyFor(today), "LIFETIME");
    }

    private String weeklyKeyFor(LocalDate today) {
        int weekNumber = today.get(WeekFields.ISO.weekOfWeekBasedYear());
        int year = today.get(WeekFields.ISO.weekBasedYear());
        return String.format("%d-W%02d", year, weekNumber);
    }

    private void addQuestIfAbsent(
            List<UserQuest> list,
            java.util.Set<String> existingKeys,
            User user,
            String code,
            QuestCategory category,
            String title,
            String desc,
            int xp,
            int target,
            String periodKey,
            LocalDateTime expiresAt
    ) {
        if (!existingKeys.contains(code + "|" + periodKey)) {
            list.add(new UserQuest(user, code, category, title, desc, xp, target, periodKey, expiresAt));
        }
    }

    /**
     * Avalia o progresso automático de missões baseado no estado financeiro real do usuário.
     */
    @Transactional
    public void evaluateAutomaticQuests(User user) {
        LocalDate today = AppTime.today();
        LocalDate yesterday = today.minusDays(1);
        String dailyKey = today.toString();

        // Avalia o Escudo de Gasto Zero somente após o encerramento do dia anterior (evita conclusão às 00:01)
        // Contas criadas hoje ainda não possuem um dia anterior encerrado.
        boolean accountExistedYesterday = user.getCreatedAt() == null
                || user.getCreatedAt().toLocalDate().isBefore(today);

        if (accountExistedYesterday) {
            questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "NO_SPEND_DAY", dailyKey)
                    .filter(q -> q.getStatus() == QuestStatus.IN_PROGRESS)
                    .ifPresent(quest -> {
                        boolean hasExpensesYesterday = transactionRepository.existsByUserIdAndDateAndType(
                                user.getId(), yesterday, com.isaacggr.goldforge.domain.enums.TransactionType.EXPENSE);
                        if (!hasExpensesYesterday) {
                            quest.incrementProgress(1);
                            questRepository.save(quest);
                        }
                    });
        }
    }

    /**
     * Gatilho disparado quando o usuário realiza um aporte em uma Meta.
     */
    @Transactional
    public void onGoalContribution(User user, BigDecimal totalSavedInGoals, boolean isGoalFullyCompleted) {
        ensureActiveQuests(user);

        LocalDate today = AppTime.today();
        int weekNumber = today.get(WeekFields.ISO.weekOfWeekBasedYear());
        int year = today.get(WeekFields.ISO.weekBasedYear());
        String weeklyKey = String.format("%d-W%02d", year, weekNumber);

        // Avança a quest semanal de aporte
        questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "GOAL_SAVINGS", weeklyKey)
                .ifPresent(quest -> {
                    quest.incrementProgress(1);
                    questRepository.save(quest);
                });

        // Avalia marco de R$ 500 poupados considerando o total acumulado nas metas do usuário
        if (totalSavedInGoals != null && totalSavedInGoals.compareTo(BigDecimal.valueOf(500)) >= 0) {
            questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "FIRST_500_SAVED", "LIFETIME")
                    .ifPresent(quest -> {
                        quest.incrementProgress(1);
                        questRepository.save(quest);
                    });
        }

        // Se a meta foi 100% concluída, avança a conquista de meta concluída!
        if (isGoalFullyCompleted) {
            questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "FIRST_GOAL_COMPLETED", "LIFETIME")
                    .ifPresent(quest -> {
                        quest.incrementProgress(1);
                        questRepository.save(quest);
                    });
        }
    }

    /**
     * Gatilho disparado quando o usuário paga uma conta no prazo.
     */
    @Transactional
    public void onBillPaid(User user, boolean onTime) {
        if (!onTime) return;
        ensureActiveQuests(user);

        LocalDate today = LocalDate.now(ZONE_SP);
        int weekNumber = today.get(WeekFields.ISO.weekOfWeekBasedYear());
        int year = today.get(WeekFields.ISO.weekBasedYear());
        String weeklyKey = String.format("%d-W%02d", year, weekNumber);

        questRepository.findByUserIdAndQuestCodeAndPeriodKey(user.getId(), "BILLS_ON_TIME", weeklyKey)
                .ifPresent(quest -> {
                    quest.incrementProgress(1);
                    questRepository.save(quest);
                });
    }
}
