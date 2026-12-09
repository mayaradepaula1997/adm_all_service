package com.project.adm_all_service.dtos.response;

import com.project.adm_all_service.enums.StatusLaunch;

import java.math.BigDecimal;

/**
 * doubleShift: true quando o colaborador possui mais de um lançamento de presença
 * na mesma data (em qualquer empresa) — cenário de "dobra".
 */
public record LaunchAppointmentResponseDto(

        Long id,
        Long collaboratorId,
        StatusLaunch statusLaunch,
        BigDecimal overtime,
        String observation,
        BigDecimal dailyValue,
        boolean doubleShift
) {
}
