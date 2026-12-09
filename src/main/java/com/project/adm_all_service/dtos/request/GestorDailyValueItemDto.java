package com.project.adm_all_service.dtos.request;

import java.math.BigDecimal;

/**
 * Item de salvamento de diária pelo gestor.
 * - launchId: identificador exato do lançamento (suporta múltiplos registros no mesmo dia).
 * - collaboratorId e date: mantidos como fallback de compatibilidade.
 */
public record GestorDailyValueItemDto(
        Long launchId,
        Long collaboratorId,
        String date,        // formato: yyyy-MM-dd
        BigDecimal dailyValue
) {
}
