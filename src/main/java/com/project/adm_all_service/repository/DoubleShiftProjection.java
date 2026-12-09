package com.project.adm_all_service.repository;

import java.time.LocalDate;

/**
 * Projeção da consulta de dobras: colaborador e data com mais de um lançamento de presença.
 */
public interface DoubleShiftProjection {

    Long getCollaboratorId();

    LocalDate getAppointmentDate();
}
