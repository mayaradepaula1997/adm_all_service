package com.project.adm_all_service.mapper;

import com.project.adm_all_service.dtos.response.NoteIndicatorResponseDto;
import com.project.adm_all_service.model.*;
import com.project.adm_all_service.service.DoubleShiftKey;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.Set;

public class NoteIndicatorMapper {

    //Construtor vazio
    public NoteIndicatorMapper() {
    }
    //toEntity
    public static NoteIndicator toEntity (City city,
                                          Enterprise enterprise,
                                          User createdBy,
                                          AppointmentPeriod appointmentPeriod,
                                          LocalDate appointmentDate){

        NoteIndicator noteIndicator = new NoteIndicator();
        noteIndicator.setCity(city);
        noteIndicator.setEnterprise(enterprise);
        noteIndicator.setCreatedBy(createdBy);
        noteIndicator.setAppointmentPeriod(appointmentPeriod);
        noteIndicator.setAppointmentDate(appointmentDate);

        return noteIndicator;
    }
    //toDto — doubleShifts contém os pares colaborador/data com mais de uma presença (dobra)
    public static NoteIndicatorResponseDto toDto(NoteIndicator noteIndicator, Set<DoubleShiftKey> doubleShifts){

        return new NoteIndicatorResponseDto(
                noteIndicator.getId(),
                noteIndicator.getCity().getId(),
                noteIndicator.getEnterprise().getId(),
                noteIndicator.getCreatedBy().getId(),

                noteIndicator.getAppointmentDate(),
                noteIndicator.getDatecreation(),

                AppointmentPeriodMapper.toDto(
                        noteIndicator.getAppointmentPeriod()
                ),

                noteIndicator.getLaunchAppointments()
                        .stream()
                        .sorted(Comparator.comparing(
                                LaunchAppointment::getId,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                        .map(la -> LaunchAppointmentMapper.toDto(
                                la,
                                doubleShifts.contains(new DoubleShiftKey(
                                        la.getCollaborator().getId(),
                                        noteIndicator.getAppointmentDate()))))
                        .toList()
        );
    }
}
