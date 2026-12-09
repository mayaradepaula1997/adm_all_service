package com.project.adm_all_service.service;

import java.time.LocalDate;

/**
 * Identifica um par colaborador + data que possui mais de um lançamento de presença (dobra).
 */
public record DoubleShiftKey(Long collaboratorId, LocalDate date) {
}
