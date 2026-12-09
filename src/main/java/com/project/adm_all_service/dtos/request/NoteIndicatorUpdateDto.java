package com.project.adm_all_service.dtos.request;

import java.util.List;

/**
 * DTO de atualização de um apontamento (NoteIndicator).
 * - launchAppointments: lançamentos a atualizar (id preenchido) ou criar (id nulo).
 * - removedLaunchIds: IDs de lançamentos a excluir (ex.: apontamento extra de dobra removido). Opcional.
 */
public record NoteIndicatorUpdateDto(

        List<LaunchAppointmentUpdateDto> launchAppointments,

        List<Long> removedLaunchIds

) {
}
