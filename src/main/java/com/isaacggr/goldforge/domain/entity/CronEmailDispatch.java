package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Registro leve de deduplicação para envios de e-mail em crons (relatórios mensais e alertas diários),
 * evitando disparos duplicados caso o container reinicie durante a execução da rotina agendada.
 */
@Entity
@Table(name = "cron_email_dispatches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CronEmailDispatch {

    @Id
    @Column(name = "dedup_key", nullable = false, length = 120)
    private String dedupKey;

    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;

    public CronEmailDispatch(String dedupKey, LocalDateTime sentAt) {
        this.dedupKey = dedupKey;
        this.sentAt = sentAt != null ? sentAt : AppTime.now();
    }
}
