package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Bill;
import com.isaacggr.goldforge.domain.entity.CronEmailDispatch;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserNotificationPreference;
import com.isaacggr.goldforge.domain.enums.BillStatus;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.CronEmailDispatchRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
public class BillAlertService {

    private static final Logger log = LoggerFactory.getLogger(BillAlertService.class);
    public static final int DEFAULT_DAYS_AHEAD = 3;
    public static final ZoneId DEFAULT_ZONE = Bill.DEFAULT_ZONE;

    private final UserRepository userRepository;
    private final BillRepository billRepository;
    private final EmailService emailService;
    private final NotificationPreferenceService preferenceService;
    private final NotificationService notificationService;
    private final CronEmailDispatchRepository cronEmailDispatchRepository;

    public BillAlertService(
            UserRepository userRepository,
            BillRepository billRepository,
            EmailService emailService,
            NotificationPreferenceService preferenceService,
            NotificationService notificationService,
            CronEmailDispatchRepository cronEmailDispatchRepository
    ) {
        this.userRepository = userRepository;
        this.billRepository = billRepository;
        this.emailService = emailService;
        this.preferenceService = preferenceService;
        this.notificationService = notificationService;
        this.cronEmailDispatchRepository = cronEmailDispatchRepository;
    }

    // ==========================================
    // DISPARO AGENDADO DIÁRIO (09:00 America/Sao_Paulo)
    // Envio síncrono controlado na thread do scheduler (fora de @Transactional) para evitar
    // saturação/descarte da fila @Async em lotes grandes, com deduplicação persistida por dia/usuário.
    // ==========================================
    @Scheduled(cron = "${app.reports.bill-alerts.cron:0 0 9 * * ?}", zone = "America/Sao_Paulo")
    public void processDailyBillAlerts() {
        LocalDate today = LocalDate.now(DEFAULT_ZONE);

        log.info("⏰ [CRON] Iniciando rotina de alertas de contas em {} (America/Sao_Paulo)", today);

        List<User> eligibleUsers = userRepository.findByEmailVerifiedTrueAndDeletedFalse();
        int totalAlertsSent = 0;

        for (User user : eligibleUsers) {
            try {
                UserNotificationPreference prefs = preferenceService.getEntityOrDefault(user);
                if (!prefs.isBillAlertsEmailEnabled() && !prefs.isBillAlertsInAppEnabled()) {
                    continue;
                }

                int daysBefore = prefs.getBillAlertDaysBefore();
                LocalDate targetAhead = today.plusDays(daysBefore);
                List<LocalDate> targetDueDates = List.of(today, targetAhead);

                List<Bill> billsToAlert = billRepository.findByUserIdAndStatusAndDueDateInOrderByDueDateAscCreatedAtDesc(
                        user.getId(),
                        BillStatus.PENDING,
                        targetDueDates
                );

                if (!billsToAlert.isEmpty()) {
                    if (prefs.isBillAlertsEmailEnabled()) {
                        String dedupKey = "CRON_BILL_ALERT:" + today + ":" + user.getId();
                        if (!cronEmailDispatchRepository.existsById(dedupKey)) {
                            boolean sent = emailService.sendBillAlertEmailSync(
                                    user.getEmail(), user.getName(), billsToAlert, daysBefore
                            );
                            if (sent) {
                                cronEmailDispatchRepository.save(new CronEmailDispatch(dedupKey, AppTime.now()));
                                totalAlertsSent++;
                            }
                        }
                    }
                    if (prefs.isBillAlertsInAppEnabled()) {
                        for (Bill bill : billsToAlert) {
                            notificationService.notifyBillDueAlert(user, bill, bill.getDueInDaysOn(today), prefs);
                        }
                    }
                }

                if (prefs.isBillAlertsInAppEnabled()) {
                    List<Bill> overdueBills = billRepository.findOverdueByUserId(user.getId(), today);
                    for (Bill overdueBill : overdueBills) {
                        notificationService.notifyBillDueAlert(user, overdueBill, overdueBill.getDueInDaysOn(today), prefs);
                    }
                }
            } catch (Exception ex) {
                log.error("Erro ao processar alertas de contas para o usuário id={}: {}", user.getId(), ex.getMessage());
            }
        }

        log.info("🏁 [CRON] Rotina de alertas de contas concluída: {} e-mails disparados.", totalAlertsSent);
    }

    // ==========================================
    // DISPARO SOB DEMANDA (Usuário autenticado)
    // ==========================================
    public int sendAlertsForUser(User user, Integer daysAhead) {
        if (daysAhead != null && (daysAhead < 1 || daysAhead > 30)) {
            throw new BusinessException("A janela de dias deve estar entre 1 e 30");
        }
        UserNotificationPreference prefs = preferenceService.getEntityOrDefault(user);
        int preferredDays = prefs.getBillAlertDaysBefore();
        int effectiveDays = (daysAhead != null) ? daysAhead : preferredDays;

        LocalDate today = LocalDate.now(DEFAULT_ZONE);
        LocalDate endDate = today.plusDays(effectiveDays);

        List<Bill> openBills = billRepository.findOpenBillsUpTo(user.getId(), endDate);

        if (!openBills.isEmpty()) {
            emailService.sendBillAlertEmail(user.getEmail(), user.getName(), openBills, effectiveDays);
            if (prefs.isBillAlertsInAppEnabled()) {
                for (Bill bill : openBills) {
                    notificationService.notifyBillDueAlert(user, bill, bill.getDueInDaysOn(today), prefs);
                }
            }
        }

        return openBills.size();
    }
}
