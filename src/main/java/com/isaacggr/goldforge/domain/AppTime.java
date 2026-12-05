package com.isaacggr.goldforge.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Relógio de domínio padronizado no fuso horário oficial da aplicação (America/Sao_Paulo).
 * Evita divergências entre servidores em UTC e regras de fechamento/expiração no Brasil.
 */
public final class AppTime {

    public static final String SAO_PAULO_ZONE_ID = "America/Sao_Paulo";
    public static final ZoneId SAO_PAULO = ZoneId.of(SAO_PAULO_ZONE_ID);

    private AppTime() {
    }

    public static LocalDate today() {
        return LocalDate.now(SAO_PAULO);
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(SAO_PAULO);
    }
}
